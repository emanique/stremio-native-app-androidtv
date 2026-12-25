package com.stremio.mobile.presentation.screens

import com.stremio.mobile.server.ServerSelectionStore
import android.os.StatFs
import com.stremio.mobile.presentation.components.tvTextFieldKeys
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stremio.mobile.core.theme.AccentPurple
import com.stremio.mobile.core.theme.DialogSurface
import com.stremio.mobile.core.theme.MutedText
import com.stremio.mobile.core.theme.TextPrimary
import com.stremio.mobile.core.theme.overlayTint
import com.stremio.mobile.presentation.components.ThemedButton
import com.stremio.mobile.presentation.components.ThemedCard
import com.stremio.mobile.presentation.components.ThemedTextButton
import com.stremio.mobile.server.SERVER_SETTINGS
import com.stremio.mobile.server.DeviceGpu
import com.stremio.mobile.server.ServerAdminClient
import com.stremio.mobile.server.ServerSettingField
import com.stremio.mobile.server.SettingKind
import java.text.DateFormat
import java.time.Duration
import java.time.OffsetDateTime
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private val DangerRed = Color(0xFFD32F2F)
private const val CHART_SAMPLES = 60

/**
 * Dashboard, cache and options of the selected streaming server. Everything is read from and saved
 * on the server itself, so it is the same for every app and the web player.
 */
@Composable
fun ServerConfigScreen(serverUrl: String, onServerSettingsChanged: () -> Unit, onBack: () -> Unit) {
    val client = remember(serverUrl) { ServerAdminClient(serverUrl) }
    var tab by rememberSaveable { mutableStateOf(0) }
    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SettingsHeader(title = "Server Config", onBack = onBack)
        Text(serverUrl, color = MutedText, fontSize = 12.sp)
        ChoiceRow(listOf("Dashboard", "Cache Config", "Server settings"), tab) { tab = it }
        when (tab) {
            0 -> Dashboard(client, isLocal = serverUrl == ServerSelectionStore.LOCAL_URL)
            1 -> CacheConfig(client)
            else -> ServerSettings(client, onServerSettingsChanged)
        }
    }
}

// region Dashboard

private class Sample(val cpu: Float, val memory: Float, val gpu: Float?, val disk: Float?, val temperature: Float?)

