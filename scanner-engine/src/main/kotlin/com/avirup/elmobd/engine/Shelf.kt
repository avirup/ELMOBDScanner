package com.avirup.elmobd.engine

import com.avirup.elmobd.vehicles.Findings
import com.avirup.elmobd.vehicles.HiddenRun
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Where the pages of the loop read and write: the findings of a car, or those of a hidden readings run. A run sees
// recordings without the hidden readings, everywhere and always.
data class Shelf(private val book: FindingsBook, val car: String, val run: String? = null) {
    fun of(all: Map<String, Findings>): Findings? = all[car]?.let(::own)
    fun run(all: Map<String, Findings>): HiddenRun? = all[car]?.hidden?.find { it.id == run }

    private fun own(all: Findings) = if (run == null) all else all.hidden.find { it.id == run }?.found

    suspend fun open(): Findings? = book.open(car)?.let(::own)

    // "accepted" counts a reply as a round of the run.
    suspend fun change(accepted: Boolean = false, edit: (Findings) -> Findings): Boolean = book.change(car) { all ->
        if (run == null) edit(all) else all.copy(hidden = all.hidden.map { one ->
            if (one.id != run) one else one.copy(found = edit(one.found), rounds = one.rounds + if (accepted) 1 else 0)
        })
    }

    suspend fun recordings(session: PlaygroundSession, recordings: List<BlockRecording>): List<List<RecordedReply>>? {
        val replies = session.replies(recordings) ?: return null
        if (run == null) return replies
        val decoys = book.open(car)?.hidden?.find { it.id == run }?.decoys ?: return null
        return withContext(Dispatchers.Default) { replies.map { it.sealed(decoys) } }
    }

    // Judges the finished tests that were not judged yet, the oldest first. It works after a restart too.
    suspend fun judge(session: PlaygroundSession, recordings: List<BlockRecording>, gearing: List<Double>) {
        for (recording in recordings.filter { it.header.carId == car && it.header.test != null }.sortedBy { it.header.started }) {
            val id = recording.header.id
            val found = open() ?: return
            val test = found.tests.find { it.id == recording.header.test }
            if (test == null || id in found.judged) continue
            val replies = recordings(session, listOf(recording))?.singleOrNull() ?: continue
            val steps = session.steps(recording) ?: continue
            // A test that was stopped before its first step says nothing.
            val results = if (steps.isEmpty()) emptyMap() else withContext(Dispatchers.Default) {
                TestJudge(test, steps, replies, gearing).judge(found, id, recording.header.order.orEmpty(), recording.header.started)
            }
            if (!change { it.with(results, id) }) return
            if (run != null) book.change(car) { all -> all.copy(hidden = all.hidden.map { if (it.id == run) it.copy(driverMs = it.driverMs + recording.durationMs) else it }) }
        }
    }
}

// The orders in which a test was already carried out.
fun Findings.orders(test: String): List<String> = values.flatMap { it.meanings }.flatMap { it.results }.filter { it.test == test }
    .distinctBy { it.session }.sortedBy { it.at }.map { it.order }

// A reply names its export, so it finds its own way to an open run. Without a match the car's findings refuse it.
suspend fun FindingsBook.belongs(car: String, reply: String): Shelf {
    val run = open(car)?.hidden?.find { run -> !run.ended && run.found.exports.any { it.id in reply } }
    return Shelf(this, car, run?.id)
}
