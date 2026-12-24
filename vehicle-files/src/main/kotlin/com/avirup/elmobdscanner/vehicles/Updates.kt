package com.avirup.elmobdscanner.vehicles

data class FieldChange(val label: String, val detail: String, val newApproval: Boolean)

// Everything that affects what a value means. Labels and validation text can be corrected freely.
private fun VehicleFile.interpretation(f: VehicleField): List<Any?> {
    val r = request(f.request)
    val m = module(r.module)
    return listOf(m.send, m.reply, m.extended, r.read, r.length, r.blank,
        f.copy(id = "", version = 0, request = "", label = "", validation = ""))
}

// Returns false when this exact file is already known, so importing it again changes nothing.
fun checkUpdate(next: VehicleFile, known: List<VehicleFile>): Boolean {
    val earlier = known.filter { it.id == next.id }
    earlier.firstOrNull { it.version == next.version }?.let {
        ensure(it.json == next.json) { "Version ${next.version} is already installed with different content. Use a higher version" }
        return false
    }
    earlier.maxOfOrNull { it.version }?.let {
        ensure(next.version > it) { "A newer version, $it, is already installed" }
    }
    for (old in earlier) for (field in next.fields) {
        val before = old.fields.find { it.id == field.id } ?: continue
        ensure(field.version >= before.version) { "${field.label}: the field version went down" }
        ensure(field.version > before.version || old.interpretation(before) == next.interpretation(field)) {
            "${field.label}: the meaning changed, so its field version must go up"
        }
    }
    return true
}

fun changes(old: VehicleFile, next: VehicleFile): List<FieldChange> {
    val before = old.fields.associateBy { it.id }
    val after = next.fields.associateBy { it.id }
    return after.values.mapNotNull { f ->
        val b = before[f.id]
        when {
            b == null -> FieldChange(f.label, "Added", true)
            b.version != f.version -> FieldChange(f.label, "New interpretation", true)
            b.label != f.label || b.validation != f.validation -> FieldChange(f.label, "Text changed", false)
            else -> null
        }
    } + before.values.filter { it.id !in after }.map { FieldChange(it.label, "Removed", false) }
}
