package com.odicut

// Clip times are source-media milliseconds. Editing never modifies the source file.
data class Clip(
    val uri: String,
    val name: String,
    val duration: Long,
    val start: Long = 0,
    val end: Long = duration,
    val speed: Float = 1f,
) {
    // Approximate timeline duration; audio encoder padding may affect the final file.
    val playbackDurationMs: Long get() = ((end - start) / speed.toDouble()).toLong()
}

object ClipSpeeds {
    val presets = listOf(0.5f, 1f, 1.5f, 2f)
    fun isSupported(speed: Float): Boolean = speed in presets
    fun fromStored(speed: Double): Float = speed.toFloat().takeIf(::isSupported) ?: 1f
}
