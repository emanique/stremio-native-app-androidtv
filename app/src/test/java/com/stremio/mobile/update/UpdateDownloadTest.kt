package com.stremio.mobile.update

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import kotlin.concurrent.thread
import kotlin.random.Random

class UpdateDownloadTest {
    private val apk = Random(1).nextBytes(500_000)
    private val target = File.createTempFile("update", ".part").apply { delete() }
    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    private val ranges = mutableListOf<Long?>()

    /** How many bytes each answer sends before the connection drops; all of them when there is none left. */
    private val cuts = ArrayDeque<Int>()
    private var status: String? = null
    private var honoursRange = true

    @Before
    fun serve() {
        thread(isDaemon = true) {
            while (true) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                socket.use {
                    val lines = generateSequence(it.getInputStream().bufferedReader()::readLine).takeWhile(String::isNotEmpty).toList()
                    val from = lines.firstOrNull { line -> line.startsWith("Range:", true) }
                        ?.substringAfter("bytes=")?.substringBefore('-')?.toLong()
                    ranges += from
                    val start = if (honoursRange) (from ?: 0L).toInt() else 0
                    val head = when {
                        status != null -> "HTTP/1.1 $status\r\nContent-Length: 0\r\n"
                        start >= apk.size -> "HTTP/1.1 416 No\r\nContent-Range: bytes */${apk.size}\r\nContent-Length: 0\r\n"
                        start > 0 -> "HTTP/1.1 206 Partial\r\nContent-Length: ${apk.size - start}\r\n"
                        else -> "HTTP/1.1 200 OK\r\nContent-Length: ${apk.size}\r\n"
                    }
                    val out = it.getOutputStream()
                    out.write("${head}Connection: close\r\n\r\n".toByteArray())
                    if (status == null && start < apk.size) {
                        val end = cuts.removeFirstOrNull()?.let { cut -> minOf(start + cut, apk.size) } ?: apk.size
                        out.write(apk, start, end - start)
                    }
                    out.flush()
                }
            }
        }
    }

    @After
    fun close() {
        server.close()
        target.delete()
    }

    private fun download(progress: (Long, Long?) -> Unit = { _, _ -> }) = runBlocking {
        downloadResuming(
            target = target,
            retryDelayMs = 1L,
            open = { URL("http://127.0.0.1:${server.localPort}/a.apk").openConnection() as HttpURLConnection },
            onProgress = progress,
        )
    }

    @Test
    fun `a dropped connection goes on from where it was`() {
        cuts += listOf(100_000, 150_000)
        var last: Pair<Long, Long?>? = null
        download { read, total -> last = read to total }
        assertArrayEquals(apk, target.readBytes())
        assertEquals(3, ranges.size)
        assertEquals(null, ranges.first())
        assertEquals(500_000L to 500_000L, last)
    }

    @Test
    fun `what an earlier start of the app left is used`() {
        target.writeBytes(apk.copyOf(300_000))
        download()
        assertArrayEquals(apk, target.readBytes())
        assertEquals(listOf<Long?>(300_000L), ranges.toList())
    }

    @Test
    fun `a complete file is not downloaded again`() {
        target.writeBytes(apk)
        download()
        assertArrayEquals(apk, target.readBytes())
        assertEquals(1, ranges.size)
    }

    @Test
    fun `a server that sends everything again replaces what was there`() {
        honoursRange = false
        target.writeBytes(ByteArray(1_000))
        download()
        assertArrayEquals(apk, target.readBytes())
    }

    @Test
    fun `it gives up when no byte arrives`() {
        status = "503 Busy"
        assertThrows(IOException::class.java) { download() }
        assertEquals(9, ranges.size)
    }

    @Test
    fun `an answer that will not change is not asked again`() {
        status = "404 Gone"
        assertThrows(UpdateHttpException::class.java) { download() }
        assertEquals(1, ranges.size)
    }
}
