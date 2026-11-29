package com.odicut

import org.junit.Assert.*
import org.junit.Test

class PreviewSourceTest {
    @Test fun playlistOrderAndTrimArePreserved() {
        val a = Clip("a", "A", 1000, start = 100, end = 800)
        val b = Clip("b", "B", 3000, start = 500, end = 2000)
        assertEquals(listOf(PreviewSource("a", 100, 800), PreviewSource("b", 500, 2000)), previewSources(listOf(a, b)))
        assertNotEquals(previewSources(listOf(a, b)), previewSources(listOf(b, a)))
        assertNotEquals(previewSources(listOf(a)), previewSources(listOf(a.copy(end = 700))))
    }
    @Test fun settingsDoNotRebuildOrSeekPlaylist() {
        val clip = Clip("a", "A", 1000)
        assertEquals(previewSources(listOf(clip)), previewSources(listOf(clip.copy(speed = 2f, muted = true, volume = 0.5f))))
    }
}
