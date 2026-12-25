package com.stremio.mobile.data.repository

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountAddonsTest {
    private fun addon(url: String, version: String = "1") =
        JSONObject().put("transportUrl", url).put("manifest", JSONObject().put("version", version))

    private fun list(vararg urls: String) = urls.map { addon(it) }
    private fun urls(addons: List<JSONObject>) = addons.map { it.getString("transportUrl") }

    private val oldPlaylist = "http://old:11470/myplaylist/manifest.json"
    private val oldSubtitles = "http://old:11470/central-subtitles/manifest.json"
    private val newPlaylist = "http://new:11470/myplaylist/manifest.json"
    private val newSubtitles = "http://new:11470/central-subtitles/manifest.json"

    @Test
    fun aSubProfileGetsTheMainAddonsAndKeepsItsOwn() {
        val next = AccountAddons.merge(list("a", "mine"), list("a", "b", oldPlaylist), emptyList())
        assertEquals(listOf("a", "b", "mine"), urls(next))
    }

    @Test
    fun onlyTheServerAddonsAreReplaced() {
        val next = AccountAddons.merge(list("a", oldPlaylist, "b", oldSubtitles), null, list(newPlaylist, newSubtitles))
        assertEquals(listOf("a", "b", newPlaylist, newSubtitles), urls(next))
    }

    @Test
    fun withoutAServerAnswerItsAddonsStay() {
        val own = list("a", oldPlaylist, oldSubtitles)
        assertTrue(AccountAddons.same(own, AccountAddons.merge(own, null, emptyList())))
        assertEquals(listOf("a", oldSubtitles, newPlaylist), urls(AccountAddons.merge(own, null, list(newPlaylist))))
    }

    @Test
    fun aMainListThatCannotBeReadRemovesNothing() {
        assertEquals(listOf("a", "mine"), urls(AccountAddons.merge(list("a", "mine"), null, emptyList())))
    }

    @Test
    fun anotherVersionIsAChange() {
        assertFalse(AccountAddons.same(listOf(addon(newPlaylist)), listOf(addon(newPlaylist, "2"))))
    }
}
