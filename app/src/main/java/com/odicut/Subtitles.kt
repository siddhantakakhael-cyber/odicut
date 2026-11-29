package com.odicut

/** SRT cue times are on the exported timeline, in milliseconds. */
data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

object SrtParser {
    private val timing = Regex("^(\\d{1,3}):(\\d{2}):(\\d{2})[,.](\\d{3})\\s*-->\\s*(\\d{1,3}):(\\d{2}):(\\d{2})[,.](\\d{3})(?:\\s+.*)?$")
    private fun time(parts: List<String>, offset: Int): Long {
        val h = parts[offset].toLong()
        val m = parts[offset + 1].toLong()
        val s = parts[offset + 2].toLong()
        val ms = parts[offset + 3].toLong()
        require(m < 60 && s < 60) { "Invalid SRT timestamp" }
        return ((h * 60 + m) * 60 + s) * 1000 + ms
    }
    fun parse(input: String): List<SubtitleCue> {
        require(input.length <= 262144) { "Subtitle file is too large" }
        val normalized = input.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n').trim()
        require(normalized.isNotEmpty()) { "Subtitle file is empty" }
        val blocks = normalized.split(Regex("\\n[ \\t]*\\n+"))
        require(blocks.size <= 500) { "Maximum 500 subtitle cues" }
        return blocks.map { block ->
            val lines = block.lines()
            val timingIndex = if (lines.first().trim().all(Char::isDigit)) 1 else 0
            require(timingIndex < lines.size) { "Missing subtitle timing" }
            val match = timing.matchEntire(lines[timingIndex].trim()) ?: error("Invalid SRT timing")
            val parts = match.groupValues.drop(1)
            val start = time(parts, 0); val end = time(parts, 4)
            val text = lines.drop(timingIndex + 1).joinToString(" ") { it.trim() }.trim()
            require(end > start && text.isNotBlank() && text.length <= 160) { "Invalid subtitle text or time range" }
            SubtitleCue(start, end, text)
        }.sortedBy { it.startMs }.also { cues ->
            require(cues.zipWithNext().all { (a, b) -> a.endMs <= b.startMs }) { "Overlapping subtitle cues are not supported" }
        }
    }
    fun cueAt(cues: List<SubtitleCue>, timeMs: Long): SubtitleCue? =
        cues.lastOrNull { it.startMs <= timeMs && timeMs < it.endMs }
}
