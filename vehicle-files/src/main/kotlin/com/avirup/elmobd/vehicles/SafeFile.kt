package com.avirup.elmobd.vehicles

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

const val MAX_SAVED_BYTES = 256 * 1024L

// The new text replaces the old only when it is complete on the disk. Throws IOException.
fun File.replaceSafely(text: String) {
    val bytes = text.encodeToByteArray()
    if (bytes.size > MAX_SAVED_BYTES) throw IOException("The record is too large")
    val folder = absoluteFile.parentFile ?: throw IOException("The file has no folder")
    if (!folder.isDirectory && !folder.mkdirs() && !folder.isDirectory) throw IOException("The folder cannot be made")
    val part = File(folder, "$name.part")
    try {
        FileOutputStream(part).use {
            it.write(bytes)
            it.fd.sync()
        }
        Files.move(part.toPath(), toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        part.delete()
    }
}

// Keeps a damaged file for later study. If this fails, it is simply found again next time.
fun File.setAside() {
    runCatching { Files.move(toPath(), File(absoluteFile.parentFile, "$name.damaged").toPath(), REPLACE_EXISTING) }
}
