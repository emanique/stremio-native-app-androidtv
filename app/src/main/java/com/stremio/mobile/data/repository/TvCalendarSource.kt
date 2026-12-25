package com.stremio.mobile.data.repository

import android.content.Context
import com.stremio.mobile.core.AndroidStorage
import com.stremio.mobile.core.extensions.optNullableString
import com.stremio.mobile.core.extensions.use
import com.stremio.mobile.data.model.CatalogItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate

/** An episode of a series in the library, on the day it comes out. */
data class CalendarEpisode(
    val series: CatalogItem,
    val videoId: String,
    val date: LocalDate,
    val season: Int?,
    val episode: Int?,
    val title: String,
)

/**
 * Release dates of the series in the library. The Android build of the core has no calendar, so
 * this asks the add-ons what its calendar asks: the catalogs that take a list of series.
 */
object TvCalendarSource {
    private const val IDS_EXTRA = "calendarVideosIds"
    private const val MAX_SERIES = 100
    private const val SERIES_PER_REQUEST = 20

    private var cachedKey: List<String> = emptyList()
    private var cachedEpisodes: List<CalendarEpisode> = emptyList()

    suspend fun load(context: Context): List<CalendarEpisode> = withContext(Dispatchers.IO) {
        val storage = context.getSharedPreferences(AndroidStorage.PREFERENCES, Context.MODE_PRIVATE)
        val series = librarySeries(storage.getString("library_recent", null), storage.getString("library", null))
        val requests = calendarRequests(storage.getString("profile", null), series)
        if (requests == cachedKey) return@withContext cachedEpisodes
        var hasFailed = false
        val episodes = requests.flatMap { url ->
            try {
                parseEpisodes(fetch(url))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.w(error, "Could not load the calendar")
                hasFailed = true
                emptyList()
            }
        }.distinctBy { it.videoId }
        if (!hasFailed) {
            cachedKey = requests
            cachedEpisodes = episodes
        }
        episodes
    }

    /** Ids and types of the items of the library, the last changed first. */
    fun librarySeries(vararg buckets: String?): List<Pair<String, String>> =
        buckets.filterNotNull()
            .flatMap { bucket ->
                val items = JSONObject(bucket).optJSONObject("items") ?: JSONObject()
                items.keys().asSequence().map { items.getJSONObject(it) }.toList()
            }
            .filter { !it.optBoolean("removed") && !it.optBoolean("temp") }
            .sortedByDescending { it.optString("_mtime") }
            .map { it.getString("_id") to it.getString("type") }
            .distinct()

    fun calendarRequests(profile: String?, series: List<Pair<String, String>>): List<String> {
        val addons = profile?.let { JSONObject(it).optJSONArray("addons") } ?: return emptyList()
        return (0 until addons.length()).flatMap { index ->
            val addon = addons.getJSONObject(index)
            val manifest = addon.getJSONObject("manifest")
            val prefixes = manifest.optJSONArray("idPrefixes")?.let { list -> (0 until list.length()).map(list::getString) }
            val catalogs = manifest.optJSONArray("catalogs")
            val base = addon.getString("transportUrl").removeSuffix("/manifest.json")
            (0 until (catalogs?.length() ?: 0)).map { catalogs!!.getJSONObject(it) }
                .filter { IDS_EXTRA in it.toString() }
                .flatMap { catalog ->
                    val type = catalog.getString("type")
                    series.filter { it.second == type && (prefixes == null || prefixes.any(it.first::startsWith)) }
                        .take(MAX_SERIES)
                        .map { it.first }
                        .chunked(SERIES_PER_REQUEST)
                        .map { ids ->
                            val list = URLEncoder.encode(ids.joinToString(","), "UTF-8")
                            "$base/catalog/$type/${catalog.getString("id")}/$IDS_EXTRA=$list.json"
                        }
                }
        }
    }

    fun parseEpisodes(body: String): List<CalendarEpisode> {
        val root = JSONObject(body)
        val metas = root.optJSONArray("metasDetailed") ?: root.optJSONArray("metas") ?: return emptyList()
        return (0 until metas.length()).mapNotNull(metas::optJSONObject).flatMap { meta ->
            val series = CatalogItem(
                id = meta.optNullableString("id") ?: meta.optString("imdb_id"),
                type = meta.optString("type"),
                name = meta.optString("name"),
                poster = meta.optNullableString("poster"),
                background = meta.optNullableString("background"),
                releaseInfo = meta.optNullableString("releaseInfo") ?: meta.optNullableString("year"),
                imdbRating = meta.optNullableString("imdbRating"),
            )
            val videos = meta.optJSONArray("videos")
            (0 until (videos?.length() ?: 0)).mapNotNull { index ->
                val video = videos!!.getJSONObject(index)
                // Days are those of the date in UTC, as in the calendar of the core.
                val date = video.optNullableString("released")
                    ?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() } ?: return@mapNotNull null
                CalendarEpisode(
                    series = series,
                    videoId = video.optString("id"),
                    date = date,
                    season = if (video.has("season")) video.optInt("season") else null,
                    episode = if (video.has("episode")) video.optInt("episode") else null,
                    title = video.optNullableString("name") ?: video.optNullableString("title").orEmpty(),
                )
            }
        }
    }

    private fun fetch(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 20_000
        }
        return connection.use { it.inputStream.bufferedReader().use { reader -> reader.readText() } }
    }
}