@Composable
private fun Dashboard(client: ServerAdminClient, isLocal: Boolean) {
    var system by remember(client) { mutableStateOf<JSONObject?>(null) }
    var dashboard by remember(client) { mutableStateOf<JSONObject?>(null) }
    var history by remember(client) { mutableStateOf<List<Sample>>(emptyList()) }
    var error by remember(client) { mutableStateOf<String?>(null) }

    val context = LocalContext.current
    LaunchedEffect(client) {
        while (true) {
            error = attempt {
                val latest = client.system()
                if (isLocal) {
                    latest.put("disk", localDisk(context, latest.optJSONObject("disk")))
                    latest.put("gpu", withContext(Dispatchers.IO) { localGpu() })
                }
                dashboard = client.dashboard()
                system = latest
                history = (history + latest.toSample()).takeLast(CHART_SAMPLES)
            }
            delay(2_000)
        }
    }

    error?.let { ErrorText("The server did not answer: $it") }
    val dash = dashboard
    val sys = system
    if (dash == null || sys == null) {
        if (error == null) MutedLine("Loading...")
        return
    }

    val server = dash.obj("server")
    val cache = dash.obj("cache")
    val network = dash.obj("network")
    val transcoding = dash.obj("transcoding")
    val disk = sys.optJSONObject("disk")
    val gpu = sys.optJSONObject("gpu")
    val last = history.last()

    Section("Online · v${server.optString("version")} · ${uptime(server.optLong("uptimeSecs"))}") {
        // Android does not let apps read the processor load of the device.
        val threads = sys.optInt("cpuCount")
        ChartLine(
            "CPU", if (threads > 0) "${last.cpu.roundToInt()}%" else "n/a",
            if (threads > 0) "$threads threads" else "",
            history.map { it.cpu }, 100f, Color(0xFF7B9CFF),
        )
        ChartLine(
            "Memory", "${last.memory.roundToInt()}%",
            "${bytes(sys.optDouble("memUsed"))} of ${bytes(sys.optDouble("memTotal"))}",
            history.map { it.memory }, 100f, Color(0xFF3CC47C),
        )
        ChartLine(
            "GPU", last.gpu?.let { "${it.roundToInt()}%" } ?: "n/a",
            gpu?.let { it.text("name") ?: "${it.optInt("freqMhz")} of ${it.optInt("maxMhz")} MHz" }.orEmpty() +
                if (isLocal && last.gpu == null) " · this device does not let apps read the load" else "",
            history.map { it.gpu ?: 0f }, 100f, Color(0xFFC77DFF),
        )
        ChartLine(
            "Disk", disk?.let { "${bytes(it.optDouble("used"))} of ${bytes(it.optDouble("total"))}" } ?: "n/a",
            disk?.let { "read ${speed(it.optDouble("readRate"))} · write ${speed(it.optDouble("writeRate"))}" }.orEmpty(),
            history.map { it.disk ?: 0f }, null, Color(0xFFE8C66A),
        )
        ChartLine(
            "Temperature", last.temperature?.let { "${it.roundToInt()} °C" } ?: "n/a", "",
            history.map { it.temperature ?: 0f }, 100f, Color(0xFFFF8A5C),
        )
    }

    Section("Server") {
        val limit = cache.optDouble("limit", 0.0)
        InfoLine("Cache", "${bytes(cache.optDouble("used", 0.0))} of ${if (limit > 0) bytes(limit) else "no limit"}")
        InfoLine("Films in the cache", "${cache.optInt("count")} (${cache.optInt("pinned")} pinned)")
        InfoLine("Subtitles kept", "${cache.optInt("subtitles")}")
        InfoLine("Network", "↓ ${speed(network.optDouble("downloadSpeed", 0.0))} · ↑ ${speed(network.optDouble("uploadSpeed", 0.0))} · ${network.optInt("peers")} peers")
        InfoLine("Hardware encoders", transcoding.array("encoders").strings().joinToString().ifEmpty { "none" })
        InfoLine("HLS sessions", "${transcoding.optInt("hlsSessions")}")
        InfoLine("Maximum connections", "${server.optInt("maxConnections")}")
        InfoLine("Server memory", bytes(server.optDouble("rssBytes", 0.0)))
        InfoLine("Network interfaces", server.array("interfaces").strings().joinToString())
        InfoLine("Web player proxy", if (server.optBoolean("proxyStreams")) "On" else "Off")
    }

    Section("Active torrents") {
        val playing = dash.array("playing").strings().map { it.lowercase() }
        val torrents = dash.array("torrents").objects()
        if (torrents.isEmpty()) MutedLine("Nothing is downloading or playing now.")
        torrents.forEach { torrent ->
            val title = torrent.text("title") ?: torrent.text("name") ?: torrent.optString("infoHash")
            val isPlaying = torrent.optString("infoHash").lowercase() in playing
            InfoLine(
                if (isPlaying) "Playing · $title" else title,
                "${(torrent.optDouble("progress", 0.0) * 100).roundToInt()}% · ↓ ${speed(torrent.optDouble("downloadSpeed", 0.0))} · ${torrent.optInt("peers")} peers",
            )
        }
    }
}

/** Space where the local server keeps its cache; the server itself cannot see it on recent Android versions. */
private fun localDisk(context: Context, disk: JSONObject?): JSONObject {
    val space = StatFs(context.cacheDir.path)
    return (disk ?: JSONObject())
        .put("total", space.totalBytes)
        .put("used", space.totalBytes - space.availableBytes)
}

