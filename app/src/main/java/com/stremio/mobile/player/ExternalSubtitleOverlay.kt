package com.stremio.mobile.player

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.text.CuesWithTiming
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.extractor.text.SubtitleParser
import androidx.media3.ui.SubtitleView
import com.stremio.mobile.server.ServerStreamUrls
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Shows the chosen add-on, local or live subtitle over the video. ExoPlayer only takes external
 * subtitles as part of the media, so adding or refreshing one there would restart the playback.
 */
@OptIn(UnstableApi::class)
class ExternalSubtitleOverlay(
    private val scope: CoroutineScope,
    private val positionMs: () -> Long,
) {
    var view: SubtitleView? = null
    var delayMs: Long = 0L

    var selected: ExternalSubtitle? = null
        private set

    private var cues: List<CuesWithTiming> = emptyList()
    private var loadJob: Job? = null
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            show()
            handler.postDelayed(this, 100)
        }
    }

    fun select(subtitle: ExternalSubtitle) {
        clear()
        selected = subtitle
        handler.post(tick)
        // The live subtitle arrives through update(), it needs the position in the film.
        if (LiveSubtitle.isLive(subtitle.url)) return
        loadJob = scope.launch {
            runCatching { parse(SubtitleText.fetch(ServerStreamUrls.subtitle(subtitle.url))) }
                .onSuccess { cues = it }
                .onFailure { Timber.w("Subtitle could not be loaded: %s", it.javaClass.simpleName) }
        }
    }

    fun update(url: String, text: String) {
        scope.launch {
            val parsed = runCatching { parse(text) }.getOrNull() ?: return@launch
            if (selected?.url == url) cues = parsed
        }
    }

    fun clear() {
        loadJob?.cancel()
        handler.removeCallbacks(tick)
        selected = null
        cues = emptyList()
        view?.setCues(null)
    }

    private fun show() {
        val timeUs = (positionMs() - delayMs) * 1000
        view?.setCues(cues.filter { timeUs >= it.startTimeUs && timeUs < it.endTimeUs }.flatMap { it.cues })
    }

    private suspend fun parse(text: String): List<CuesWithTiming> = withContext(Dispatchers.Default) {
        val mimeType = when {
            text.startsWith("WEBVTT") -> MimeTypes.TEXT_VTT
            "[Script Info]" in text.take(2_000) -> MimeTypes.TEXT_SSA
            else -> MimeTypes.APPLICATION_SUBRIP
        }
        val format = Format.Builder().setSampleMimeType(mimeType).build()
        buildList {
            DefaultSubtitleParserFactory().create(format)
                .parse(text.toByteArray(), SubtitleParser.OutputOptions.allCues()) { add(it) }
        }
    }
}
