package com.avirup.elmobdscanner.vehicles

import com.google.gson.Gson
import java.security.MessageDigest

// The short list used for searching and matching, so a full file is opened only when needed.
data class CatalogueEntry(val path: String, val id: String, val version: Int, val name: String, val tested: Boolean,
                          val covers: List<Cover>, val matches: List<MatchRule>, val sha256: String) {
    val tag get() = "$id@$version"
    val draft get() = matches.isEmpty()
    val status get() = fileStatus(draft, tested)
    // Make and model alone, where the space is small.
    val short get() = covers.map { it.make + " " + it.model }.distinct().singleOrNull() ?: name
    fun finds(query: String): Boolean {
        val text = (listOf(name) + covers.map { it.label + " " + it.markets.joinToString(" ") }).joinToString(" ").lowercase()
        val years = covers.flatMap { c -> c.from?.let { it..(c.to ?: 2100) } ?: IntRange.EMPTY }.toSet()
        return query.lowercase().split(' ').filter { it.isNotEmpty() }.all { it in text || it.toIntOrNull() in years }
    }
}

fun sha256(text: String) = MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

fun VehicleFile.entry(path: String) = CatalogueEntry(path, id, version, name, tested, covers, matches, sha256(json))

private class Index(val format: Int, val files: List<CatalogueEntry>)

fun writeIndex(entries: List<CatalogueEntry>): String = Gson().toJson(Index(1, entries))

fun readIndex(json: String): List<CatalogueEntry> =
    Gson().fromJson(json, Index::class.java).also { require(it.format == 1) }.files