private fun localGpu(): JSONObject? {
    val name = DeviceGpu.name ?: return null
    return JSONObject().put("name", name).putOpt("load", DeviceGpu.load())
}

private fun JSONObject.toSample(): Sample {
    val disk = optJSONObject("disk")
    return Sample(
        cpu = optDouble("cpu", 0.0).toFloat(),
        memory = (optDouble("memUsed", 0.0) / optDouble("memTotal", 1.0).coerceAtLeast(1.0) * 100).toFloat(),
        gpu = optJSONObject("gpu")?.optDouble("load")?.takeIf { it.isFinite() }?.toFloat(),
        disk = disk?.let { (it.optDouble("readRate", 0.0) + it.optDouble("writeRate", 0.0)).toFloat() },
        temperature = if (isNull("temp")) null else optDouble("temp").toFloat(),
    )
}

@Composable
private fun ChartLine(label: String, value: String, detail: String, values: List<Float>, max: Float?, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(value, color = TextPrimary, fontSize = 14.sp)
        }
        if (detail.isNotEmpty()) Text(detail, color = MutedText, fontSize = 11.sp)
        Canvas(modifier = Modifier.fillMaxWidth().height(36.dp)) {
            drawLine(overlayTint(0.12f), Offset(0f, size.height), Offset(size.width, size.height))
            if (values.size < 2) return@Canvas
            val top = (max ?: values.max()).coerceAtLeast(1f)
            val step = size.width / (CHART_SAMPLES - 1)
            val start = size.width - step * (values.size - 1)
            val line = Path()
            values.forEachIndexed { index, sample ->
                val x = start + step * index
                val y = size.height * (1f - (sample / top).coerceIn(0f, 1f))
                if (index == 0) line.moveTo(x, y) else line.lineTo(x, y)
            }
            drawPath(line, color, style = Stroke(width = 2.dp.toPx()))
        }
    }
}

// endregion

// region Cache Config

