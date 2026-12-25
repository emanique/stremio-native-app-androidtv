package com.stremio.mobile.server

import android.net.Uri
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The administration endpoints of the streaming server, used by Settings -> Server Config. */
class ServerAdminClient(val baseUrl: String) {
    suspend fun system(): JSONObject = json("/system.json")
    suspend fun dashboard(): JSONObject = json("/dashboard.json")
    suspend fun cache(): JSONObject = json("/cache/list")
    suspend fun files(hash: String): JSONObject = json("/cache/$hash/files")
    /** What MyPlaylist offers for a film or an episode: the sources in the cache. */
    suspend fun cachedStreams(type: String, videoId: String): JSONObject = json("/myplaylist/stream/$type/$videoId.json")
    /** The source to open when a title is continued. [type] and [videoId] are already escaped. */
    suspend fun resumeSource(type: String, videoId: String, remembered: String?): JSONObject =
        json("/myplaylist/resume/$type/$videoId.json" + if (remembered != null) "?remembered=${Uri.encode(remembered)}" else "")
    suspend fun central(hash: String): JSONObject = json("/cache/$hash/central")
    suspend fun settings(): JSONObject = json("/settings").optJSONObject("values") ?: JSONObject()
    suspend fun deviceInfo(): JSONObject = json("/device-info")

    /** [action]: pin?on=1, pin?on=0, stop, resume, delete, central/generate, central/delete. */
    suspend fun act(hash: String, action: String) {
        request("/cache/$hash/$action")
    }

    suspend fun deleteSubtitle(hash: String, path: String) {
        request("/cache/$hash/subtitle/delete?path=${Uri.encode(path)}")
    }

    /** Changes one setting; it is kept on the server and applies to every client. */
    suspend fun saveSetting(key: String, value: Any?) {
        val body = JSONObject().put(key, value ?: JSONObject.NULL).toString().toByteArray()
        val answer = request("/settings", "application/json", body.size.toLong(), { body.inputStream() })
        val result = runCatching { JSONObject(answer) }.getOrNull() ?: return
        if (!result.optBoolean("success", true)) throw IOException(result.optString("error", "not saved"))
    }

    suspend fun uploadSubtitle(hash: String, name: String, size: Long, open: () -> InputStream?) {
        request("/cache/$hash/subtitle/upload?name=${Uri.encode(name)}", BINARY, size, open)
    }

    /** Returns the info hash the server gave to the film. */
    suspend fun uploadFilm(name: String, size: Long, open: () -> InputStream?, onProgress: (Long) -> Unit): String {
        val answer = request("/cache/upload?name=${Uri.encode(name)}", BINARY, size, open, onProgress)
        return JSONObject(answer).optString("infoHash")
    }

    fun fileUrl(hash: String, index: Int) = "$baseUrl/cache/$hash/file/$index"
    fun subtitleUrl(hash: String, path: String) = "$baseUrl/cache/$hash/subtitle?path=${Uri.encode(path)}"

    private suspend fun json(path: String) = JSONObject(request(path))

    private suspend fun request(
        path: String,
        contentType: String? = null,
        size: Long = -1,
        open: (() -> InputStream?)? = null,
        onProgress: (Long) -> Unit = {},
    ): String = withContext(Dispatchers.IO) {
        val connection = URL("$baseUrl$path").openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 5_000
            connection.readTimeout = if (open == null) 15_000 else 10 * 60_000
            connection.useCaches = false
            if (open != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", contentType)
                if (size >= 0) connection.setFixedLengthStreamingMode(size) else connection.setChunkedStreamingMode(0)
                val input = open() ?: throw FileNotFoundException("The file could not be opened")
                input.use { source ->
                    connection.outputStream.use { output ->
                        val buffer = ByteArray(256 * 1024)
                        var sent = 0L
                        while (true) {
                            val read = source.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            sent += read
                            onProgress(sent)
                        }
                    }
                }
            }
            val code = connection.responseCode
            val stream = if (code < 400) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            when {
                code == 404 && open == null && text.length > 200 -> throw IOException("not available on this server")
                code >= 400 -> throw IOException(text.ifBlank { "HTTP $code" }.take(200))
            }
            text
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val BINARY = "application/octet-stream"
    }
}
