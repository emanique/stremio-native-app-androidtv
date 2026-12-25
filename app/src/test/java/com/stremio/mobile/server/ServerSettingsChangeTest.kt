package com.stremio.mobile.server

import com.stremio.core.models.StreamingServer
import org.junit.Assert.assertEquals
import org.junit.Test

class ServerSettingsChangeTest {
    private val settings = StreamingServer.Settings(
        appPath = "app", cacheRoot = "/data/cache", serverVersion = "1", remoteHttps = null,
        transcodeProfile = null, cacheSize = 10.0, proxyStreamsEnabled = false, btMaxConnections = 200L,
        btHandshakeTimeout = 1L, btRequestTimeout = 1L, btDownloadSpeedSoftLimit = 1.0,
        btDownloadSpeedHardLimit = 1.0, btMinPeersForStable = 1L,
    )

    @Test
    fun onlyTheChangedOptionIsSent() {
        assertEquals(mapOf("cacheSize" to 50.0), ServerSettingsChange.between(settings, settings.copy(cacheSize = 50.0)))
        assertEquals(mapOf("cacheSize" to null), ServerSettingsChange.between(settings, settings.copy(cacheSize = null)))
    }

    @Test
    fun theFolderOfTheCacheIsNeverSent() {
        assertEquals(emptyMap<String, Any?>(), ServerSettingsChange.between(settings, settings.copy(cacheRoot = "/other", appPath = "x")))
    }
}
