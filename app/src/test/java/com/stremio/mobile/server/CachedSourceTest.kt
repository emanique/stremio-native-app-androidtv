package com.stremio.mobile.server

import com.stremio.mobile.server.CachedSource.Kept
import com.stremio.mobile.server.CachedSource.Source
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CachedSourceTest {
    private val list = JSONObject("""{"items":[{"infoHash":"aa","progress":0.04},{"infoHash":"bb","progress":1.0}]}""")
    private val present = JSONObject("""{"files":[{"idx":0,"present":true,"central":null},{"idx":1,"present":false}]}""")

    @Test
    fun readsWhatTheServerHas() {
        assertEquals(Kept.All, CachedSource.kept(list, present, "BB", 0))
        assertEquals(Kept.Part, CachedSource.kept(list, present, "aa", 0))
        assertEquals(Kept.Nothing, CachedSource.kept(list, present, "bb", 1))
        assertEquals(Kept.Nothing, CachedSource.kept(list, JSONObject(), "bb", 0))
        val episode = JSONObject("""{"files":[{"idx":0,"present":true,"central":{"complete":true}}]}""")
        assertEquals(Kept.All, CachedSource.kept(list, episode, "aa", 0))
    }

    @Test
    fun aCompleteSourceReplacesOneTheServerDoesNotHaveOrOnlyStarted() {
        val complete = Source("bb", 0, Kept.All)
        assertEquals(complete, CachedSource.better(listOf(complete), "aa"))
        assertEquals(complete, CachedSource.better(listOf(Source("aa", 0, Kept.Part), complete), "AA"))
        assertEquals(complete, CachedSource.better(listOf(complete), null))
        assertEquals("bb:0", complete.id)
    }

    @Test
    fun theRememberedSourceStaysWhenNothingIsBetter() {
        assertNull(CachedSource.better(emptyList(), "aa"))
        assertNull(CachedSource.better(listOf(Source("bb", 0, Kept.Nothing)), "aa"))
        assertNull(CachedSource.better(listOf(Source("bb", 0, Kept.All), Source("aa", 0, Kept.All)), "aa"))
    }

    @Test
    fun opensWhatTheServerSays() {
        val answer = JSONObject("""{"source":{"infoHash":"BB","fileIdx":2,"kept":"part"}}""")
        assertEquals("bb:2", CachedSource.chosen(answer, "aa"))
        assertEquals("bb:2", CachedSource.chosen(answer, null))
        assertEquals(null, CachedSource.chosen(answer, "bb"))
        assertEquals(null, CachedSource.chosen(JSONObject("""{"source":null}"""), null))
    }
}
