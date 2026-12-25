package com.stremio.mobile.player

import java.net.URL
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/** A subtitle the server writes while the film plays ("Central Subtitle", live variant). */
object LiveSubtitle {
    const val POLL_INTERVAL_MS = 5_000L

    fun isLive(url: String?): Boolean = url != null && "/central-live/" in url

    /** The server only prepares the part around the position it is given. */
    fun requestUrl(url: String, positionMs: Long): String {
        val separator = if ('?' in url) '&' else '?'
        return "$url${separator}t=${positionMs.coerceAtLeast(0L) / 1000}"
    }

    fun selectedUrl(state: PlayerRuntimeState): String? {
        if (state.subtitlesDisabled) return null
        return state.subtitleTracks.firstOrNull { it.selected }?.url?.takeIf(::isLive)
    }
}

/** Reads a subtitle file as text; files that are not UTF-8 are taken as Windows-1252. */
object SubtitleText {
    suspend fun fetch(url: String): String = withContext(Dispatchers.IO) {
        val connection = URL(url).openConnection()
        connection.connectTimeout = 10_000
        connection.readTimeout = 20_000
        connection.useCaches = false
        decode(connection.getInputStream().use { it.readBytes() })
    }

    fun decode(bytes: ByteArray): String {
        val text = when {
            bytes.startsWith(0xFF, 0xFE) -> String(bytes, Charsets.UTF_16LE)
            bytes.startsWith(0xFE, 0xFF) -> String(bytes, Charsets.UTF_16BE)
            else -> try {
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            } catch (_: CharacterCodingException) {
                String(bytes, Charset.forName("windows-1252"))
            }
        }
        return text.removePrefix("\uFEFF")
    }

    private fun ByteArray.startsWith(first: Int, second: Int): Boolean =
        size >= 2 && this[0] == first.toByte() && this[1] == second.toByte()
}

/**
 * Asks the server for the live subtitle every few seconds while one is selected, and reports the
 * whole subtitle whenever it has new lines.
 */
class LiveSubtitlePoller(
    private val scope: CoroutineScope,
    private val runtimeState: () -> PlayerRuntimeState,
    private val onUpdate: (url: String, vtt: String) -> Unit,
) {
    private var job: Job? = null

    /** Called again when a subtitle is chosen: it is asked for at once and reported even if it did not change. */
    fun start() {
        job?.cancel()
        job = scope.launch {
            var lastUrl: String? = null
            var lastVtt: String? = null
            while (isActive) {
                val url = LiveSubtitle.selectedUrl(runtimeState())
                if (url != lastUrl) {
                    lastUrl = url
                    lastVtt = null
                }
                if (url == null) {
                    delay(500)
                    continue
                }
                val requestUrl = LiveSubtitle.requestUrl(url, runtimeState().positionMs)
                val vtt = runCatching { SubtitleText.fetch(requestUrl) }
                    .onFailure { Timber.w(it, "The live subtitle could not be read") }
                    .getOrNull()
                ensureActive()
                if (vtt != null && vtt != lastVtt && LiveSubtitle.selectedUrl(runtimeState()) == url) {
                    lastVtt = vtt
                    onUpdate(url, vtt)
                }
                delay(LiveSubtitle.POLL_INTERVAL_MS)
            }
        }
    }
}
