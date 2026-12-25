package com.stremio.mobile.presentation.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.LibraryAdd
import androidx.compose.material.icons.outlined.LibraryAddCheck
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentSize
import stremio.core.types.Rating
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.PlayArrow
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import com.stremio.mobile.core.theme.AccentGreen
import com.stremio.mobile.core.theme.AccentPurple
import com.stremio.mobile.core.theme.CardFallback
import com.stremio.mobile.core.theme.GlassSurface
import com.stremio.mobile.core.theme.MutedText
import com.stremio.mobile.core.theme.StremioBackgroundBrush
import com.stremio.mobile.core.theme.TextPrimary
import com.stremio.mobile.data.model.CatalogItem
import com.stremio.mobile.data.model.EpisodeOption
import com.stremio.mobile.data.model.MetaDetails
import com.stremio.mobile.data.model.StreamOption
import com.stremio.mobile.data.model.StreamSortCriterion
import com.stremio.mobile.data.model.parseSeedCount
import com.stremio.mobile.data.model.parseSizeBytes
import com.stremio.mobile.data.model.qualityScore
import com.stremio.mobile.data.repository.TvMetaSource
import com.stremio.mobile.core.theme.DialogSurface
import com.stremio.mobile.core.theme.overlayTint
import com.stremio.mobile.presentation.components.TvRailWidth
import com.stremio.mobile.presentation.components.requestTvFocus
import com.stremio.mobile.presentation.components.tvFocusMemory
import com.stremio.mobile.presentation.state.StreamsUiState

/**
 * Details of a film or series on a television, with its episodes or streams in a row on the same
 * screen, as in the Stremio app for Android TV.
 */
@Composable
internal fun TvDetailsScreen(
    item: CatalogItem,
    contentFocus: FocusRequester,
    details: MetaDetails?,
    streams: StreamsUiState,
    preferredQuality: String,
    onToggleLibrary: () -> Unit,
    onToggleWatched: () -> Unit,
    onToggleRating: (Rating) -> Unit,
    onSelectStream: (StreamOption) -> Unit,
    onSelectEpisode: (EpisodeOption) -> Unit,
    onSelectSeason: (Int) -> Unit,
    onSelectProvider: (String?) -> Unit,
    onSelectSort: (StreamSortCriterion) -> Unit,
) {
    var film by remember(item.id) { mutableStateOf(details?.item ?: item) }
    LaunchedEffect(item.id) { film = TvMetaSource.complete(item) }
    var focusedEpisode by remember(item.id) { mutableStateOf<EpisodeOption?>(null) }
    val firstCard = remember { FocusRequester() }
    val actions = remember { FocusRequester() }
    val hasCards = when {
        streams.isResuming -> false
        streams.showingEpisodes -> streams.episodes.isNotEmpty()
        else -> streams.streams.isNotEmpty()
    }
    LaunchedEffect(streams.showingEpisodes, hasCards) {
        // Until there is something to choose, OK must not land on the menu at the left.
        requestTvFocus(if (hasCards) firstCard else actions)
    }

    Box(modifier = Modifier.fillMaxSize().background(StremioBackgroundBrush)) {
        AsyncImage(
            model = film.background ?: details?.item?.background,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().alpha(0.2f),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = TvRailWidth, top = 47.dp, bottom = 32.dp)
                .focusRequester(contentFocus)
                .focusRestorer(if (hasCards) firstCard else actions),
        ) {
            TvDetailsHeader(
                film = film,
                description = when {
                    streams.showingEpisodes -> focusedEpisode?.overview ?: details?.description ?: film.description
                    else -> details?.description ?: film.description
                },
                episodeLabel = when {
                    streams.showingEpisodes -> focusedEpisode?.tvLabel()
                    else -> streams.selectedEpisodeLabel
                },
            )
            when {
                streams.showingEpisodes && hasCards ->
                    TvEpisodes(streams, firstCard, onSelectSeason, onSelectEpisode) { focusedEpisode = it }
                !streams.showingEpisodes && hasCards ->
                    TvStreams(streams, preferredQuality, firstCard, onSelectProvider, onSelectSort, onSelectStream)
                else -> Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.padding(start = TvContentStart).height(180.dp),
                ) {
                    if (streams.isLoading || streams.isResuming) TvLoading()
                    Text(
                        text = when {
                            streams.isResuming -> "Opening the last source…"
                            streams.isLoading && streams.showingEpisodes -> "Loading episodes…"
                            streams.isLoading -> "Finding streams across your addons…"
                            else -> streams.error ?: "No streams found."
                        },
                        color = MutedText,
                        fontSize = 15.sp,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            TvActions(
                details = details,
                streams = streams,
                onToggleLibrary = onToggleLibrary,
                onToggleWatched = onToggleWatched,
                onToggleRating = onToggleRating,
                modifier = Modifier.padding(start = TvContentStart).focusRequester(actions).focusGroup(),
            )
        }
    }
}

private fun EpisodeOption.tvLabel(): String {
    val number = "S%02dE%02d".format(season, episode)
    return listOfNotNull(number, releaseDate?.takeIf { it.isNotBlank() }, title).joinToString(" - ")
}

@Composable
private fun TvDetailsHeader(film: CatalogItem, description: String?, episodeLabel: String?) {
    var hasLogo by remember(film.id, film.logo) { mutableStateOf(film.logo != null) }
    Column(modifier = Modifier.padding(start = TvContentStart).height(249.dp)) {
        if (hasLogo) {
            AsyncImage(
                model = film.logo,
                contentDescription = film.name,
                contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart,
                onError = { hasLogo = false },
                modifier = Modifier.height(71.dp).widthIn(max = 340.dp),
            )
            Spacer(Modifier.height(22.dp))
        }
        Text(
            text = film.name + film.releaseInfo?.takeIf { it.isNotBlank() && it != "Episode" }?.let { " ($it)" }.orEmpty(),
            color = TextPrimary,
            fontSize = if (hasLogo) 26.sp else 36.sp,
            lineHeight = if (hasLogo) 34.sp else 46.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (episodeLabel != null) {
            Text(
                text = episodeLabel,
                color = TextPrimary,
                fontSize = 17.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 11.dp),
            )
        }
        Text(
            text = description.orEmpty(),
            color = MutedText,
            fontSize = 17.sp,
            lineHeight = 21.sp,
            maxLines = if (episodeLabel != null) 2 else 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 10.dp).widthIn(max = 830.dp),
        )
    }
}

