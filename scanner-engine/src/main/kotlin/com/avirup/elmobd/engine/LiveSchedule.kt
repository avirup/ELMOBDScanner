package com.avirup.elmobd.engine

import com.avirup.elmobd.core.EcuAnswer
import com.avirup.elmobd.core.ElmReply
import com.avirup.elmobd.core.Evidence
import com.avirup.elmobd.core.Firmware
import com.avirup.elmobd.core.MeasuredValue
import com.avirup.elmobd.core.Measurement
import com.avirup.elmobd.core.ObdCommands
import com.avirup.elmobd.core.Origin
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.ReadCommand
import com.avirup.elmobd.core.RequestItem
import com.avirup.elmobd.core.Source
import com.avirup.elmobd.core.VehicleScope
import com.avirup.elmobd.core.over
import kotlin.time.Duration

// Decides what LiveMonitor asks next and keeps what came back. It never waits. The caller holds the lock.
internal class LiveSchedule {
    sealed interface Next
    class Wait(val duration: Duration) : Next
    class Plan(val command: ReadCommand<ElmReply>, val polls: List<Poll>, val group: Boolean) : Next

    // One value on a screen.
    class Wish(val capability: Capability, val every: Duration, before: Wish?) {
        val fact get() = capability.fact
        var sample: Evidence<MeasuredValue> = before?.sample ?: Evidence.NotAsked
        var at: Duration? = before?.at

        fun stale(now: Duration) = at?.let { now - it >= maxOf(Timing.STALE, every * 2) } ?: false
    }

    // A reading that got nothing from a group is asked alone next. That tells a car that dislikes groups
    // from one that is silent.
    enum class Doubt { Member, WholeGroup, Retry }

    // One request to one ECU. It can hold several values, and they come together.
    data class Target(val protocol: Protocol, val ecu: String, val request: RequestItem)

    inner class Poll(val target: Target, val layout: Measurement.Layout) {
        val ecu get() = target.ecu
        val request get() = target.request
        var wishes = listOf<Wish>()
            set(value) {
                field = value
                interval = value.minOf { it.every }
            }
        private var interval = Duration.INFINITE
        var asked: Duration? = null
        var priority = SHOWN
        var waitingSince = Duration.ZERO

        // Lower goes first. Engine and road speed lead only once their recording pace is reached. Every other
        // value moves ahead once after a long wait. Otherwise a slow adapter would never get to the rest.
        fun rank(now: Duration): Int {
            if (!recording) return SHOWN
            val waited = now - (asked ?: waitingSince)
            if (priority < SHOWN) return if (asked == null || waited >= PollingDemand.QUICK) ENGINE_SPEED else SHOWN
            return if (!promotedLast && waited >= every * 3) PROMOTED else priority
        }
        var misses = 0
        val stopped get() = target in refused
        var doubt: Doubt? = null
        var groupMisses = 0

        val standard get() = request.isStandard
        val single by lazy {
            if (standard) ObdCommands.readings(listOf(request.item))
            else ObdCommands.manufacturer(target.protocol, ecu, request, layout.bytes)
        }
        val groupable get() = standard && !stopped && doubt == null && misses == 0 && groupMisses < GROUP_TRIES
        val slow get() = misses >= MISSES
        val every get() = if (slow) maxOf(interval, Timing.SELDOM) else interval
        val pace get() = if (stopped) Pace.Stopped else if (slow) Pace.Slow else Pace.Normal

        // One means that it is due now, two that it is a whole interval late.
        fun overdue(now: Duration) = asked?.let { (now - it) / every } ?: Double.POSITIVE_INFINITY
    }

    private var polls = listOf<Poll>()
    private var recording = false
    private var promotedLast = false
    private var failedGroups = 0
    private val refused = mutableSetOf<Target>()

    fun want(vehicle: VehicleScope, wanted: Map<Capability, Duration>,
             visible: Set<ValueKey> = emptySet(), recording: Boolean = false, now: Duration = Duration.ZERO) {
        require(wanted.keys.all { it.vehicle === vehicle }) { "Capability belongs to another vehicle" }
        require(wanted.keys.map { it.key }.toSet().size == wanted.size) { "A value is wanted twice" }
        val targets = wanted.keys.groupBy { Target(it.protocol, it.ecu, it.request) }
        require(targets.values.all { members -> members.all { it.layout === members.first().layout } }) {
            "Conflicting layouts for one request"
        }
        this.recording = recording
        val previous = polls.associateBy { it.target }
        polls = targets.map { (target, members) ->
            val layout = members.first().layout
            val poll = previous[target]?.takeIf { it.layout === layout } ?: Poll(target, layout).also { it.waitingSince = now }
            poll.priority = when {
                !recording -> SHOWN
                members.any { it.key.id == "engine.rpm" } -> ENGINE_SPEED
                members.any { it.key.id == "vehicle.speed" } -> ROAD_SPEED
                members.any { it.key in visible } -> SHOWN
                else -> BACKGROUND
            }
            poll.wishes = members.map { one ->
                Wish(one, wanted.getValue(one), poll.wishes.find { it.fact == one.fact })
            }
            poll
        }
    }

