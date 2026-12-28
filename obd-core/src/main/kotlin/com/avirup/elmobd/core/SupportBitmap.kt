package com.avirup.elmobd.core

// Each page covers 31 items. The final bit announces the next page.
class SupportBitmap(val page: Int, bytes: List<Int>) {
    val bytes: List<Int> = buildList { addAll(bytes) }
    val nextPage: Int?
    val pids: Set<Int>

    init {
        require(isPage(page) && bytes.size == WIDTH)
        bytes.requireBytes()
        val bits = bytes.unsignedBits(0, PIDS)
        nextPage = (page + PIDS).takeIf { isPage(it) && bits and 1L != 0L }
        pids = buildSet {
            for (offset in 1 until PIDS) {
                if (bits and (1L shl (PIDS - offset)) != 0L) add(page + offset)
            }
        }
    }

    // A different page has no bearing on this PID.
    fun supports(pid: Int): Boolean? = if (pid in page + 1 until page + PIDS) pid in pids else null

    companion object {
        const val WIDTH = 4
        private const val PIDS = WIDTH * 8
        internal fun pageOf(pid: Int) = pid - pid % PIDS
        internal fun isPage(page: Int) = page in 0..255 && page % PIDS == 0
        internal fun isReading(pid: Int) = pid in 0..255 && !isPage(pid)
    }
}
