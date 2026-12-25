package com.stremio.mobile.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServerSettingFieldsTest {
    private fun field(key: String) = SERVER_SETTINGS.flatMap { it.fields }.single { it.key == key }

    @Test
    fun convertsSizesBothWays() {
        val cache = field("cacheSize")
        assertEquals("50", cache.display(53_687_091_200))
        assertEquals(53_687_091_200, cache.parse("50"))
        assertEquals(1_610_612_736L, cache.parse("1,5"))
        assertNull(cache.parse("-1"))
        assertNull(cache.parse("abc"))
    }

    @Test
    fun understandsNamedOptions() {
        assertEquals(1, field("btEncryptionMode").selectedOption("Required"))
        assertEquals(0, field("btEncryptionMode").selectedOption("Enabled"))
        assertEquals(3, field("btProxyType").selectedOption("Socks5Pw"))
        assertEquals(0, field("btProxyType").selectedOption(null))
    }
}
