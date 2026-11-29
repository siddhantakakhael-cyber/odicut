package com.odicut

// Clip times are source-media milliseconds. Editing never modifies the source file.
data class Clip(
    val uri: String,
    val name: String,
    val duration: Long,
    val start: Long = 0,
    val end: Long = duration,
    val speed: Float = 1f,
    val volume: Float = 1f,
    val muted: Boolean = false,
) {
    // Approximate timeline duration; audio encoder padding may affect the final file.
    val playbackDurationMs: Long get() = ((end - start) / speed.toDouble()).toLong()
    val effectiveVolume: Float get() = if (muted) 0f else volume
}

object ClipSpeeds {
    val presets = listOf(0.5f, 1f, 1.5f, 2f)
    fun isSupported(speed: Float): Boolean = speed in presets
    fun fromStored(speed: Double): Float = speed.toFloat().takeIf(::isSupported) ?: 1f
}

object ClipVolume {
    fun isValid(volume: Float): Boolean = volume.isFinite() && volume in 0f..1f
    fun fromStored(volume: Double): Float = volume.toFloat().takeIf(::isValid) ?: 1f
}

// The music track starts at timeline zero and plays once, without looping.
data class MusicTrack(val uri: String, val name: String, val duration: Long, val volume: Float = 0.5f)

fun musicDurationForExport(track: MusicTrack, clips: List<Clip>): Long =
    minOf(track.duration, clips.sumOf { it.playbackDurationMs })

/** Only changes to source identity or trim require rebuilding the preview playlist. */
data class PreviewSource(val uri: String, val start: Long, val end: Long)
fun previewSources(clips: List<Clip>): List<PreviewSource> = clips.map { PreviewSource(it.uri, it.start, it.end) }
