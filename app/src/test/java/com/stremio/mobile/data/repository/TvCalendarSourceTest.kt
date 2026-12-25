package com.stremio.mobile.data.repository

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class TvCalendarSourceTest {
    private val profile = """{"addons":[
        {"transportUrl":"https://cinemeta/manifest.json","manifest":{"idPrefixes":["tt"],"catalogs":[
            {"type":"series","id":"top","extra":[{"name":"genre"}]},
            {"type":"series","id":"calendar-videos","extra":[{"name":"calendarVideosIds","isRequired":true}]}]}},
        {"transportUrl":"https://other/manifest.json","manifest":{"catalogs":[]}}]}"""

    @Test
    fun `asks for the series still in the library, the last changed first`() {
        val series = TvCalendarSource.librarySeries(
            """{"uid":null,"items":{
                "tt1":{"_id":"tt1","type":"series","removed":false,"temp":false,"_mtime":"2026-01-01T00:00:00Z"},
                "tt2":{"_id":"tt2","type":"series","removed":true,"temp":false,"_mtime":"2026-01-02T00:00:00Z"},
                "tt3":{"_id":"tt3","type":"movie","removed":false,"temp":false,"_mtime":"2026-01-03T00:00:00Z"}}}""",
            """{"uid":null,"items":{
                "tt4":{"_id":"tt4","type":"series","removed":false,"temp":false,"_mtime":"2026-01-04T00:00:00Z"},
                "kitsu:5":{"_id":"kitsu:5","type":"series","removed":false,"temp":false,"_mtime":"2026-01-05T00:00:00Z"}}}""",
            null,
        )
        assertEquals(
            listOf("https://cinemeta/catalog/series/calendar-videos/calendarVideosIds=tt4%2Ctt1.json"),
            TvCalendarSource.calendarRequests(profile, series),
        )
    }

    @Test
    fun `asks for nothing without series`() {
        assertEquals(emptyList<String>(), TvCalendarSource.calendarRequests(profile, emptyList()))
        assertEquals(emptyList<String>(), TvCalendarSource.calendarRequests(null, listOf("tt1" to "series")))
    }

    @Test
    fun `reads the episodes that have a date`() {
        val episodes = TvCalendarSource.parseEpisodes(
            """{"metasDetailed":[null,{"id":"tt1","type":"series","name":"Show","videos":[
                {"id":"tt1:1:2","name":"Second","season":1,"episode":2,"released":"2026-12-24T23:30:00.000Z"},
                {"id":"tt1:1:3","name":"Third","season":1,"episode":3}]}]}""",
        )
        val episode = episodes.single()
        assertEquals(LocalDate.of(2026, 12, 24), episode.date)
        assertEquals("Show", episode.series.name)
        assertEquals("tt1:1:2", episode.videoId)
        assertEquals("Second", episode.title)
    }
}
