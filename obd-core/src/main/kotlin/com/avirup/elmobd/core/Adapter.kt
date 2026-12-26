package com.avirup.elmobd.core

// What the adapter says about itself. Cheap copies often claim a version they do not implement,
// so this is a label and never proof of a feature.
data class Firmware(val text: String, val elmVersion: String?)
