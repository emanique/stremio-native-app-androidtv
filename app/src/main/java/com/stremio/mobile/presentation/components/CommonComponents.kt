package com.stremio.mobile.presentation.components

import com.stremio.mobile.core.theme.overlayTint
import com.stremio.mobile.core.theme.TextPrimary
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stremio.mobile.core.theme.AccentPurple
import com.stremio.mobile.core.theme.MutedText
import com.stremio.mobile.core.theme.ScreenGutter
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.unit.TextUnit

@Composable
fun StremioMark(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(id = com.stremio.mobile.R.drawable.ic_stremio_mark),
        contentDescription = null,
        modifier = modifier,
    )
}

/** The app's name with its author in smaller letters below. */
@Composable
fun StremioName(fontSize: TextUnit, modifier: Modifier = Modifier, color: Color = TextPrimary) {
    Column(modifier = modifier) {
        Text(
            text = "Stremio Native",
            color = color,
            fontSize = fontSize,
            lineHeight = fontSize * 1.2f,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            text = "by KriKas",
            color = color.copy(alpha = 0.7f),
            fontSize = fontSize * 0.6f,
            lineHeight = fontSize * 0.8f,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
fun SectionTitle(title: String) {
    Text(
        text = title,
        modifier = Modifier.padding(start = ScreenGutter, end = 12.dp),
        color = TextPrimary,
        fontSize = 22.sp,
        lineHeight = 27.sp,
        fontWeight = FontWeight.ExtraBold,
    )
}

@Composable
fun EmptyState(message: String) {
    Text(
        text = message,
        modifier = Modifier.padding(horizontal = ScreenGutter),
        color = MutedText,
        fontSize = 15.sp,
        lineHeight = 21.sp,
    )
}

@Composable
fun LoadingRow() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(28.dp),
            color = AccentPurple,
        )
    }
}

@Composable
fun GlassPill(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(overlayTint(0.24f))
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            text = text,
            color = TextPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
        )
    }
}
