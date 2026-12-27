package com.avirup.elmobd.check

import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun prepareReport(text: String, cacheDir: () -> File): File = withContext(Dispatchers.IO) {
    val directory = File(cacheDir(), "shared")
    directory.mkdirs()
    val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
    directory.listFiles()?.filter { it.name.startsWith("adapter-check-") && it.lastModified() < cutoff }
        ?.forEach { it.delete() }
    // A receiving app may still be reading the previous share.
    File.createTempFile("adapter-check-", ".txt", directory).apply { writeText(text) }
}
