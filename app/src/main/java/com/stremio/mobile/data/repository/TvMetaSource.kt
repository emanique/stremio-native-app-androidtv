package com.stremio.mobile.data.repository

import com.stremio.core.types.resource.MetaItemPreview
import com.stremio.mobile.core.extensions.optNullableString
import com.stremio.mobile.core.extensions.use
import com.stremio.mobile.data.model.CatalogItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

fun MetaItemPreview.toCatalogItem(): CatalogItem {
    fun linksOf(vararg categories: String) =
        links.filter { link -> categories.any { it.equals(link.category, ignoreCase = true) } }.map { it.name }
    return CatalogItem(
        id = id,
        type = type,
        name = name,
        poster = poster,
        background = background,
        releaseInfo = releaseInfo,
        imdbRating = linksOf("imdb").firstOrNull(),
        inCinema = inCinema,
        watched = watched,
        description = description,
        runtime = runtime,
        logo = logo,
        genres = linksOf("genre", "genres"),
        cast = linksOf("cast", "actor"),
    )
}

/** Fills in what a library entry does not have, from the official Cinemeta add-on. */
object TvMetaSource {
    private val cache = ConcurrentHashMap<String, CatalogItem>()

    suspend fun complete(item: CatalogItem): CatalogItem {
        val isComplete = item.description != null && item.background != null && item.logo != null
        if (isComplete || !item.id.startsWith("tt")) return item
        val meta = cache["${item.type}/${item.id}"]
            ?: withContext(Dispatchers.IO) { runCatching { fetch(item.type, item.id) }.getOrNull() }
                ?.also { cache["${item.type}/${item.id}"] = it }
            ?: return item
        return item.copy(
            background = item.background ?: meta.background,
            releaseInfo = item.releaseInfo?.takeIf { it != "Episode" } ?: meta.releaseInfo,
            imdbRating = item.imdbRating ?: meta.imdbRating,
            description = item.description ?: meta.description,
            runtime = item.runtime ?: meta.runtime,
            logo = item.logo ?: meta.logo,
            genres = item.genres.ifEmpty { meta.genres },
            cast = item.cast.ifEmpty { meta.cast },
        )
    }

    private fun fetch(type: String, id: String): CatalogItem {
        val connection = (URL("https://v3-cinemeta.strem.io/meta/$type/$id.json").openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
        }
        return connection.use {
            parse(it.inputStream.bufferedReader().use { reader -> reader.readText() })
        }
    }

    fun parse(body: String): CatalogItem {
        val meta = JSONObject(body).getJSONObject("meta")
        return CatalogItem(
            id = meta.optString("id"),
            type = meta.optString("type"),
            name = meta.optString("name"),
            poster = meta.optNullableString("poster"),
            background = meta.optNullableString("background"),
            releaseInfo = meta.optNullableString("releaseInfo") ?: meta.optNullableString("year"),
            imdbRating = meta.optNullableString("imdbRating"),
            description = meta.optNullableString("description"),
            runtime = meta.optNullableString("runtime"),
            logo = meta.optNullableString("logo"),
            genres = (meta.optJSONArray("genres") ?: meta.optJSONArray("genre")).strings(),
            cast = meta.optJSONArray("cast").strings(),
        )
    }

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { getString(it) }
}
