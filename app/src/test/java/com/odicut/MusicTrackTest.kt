package com.odicut

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicTrackTest {
    @Test fun playsOnceAndIsBoundedByTimeline() {
        val video = Clip("video", "clip", duration = 10_000, speed = 2f)
        assertEquals(5_000L, musicDurationForExport(MusicTrack("music", "long", 20_000), listOf(video)))
        assertEquals(2_000L, musicDurationForExport(MusicTrack("music", "short", 2_000), listOf(video)))
        assertEquals(0L, musicDurationForExport(MusicTrack("music", "long", 20_000), emptyList()))
    }
    @Test fun accountsForMultipleClipSpeeds() {
        val a = Clip("a", "a", 4_000, speed = 0.5f)
        val b = Clip("b", "b", 6_000, speed = 1.5f)
        assertEquals(12_000L, musicDurationForExport(MusicTrack("music", "long", 20_000), listOf(a, b)))
    }
}
