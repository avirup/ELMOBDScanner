package com.avirup.elmobd.engine

import com.avirup.elmobd.core.BusReply
import com.avirup.elmobd.core.EcuAnswer
import com.avirup.elmobd.core.ElmReply
import com.avirup.elmobd.core.Protocol
import com.avirup.elmobd.core.ReadCommand
import kotlin.time.Duration

private typealias ReadingAnswer = EcuAnswer<Map<Int, List<Int>>>

// A prompt ends a frame sequence. Never join broken fragments across prompts.
internal class ReadingReplies(private var known: Protocol?, private val command: ReadCommand<*>) {
    private class Prompt(val lines: List<String>, val at: Duration)
    private val prompts = mutableListOf<Prompt>()
    private val candidates = mutableMapOf<Protocol, Responses>()

    fun accept(reply: ElmReply, at: Duration): Duration? {
        if (reply.searched) known = null
        prompts += Prompt(reply.lines, at)
        val bus = known
        if (bus != null) return responses(bus).apply { checkMatch() }.deadline

        // Until ATDPN, a pending response that is valid on any protocol holds the next write.
        return Protocol.entries.mapNotNull { responses(it).deadline }.maxOrNull()
    }

    fun finish(bus: Protocol): CarReply {
        val result = responses(bus)
        result.checkMatch()
        return CarReply(bus, command.wholeList(bus, result.heard) ?: buildList { addAll(result.answers.values) })
    }

    private fun responses(bus: Protocol): Responses {
        val result = candidates.getOrPut(bus) { Responses() }
        while (result.processed < prompts.size) {
            val prompt = prompts[result.processed++]
            val reply = bus.decode(prompt.lines)
            result.heard += reply
            result.add(command.answers(reply), prompt.at)
        }
        return result
    }

    private class Responses {
        var processed = 0
        val heard = mutableListOf<BusReply>()
        val answers = linkedMapOf<String, ReadingAnswer>()
        private val deadlines = mutableMapOf<String, Duration>()
        val deadline get() = deadlines.values.maxOrNull()

        fun add(part: List<ReadingAnswer>, at: Duration) {
            for (answer in part) {
                val ecu = answer.ecu
                if (answer is EcuAnswer.Waiting) deadlines[ecu] = at + Timing.MORE_TIME
                else if (answer.confirmsCar) deadlines.remove(ecu)
                val old = answers[ecu]
                answers[ecu] = when {
                    old is EcuAnswer.Mismatch -> old
                    answer is EcuAnswer.Mismatch || answer is EcuAnswer.Data -> answer
                    old is EcuAnswer.Data || old is EcuAnswer.Damaged -> old
                    answer is EcuAnswer.Waiting && old != null -> old
                    else -> answer
                }
            }
        }

        fun checkMatch() {
            if (answers.values.any { it is EcuAnswer.Mismatch })
                throw LinkFailure(LinkLoss.Mismatch, "The reply does not match the request")
        }
    }
}
