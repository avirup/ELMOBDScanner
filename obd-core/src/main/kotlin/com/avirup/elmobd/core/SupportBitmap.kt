package com.avirup.elmobd.core

// Each page covers 31 items. The final bit announces the next page.
class SupportBitmap(val page: Int, bytes: List<Int>) {
    init {
        require(isPage(page) && bytes.size == WIDTH && bytes.all { it in 0..255 })
    }

    val nextPage: Int? = (page + PIDS).takeIf { isPage(it) && bytes.last() and 1 != 0 }
    val pids: Set<Int> = buildSet {
        for (bit in 0 until PIDS - 1) {
            if (bytes[bit / 8] and (0x80 shr (bit % 8)) != 0) add(page + bit + 1)
        }
    }

    // A different page has no bearing on this PID.
    fun supports(pid: Int): Boolean? = if (pid in page + 1 until page + PIDS) pid in pids else null

    companion object {
        const val WIDTH = 4
        private const val PIDS = WIDTH * 8
        internal fun isPage(page: Int) = page in 0..0xE0 && page % PIDS == 0
    }
}
