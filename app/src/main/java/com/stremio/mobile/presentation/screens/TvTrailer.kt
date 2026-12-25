package com.stremio.mobile.presentation.screens

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.stremio.mobile.core.theme.MutedText
import com.stremio.mobile.core.theme.TextPrimary
import com.stremio.mobile.presentation.components.requestTvFocus
import kotlinx.coroutines.delay

/** How long a trailer may take to start before the next one is tried. */
private const val START_LIMIT_MS = 25_000L

/**
 * The trailer of a film, played by YouTube's embedded player inside the app. The YouTube app of a
 * television asks for an account; the embedded player does not.
 */
@Composable
internal fun TvTrailer(youtubeIds: List<String>, onClose: () -> Unit) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    var index by remember { mutableIntStateOf(0) }
    var hasStarted by remember { mutableStateOf(false) }
    val player = remember {
        createPlayer(
            context = context,
            onStarted = { hasStarted = true },
            onEnded = onClose,
            onFailed = { index++ },
        )
    }
    val hasFailed = player == null || index >= youtubeIds.size

    LaunchedEffect(index) {
        val id = youtubeIds.getOrNull(index)
        if (id == null || player == null) {
            player?.loadUrl("about:blank")
            return@LaunchedEffect
        }
        hasStarted = false
        // YouTube identifies the app that embeds the player by this address.
        player.loadDataWithBaseURL("https://${context.packageName}", trailerPage(id, context.packageName), "text/html", "utf-8", null)
        delay(START_LIMIT_MS)
        if (!hasStarted) index++
    }
    DisposableEffect(player) { onDispose { player?.destroy() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { onClose() }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        LaunchedEffect(Unit) { requestTvFocus(focus) }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .focusRequester(focus)
                .onKeyEvent { event ->
                    val command = when (event.key) {
                        Key.DirectionCenter, Key.Enter, Key.MediaPlayPause -> "toggle()"
                        Key.MediaPlay -> "player.playVideo()"
                        Key.MediaPause -> "player.pauseVideo()"
                        Key.DirectionLeft, Key.MediaRewind -> "seek(-10)"
                        Key.DirectionRight, Key.MediaFastForward -> "seek(10)"
                        else -> return@onKeyEvent false
                    }
                    if (event.type == KeyEventType.KeyDown) {
                        when {
                            !hasFailed -> if (hasStarted) player?.evaluateJavascript(command, null)
                            command == "toggle()" -> {
                                openInYouTube(context, youtubeIds.first())
                                onClose()
                            }
                        }
                    }
                    true
                }
                .focusable(),
        ) {
            if (hasFailed) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("This trailer can't be played here.", color = TextPrimary, fontSize = 22.sp)
                    Text("Press OK to try the YouTube app, or Back to return.", color = MutedText, fontSize = 16.sp)
                }
            } else {
                AndroidView(factory = { player!! }, modifier = Modifier.fillMaxSize())
                if (!hasStarted) TvLoading()
            }
        }
    }
}

/** Null on a television without a web component. */
@SuppressLint("SetJavaScriptEnabled")
private fun createPlayer(context: Context, onStarted: () -> Unit, onEnded: () -> Unit, onFailed: () -> Unit): WebView? {
    val view = try {
        WebView(context)
    } catch (error: Exception) {
        Log.w("TvTrailer", "No web component", error)
        return null
    }
    val main = Handler(Looper.getMainLooper())
    // Without a size of its own the page is laid out with no height and shows nothing.
    view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    view.setBackgroundColor(android.graphics.Color.BLACK)
    // The remote control is handled by the screen around the player.
    view.isFocusable = false
    view.settings.javaScriptEnabled = true
    view.settings.domStorageEnabled = true
    view.settings.mediaPlaybackRequiresUserGesture = false
    view.webViewClient = object : WebViewClient() {
        // Links of the player must not take the page away from the trailer.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame
    }
    view.webChromeClient = object : WebChromeClient() {
        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
            Log.d("TvTrailer", message.message())
            return true
        }
    }
    view.addJavascriptInterface(
        object {
            @JavascriptInterface
            fun started() { main.post(onStarted) }

            @JavascriptInterface
            fun ended() { main.post(onEnded) }

            @JavascriptInterface
            fun failed(code: Int) {
                Log.w("TvTrailer", "YouTube error $code")
                main.post(onFailed)
            }
        },
        "app",
    )
    return view
}

private fun trailerPage(youtubeId: String, packageName: String): String {
    val id = youtubeId.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
    return """
        <!DOCTYPE html>
        <html><head>
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <meta name="referrer" content="strict-origin-when-cross-origin">
        <style>html,body,#player{margin:0;width:100%;height:100%;background:#000;overflow:hidden;border:0}</style>
        </head><body><div id="player"></div>
        <script>
        var player, sent = false;
        function onYouTubeIframeAPIReady() {
          player = new YT.Player('player', {
            width: '100%', height: '100%', videoId: '$id',
            playerVars: { autoplay: 1, playsinline: 1, rel: 0, fs: 0, disablekb: 1, origin: 'https://$packageName' },
            events: {
              onReady: function (e) { e.target.playVideo(); },
              onStateChange: function (e) {
                if (e.data === 1 && !sent) { sent = true; app.started(); }
                if (e.data === 0) app.ended();
              },
              onError: function (e) { app.failed(e.data); }
            }
          });
        }
        function toggle() { if (player.getPlayerState() === 1) player.pauseVideo(); else player.playVideo(); }
        function seek(s) { player.seekTo(Math.max(0, player.getCurrentTime() + s), true); }
        </script>
        <script src="https://www.youtube.com/iframe_api"></script>
        </body></html>
    """.trimIndent()
}

private fun openInYouTube(context: Context, youtubeId: String) {
    val isOpen = listOf("vnd.youtube:$youtubeId", "https://www.youtube.com/watch?v=$youtubeId").any { address ->
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
    if (!isOpen) Toast.makeText(context, "The YouTube app is not installed.", Toast.LENGTH_LONG).show()
}
