package com.stremio.mobile.server

import com.stremio.core.models.StreamingServer

/** The options that can be changed on the Streaming Server page, by the names the server uses. */
object ServerSettingsChange {
    fun between(old: StreamingServer.Settings, new: StreamingServer.Settings): Map<String, Any?> =
        options(new).filter { (key, value) -> options(old)[key] != value }

    private fun options(settings: StreamingServer.Settings): Map<String, Any?> = mapOf(
        "cacheSize" to settings.cacheSize,
        "btMaxConnections" to settings.btMaxConnections,
        "transcodeProfile" to settings.transcodeProfile,
        "proxyStreamsEnabled" to settings.proxyStreamsEnabled,
    )
}
