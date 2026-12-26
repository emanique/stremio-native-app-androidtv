package com.stremio.mobile.update

import com.stremio.mobile.core.extensions.use
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection

/** An answer that asking again does not change. */
internal class UpdateHttpException(message: String) : Exception(message)

/**
 * Downloads to [target], going on from what it already has. A connection that drops, as when the
 * phone is locked and the Wi-Fi sleeps, is opened again; it only fails after [MAX_FAILURES] in a
 * row without a single new byte.
 */
internal suspend fun downloadResuming(
    target: File,
    retryDelayMs: Long = 3_000L,
    open: () -> HttpURLConnection,
    onProgress: (bytesRead: Long, totalBytes: Long?) -> Unit,
) = retrying(retryDelayMs, progress = { target.length() }) { readRest(target, open, onProgress) }

/** Runs [block] again after a connection error, waiting longer each time. */
internal suspend fun <T> retrying(retryDelayMs: Long, progress: () -> Long = { 0L }, block: suspend () -> T): T {
    var failures = 0
    while (true) {
        val before = progress()
        try {
            return block()
        } catch (error: IOException) {
            failures = if (progress() > before) 1 else failures + 1
            if (failures > MAX_FAILURES) throw error
        }
        delay(retryDelayMs * failures)
    }
}

private suspend fun readRest(
    target: File,
    open: () -> HttpURLConnection,
    onProgress: (bytesRead: Long, totalBytes: Long?) -> Unit,
) {
    val have = target.length()
    val connection = open().apply { if (have > 0L) setRequestProperty("Range", "bytes=$have-") }
    connection.use {
        val code = it.responseCode
        if (code == HTTP_RANGE_NOT_SATISFIABLE && have > 0L) {
            // Either everything is here already, or this is not the beginning of that file.
            if (it.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() == have) return
            target.delete()
            throw IOException("The download has to start again.")
        }
        if (code == 429 || code >= 500) throw IOException("APK download failed with HTTP $code.")
        if (code !in 200..299) throw UpdateHttpException("APK download failed with HTTP $code.")

        val start = if (code == HttpURLConnection.HTTP_PARTIAL) have else 0L
        val total = it.contentLengthLong.takeIf { length -> length > 0L }?.plus(start)
        var bytesRead = start
        onProgress(bytesRead, total)
        it.inputStream.use { input ->
            FileOutputStream(target, start > 0L).use { output ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    bytesRead += read
                    onProgress(bytesRead, total)
                }
            }
        }
        if (total != null && bytesRead < total) throw IOException("The download was cut off.")
    }
}

private const val MAX_FAILURES = 8
private const val HTTP_RANGE_NOT_SATISFIABLE = 416
private const val BUFFER_SIZE = 64 * 1024
