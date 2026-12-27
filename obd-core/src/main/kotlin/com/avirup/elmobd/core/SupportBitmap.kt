package com.avirup.elmobd.core

// One page of the readings an ECU says it supports. In hex, page 00 covers PIDs 01 to 1F, page 20 covers 21 to 3F,
// and so on. It says nothing about other pages, which stay unknown.
class SupportBitmap(val page: Int, bytes: List<Int>) {
    init { require(page in 0..0xE0 && page % PIDS == 0 && bytes.size == WIDTH) }

    private val marked = (1..PIDS).filter { bytes[(it - 1) / 8] shr (7 - (it - 1) % 8) and 1 == 1 }.map { page + it }

    // The last bit is not a reading. It says that the next page can be asked for.
    val nextPage: Int? = (page + PIDS).takeIf { it in marked && it <= 0xE0 }
    val pids: Set<Int> = marked.filter { it % PIDS != 0 }.toSet()

    // Null when the PID is on another page.
    fun supports(pid: Int): Boolean? = if (pid in page + 1 until page + PIDS) pid in pids else null

    companion object {
        const val WIDTH = 4
        private const val PIDS = 32
    }
}