    // Keep at most three distinct candidates. A standard request reaches every ECU.
    fun next(now: Duration, can: Boolean): Next {
        var wait = Duration.INFINITE
        var due: Poll? = null
        val order = compareBy<Poll> { it.rank(now) }.thenByDescending { it.overdue(now) }.thenBy { it.priority }
        var group = can && failedGroups < GROUP_TRIES
        for (poll in polls) {
            if (poll.stopped) continue
            if (poll.doubt == Doubt.WholeGroup) group = false
            val overdue = poll.overdue(now)
            if (overdue >= 1 && (due == null || order.compare(poll, due) < 0)) {
                due = poll
            } else if (due == null) {
                wait = minOf(wait, checkNotNull(poll.asked) + poll.every - now)
            }
        }
        val first = due ?: return Wait(wait)
        if (!first.standard) {
            promotedLast = false
            first.asked = now
            return Plan(first.single, listOf(first), false)
        }
        val chosen = mutableSetOf(first.request.item)
        if (group && first.groupable) {
            while (chosen.size < ObdCommands.GROUP) {
                val next = polls.asSequence().filter { it.groupable && it.request.item !in chosen }
                    .filter { it.overdue(now) >= NEARLY }.minWithOrNull(order) ?: break
                chosen.add(next.request.item)
            }
        }
        val grouped = chosen.size > 1
        val served = polls.filter { !it.stopped && it.standard && it.request.item in chosen }
        val promoted = first.rank(now) == PROMOTED
        for (poll in served) if (!grouped || poll.groupable) poll.asked = now
        promotedLast = promoted
        return Plan(if (grouped) ObdCommands.readings(chosen) else first.single, served, grouped)
    }

    // If a request was withdrawn while queued, replan any remaining members immediately.
    fun stillWanted(plan: Plan): Boolean {
        if (polls.containsAll(plan.polls)) return true
        for (poll in plan.polls) if (poll in polls) poll.asked = null
        return false
    }

    fun take(plan: Plan, answers: List<EcuAnswer<Map<Int, List<Int>>>>, at: Duration, wall: Long, adapter: Firmware?,
             capture: ((Capability, MeasuredValue?, TripOutcome, List<Int>?) -> Unit)? = null) {
        val missed = mutableListOf<Poll>()
        for (poll in plan.polls) {
            val answer = answers.find { it.ecu == poll.ecu }
            val data = (answer as? EcuAnswer.Data)?.value?.get(poll.request.item)
            if (data == null) {
                val outcome = when (answer) {
                    is EcuAnswer.Refused -> TripOutcome.Refused
                    is EcuAnswer.Damaged, is EcuAnswer.Mismatch -> TripOutcome.Invalid
                    else -> TripOutcome.NoAnswer
                }
                val raw = (answer as? EcuAnswer.Refused)?.let { listOf(it.code) }
                for (wish in poll.wishes) capture?.invoke(wish.capability, null, outcome, raw)
                if (plan.group) {
                    missed += poll
                    continue
                }
                val why = when (answer) {
                    is EcuAnswer.Refused -> Evidence.NotAnswered(answer.code)
                    is EcuAnswer.Damaged, is EcuAnswer.Mismatch -> Evidence.Invalid
                    else -> Evidence.NotAnswered()
                }
                for (wish in poll.wishes) wish.sample = why.over(wish.sample)
                poll.misses++
                poll.doubt = null
                if (answer is EcuAnswer.Refused && answer.permanent) stop(poll)
                continue
            }
            val values = poll.layout.values(data)
            for (wish in poll.wishes) {
                val value = values[wish.capability.key.id]
                capture?.invoke(wish.capability, value, if (value == MeasuredValue.NotAvailable) TripOutcome.Unavailable else TripOutcome.Value, data)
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
                for (other in polls) if (other.doubt == Doubt.WholeGroup) other.doubt = Doubt.Retry
            }
            Doubt.Retry, null -> {}
        }
        poll.doubt = null
    }

    // An unsent group must be replanned individually if the bus changed.
    fun impossible(plan: Plan) {
        if (plan.group) retry(plan) else plan.polls.forEach(::stop)
    }

    fun retry(plan: Plan) {
        for (poll in plan.polls) {
            poll.asked = null
            if (plan.group) poll.doubt = Doubt.Retry
        }
    }

    private fun stop(poll: Poll) {
        refused.add(poll.target)
    }

    // Keeps the wishes and nothing else.
    fun forget() {
        polls = polls.map { old ->
            Poll(old.target, old.layout).apply {
                wishes = old.wishes.map { Wish(it.capability, it.every, null) }
            }
        }
        failedGroups = 0
        refused.clear()
    }

    fun readings(now: Duration): Map<ValueKey, Reading> = buildMap {
        for (poll in polls) for (wish in poll.wishes)
            put(wish.capability.key, Reading(wish.capability, wish.sample, wish.stale(now), poll.pace))
    }

    private companion object {
        const val MISSES = 3
        const val GROUP_TRIES = 2
        const val NEARLY = 0.5
        const val PROMOTED = -1
        const val ENGINE_SPEED = 0
        const val ROAD_SPEED = 1
        const val SHOWN = 2
        const val BACKGROUND = 3
    }
}
