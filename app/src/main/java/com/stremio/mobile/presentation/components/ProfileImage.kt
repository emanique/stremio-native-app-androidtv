package com.stremio.mobile.presentation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.stremio.mobile.core.theme.AccentPurple
import com.stremio.mobile.core.theme.OnAccent

/** The picture of an account profile, or the first letter of its name. */
@Composable
fun ProfileImage(url: String?, name: String, size: Dp) {
    Box(
        modifier = Modifier.size(size).clip(CircleShape).background(AccentPurple),
        contentAlignment = Alignment.Center,
    ) {
        Text(name.take(1).uppercase(), color = OnAccent, fontSize = (size.value * 0.38f).sp, fontWeight = FontWeight.Bold)
        if (url != null) {
            AsyncImage(url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}
