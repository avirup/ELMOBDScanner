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
import kotlin.time.Duration.Companion.seconds

// A whole reply of one ECU, wanted as bytes. The app need not know what they mean.
data class Block(val protocol: Protocol, val ecu: String, val request: RequestItem, val bytes: Int) {
    // Also refuses everything that is not a permitted read.
    internal val command = ObdCommands.manufacturer(protocol, ecu, request, bytes)
}

// Decides what LiveMonitor asks next and keeps what came back. It never waits. The caller holds the lock.
internal class LiveSchedule {
    sealed interface Next
    class Wait(val duration: Duration) : Next
    class Plan(val command: ReadCommand<ElmReply>, val polls: List<Poll>, val group: Boolean) : Next

    // One value on a screen.
    class Wish(val capability: Capability, val urgency: Urgency, before: Wish?) {
        val fact get() = capability.fact
        var sample: Evidence<MeasuredValue> = before?.sample ?: Evidence.NotAsked
        var at: Duration? = before?.at

        // A withdrawn wish loses its predecessor. A late reply for the old wish cannot
        // mark a newly requested reading as continuous.
        private var captured: Boolean = before?.captured ?: false
        fun firstCapture(): Boolean {
            if (captured || capability.request.isStandard) return false
            captured = true
            return true
        }

        fun stale(now: Duration) = at?.let { now - it >= urgency.lasts } ?: false
    }

    // All missing targets share one attempt, even across ECUs.
    class Doubt(val pids: Set<Int>, val whole: Boolean) {
        var confirmed = false
    }

    // A failed probe extends the pause. Only a grouped answer proves recovery.
    class GroupRecovery {
        private var failures = 0
        private var resumeAt = Duration.ZERO
        private var pause = INITIAL_PAUSE

        fun remaining(now: Duration) = (resumeAt - now).coerceAtLeast(Duration.ZERO)
        fun ready(now: Duration) = now >= resumeAt

        fun failed(at: Duration) {
            if (failures < GROUP_TRIES) failures++
            if (failures == GROUP_TRIES) {
                resumeAt = at + pause
                pause = minOf(pause * 2, 300.seconds)
            }
        }

        fun reset() {
            failures = 0
            resumeAt = Duration.ZERO
            pause = INITIAL_PAUSE
        }
    }

    // One request to one ECU. It can hold several values, and they come together. A block has no layout and no wishes.
    data class Target(val protocol: Protocol, val ecu: String, val request: RequestItem)

    inner class Poll(val target: Target, val layout: Measurement.Layout?, private val block: Block? = null) {
        val ecu get() = target.ecu
        val request get() = target.request
        var wishes = listOf<Wish>()
            set(value) {
                field = value
                urgency = value.map { it.urgency }.reduce(Urgency::and)
            }
        var urgency = Urgency(1, Timing.SELDOM, Timing.SELDOM)
        var asked: Duration? = null
        var since = Duration.ZERO
        var misses = 0
        val stopped get() = target in refused
        var doubt: Doubt? = null
        var retryAlone = false
        val grouping = GroupRecovery()

        val standard get() = request.isStandard
        val single by lazy {
            if (block != null) block.command
            else if (standard) ObdCommands.readings(listOf(request.item))
            else ObdCommands.manufacturer(target.protocol, ecu, request, checkNotNull(layout).bytes)
        }

        // The same request, without anything that was learned about it.
        fun renewed() = Poll(target, layout, block).also {
            if (block == null) it.wishes = wishes.map { wish -> Wish(wish.capability, wish.urgency, null) }
            else it.urgency = urgency
        }
        fun reads(other: Block) = block == other
        fun groupable(now: Duration) = standard && !stopped && !retryAlone && misses == 0 && grouping.ready(now)
        val slow get() = misses >= MISSES
        // A reading that keeps failing must not push the others aside.
        val level get() = if (slow) Int.MAX_VALUE else urgency.level
        val every get() = if (slow) maxOf(urgency.every, Timing.SELDOM) else urgency.every
        private val limit get() = if (slow) maxOf(urgency.limit, every * 2) else urgency.limit
        val pace get() = if (stopped) Pace.Stopped else if (slow) Pace.Slow else Pace.Normal

        // One means that it is due now, two that it is a whole interval late.
        fun overdue(now: Duration) = asked?.let { (now - it) / every } ?: Double.POSITIVE_INFINITY

        // Zero as long as it has not waited longer than it may. What is shown for the first time goes first. What
        // only a trip needs queues, or its first round would hold up the speeds for seconds. What is seldom wanted
        // queues longer, so that not everything comes due at once.
        fun late(now: Duration): Double {
            val before = asked
            val waited = when {
                before != null -> (now - before) / limit
                urgency.background -> (now - since) / minOf(limit, maxOf(Timing.FIRST, urgency.every / 2))
                else -> Double.POSITIVE_INFINITY
            }
            return if (waited >= 1) waited else 0.0
        }
    }

