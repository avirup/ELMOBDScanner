package com.avirup.elmobdscanner

internal data class BlockEvidence(val kind: Reply, val costMs: Long?, val session: String)
internal data class RankedBlock(val candidate: ResearchCandidate, val score: Int, val explanation: String)

// A reference chosen by the user expresses a goal. Only count matches against
// the catalogue's independent references, before applying the manual override.
internal fun rankBlocks(candidates: List<ResearchCandidate>, goals: List<String>,
                        history: Map<String,List<BlockEvidence>>): List<RankedBlock> =
    candidates.map { candidate ->
        val rows = history[candidate.command].orEmpty()
        val refs = candidate.references
        val matches = refs.intersect(goals.toSet())
        val cost = rows.mapNotNull { it.costMs }.takeIf { it.isNotEmpty() }?.average()?.toInt()
        val positives = rows.count { it.kind == Reply.VALID || it.kind == Reply.STATIC }
        val static = rows.count { it.kind == Reply.STATIC }
        val blanks = rows.count { it.kind == Reply.FILLER }
        val failures = rows.size - positives - blanks
        val reasons = mutableListOf<String>()
        if (matches.isNotEmpty()) reasons += "goal " + matches.joinToString()
        if (refs.isEmpty()) reasons += "no automatic references"
        if (rows.isEmpty()) reasons += "untested"
        if (positives > 0) reasons += "$positives usable"
        if (static > 0) reasons += "$static unchanged"
        if (blanks > 0) reasons += "$blanks blank"
        if (failures > 0) reasons += "$failures unsuccessful"
        reasons += cost?.let { "$it ms mean" } ?: "cost unknown"
        val score = 100*matches.size + 3*refs.size + (if (rows.isEmpty()) 8 else 0) +
            5*minOf(3,positives) - 3*static - 6*blanks - 5*failures - minOf(20,(cost ?: 0)/10)
        RankedBlock(candidate,score,reasons.joinToString(" · "))
    }.sortedWith(compareByDescending<RankedBlock> { it.score }.thenBy { it.candidate.command })
