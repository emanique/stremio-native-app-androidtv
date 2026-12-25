package com.stremio.mobile.data.model

/** What tells which source of an episode goes on with the one of the episode before. */
data class EpisodeSource(
    val sourceId: String?,
    val bingeGroup: String?,
    val addonTitle: String,
) {
    /** Info hash of a torrent: a season pack holds every episode, and may already be on the server. */
    private val torrent: String? = sourceId?.substringBefore(':')?.takeIf { TORRENT.matches(it) }

    fun isSameTorrent(other: EpisodeSource) = torrent != null && torrent == other.torrent

    fun isSameGroup(other: EpisodeSource) = bingeGroup != null && bingeGroup == other.bingeGroup

    private companion object {
        val TORRENT = Regex("[0-9a-f]{40}")
    }
}

/** Index of the source that goes on with [current]: the same torrent, or else the same group of its add-on. */
fun List<EpisodeSource>.indexContinuing(current: EpisodeSource): Int? =
    listOf<(EpisodeSource) -> Boolean>(
        { it.isSameTorrent(current) && it.addonTitle == current.addonTitle },
        { it.isSameTorrent(current) },
        { it.isSameGroup(current) && it.addonTitle == current.addonTitle },
    ).firstNotNullOfOrNull { matches -> indexOfFirst(matches).takeIf { it >= 0 } }
