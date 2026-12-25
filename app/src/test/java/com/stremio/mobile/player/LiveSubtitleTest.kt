package com.stremio.mobile.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveSubtitleTest {
    private val url = "https://server:12470/central-live/abc/pt.vtt"

    @Test
    fun recognisesTheLiveUrlAndAddsThePosition() {
        assertTrue(LiveSubtitle.isLive(url))
        assertFalse(LiveSubtitle.isLive("https://server:12470/cache/abc/subtitle?path=a.srt"))
        assertEquals("$url?t=61", LiveSubtitle.requestUrl(url, 61_900))
    }

    @Test
    fun onlyTheSelectedTrackIsFollowed() {
        val track = PlayerTrackOption(
            id = "1", type = PlayerTrackType.SUBTITLE, label = "Live", language = "por", selected = true, url = url,
        )
        fun state(track: PlayerTrackOption, disabled: Boolean) =
            PlayerRuntimeState(subtitleTracks = listOf(track), subtitlesDisabled = disabled)
        assertEquals(url, LiveSubtitle.selectedUrl(state(track, disabled = false)))
        assertNull(LiveSubtitle.selectedUrl(state(track, disabled = true)))
        assertNull(LiveSubtitle.selectedUrl(state(track.copy(selected = false), disabled = false)))
    }

    @Test
    fun decodesTheUsualSubtitleEncodings() {
        val text = "Ol\u00e1, cora\u00e7\u00e3o"
        assertEquals(text, SubtitleText.decode(text.toByteArray(Charsets.UTF_8)))
        assertEquals(text, SubtitleText.decode("\uFEFF$text".toByteArray(Charsets.UTF_8)))
        assertEquals(text, SubtitleText.decode(text.toByteArray(charset("windows-1252"))))
        assertEquals(text, SubtitleText.decode("\uFEFF$text".toByteArray(Charsets.UTF_16LE)))
    }
}
