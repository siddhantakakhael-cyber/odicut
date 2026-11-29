package com.odicut

import org.junit.Assert.assertEquals
import org.junit.Test

class TransitionTest {
    @Test fun fadesToBlackAndBackAtTheCut() {
        val clips = listOf(Clip("a", "A", 2000), Clip("b", "B", 3000))
        assertEquals(1f, transitionGain(clips, 1700), 0.001f)
        assertEquals(0.5f, transitionGain(clips, 1875), 0.001f)
        assertEquals(0f, transitionGain(clips, 2000), 0.001f)
        assertEquals(0.5f, transitionGain(clips, 2125), 0.001f)
        assertEquals(1f, transitionGain(clips, 2250), 0.001f)
    }
    @Test fun noCutsAreUnchanged() {
        assertEquals(1f, transitionGain(emptyList(), 0), 0f)
        assertEquals(1f, transitionGain(listOf(Clip("a", "A", 1000)), 500), 0f)
    }
}
