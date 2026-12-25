package com.stremio.mobile.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerStreamUrlsTest {
    private val base = "https://server:12470"

    @Test
    fun convertsOnlyFilmsOfARemoteServer() {
        assertEquals(
            "$base/hlsv2/abc/master.m3u8?mediaURL=https%3A%2F%2Fserver%3A12470%2Fabc%2F1&forceTranscoding=1&maxAudioChannels=6",
            ServerStreamUrls.converted("$base/abc/1", base),
        )
        assertNull(ServerStreamUrls.converted("https://other/film.mkv", base))
        assertNull(ServerStreamUrls.converted("${ServerSelectionStore.LOCAL_URL}/abc/1", ServerSelectionStore.LOCAL_URL))
        assertNull(ServerStreamUrls.converted("$base/hlsv2/abc/master.m3u8", base))
    }

    @Test
    fun onlyOutsideSubtitlesGoThroughTheServer() {
        assertEquals("$base/subtitles.srt?from=https%3A%2F%2Fsubs%2Fa.srt", ServerStreamUrls.subtitle("https://subs/a.srt", base))
        assertEquals("$base/central-live/abc/pt.vtt", ServerStreamUrls.subtitle("$base/central-live/abc/pt.vtt", base))
        assertEquals("file:///tmp/a.srt", ServerStreamUrls.subtitle("file:///tmp/a.srt", base))
        assertEquals("https://subs/a.srt", ServerStreamUrls.subtitle("https://subs/a.srt", ServerSelectionStore.LOCAL_URL))
    }
}
