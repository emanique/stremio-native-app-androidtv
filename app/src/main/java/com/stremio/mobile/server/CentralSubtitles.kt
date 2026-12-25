package com.stremio.mobile.server

/**
 * The subtitles of the server's "Central Subtitle" add-on. The core gives all of them the same name:
 * with it the live one could not be told from the ones already made.
 */
object CentralSubtitles {
    private const val LIVE = "central-live-"
    private val MADE = Regex("central-[0-9a-f]{40}-(.+)")

    private val SOURCE = Regex("^central-(?:live-)?([0-9a-f]{40})-")
    private val PLAYED = Regex("/([0-9a-fA-F]{40})/")

    fun label(subtitleId: String): String? {
        if (subtitleId.startsWith(LIVE)) return "Português (ao vivo)"
        val file = MADE.matchEntire(subtitleId)?.groupValues?.get(1)?.substringAfterLast('/') ?: return null
        return when (file) {
            "whisper-pt.srt" -> "Português (gerada)"
            "whisper-en.srt" -> "Original EN (gerada)"
            else -> file
        }
    }

    /**
     * The server can have the same film from two sources, with the same file name, and then offers the
     * subtitles of both. The live one of the other source would listen to a film that is not playing.
     */
    fun isOfPlayedFile(subtitleId: String, playedUrl: String?): Boolean {
        val source = SOURCE.find(subtitleId)?.groupValues?.get(1) ?: return true
        val played = playedUrl?.let { PLAYED.find(it) }?.groupValues?.get(1) ?: return true
        return source.equals(played, ignoreCase = true)
    }

    /** The order the server gives them in: live, Portuguese, others. Subtitles of other add-ons are all alike. */
    fun order(subtitleId: String?): Int = when {
        subtitleId == null || subtitleId.startsWith(LIVE) || !MADE.matches(subtitleId) -> 0
        subtitleId.endsWith("/whisper-pt.srt") -> 1
        else -> 2
    }
}
