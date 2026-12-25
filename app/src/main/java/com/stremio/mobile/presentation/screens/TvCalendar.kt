package com.stremio.mobile.presentation.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil3.compose.AsyncImage
import com.stremio.mobile.core.theme.AccentPurple
import com.stremio.mobile.core.theme.AppThemes
import com.stremio.mobile.core.theme.CardFallback
import com.stremio.mobile.core.theme.DialogSurface
import com.stremio.mobile.core.theme.GlassSurface
import com.stremio.mobile.core.theme.MutedText
import com.stremio.mobile.core.theme.TextPrimary
import com.stremio.mobile.data.model.CatalogItem
import com.stremio.mobile.data.repository.CalendarEpisode
import com.stremio.mobile.data.repository.TvCalendarSource
import com.stremio.mobile.presentation.components.TvRailWidth
import com.stremio.mobile.presentation.components.requestTvFocus
import com.stremio.mobile.presentation.components.tryFocus
import com.stremio.mobile.presentation.components.tvFocusMemory
import com.stremio.mobile.presentation.components.tvInitialFocus
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val DayGap = 6.5.dp
private val DayHeight = 134.dp
private val DayShape = RoundedCornerShape(11.dp)

private fun YearMonth.label(): String = month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.ENGLISH)

/** New episodes of the series in the library, month by month, as in the Stremio app for Android TV. */
@Composable
internal fun TvCalendarScreen(contentFocus: FocusRequester, onOpen: (CatalogItem) -> Unit) {
    val context = LocalContext.current
    val today = remember { LocalDate.now() }
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    var episodes by remember { mutableStateOf<List<CalendarEpisode>>(emptyList()) }
    var openDay by remember { mutableStateOf<LocalDate?>(null) }
    var isInDays by remember { mutableStateOf(false) }
    val previousFocus = remember { FocusRequester() }
    val dayFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { episodes = TvCalendarSource.load(context) }
    LaunchedEffect(Unit) { requestTvFocus(dayFocus) }
    val byDay = remember(episodes) { episodes.groupBy { it.date } }

    BackHandler(enabled = isInDays) { previousFocus.tryFocus() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = TvRailWidth + 3.8.dp, end = 11.8.dp, top = 12.dp)
            .focusRequester(contentFocus)
            .focusRestorer(dayFocus),
    ) {
        Box(modifier = Modifier.fillMaxWidth().height(42.dp)) {
            TvMonthButton(month.minusMonths(1), isNext = false, Modifier.align(Alignment.CenterStart).focusRequester(previousFocus)) {
                month = month.minusMonths(1)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.align(Alignment.Center)) {
                Text(text = month.year.toString(), color = TextPrimary, fontSize = 14.sp, lineHeight = 17.sp)
                Text(
                    text = month.label(),
                    color = TextPrimary,
                    fontSize = 16.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            TvMonthButton(month.plusMonths(1), isNext = true, Modifier.align(Alignment.CenterEnd)) {
                month = month.plusMonths(1)
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(DayGap),
            modifier = Modifier.padding(top = 24.dp, bottom = 10.dp),
        ) {
            DayOfWeek.entries.forEach {
                Text(
                    text = it.getDisplayName(TextStyle.FULL, Locale.ENGLISH),
                    color = MutedText,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.weight(1f).padding(start = 6.dp),
                )
            }
        }
        key(month) {
            TvMonth(
                month = month,
                today = today,
                byDay = byDay,
                entryFocus = dayFocus,
                onFocusChanged = { isInDays = it },
                onOpenDay = { openDay = it },
            )
        }
    }
    openDay?.let { day ->
        TvDayDialog(
            day = day,
            episodes = byDay[day].orEmpty(),
            onDismiss = { openDay = null },
            onOpen = {
                openDay = null
                onOpen(it)
            },
        )
    }
}

@Composable
private fun TvMonthButton(month: YearMonth, isNext: Boolean, modifier: Modifier, onClick: () -> Unit) {
    var isFocused by remember { mutableStateOf(false) }
    val color = if (isFocused) DialogSurface else TextPrimary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (isFocused) TextPrimary else Color.Transparent)
            .tvFocusMemory()
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(start = if (isNext) 17.dp else 11.dp, end = if (isNext) 11.dp else 17.dp),
    ) {
        if (!isNext) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, null, tint = color, modifier = Modifier.size(26.dp))
        Text(text = month.label(), color = color, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (isNext) Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = color, modifier = Modifier.size(26.dp))
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvMonth(
    month: YearMonth,
    today: LocalDate,
    byDay: Map<LocalDate, List<CalendarEpisode>>,
    entryFocus: FocusRequester,
    onFocusChanged: (Boolean) -> Unit,
    onOpenDay: (LocalDate) -> Unit,
) {
    val blanks = month.atDay(1).dayOfWeek.value - 1
    val entryDay = if (YearMonth.from(today) == month) today.dayOfMonth else 1
    val entryRow = (blanks + entryDay - 1) / 7
    val state = rememberLazyGridState(initialFirstVisibleItemIndex = maxOf(entryRow - 1, 0) * 7)
    val density = LocalDensity.current
    // The row before the one in focus stays partly in sight.
    val spec = remember(density) { pinnedAt(with(density) { 153.dp.toPx() }) }
    CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(7),
            state = state,
            contentPadding = PaddingValues(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(DayGap),
            verticalArrangement = Arrangement.spacedBy(DayGap),
            modifier = Modifier.fillMaxSize().onFocusChanged { onFocusChanged(it.hasFocus) },
        ) {
            items(blanks) { Spacer(Modifier.height(DayHeight)) }
            items(month.lengthOfMonth()) { index ->
                val day = month.atDay(index + 1)
                val dayEpisodes = byDay[day].orEmpty()
                TvDay(
                    day = day,
                    isToday = day == today,
                    episodes = dayEpisodes,
                    modifier = if (index + 1 == entryDay) Modifier.focusRequester(entryFocus) else Modifier,
                    onClick = { if (dayEpisodes.isNotEmpty()) onOpenDay(day) },
                )
            }
        }
    }
}

