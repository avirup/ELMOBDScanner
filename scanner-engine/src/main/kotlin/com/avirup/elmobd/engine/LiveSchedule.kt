package com.avirup.elmobd.engine

import com.avirup.elmobd.core.EcuAnswer
import com.avirup.elmobd.core.ElmReply
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.Fact
import com.avirup.elmobd.core.Firmware
import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.ObdCommands
import com.avirup.elmobd.core.Origin
import com.avirup.elmobd.core.ReadCommand
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.core.Source
import com.avirup.elmobd.core.VehicleScope
import com.avirup.elmobd.core.over
import kotlin.time.Duration

// Decides what LiveMonitor asks next and keeps what came back. It never waits. The caller holds the lock.
internal class LiveSchedule {
    class Plan(val command: ReadCommand<ElmReply>, val polls: List<Poll>, val group: Boolean)

    // One value on a screen.
    class Wish(val fact: Fact.Live, val capability: Capability, val every: Duration, before: Wish?) {
        var sample: Evidence<MeasuredValue> = before?.sample ?: Evidence.NotAsked
        var at: Duration? = before?.at

        fun stale(now: Duration) = at?.let { now - it >= maxOf(Timing.STALE, every * 2) } ?: false
    }

    // A reading that got nothing from a group is asked alone next. That tells a car that dislikes groups
    // from one that is silent.
    enum class Doubt { Member, WholeGroup }

    // One request to one ECU. It can hold several values, and they come together.
    class Poll(val ecu: String, val request: RequestItem, val layout: Measurement.Layout) {
        var wishes = listOf<Wish>()
        var asked: Duration? = null
        var misses = 0
        var stopped = false
        var doubt: Doubt? = null
        var groupMisses = 0

        val standard get() = request == RequestItem.standard(request.item)
        val groupable get() = standard && !stopped && doubt == null && misses == 0 && groupMisses < GROUP_TRIES
        val slow get() = misses >= MISSES
        val every get() = wishes.minOf { it.every }.let { if (slow) maxOf(it, Timing.SELDOM) else it }
        val pace get() = if (stopped) Pace.Stopped else if (slow) Pace.Slow else Pace.Normal

        // One means that it is due now, two that it is a whole interval late.
        fun overdue(now: Duration) = asked?.let { (now - it) / every } ?: Double.POSITIVE_INFINITY
    }

    private var polls = listOf<Poll>()
    private var failedGroups = 0

    fun want(vehicle: VehicleScope, wanted: Map<Capability, Duration>) {
        val facts = wanted.keys.associateWith { Fact.Live(vehicle, it.ecu, it.measurement.id) }
        require(facts.values.toSet().size == facts.size) { "A value is wanted twice" }
        polls = wanted.keys.groupBy { Triple(it.ecu, it.request, it.layout) }.map { (key, members) ->
            val (ecu, request, layout) = key
            val poll = polls.find { it.ecu == ecu && it.request == request && it.layout === layout } ?: Poll(ecu, request, layout)
            poll.wishes = members.map { one ->
                val fact = facts.getValue(one)
                Wish(fact, one, wanted.getValue(one), poll.wishes.find { it.fact == fact })
            }
            poll
        }
    }

    // The most overdue one, with others that are nearly due if the car takes groups. Null when nothing is due.
    fun next(now: Duration, can: Boolean): Plan? {
        val order = polls.filter { !it.stopped }.sortedByDescending { it.overdue(now) }
        val first = order.firstOrNull()?.takeIf { it.overdue(now) >= 1 } ?: return null
        if (!first.standard) {
            first.asked = now
            return Plan(ObdCommands.manufacturer(first.ecu, first.request, first.layout.bytes), listOf(first), false)
        }
        val groups = can && first.groupable && failedGroups < GROUP_TRIES && polls.none { it.doubt == Doubt.WholeGroup }
        // Without the nearly due ones, readings that got out of step would never share a request again.
        val chosen = if (groups) order.filter { it.groupable && it.overdue(now) >= NEARLY }
            .distinctBy { it.request }.take(ObdCommands.GROUP) else listOf(first)
        val group = chosen.size > 1
        // Every ECU hears a standard request, so one reply can serve several of them.
        val served = polls.filter { poll -> !poll.stopped && chosen.any { it.request == poll.request } }
        for (poll in served) if (!group || poll.groupable) poll.asked = now
        return Plan(ObdCommands.readings(chosen.associate { it.request.item to it.layout.bytes }), served, group)
    }

    fun wait(now: Duration): Duration = polls.filter { !it.stopped }
        .minOfOrNull { poll -> poll.asked?.let { it + poll.every - now } ?: Duration.ZERO } ?: Duration.INFINITE

    fun take(plan: Plan, answers: List<EcuAnswer<Map<Int, List<Int>>>>, at: Duration, wall: Long, adapter: Firmware?) {
        val missed = mutableListOf<Poll>()
        for (poll in plan.polls) {
            val answer = answers.find { it.ecu == poll.ecu }
            val data = (answer as? EcuAnswer.Data)?.value?.get(poll.request.item)
            if (data == null) {
                missed += poll
                val why = when (answer) {
                    is EcuAnswer.Refused -> Evidence.NotAnswered(answer.code)
                    is EcuAnswer.Damaged, is EcuAnswer.Mismatch -> Evidence.Invalid
                    else -> Evidence.NotAnswered()
                }
                for (wish in poll.wishes) wish.sample = why.over(wish.sample)
                if (!plan.group) {
                    poll.misses++
                    poll.doubt = null
                    if (answer is EcuAnswer.Refused && answer.permanent) poll.stopped = true
                }
                continue
            }
            val values = poll.layout.values(data)
            for (wish in poll.wishes) {
                wish.sample = Evidence.live(values, Origin(wish.fact, Source.Connection, wall, adapter)).over(wish.sample)
                wish.at = at
            }
            poll.misses = 0
            if (!plan.group) answeredAlone(poll)
        }
        if (!plan.group) return
        // Says nothing about these readings yet. Ask each one alone, at once.
        val doubt = if (missed.size == plan.polls.size) Doubt.WholeGroup else Doubt.Member
        for (poll in missed) if (poll.groupable) {
            poll.doubt = doubt
            poll.asked = null
        }
    }

    // It works alone, so the group was the problem.
    private fun answeredAlone(poll: Poll) {
        when (poll.doubt) {
            Doubt.Member -> poll.groupMisses++
            Doubt.WholeGroup -> {
                failedGroups++
                for (other in polls) if (other.doubt == Doubt.WholeGroup) other.doubt = null
            }
            null -> {}
        }
        poll.doubt = null
    }

    fun stop(plan: Plan) = plan.polls.forEach { it.stopped = true }

    // Keeps the wishes and nothing else.
    fun forget() {
        polls = polls.map { old ->
            Poll(old.ecu, old.request, old.layout).apply {
                wishes = old.wishes.map { Wish(it.fact, it.capability, it.every, null) }
            }
        }
        failedGroups = 0
    }

    fun readings(now: Duration): Map<Fact.Live, Reading> = buildMap {
        for (poll in polls) for (wish in poll.wishes)
            put(wish.fact, Reading(wish.capability, wish.sample, wish.stale(now), poll.pace))
    }

    private companion object {
        const val MISSES = 3
        const val GROUP_TRIES = 2
        const val NEARLY = 0.5
    }
}