private class PendingDelete(val title: String, val message: String, val run: suspend () -> Unit)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CacheConfig(client: ServerAdminClient) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var cache by remember(client) { mutableStateOf<JSONObject?>(null) }
    var loadError by remember(client) { mutableStateOf<String?>(null) }
    var actionError by remember(client) { mutableStateOf<String?>(null) }
    var filter by rememberSaveable { mutableStateOf(0) }
    var openHash by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<PendingDelete?>(null) }
    var revision by remember { mutableStateOf(0) }

    fun run(action: suspend () -> Unit) {
        scope.launch {
            actionError = attempt(action)
            revision++
        }
    }

    LaunchedEffect(client, revision) {
        while (true) {
            loadError = attempt { cache = client.cache() }
            delay(2_000)
        }
    }

    loadError?.let { ErrorText("The server did not answer: $it") }
    actionError?.let { ErrorText(it) }
    val list = cache
    if (list == null) {
        if (loadError == null) MutedLine("Loading...")
        return
    }

    Section("Cache") {
        val used = list.optDouble("used", 0.0)
        val limit = list.optDouble("limit", 0.0)
        InfoLine("In use", if (limit > 0) "${bytes(used)} of ${bytes(limit)}" else bytes(used))
        if (limit > 0) {
            LinearProgressIndicator(
                progress = { (used / limit).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
                color = AccentPurple,
                trackColor = overlayTint(0.12f),
            )
        }
        InfoLine("Pinned", bytes(list.optDouble("pinnedBytes", 0.0)))
        MutedLine("Automatic cleanup: films unused for 30 days, then the oldest over the limit. Pinned films and films being watched are kept.")
    }

    UploadFilm(client) { revision++ }

    ChoiceRow(listOf("All", "Pinned", "Downloading", "Complete"), filter) { filter = it }
    val items = list.array("items").objects().filter {
        when (filter) {
            1 -> it.optBoolean("pinned")
            2 -> it.optString("state") == "downloading"
            3 -> it.optString("state") == "complete"
            else -> true
        }
    }
    if (items.isEmpty()) MutedLine("No torrents here.")
    items.forEach { item ->
        val hash = item.optString("infoHash")
        val title = item.text("title") ?: item.optString("name")
        val state = item.optString("state")
        val pinned = item.optBoolean("pinned")
        val playing = item.optBoolean("playing")
        Section(title) {
            MutedLine(item.optString("name"))
            MutedLine(
                listOf(
                    bytes(item.optDouble("size", 0.0)),
                    if (state == "complete") "complete" else "$state ${(item.optDouble("progress", 0.0) * 100).roundToInt()}%",
                    "${item.optInt("subtitles")} subtitles",
                    ago(item.text("lastActivity")),
                ).filter { it.isNotEmpty() }.joinToString(" · "),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ThemedTextButton(if (openHash == hash) "Close" else "Files", { openHash = if (openHash == hash) null else hash })
                ThemedTextButton(if (pinned) "Unpin" else "Pin", { run { client.act(hash, "pin?on=${if (pinned) 0 else 1}") } })
                if (state != "complete") {
                    val downloading = state == "downloading"
                    ThemedTextButton(
                        if (downloading) "Stop" else "Resume",
                        { run { client.act(hash, if (downloading) "stop" else "resume") } },
                        enabled = !playing,
                    )
                }
                if (state == "complete") SubtitleButton(client, item.optJSONObject("central"), hash, null, ::run)
                ThemedTextButton(
                    if (playing) "Playing" else "Delete",
                    {
                        pendingDelete = PendingDelete(
                            title,
                            "The torrent, its files and the subtitles saved with it are removed from the server. The film leaves MyPlaylist for every account.",
                        ) { client.act(hash, "delete") }
                    },
                    enabled = !playing,
                )
            }
            if (openHash == hash) {
                FilmFiles(
                    client = client,
                    hash = hash,
                    revision = revision,
                    onOpen = { url -> openUrl(context, url) },
                    onDelete = { pendingDelete = it },
                    onRun = ::run,
                )
            }
        }
    }

    pendingDelete?.let { pending ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete from the server?", color = TextPrimary, fontSize = 18.sp) },
            text = { Text("${pending.title}\n\n${pending.message}", color = MutedText, fontSize = 14.sp) },
            confirmButton = {
                ThemedButton(
                    text = "Delete",
                    onClick = {
                        pendingDelete = null
                        run(pending.run)
                    },
                    containerColor = DangerRed,
                    contentColor = Color.White,
                )
            },
            dismissButton = { ThemedTextButton("Cancel", { pendingDelete = null }) },
            containerColor = DialogSurface,
        )
    }
}

@Composable
private fun FilmFiles(
    client: ServerAdminClient,
    hash: String,
    revision: Int,
    onOpen: (String) -> Unit,
    onDelete: (PendingDelete) -> Unit,
    onRun: (suspend () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    var files by remember(hash) { mutableStateOf<JSONObject?>(null) }
    var central by remember(hash) { mutableStateOf<JSONObject?>(null) }
    var error by remember(hash) { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) onRun { uris.forEach { uploadSubtitle(client, context, hash, it) } }
    }

    LaunchedEffect(client, hash, revision) {
        while (true) {
            error = attempt {
                files = client.files(hash)
                central = client.central(hash)
            }
            delay(3_000)
        }
    }

    HorizontalDivider(color = overlayTint(0.12f))
    error?.let { ErrorText(it) }
    val content = files
    if (content == null) {
        if (error == null) MutedLine("Loading...")
        return
    }
    content.array("files").objects().forEach { file ->
        val present = file.optBoolean("present")
        FileLine(file.optString("path"), bytes(file.optDouble("size", 0.0))) {
            ThemedTextButton(
                if (present) "Download" else "Not on disk",
                { onOpen(client.fileUrl(hash, file.optInt("idx"))) },
                enabled = present,
            )
            SubtitleButton(client, file.optJSONObject("central"), hash, file.optInt("idx"), onRun)
        }
    }
    val subtitles = content.array("subtitles").objects()
    if (subtitles.isEmpty()) MutedLine("No subtitles kept for this film.")
    subtitles.forEach { subtitle ->
        val path = subtitle.optString("path")
        val name = subtitle.optString("name")
        FileLine(name, "Subtitle · ${(subtitle.optDouble("size", 0.0) / 1024).roundToInt().coerceAtLeast(1)} KB") {
            ThemedTextButton("Download", { onOpen(client.subtitleUrl(hash, path)) })
            ThemedTextButton("Delete", {
                onDelete(PendingDelete(name, "This subtitle is removed from the server for every account.") {
                    client.deleteSubtitle(hash, path)
                })
            })
        }
    }
    central?.let { centralText(it) }?.let { FileLine("Central Subtitle", it) {} }
    ThemedButton(
        text = "Send subtitles",
        onClick = { picker.launch(arrayOf("*/*")) },
        modifier = Modifier.fillMaxWidth(),
        containerColor = overlayTint(0.1f),
    )
}