@Composable
private fun TvDay(day: LocalDate, isToday: Boolean, episodes: List<CalendarEpisode>, modifier: Modifier, onClick: () -> Unit) {
    var isFocused by remember { mutableStateOf(false) }
    val series = remember(episodes) { episodes.map { it.series }.distinctBy { it.id } }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .height(DayHeight)
            .clip(DayShape)
            .background(if (isFocused) AppThemes.current.background else GlassSurface)
            .border(3.dp, if (isFocused) TextPrimary else Color.Transparent, DayShape)
            .tvFocusMemory()
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(6.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(30.dp).clip(CircleShape).background(if (isToday) AccentPurple else Color.Transparent),
        ) {
            Text(
                text = day.dayOfMonth.toString(),
                color = if (isToday) Color.White else TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        if (series.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 4.dp, top = 6.dp),
            ) {
                series.take(2).forEach {
                    AsyncImage(
                        model = it.poster,
                        contentDescription = it.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(52.dp, 78.dp).clip(RoundedCornerShape(6.dp)).background(CardFallback),
                    )
                }
                if (series.size > 2) {
                    Text(text = "+${series.size - 2}", color = MutedText, fontSize = 13.sp, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun TvDayDialog(day: LocalDate, episodes: List<CalendarEpisode>, onDismiss: () -> Unit, onOpen: (CatalogItem) -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(480.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(DialogSurface)
                .padding(26.dp),
        ) {
            Text(
                text = day.format(DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)),
                color = TextPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
            )
            LazyColumn(modifier = Modifier.padding(top = 16.dp).heightIn(max = 420.dp)) {
                itemsIndexed(episodes) { index, episode ->
                    TvDayEpisode(episode, takesFocus = index == 0) { onOpen(episode.series) }
                }
            }
        }
    }
}

@Composable
private fun TvDayEpisode(episode: CalendarEpisode, takesFocus: Boolean, onClick: () -> Unit) {
    var isFocused by remember { mutableStateOf(false) }
    val color = if (isFocused) DialogSurface else TextPrimary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .tvInitialFocus(ready = takesFocus)
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isFocused) TextPrimary else Color.Transparent)
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(10.dp),
    ) {
        AsyncImage(
            model = episode.series.poster,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(44.dp, 66.dp).clip(RoundedCornerShape(6.dp)).background(CardFallback),
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = episode.series.name,
                color = color,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val number = if (episode.season != null && episode.episode != null) {
                "S%02dE%02d".format(episode.season, episode.episode)
            } else {
                null
            }
            Text(
                text = listOfNotNull(number, episode.title.takeIf { it.isNotBlank() }).joinToString(" - "),
                color = color.copy(alpha = 0.75f),
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
