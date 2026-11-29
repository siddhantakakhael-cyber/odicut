package com.odicut

import org.junit.Assert.*
import org.junit.Test

class SubtitlesTest {
    @Test fun parsesMultilineHindiAndCueBoundaries() {
        val cues = SrtParser.parse("\uFEFF1\r\n00:00:00,200 --> 00:00:02,000\r\nनमस्ते\r\nworld\r\n\r\n2\r\n00:00:02,000 --> 00:00:03,500\r\nHello")
        assertEquals("नमस्ते world", cues[0].text)
        assertNull(SrtParser.cueAt(cues, 199))
        assertEquals(cues[0], SrtParser.cueAt(cues, 200))
        assertEquals(cues[1], SrtParser.cueAt(cues, 2000))
        assertNull(SrtParser.cueAt(cues, 3500))
    }
    @Test fun rejectsOverlapAndInvalidTimes() {
        val overlap = "1\n00:00:00,000 --> 00:00:02,000\na\n\n2\n00:00:01,000 --> 00:00:03,000\nb"
        assertThrows(IllegalArgumentException::class.java) { SrtParser.parse(overlap) }
        assertThrows(IllegalArgumentException::class.java) { SrtParser.parse("00:80:00,000 --> 01:00:00,000\nx") }
    }
}