    private var polls = listOf<Poll>()
    private val groups = GroupRecovery()
    private val combinations = mutableMapOf<Set<Int>, GroupRecovery>()
    private val refused = mutableSetOf<Target>()

    fun want(vehicle: VehicleScope, wanted: Map<Capability, Urgency>, now: Duration = Duration.ZERO,
             blocks: Map<Block, Urgency> = emptyMap()) {
        require(wanted.keys.all { it.vehicle === vehicle }) { "Capability belongs to another vehicle" }
        require(wanted.keys.map { it.key }.toSet().size == wanted.size) { "A value is wanted twice" }
        val targets = wanted.keys.groupBy { Target(it.protocol, it.ecu, it.request) }
        require(targets.values.all { members -> members.all { it.layout === members.first().layout } }) {
            "Conflicting layouts for one request"
        }
        val whole = blocks.keys.associateBy { Target(it.protocol, it.ecu, it.request) }
        require(whole.size == blocks.size && whole.keys.none { it in targets }) { "A request is wanted twice" }
        val previous = polls.associateBy { it.target }
        polls = targets.map { (target, members) ->
            val layout = members.first().layout
            val poll = previous[target]?.takeIf { it.layout === layout } ?: Poll(target, layout).also { it.since = now }
            poll.wishes = members.map { one ->
                Wish(one, wanted.getValue(one), poll.wishes.find { it.fact == one.fact })
            }
            poll
        } + whole.map { (target, block) ->
            val poll = previous[target]?.takeIf { it.reads(block) } ?: Poll(target, null, block).also { it.since = now }
            poll.also { it.urgency = blocks.getValue(block) }
        }
    }

    // Whatever waited longer than it may goes first, the latest before the others. Then the highest level that is
    // due. So a fast adapter reaches every pace, and a slow one keeps the important values quick (R21).
    // At most three distinct candidates. A standard request reaches every ECU.
    fun next(now: Duration, can: Boolean): Next {
        var wait = Duration.INFINITE
        var due: Poll? = null
        val order = compareByDescending<Poll> { it.late(now) }.thenBy { it.level }.thenByDescending { it.overdue(now) }
        var group = can && groups.ready(now)
        for (poll in polls) {
            if (poll.stopped) continue
            if (poll.doubt?.let { it.whole && !it.confirmed } == true) group = false
            val overdue = poll.overdue(now)
            if (overdue >= 1 && (due == null || order.compare(poll, due) < 0)) {
                due = poll
            } else if (due == null) {
                wait = minOf(wait, checkNotNull(poll.asked) + poll.every - now)
            }
        }
        val first = due ?: return Wait(wait)
        if (!first.standard) {
            first.asked = now
            return Plan(first.single, listOf(first), false)
        }
        val chosen = mutableSetOf(first.request.item)
        if (group && first.groupable(now)) {
            // Protect deadlines and due work before matching the lead reading's interval.
            val companions = compareByDescending<Poll> { it.late(now) }
                .thenByDescending { it.overdue(now) >= 1 }
                .thenBy { it.level }
                .thenBy { maxOf(it.every, first.every) / minOf(it.every, first.every) }
                .thenByDescending { it.overdue(now) }
            val candidates = polls.asSequence().filter { it.groupable(now) && it.request.item !in chosen }
                // A fast group must not pull a slow reading forward by half its own interval.
                .filter { poll ->
                    val asked = poll.asked
                    asked == null || now - asked >= poll.every - minOf(poll.every, first.every) / 2
                }
            if (combinations.isEmpty()) {
                while (chosen.size < ObdCommands.GROUP) {
                    val next = candidates.minWithOrNull(companions) ?: break
                    chosen.add(next.request.item)
                }
            } else {
                join(chosen, candidates.sortedWith(companions).map { it.request.item }.distinct().toList(), now)
            }
        }
        val grouped = chosen.size > 1
        val served = polls.filter { !it.stopped && it.standard && it.request.item in chosen }
        for (poll in served) if (!grouped || poll.groupable(now)) poll.asked = now
        return Plan(if (grouped) ObdCommands.readings(chosen) else first.single, served, grouped)
    }

