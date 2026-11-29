package com.odicut

import org.junit.Assert.*
import org.junit.Test

class ClipSpeedsTest {
    @Test fun defaultAndOldProjectSpeed() {
        assertEquals(1f, Clip("uri", "name", 5000).speed, 0f)
        assertEquals(1f, ClipSpeeds.fromStored(Double.NaN), 0f)
        assertEquals(1f, ClipSpeeds.fromStored(3.0), 0f)
    }
    @Test fun presetsAndDuration() {
        val clip = Clip("uri", "name", 10_000, start = 2_000, end = 8_000)
        assertEquals(12_000L, clip.copy(speed = 0.5f).playbackDurationMs)
        assertEquals(6_000L, clip.playbackDurationMs)
        assertEquals(4_000L, clip.copy(speed = 1.5f).playbackDurationMs)
        assertEquals(3_000L, clip.copy(speed = 2f).playbackDurationMs)
        ClipSpeeds.presets.forEach { assertTrue(ClipSpeeds.isSupported(it)) }
        assertFalse(ClipSpeeds.isSupported(Float.POSITIVE_INFINITY))
    }
    @Test fun splittingAndCopiesKeepSpeedAndSource() {
        val clip = Clip("uri", "name", 10_000, start = 1000, end = 9000, speed = 2f)
        val left = clip.copy(end = 4000)
        val right = clip.copy(start = 4000)
        assertEquals(clip.playbackDurationMs, left.playbackDurationMs + right.playbackDurationMs)
        assertEquals(clip.uri, right.uri)
        assertEquals(2f, right.speed, 0f)
    }
}
