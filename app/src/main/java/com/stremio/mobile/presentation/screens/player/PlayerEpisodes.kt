package com.stremio.mobile.presentation.screens.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.stremio.mobile.core.theme.AccentPurple
import com.stremio.mobile.core.theme.DarkMutedText
import com.stremio.mobile.data.model.EpisodeOption
import com.stremio.mobile.presentation.components.LocalIsTv
import com.stremio.mobile.presentation.components.requestTvFocus
import com.stremio.mobile.presentation.viewmodel.EPISODES_TIMEOUT_MS
import kotlinx.coroutines.delay

/**
 * The episodes of the series being watched, over the right side of the video, which goes on. The
 * seasons are at the left of the list, so that a remote control reaches them from any episode.
 */
@Composable
fun PlayerEpisodes(
    episodes: List<EpisodeOption>,
    currentVideoId: String?,
    onSelect: (EpisodeOption) -> Unit,
    onDismiss: () -> Unit,
) {
    val current = episodes.firstOrNull { it.videoId == currentVideoId }
    // Specials come after the seasons.
    val seasons = remember(episodes) {
        episodes.map { it.season }.distinct().sortedBy { if (it == 0) Int.MAX_VALUE else it }
    }
    var chosenSeason by remember { mutableStateOf<Int?>(null) }
    val season = chosenSeason ?: current?.season ?: seasons.firstOrNull()

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            contentAlignment = Alignment.CenterEnd,
            modifier = Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { onDismiss() } },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(topStart = 20.dp, bottomStart = 20.dp))
                    .background(Color(0xF2141422))
                    // A touch between the episodes does not close the list.
                    .pointerInput(Unit) { detectTapGestures { } }
                    .padding(start = 12.dp, end = 12.dp, top = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (episodes.isEmpty()) {
                    EpisodesPlaceholder()
                } else {
                    if (seasons.size > 1) Seasons(seasons, season) { chosenSeason = it }
                    Episodes(
                        episodes = remember(episodes, season) { episodes.filter { it.season == season } },
                        currentVideoId = currentVideoId,
                        onSelect = onSelect,
                    )
                }
            }
        }
    }
}

@Composable
private fun EpisodesPlaceholder() {
    var isLate by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(EPISODES_TIMEOUT_MS)
        isLate = true
    }
    Box(contentAlignment = Alignment.Center, modifier = Modifier.width(ListWidth).fillMaxHeight()) {
        if (isLate) {
            Text(text = "No episodes found.", color = DarkMutedText, fontSize = 14.sp)
        } else {
            CircularProgressIndicator(color = AccentPurple)
        }
    }
}

@Composable
private fun Seasons(seasons: List<Int>, selected: Int?, onSelect: (Int) -> Unit) {
    val selectedRow = remember { FocusRequester() }
    LazyColumn(
        state = rememberLazyListState(maxOf(seasons.indexOf(selected) - 2, 0)),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(bottom = 16.dp),
        modifier = Modifier.width(96.dp).focusRestorer(selectedRow),
    ) {
        itemsIndexed(seasons, key = { _, season -> season }) { _, season ->
            val isSelected = season == selected
            ListRow(
                background = if (isSelected) AccentPurple else Color.Transparent,
                onClick = { onSelect(season) },
                modifier = if (isSelected) Modifier.focusRequester(selectedRow) else Modifier,
            ) { color ->
                Text(
                    text = if (season == 0) "Special" else "Season $season",
                    color = color,
                    fontSize = 14.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun Episodes(episodes: List<EpisodeOption>, currentVideoId: String?, onSelect: (EpisodeOption) -> Unit) {
    val isTv = LocalIsTv.current
    val start = remember(episodes) { maxOf(episodes.indexOfFirst { it.videoId == currentVideoId }, 0) }
    val startRow = remember { FocusRequester() }
    val listState = rememberLazyListState(maxOf(start - 1, 0))
    var hasTakenFocus by remember { mutableStateOf(false) }
    LaunchedEffect(episodes) {
        listState.scrollToItem(maxOf(start - 1, 0))
        // Only when the list opens: later the focus is on the season just chosen.
        if (isTv && !hasTakenFocus) {
            delay(80)
            requestTvFocus(startRow)
            hasTakenFocus = true
        }
    }
    LazyColumn(
        state = listState,
        verticalArrangement = Arrangement.spacedBy(4.dp),
        contentPadding = PaddingValues(bottom = 16.dp),
        modifier = Modifier.width(ListWidth).focusRestorer(startRow),
    ) {
        itemsIndexed(episodes, key = { _, episode -> episode.videoId }) { index, episode ->
            val isCurrent = episode.videoId == currentVideoId
            ListRow(
                background = if (isCurrent) AccentPurple.copy(alpha = 0.35f) else Color.Transparent,
                onClick = { onSelect(episode) },
                modifier = if (index == start) Modifier.focusRequester(startRow) else Modifier,
            ) { color ->
                AsyncImage(
                    model = episode.thumbnail,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(104.dp, 58.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFF26263A)),
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${episode.episode}. ${episode.title}",
                        color = color,
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val note = if (isCurrent) "Now playing" else episode.releaseDate
                    if (note != null) Text(text = note, color = color.copy(alpha = 0.7f), fontSize = 12.sp, maxLines = 1)
                }
                if (episode.watched) {
                    Icon(Icons.Outlined.Check, contentDescription = "Watched", tint = color, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** A row that turns white under the remote control; [content] receives the colour of its text. */
@Composable
private fun ListRow(
    background: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.foundation.layout.RowScope.(Color) -> Unit,
) {
    val isTv = LocalIsTv.current
    var hasFocus by remember { mutableStateOf(false) }
    val isMarked = isTv && hasFocus
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isMarked) Color.White else background)
            .onFocusChanged { hasFocus = it.isFocused }
            .then(
                if (isTv) {
                    Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
                } else {
                    Modifier.clickable(onClick = onClick)
                },
            )
            .padding(6.dp),
    ) {
        content(if (isMarked) Color(0xFF141422) else Color.White)
    }
}

private val ListWidth = 330.dp
