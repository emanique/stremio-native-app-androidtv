package com.stremio.mobile.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerSearchTest {
    @Test
    fun asksEachNetworkOnce() {
        val all = ServerSearch.candidates(listOf("192.168.1.249", "192.168.1.20"))
        assertEquals(254, all.size)
        assertEquals("192.168.1.1", all.first())
    }

    @Test
    fun knowsAServerByBothAddresses() {
        assertTrue(ServerSearch.isAt(ServerSearch.httpsUrl("192.168.1.24", "abc.stremio.rocks"), "192.168.1.24"))
        assertTrue(ServerSearch.isAt("http://192.168.1.24:11470", "192.168.1.24"))
        assertFalse(ServerSearch.isAt("https://192-168-1-20.abc.stremio.rocks:12470", "192.168.1.24"))
    }

    @Test
    fun offersHttpsInsteadOfTheSavedPlainAddress() {
        val secure = ServerSearch.httpsUrl("192.168.1.24", "abc.stremio.rocks")
        val plain = "http://192.168.1.24:11470"
        fun address(found: String, saved: String) = ServerSearch.addressFor(
            FoundServer("name", "1", "192.168.1.24", found),
            ServerSelection(saved, listOf(ServerSelectionStore.LOCAL_URL, saved)),
        )
        assertEquals(secure, address(found = secure, saved = plain))
        assertEquals(secure, address(found = plain, saved = secure))
        assertEquals(plain, address(found = plain, saved = plain))
    }
}
