package com.stremio.mobile.server

import android.net.Uri
import com.stremio.mobile.data.model.LocalStreamSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * Continue Watching opens the source that was used last, whatever server it was used with. After
 * a change of server the film may be in the cache of the new one from another source: that one is
 * opened then, instead of downloading the old source again.
 */
object CachedSource {
    /** How much of a file the server has. The order matters: more is better. */
    enum class Kept { Nothing, Part, All }

    data class Source(val infoHash: String, val fileIndex: Int, val kept: Kept) {
        /** The same as StremioCore.sourceId. */
        val id get() = "${infoHash.lowercase()}:$fileIndex"
    }

    /** [remembered], or the source that the server in use has in its cache. */
    suspend fun prefer(
        remembered: LocalStreamSelection,
        type: String,
        videoId: String,
        client: ServerAdminClient = ServerAdminClient(ServerSelectionStore.current),
    ): LocalStreamSelection {
        // Only a torrent is downloaded by the server.
        if (remembered.sourceId?.contains("://") == true) return remembered
        val found = withTimeoutOrNull(TIMEOUT_MS) {
            try {
                better(search(client, type, videoId), remembered.sourceId?.substringBefore(':'))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        } ?: return remembered
        return LocalStreamSelection(
            key = found.id,
            addonTitle = "",
            name = "",
            description = null,
            quality = null,
            sourceId = found.id,
        )
    }

    private suspend fun search(client: ServerAdminClient, type: String, videoId: String): List<Source> {
        val streams = client.cachedStreams(Uri.encode(type), Uri.encode(videoId)).optJSONArray("streams")
        if (streams == null || streams.length() == 0) return emptyList()
        val list = client.cache()
        return (0 until streams.length()).map(streams::getJSONObject).mapNotNull { stream ->
            val hash = stream.optString("infoHash").ifEmpty { return@mapNotNull null }
            val index = stream.optInt("fileIdx", -1)
            Source(hash, index, kept(list, client.files(hash), hash, index))
        }
    }

    /** [list] is the answer of /cache/list and [files] the one of /cache/{hash}/files. */
    fun kept(list: JSONObject, files: JSONObject, hash: String, index: Int): Kept {
        val file = files.objects("files").firstOrNull { it.optInt("idx", -1) == index }
        if (file?.optBoolean("present") != true) return Kept.Nothing
        val torrentComplete = list.objects("items").any {
            it.optString("infoHash").equals(hash, ignoreCase = true) && it.optDouble("progress", 0.0) >= 0.995
        }
        val fileComplete = file.optJSONObject("central")?.optBoolean("complete") == true
        return if (torrentComplete || fileComplete) Kept.All else Kept.Part
    }

    /** The source to open instead of [remembered], when the server has more of it. */
    fun better(sources: List<Source>, remembered: String?): Source? {
        val most = sources.maxByOrNull { it.kept } ?: return null
        val own = sources.filter { it.infoHash.equals(remembered, ignoreCase = true) }.maxOfOrNull { it.kept } ?: Kept.Nothing
        return most.takeIf { it.kept > own }
    }

    private fun JSONObject.objects(name: String): List<JSONObject> {
        val all = optJSONArray(name) ?: return emptyList()
        return (0 until all.length()).mapNotNull(all::optJSONObject)
    }

    private const val TIMEOUT_MS = 4_000L
}