/** Makes the Portuguese subtitles of a complete film or episode, only when asked. */
@Composable
private fun SubtitleButton(
    client: ServerAdminClient,
    status: JSONObject?,
    hash: String,
    fileIndex: Int?,
    onRun: (suspend () -> Unit) -> Unit,
) {
    if (status == null || !status.optBoolean("complete") || !status.optBoolean("available", true)) return
    val file = fileIndex?.let { "?idx=$it" }.orEmpty()
    val make = { onRun { client.act(hash, "central/generate$file") } }
    when (status.optString("state")) {
        "running" -> ThemedTextButton("Making ${status.optInt("progress")}%", {}, enabled = false)
        "queued" -> ThemedTextButton("Cancel subtitle", { onRun { client.act(hash, "central/delete$file") } })
        "done" -> if (fileIndex == null) {
            ThemedTextButton("Subtitle ready", {}, enabled = false)
        } else {
            ThemedTextButton("Make again", make)
        }
        "failed" -> ThemedTextButton("Try again", make)
        else -> ThemedTextButton("Make subtitle", make)
    }
}

/** What the server is doing. Null when there is nothing to tell. */
private fun centralText(status: JSONObject): String? {
    if (!status.optBoolean("available")) return "Whisper is not installed on this server."
    val language = status.text("language")?.uppercase()
    return when (status.optString("state")) {
        "queued" -> "Waiting in line (one film at a time)."
        "running" -> {
            val stage = when (val name = status.optString("stage")) {
                "audio" -> "extracting the audio"
                "transcribe" -> "transcribing the audio"
                "translate" -> "translating to Portuguese"
                else -> name
            }
            "Making it: $stage ${status.optInt("progress")}%" + (language?.let { " · film in $it" } ?: "")
        }
        "failed" -> "Failed: ${status.text("error") ?: "unknown error"}"
        else -> null
    }
}

@Composable
private fun UploadFilm(client: ServerAdminClient, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var film by remember { mutableStateOf<Uri?>(null) }
    var subtitles by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    val filmPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) film = uri
    }
    val subtitlePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) subtitles = uris
    }

    Section("Send a film to the server") {
        val chosen = film
        MutedLine(
            chosen?.let { fileInfo(context, it).let { info -> "${info.name} · ${bytes(info.size.toDouble())}" } }
                ?: "It goes into the cache and into MyPlaylist for every account.",
        )
        if (subtitles.isNotEmpty()) MutedLine("With ${subtitles.size} subtitle(s)")
        status?.let { MutedLine(it) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ThemedTextButton("Choose film", { filmPicker.launch(arrayOf("video/*", "application/octet-stream")) }, enabled = !sending)
            ThemedTextButton("Subtitles", { subtitlePicker.launch(arrayOf("*/*")) }, enabled = !sending)
        }
        ThemedButton(
            text = "Send",
            enabled = chosen != null && !sending,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                if (chosen == null) return@ThemedButton
                sending = true
                scope.launch {
                    val error = attempt {
                        val info = fileInfo(context, chosen)
                        var shownPercent = -1L
                        val hash = client.uploadFilm(
                            name = info.name,
                            size = info.size,
                            open = { context.contentResolver.openInputStream(chosen) },
                            onProgress = { sent ->
                                val percent = if (info.size > 0) sent * 100 / info.size else 0
                                if (percent != shownPercent) {
                                    shownPercent = percent
                                    status = if (percent < 100) "Sending: $percent%" else "Creating the torrent on the server..."
                                }
                            },
                        )
                        if (hash.isNotEmpty()) subtitles.forEach { uploadSubtitle(client, context, hash, it) }
                        film = null
                        subtitles = emptyList()
                    }
                    status = error?.let { "Not sent: $it" } ?: "Sent."
                    sending = false
                    onDone()
                }
            },
        )
    }
}

