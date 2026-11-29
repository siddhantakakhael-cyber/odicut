package com.odicut

import org.junit.Assert.*
import org.junit.Test

class ClipVolumeTest {
    @Test fun olderProjectsDefaultToFullVolume() {
        val clip = Clip("uri", "name", 2000)
        assertEquals(1f, clip.volume, 0f)
        assertFalse(clip.muted)
        assertEquals(1f, clip.effectiveVolume, 0f)
        assertEquals(1f, ClipVolume.fromStored(Double.NaN), 0f)
        assertEquals(1f, ClipVolume.fromStored(Double.POSITIVE_INFINITY), 0f)
        assertEquals(1f, ClipVolume.fromStored(-0.1), 0f)
        assertEquals(1f, ClipVolume.fromStored(1.1), 0f)
    }
    @Test fun muteKeepsVolumeForUnmuteAndCopies() {
        val clip = Clip("uri", "name", 2000, volume = 0.4f)
        val muted = clip.copy(muted = true)
        assertEquals(0f, muted.effectiveVolume, 0f)
        assertEquals(0.4f, muted.volume, 0f)
        assertEquals(0.4f, muted.copy(muted = false).effectiveVolume, 0f)
        assertEquals(0f, muted.copy(end = 1000).effectiveVolume, 0f)
        assertTrue(ClipVolume.isValid(0f))
        assertTrue(ClipVolume.isValid(1f))
        assertFalse(ClipVolume.isValid(Float.NaN))
    }
}
