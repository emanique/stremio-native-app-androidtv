package com.stremio.mobile.presentation.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.stremio.mobile.auth.LinkLogin
import com.stremio.mobile.core.theme.DarkBackground
import com.stremio.mobile.presentation.components.StremioMark
import com.stremio.mobile.presentation.components.ThemedTextButton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

private const val POLL_INTERVAL_MS = 3_000L
private const val CODE_LIFETIME_MS = 10 * 60_000L

/** First screen on a television: log in with a code confirmed on the phone. */
@Composable
fun TvLoginScreen(
    isLoading: Boolean,
    error: String?,
    onAuthKey: (String) -> Unit,
    onLoginClicked: () -> Unit,
) {
    var link by remember { mutableStateOf<LinkLogin.Link?>(null) }
    val currentOnAuthKey by rememberUpdatedState(onAuthKey)

    LaunchedEffect(Unit) {
        while (true) {
            link = orNull { LinkLogin.create() }
            val current = link
            if (current == null) {
                delay(POLL_INTERVAL_MS) // no network for a moment
                continue
            }
            val authKey = withTimeoutOrNull(CODE_LIFETIME_MS) {
                var key: String? = null
                while (key == null) {
                    delay(POLL_INTERVAL_MS)
                    key = orNull { LinkLogin.readAuthKey(current.code) }
                }
                key
            }
            if (authKey != null) {
                currentOnAuthKey(authKey)
                return@LaunchedEffect
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF403075), DarkBackground)))
            .padding(horizontal = 56.dp, vertical = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.width(440.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    StremioMark(modifier = Modifier.size(44.dp))
                    Text("Log in with your phone", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = "On a phone or computer where you already use Stremio, scan the code or open this address and confirm:",
                    color = Color(0xFFD7D0F0),
                    fontSize = 17.sp,
                    lineHeight = 24.sp,
                )
                Text(
                    text = link?.url?.removePrefix("https://") ?: "Getting a code...",
                    color = Color.White,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
                Text(
                    text = if (isLoading) "Logging in..." else "This works for accounts created with Facebook too.",
                    color = Color(0xFFD7D0F0),
                    fontSize = 14.sp,
                )
                if (error != null) {
                    Text(text = error, color = Color(0xFFFFC66D), fontSize = 14.sp)
                }
                ThemedTextButton(text = "Log in with email and password", onClick = onLoginClicked)
            }
            Box(
                modifier = Modifier
                    .size(230.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .padding(12.dp),
                contentAlignment = Alignment.Center,
            ) {
                val qrCodeUrl = link?.qrCodeUrl
                if (qrCodeUrl.isNullOrBlank() || isLoading) {
                    CircularProgressIndicator(color = Color(0xFF403075))
                } else {
                    AsyncImage(model = qrCodeUrl, contentDescription = "Login code", modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

private suspend fun <T> orNull(block: suspend () -> T?): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}