private suspend fun uploadSubtitle(client: ServerAdminClient, context: Context, hash: String, uri: Uri) {
    val info = fileInfo(context, uri)
    client.uploadSubtitle(hash, info.name, info.size) { context.contentResolver.openInputStream(uri) }
}

private class FileInfo(val name: String, val size: Long)

private fun fileInfo(context: Context, uri: Uri): FileInfo {
    val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
    context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            return FileInfo(cursor.getString(0) ?: "file", if (cursor.isNull(1)) -1 else cursor.getLong(1))
        }
    }
    return FileInfo(uri.lastPathSegment ?: "file", -1)
}

private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

// endregion

// region Server settings

@Composable
private fun ServerSettings(client: ServerAdminClient, onChanged: () -> Unit) {
    val scope = rememberCoroutineScope()
    var values by remember(client) { mutableStateOf<JSONObject?>(null) }
    var encoders by remember(client) { mutableStateOf<List<String>>(emptyList()) }
    var status by remember(client) { mutableStateOf<String?>(null) }

    LaunchedEffect(client) {
        status = attempt { values = client.settings() }?.let { "The server did not answer: $it" }
        attempt { encoders = client.deviceInfo().array("availableHardwareAccelerations").strings() }
    }

    fun save(field: ServerSettingField, value: Any?) {
        scope.launch {
            val error = attempt {
                client.saveSetting(field.key, value)
                values = client.settings()
            }
            status = if (error == null) "${field.label}: gravado no servidor." else "${field.label}: $error"
            onChanged()
        }
    }

    status?.let { Text(it, color = AccentPurple, fontSize = 13.sp) }
    val current = values
    if (current == null) {
        if (status == null) MutedLine("Loading...")
        return
    }
    SERVER_SETTINGS.forEach { section ->
        Text(section.title.uppercase(), color = MutedText, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        section.fields.forEach { field ->
            SettingRow(field, current.value(field.key), encoders) { save(field, it) }
        }
    }
}

@Composable
private fun SettingRow(field: ServerSettingField, value: Any?, encoders: List<String>, onSave: (Any?) -> Unit) {
    when (field.kind) {
        SettingKind.BOOL -> SettingsToggleRow(field.title, value == true, onSave, field.description)
        SettingKind.SELECT -> {
            val options = if (field.key == "transcodeProfile") {
                listOf<Pair<Any?, String>>(null to "Automático") +
                    encoders.map { it to it.uppercase() } + ("none" to "Software (CPU)")
            } else {
                field.options
            }
            SettingsDropdownRow(field.title, field.selectedOption(value), options, onSave, field.description)
        }
        SettingKind.READONLY -> SettingCard(field) {
            Text(readOnlyText(field, value), color = TextPrimary, fontSize = 13.sp)
        }
        else -> SettingCard(field) {
            val saved = field.display(value)
            var draft by remember(saved) { mutableStateOf(saved) }
            val parsed = field.parse(draft)
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.tvTextFieldKeys().fillMaxWidth(),
                singleLine = true,
                isError = parsed == null,
                visualTransformation = if (field.kind == SettingKind.PASSWORD) PasswordVisualTransformation() else VisualTransformation.None,
                keyboardOptions = KeyboardOptions(
                    keyboardType = when (field.kind) {
                        SettingKind.NUMBER -> KeyboardType.Decimal
                        SettingKind.PASSWORD -> KeyboardType.Password
                        else -> KeyboardType.Text
                    },
                ),
            )
            if (draft != saved) {
                ThemedButton(
                    text = "Gravar",
                    onClick = { onSave(parsed) },
                    enabled = parsed != null,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

private fun readOnlyText(field: ServerSettingField, value: Any?): String = when {
    value is JSONArray -> "${value.length()} trackers"
    field.key == "trackersLastUpdated" && value is Number && value.toLong() > 0 ->
        DateFormat.getDateTimeInstance().format(Date(value.toLong() * 1000))
    else -> field.display(value)
}

@Composable
private fun SettingCard(field: ServerSettingField, content: @Composable ColumnScope.() -> Unit) {
    ThemedCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(field.title, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            MutedLine(field.description)
            content()
        }
    }
}

// endregion

// region Shared pieces

@Composable
private fun ChoiceRow(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        labels.forEachIndexed { index, label ->
            ThemedButton(
                text = label,
                onClick = { onSelect(index) },
                containerColor = if (index == selected) AccentPurple else overlayTint(0.1f),
            )
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    ThemedCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Column {
        Text(label, color = MutedText, fontSize = 12.sp)
        Text(value, color = TextPrimary, fontSize = 14.sp)
    }
}

@Composable
private fun FileLine(name: String, detail: String, actions: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(name, color = TextPrimary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        MutedLine(detail)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { actions() }
    }
}

@Composable
private fun MutedLine(text: String) = Text(text, color = MutedText, fontSize = 12.sp)

@Composable
private fun ErrorText(text: String) = Text(text, color = Color(0xFFE57373), fontSize = 13.sp)

/** Returns the reason when [block] fails. */
private suspend fun attempt(block: suspend () -> Unit): String? = try {
    block()
    null
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    error.message ?: error.javaClass.simpleName
}

private fun JSONObject.obj(key: String): JSONObject = optJSONObject(key) ?: JSONObject()
private fun JSONObject.array(key: String): JSONArray = optJSONArray(key) ?: JSONArray()
private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).ifEmpty { null }
private fun JSONObject.value(key: String): Any? = opt(key).takeIf { it != JSONObject.NULL }
private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
private fun JSONArray.strings(): List<String> = (0 until length()).map { optString(it) }

private fun bytes(value: Double): String {
    val megabytes = value / (1024 * 1024)
    return if (megabytes >= 1024) String.format(Locale.US, "%.1f GB", megabytes / 1024) else "${megabytes.roundToInt()} MB"
}

private fun speed(value: Double): String {
    val megabytes = value / (1024 * 1024)
    return if (megabytes >= 1) String.format(Locale.US, "%.1f MB/s", megabytes) else "${(value / 1024).roundToInt()} KB/s"
}

private fun uptime(seconds: Long): String {
    val days = seconds / 86_400
    val hours = seconds / 3_600 % 24
    val minutes = seconds / 60 % 60
    return if (days > 0) "${days}d ${hours}h" else "${hours}h ${minutes}m"
}

private fun ago(timestamp: String?): String {
    val time = runCatching { OffsetDateTime.parse(timestamp) }.getOrNull() ?: return ""
    val minutes = Duration.between(time, OffsetDateTime.now()).toMinutes()
    return when {
        minutes < 1 -> "used now"
        minutes < 60 -> "used $minutes min ago"
        minutes < 48 * 60 -> "used ${minutes / 60} h ago"
        else -> "used ${minutes / (24 * 60)} days ago"
    }
}

// endregion
