package com.odicut

import org.junit.Assert.*
import org.junit.Test

class OverlayTrackTest {
    @Test fun validAnchorsOnly() {
        assertEquals("top-right", OverlayTrack("uri", "name", 1000).corner)
        assertTrue(OverlayCorners.values.all(OverlayCorners::valid))
        assertFalse(OverlayCorners.valid("middle"))
    }
}