    // A rejected pair may still work in a triple. Try the best full group before smaller ones.
    private fun join(chosen: MutableSet<Int>, candidates: List<Int>, now: Duration) {
        val first = chosen.single()
        for (i in candidates.indices) {
            for (j in i + 1 until candidates.size) {
                val triple = setOf(first, candidates[i], candidates[j])
                if (combinations[triple]?.ready(now) != false) {
                    chosen.addAll(triple)
                    return
                }
            }
        }
        candidates.firstOrNull { combinations[setOf(first, it)]?.ready(now) != false }?.let { chosen.add(it) }
    }

    // If a request was withdrawn while queued, replan any remaining members immediately.
    fun stillWanted(plan: Plan): Boolean {
        if (polls.containsAll(plan.polls)) return true
        for (poll in plan.polls) if (poll in polls) poll.asked = null
        return false
    }

    fun take(plan: Plan, answers: List<EcuAnswer<Map<Int, List<Int>>>>, at: Duration, wall: Long, adapter: Firmware?,
             keep: ((Wish, MeasuredValue?) -> Unit)? = null,
             heard: ((Target, TripOutcome, List<Int>?) -> Unit)? = null,
             capture: ((Wish, MeasuredValue?, TripOutcome, List<Int>?) -> Unit)? = null): PollResult {
        val retry = !plan.group && plan.polls.any { it.doubt != null }
        var delivered = 0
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
                for (wish in poll.wishes) capture?.invoke(wish, null, outcome, raw)
                heard?.invoke(poll.target, outcome, raw)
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
                poll.retryAlone = false
                if (answer is EcuAnswer.Refused && answer.permanent) stop(poll)
                continue
            }
            heard?.invoke(poll.target, TripOutcome.Value, data)
            val values = poll.layout?.values(data).orEmpty()
            for (wish in poll.wishes) {
                val value = values[wish.capability.key.id]
                if (value != null && value != MeasuredValue.NotAvailable) delivered++
                capture?.invoke(wish, value, if (value == MeasuredValue.NotAvailable) TripOutcome.Unavailable else TripOutcome.Value, data)
                wish.sample = Evidence.live(values, Origin(wish.fact, Source.Connection, wall, adapter)).over(wish.sample)
                wish.at = at
                keep?.invoke(wish, value)
            }
            poll.misses = 0
            if (plan.group) poll.grouping.reset() else answeredAlone(poll, at)
        }
        if (plan.group) checkGroup(plan, missed, at)
        return PollResult(plan.group, missed.isEmpty(), retry, delivered, groups.remaining(at).inWholeMilliseconds)
    }

    private fun checkGroup(plan: Plan, missed: List<Poll>, at: Duration) {
        // A partial reply proves grouping works, but only for the readings it returned.
        val empty = missed.size == plan.polls.size
        if (!empty) groups.reset()
        if (missed.isEmpty() && combinations.isEmpty()) return
        val pids = plan.polls.mapTo(mutableSetOf()) { it.request.item }
        if (missed.isEmpty()) {
            combinations.remove(pids)
            return
        }
        val doubt = Doubt(pids, empty)
        for (poll in missed) if (poll.groupable(at)) {
            poll.doubt = doubt
            poll.retryAlone = true
            poll.asked = null
        }
    }

    // It works alone, so the group was the problem.
    private fun answeredAlone(poll: Poll, at: Duration) {
        poll.retryAlone = false
        val doubt = poll.doubt ?: return
        poll.doubt = null
        if (!doubt.whole) poll.grouping.failed(at)
        if (doubt.confirmed) return
        doubt.confirmed = true
        combinations.getOrPut(doubt.pids) { GroupRecovery() }.failed(at)
        if (doubt.whole) groups.failed(at)
    }

    // An unsent group must be replanned individually if the bus changed.
    fun impossible(plan: Plan) {
        if (plan.group) retry(plan) else plan.polls.forEach(::stop)
    }

    fun retry(plan: Plan) {
        for (poll in plan.polls) {
            poll.asked = null
            if (plan.group) poll.retryAlone = true
        }
    }

    private fun stop(poll: Poll) {
        refused.add(poll.target)
    }

    // Keeps the wishes and nothing else.
    fun forget() {
        polls = polls.map { it.renewed() }
        groups.reset()
        combinations.clear()
        refused.clear()
    }

    fun readings(now: Duration): Map<ValueKey, Reading> = buildMap {
        for (poll in polls) for (wish in poll.wishes)
            put(wish.capability.key, Reading(wish.capability, wish.sample, wish.stale(now), poll.pace))
    }

    private companion object {
        const val MISSES = 3
        const val GROUP_TRIES = 4
        val INITIAL_PAUSE = 30.seconds
    }
}
