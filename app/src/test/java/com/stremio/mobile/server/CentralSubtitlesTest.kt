package com.stremio.mobile.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CentralSubtitlesTest {
    private val hash = "33983baef693df1ac4dc4be26859bbf58095faa8"
    private val live = "central-live-$hash-0"
    private val portuguese = "central-$hash-central/whisper-pt.srt"
    private val english = "central-$hash-central/whisper-en.srt"

    @Test
    fun eachSubtitleHasItsName() {
        assertEquals("Português (ao vivo)", CentralSubtitles.label(live))
        assertEquals("Português (gerada)", CentralSubtitles.label(portuguese))
        assertEquals("Original EN (gerada)", CentralSubtitles.label(english))
        assertEquals("Dune.pt.srt", CentralSubtitles.label("central-$hash-sent/Dune.pt.srt"))
        assertNull(CentralSubtitles.label("12345"))
    }

    @Test
    fun onlyTheSubtitlesOfTheSourceBeingPlayedAreOffered() {
        val played = "http://192.168.1.10:11470/$hash/0"
        val other = "central-live-${"c".repeat(40)}-0"
        assertTrue(CentralSubtitles.isOfPlayedFile(live, played))
        assertTrue(CentralSubtitles.isOfPlayedFile(portuguese, played))
        assertFalse(CentralSubtitles.isOfPlayedFile(other, played))
        assertTrue(CentralSubtitles.isOfPlayedFile(other, "https://example.com/film.mkv"))
        assertTrue(CentralSubtitles.isOfPlayedFile("12345", played))
    }

    @Test
    fun theLiveOneComesFirst() {
        assertEquals(listOf(live, portuguese, english), listOf(english, portuguese, live).sortedBy(CentralSubtitles::order))
        assertEquals(0, CentralSubtitles.order("12345"))
        assertEquals(0, CentralSubtitles.order(null))
    }
}
