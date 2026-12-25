package com.stremio.mobile.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EpisodeSourceTest {
    private val pack = "62275b7ec9881dd07480b8b3155e3f6fcf6eb07d"
    private val other = "74e71cd379a45207dfb13da9be28d3004c829072"
    private val current = EpisodeSource("$pack:0", "torrentio|1080p", "Torrentio")

    @Test
    fun goesOnInTheSameSeasonPack() {
        val sources = listOf(
            EpisodeSource("$other:1", "torrentio|1080p", "Torrentio"),
            EpisodeSource("$pack:1", null, "MyPlaylist"),
            EpisodeSource("$pack:1", "torrentio|720p", "Torrentio"),
        )
        assertEquals(2, sources.indexContinuing(current))
        assertEquals(1, sources.dropLast(1).indexContinuing(current))
    }

    @Test
    fun goesOnInTheSameGroupOfTheAddon() {
        val sources = listOf(
            EpisodeSource("$other:1", "torrentio|4k", "Torrentio"),
            EpisodeSource("https://example.org/2.mkv", "torrentio|1080p", "Other"),
            EpisodeSource("$other:3", "torrentio|1080p", "Torrentio"),
        )
        assertEquals(2, sources.indexContinuing(current))
    }

    @Test
    fun aLinkIsNotATorrent() {
        val link = EpisodeSource("https://example.org/1.mkv", null, "Links")
        assertNull(listOf(EpisodeSource("https://example.org/2.mkv", null, "Links")).indexContinuing(link))
        assertNull(emptyList<EpisodeSource>().indexContinuing(current))
    }
}