@Composable
private fun TvEpisodes(
    streams: StreamsUiState,
    firstCard: FocusRequester,
    onSelectSeason: (Int) -> Unit,
    onSelectEpisode: (EpisodeOption) -> Unit,
    onFocused: (EpisodeOption) -> Unit,
) {
    val episodes = remember(streams.episodes, streams.selectedSeason) {
        streams.episodes.filter { streams.selectedSeason == null || it.season == streams.selectedSeason }
    }
    // The one being watched, or the one after the last watched.
    val start = remember(episodes) {
        val current = episodes.indexOfFirst { it.isCurrent }
        if (current >= 0) current else (episodes.indexOfLast { it.watched } + 1).coerceIn(0, maxOf(episodes.size - 1, 0))
    }
    // Specials come after the seasons.
    val seasons = remember(streams.seasons) { streams.seasons.sortedBy { if (it == 0) Int.MAX_VALUE else it } }
    val listState = rememberLazyListState()
    LaunchedEffect(streams.selectedSeason, start) { listState.scrollToItem(start) }

    if (seasons.size > 1) {
        TvTabs(
            labels = seasons.map { if (it == 0) "Special" else "Season $it" },
            selected = seasons.indexOf(streams.selectedSeason),
            onSelect = { onSelectSeason(seasons[it]) },
        )
    }
    LazyRow(
        state = listState,
        modifier = Modifier.padding(top = if (seasons.size > 1) 25.dp else 0.dp).focusRestorer(firstCard),
        contentPadding = PaddingValues(horizontal = TvContentStart, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(21.dp),
    ) {
        itemsIndexed(episodes, key = { _, episode -> episode.videoId }) { index, episode ->
            TvCard(
                modifier = (if (index == start) Modifier.focusRequester(firstCard) else Modifier).size(261.dp, 147.dp),
                onFocused = { if (it) onFocused(episode) },
                onClick = { onSelectEpisode(episode) },
            ) {
                AsyncImage(
                    model = episode.thumbnail,
                    contentDescription = episode.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().background(CardFallback),
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (episode.isCurrent) AccentPurple else Color(0xB3000000))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    if (episode.watched) {
                        Icon(Icons.Outlined.Check, contentDescription = null, tint = Color.White, modifier = Modifier.size(12.dp))
                    }
                    Text(text = "E%02d".format(episode.episode), color = Color.White, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun TvStreams(
    streams: StreamsUiState,
    preferredQuality: String,
    firstCard: FocusRequester,
    onSelectProvider: (String?) -> Unit,
    onSelectSort: (StreamSortCriterion) -> Unit,
    onSelect: (StreamOption) -> Unit,
) {
    val providers = remember(streams.streams) { streams.streams.map { it.addonTitle }.distinct() }
    val visible = remember(streams.streams, streams.selectedProvider, streams.sortCriterion, preferredQuality) {
        val filtered = streams.streams.filter { streams.selectedProvider == null || it.addonTitle == streams.selectedProvider }
        when (streams.sortCriterion) {
            StreamSortCriterion.DEFAULT -> filtered
            StreamSortCriterion.SEEDS -> filtered.sortedByDescending { parseSeedCount(it.seeds) }
            StreamSortCriterion.SIZE -> filtered.sortedByDescending { parseSizeBytes(it.size) }
            StreamSortCriterion.QUALITY -> filtered.sortedByDescending { qualityScore(it.quality, preferredQuality) }
        }
    }
    val sorts = StreamSortCriterion.entries
    TvTabs(
        labels = listOf("All") + providers,
        selected = providers.indexOf(streams.selectedProvider) + 1,
        onSelect = { onSelectProvider(providers.getOrNull(it - 1)) },
        trailing = {
            TvFilter(
                title = "Sort",
                label = "Sort: ${streams.sortCriterion.label}",
                options = sorts.map { it.label },
                selectedIndex = sorts.indexOf(streams.sortCriterion),
                onSelect = { onSelectSort(sorts[it]) },
            )
        },
    )
    LazyRow(
        modifier = Modifier.padding(top = 25.dp).focusRestorer(firstCard),
        contentPadding = PaddingValues(horizontal = TvContentStart, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(21.dp),
    ) {
        itemsIndexed(visible, key = { _, option -> option.key }) { index, option ->
            var isFocused by remember { mutableStateOf(false) }
            TvCard(
                modifier = (if (index == 0) Modifier.focusRequester(firstCard) else Modifier).size(423.dp, 147.dp),
                focusedScale = 1.1f,
                onFocused = { isFocused = it },
                onClick = { if (!streams.isResolving) onSelect(option) },
            ) {
                TvStreamCard(option, isFocused)
            }
        }
    }
}

@Composable
private fun TvStreamCard(option: StreamOption, isFocused: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize().padding(16.dp),
    ) {
        Column(modifier = Modifier.width(90.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = option.addonTitle,
                color = TextPrimary,
                fontSize = 15.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            option.quality?.let { Text(text = it.uppercase(), color = MutedText, fontSize = 12.sp) }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val text = (option.cleanDescription ?: option.description)?.takeIf { it.isNotBlank() } ?: option.name
            Text(
                text = text,
                color = TextPrimary,
                fontSize = 15.sp,
                lineHeight = 18.sp,
                maxLines = 5,
                overflow = TextOverflow.Ellipsis,
            )
            val facts = listOfNotNull(option.seeds?.let { "$it seeds" }, option.size, option.origin)
            if (facts.isNotEmpty()) {
                Text(text = facts.joinToString("  "), color = MutedText, fontSize = 11.sp, maxLines = 1)
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(if (isFocused) AccentGreen else Color.Transparent),
        ) {
            Icon(
                imageVector = Icons.Outlined.PlayArrow,
                contentDescription = null,
                tint = if (isFocused) Color.White else TextPrimary,
                modifier = Modifier.size(30.dp),
            )
        }
    }
}

@Composable
private fun TvTabs(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    val selectedTab = remember { FocusRequester() }
    LazyRow(
        modifier = Modifier.focusRestorer(selectedTab),
        contentPadding = PaddingValues(start = TvContentStart, end = TvContentStart),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(labels.size) { index ->
            var isFocused by remember { mutableStateOf(false) }
            val scale by animateFloatAsState(if (isFocused) 1.1f else 1f, label = "tvTabScale")
            Box(
                modifier = (if (index == selected) Modifier.focusRequester(selectedTab) else Modifier)
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                    .clip(RoundedCornerShape(7.dp))
                    .background(
                        when {
                            isFocused -> TextPrimary
                            index == selected -> GlassSurface
                            else -> Color.Transparent
                        },
                    )
                    .tvFocusMemory()
                    .onFocusChanged { isFocused = it.isFocused }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(index) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    text = labels[index],
                    color = when {
                        isFocused -> DialogSurface
                        index == selected -> TextPrimary
                        else -> MutedText
                    },
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        if (trailing != null) item { trailing() }
    }
}

@Composable
private fun TvCard(
    onFocused: (Boolean) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    focusedScale: Float = 1.14f,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (isFocused) focusedScale else 1f, label = "tvCardScale")
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .zIndex(if (isFocused) 1f else 0f)
            .then(modifier)
            .tvFocusMemory()
            .onFocusChanged {
                isFocused = it.isFocused
                onFocused(it.isFocused)
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            // Scaled inside the focus target, so that the row does not move with the scale.
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(GlassSurface)
            .background(if (isFocused) overlayTint(0.12f) else Color.Transparent),
        content = content,
    )
}

@Composable
private fun TvActions(
    details: MetaDetails?,
    streams: StreamsUiState,
    onToggleLibrary: () -> Unit,
    onToggleWatched: () -> Unit,
    onToggleRating: (Rating) -> Unit,
    modifier: Modifier = Modifier,
) {
    val trailers = details?.trailerYoutubeIds.orEmpty()
    var isTrailerOpen by remember { mutableStateOf(false) }
    if (isTrailerOpen) TvTrailer(trailers) { isTrailerOpen = false }
    val inLibrary = details?.inLibrary == true
    // On the page of an episode the button is for that episode only.
    val isWatched = streams.selectedVideoId?.let { id -> streams.episodes.any { it.videoId == id && it.watched } }
        ?: (details?.item?.watched == true)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = modifier) {
        if (trailers.isNotEmpty()) TvAction(Icons.Outlined.Movie, "Trailer") { isTrailerOpen = true }
        TvAction(
            icon = if (inLibrary) Icons.Outlined.LibraryAddCheck else Icons.Outlined.LibraryAdd,
            label = if (inLibrary) "Remove from Library" else "Add to Library",
            onClick = onToggleLibrary,
        )
        TvAction(
            icon = if (isWatched) Icons.Filled.Visibility else Icons.Outlined.Visibility,
            label = if (isWatched) "Mark as unwatched" else "Mark as watched",
            isOn = isWatched,
            onClick = onToggleWatched,
        )
        if (streams.selectedVideoId == null) {
            val isLiked = details?.rating == Rating.LIKED
            val isLoved = details?.rating == Rating.LOVED
            TvAction(if (isLiked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp, "Like", isLiked) {
                onToggleRating(Rating.LIKED)
            }
            TvAction(if (isLoved) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, "Love", isLoved) {
                onToggleRating(Rating.LOVED)
            }
        }
    }
}

/** A round button. Its name shows up above it when it is in focus. */
@Composable
private fun TvAction(icon: ImageVector, label: String, isOn: Boolean = false, onClick: () -> Unit) {
    var isFocused by remember { mutableStateOf(false) }
    Box(contentAlignment = Alignment.Center, modifier = Modifier.size(59.dp)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(GlassSurface)
                .background(if (isFocused) overlayTint(0.16f) else Color.Transparent)
                .tvFocusMemory()
                .onFocusChanged { isFocused = it.isFocused }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = when {
                    isOn -> AccentPurple
                    isFocused -> TextPrimary
                    else -> MutedText
                },
                modifier = Modifier.size(24.dp),
            )
        }
        if (isFocused) {
            Text(
                text = label,
                color = TextPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .wrapContentSize(unbounded = true)
                    .offset(y = (-54).dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(DialogSurface)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}
