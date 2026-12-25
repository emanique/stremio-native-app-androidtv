package com.stremio.mobile.server

import java.net.URLEncoder

/** Addresses the selected server offers for a stream or a subtitle it can prepare for this device. */
object ServerStreamUrls {
    /**
     * The server's converted (H.264 + AAC, HLS) version of a [url] served by the remote server [base],
     * for films this device cannot decode. Null when that server cannot provide one.
     */
    fun converted(url: String, base: String = ServerSelectionStore.current): String? {
        if (isLocal(base) || !url.startsWith("$base/") || "/hlsv2/" in url) return null
        val id = url.removePrefix("$base/").substringBefore('/').ifEmpty { "app" }
        return "$base/hlsv2/$id/master.m3u8?mediaURL=${encode(url)}&forceTranscoding=1&maxAudioChannels=6"
    }

    /** Add-on subtitles go through the remote server, which keeps a shared copy of each one chosen. */
    fun subtitle(url: String, base: String = ServerSelectionStore.current): String {
        val isWeb = url.startsWith("http://") || url.startsWith("https://")
        if (isLocal(base) || !isWeb || url.startsWith("$base/")) return url
        return "$base/subtitles.srt?from=${encode(url)}"
    }

    private fun isLocal(base: String) = base == ServerSelectionStore.LOCAL_URL

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")
}
