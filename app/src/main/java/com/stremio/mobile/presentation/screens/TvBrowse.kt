package com.stremio.mobile.presentation.screens

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.material.icons.automirrored.outlined.ViewList
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.runtime.MutableState
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.activity.compose.BackHandler
import android.content.Context
import com.stremio.mobile.presentation.components.tryFocus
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.stremio.core.models.CatalogWithFilters
import com.stremio.core.models.LibraryWithFilters
import com.stremio.core.types.addon.ResourceRequest
import com.stremio.mobile.core.theme.AccentPurple
import com.stremio.mobile.core.theme.CardFallback
import com.stremio.mobile.core.theme.DialogSurface
import com.stremio.mobile.core.theme.GlassSurface
import com.stremio.mobile.core.theme.MutedText
import com.stremio.mobile.core.theme.TextPrimary
import com.stremio.mobile.data.model.CatalogItem
import com.stremio.mobile.data.model.CatalogShelf
import com.stremio.mobile.data.repository.TvMetaSource
import com.stremio.mobile.presentation.components.GlassPill
import com.stremio.mobile.presentation.components.TvRailWidth
import com.stremio.mobile.presentation.components.requestTvFocus
import com.stremio.mobile.presentation.components.tvFocusMemory
import com.stremio.mobile.presentation.components.tvInitialFocus
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay

/** Space between the menu and the content, also used by the details. */
internal val TvContentStart = 35.dp
private val PosterWidth = 147.dp
private val PosterHeight = 215.dp
private val PosterGap = 21.dp
private val PosterShape = RoundedCornerShape(10.dp)
private val FeaturedShape = RoundedCornerShape(26.dp)
private val RowTitleHeight = 53.dp
private val NoTitleHeight = 28.dp

/** Keeps the element in focus at the same place, [start] pixels from the edge, while the others move. */
@OptIn(ExperimentalFoundationApi::class)
internal fun pinnedAt(start: Float) = object : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = offset - start
}

internal data class TvShelf(
    val key: String,
    val title: String?,
    val items: List<CatalogItem>,
    val isLoading: Boolean = false,
    val onSeeAll: (() -> Unit)? = null,
)

internal fun CatalogShelf.toTvShelf(key: String, onSeeAll: (() -> Unit)? = null) =
    TvShelf(key = key, title = title, items = items, isLoading = isLoading, onSeeAll = onSeeAll)

/**
 * The browsing screen of a television, laid out as in the Stremio app for Android TV: the film in
 * focus is described at the top, and the row in focus always stays right below it.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TvBrowseScreen(
    shelves: List<TvShelf>,
    emptyText: String,
    contentFocus: FocusRequester,
    onOpen: (CatalogItem) -> Unit,
    modifier: Modifier = Modifier,
    onShelfShown: (Int) -> Unit = {},
    onEndReached: () -> Unit = {},
    takesFocus: Boolean = true,
    showsDescription: Boolean = true,
    filters: (@Composable () -> Unit)? = null,
    gridKey: String? = null,
    featured: List<CatalogItem> = emptyList(),
) {
    val grid = gridKey?.let { rememberTvGridChoice(it) }
    if (grid?.value == true) {
        TvGridScreen(
            items = shelves.flatMap { it.items }.distinctBy { "${it.type}-${it.id}" },
            isLoading = shelves.any { it.isLoading },
            emptyText = emptyText,
            contentFocus = contentFocus,
            onOpen = onOpen,
            onEndReached = onEndReached,
            filters = filters,
            onShowRows = { grid.value = false },
            modifier = modifier,
        )
        return
    }
    val visibleShelves = shelves.filter { it.items.isNotEmpty() || it.isLoading }
    var focusedItem by remember { mutableStateOf<CatalogItem?>(null) }
    var focusedShelf by remember { mutableIntStateOf(0) }
    var hasTakenFocus by remember { mutableStateOf(false) }
    val firstPoster = remember { FocusRequester() }
    // The card takes the place of the description until the focus goes down to the rows.
    val featuredCard = remember { FocusRequester() }
    var isInRows by remember { mutableStateOf(false) }
    var isUsed by remember { mutableStateOf(false) }
    var hasFocus by remember { mutableStateOf(false) }
    val showsFeatured = featured.isNotEmpty() && !isInRows
    val featuredAlpha by animateFloatAsState(if (showsFeatured) 1f else 0f, label = "tvFeatured")
    val previewItem = focusedItem?.takeIf { item -> visibleShelves.any { item in it.items } }
        ?: visibleShelves.firstOrNull { it.items.isNotEmpty() }?.items?.first()
    val isReady = visibleShelves.firstOrNull()?.items?.isNotEmpty() == true
    LaunchedEffect(isReady) {
        if (takesFocus && isReady && !hasTakenFocus) {
            delay(200)
            requestTvFocus(featuredCard.takeIf { featured.isNotEmpty() }, firstPoster)
            hasTakenFocus = true
        }
    }
    // The catalogs may come after the first row: the focus goes up to the card if nobody moved it.
    LaunchedEffect(featured.isNotEmpty()) {
        if (takesFocus && featured.isNotEmpty() && !isUsed) {
            isInRows = false
            if (hasFocus) requestTvFocus(featuredCard)
        }
    }

    val titleHeight = if (shelves.any { it.title != null }) RowTitleHeight else NoTitleHeight
    val density = LocalDensity.current
    val columnSpec = remember(titleHeight, density) { pinnedAt(with(density) { titleHeight.toPx() }) }
    val rowSpec = remember(density) { pinnedAt(with(density) { TvContentStart.toPx() }) }

    Box(modifier = modifier.fillMaxSize().padding(start = TvRailWidth)) {
        Box(modifier = Modifier.graphicsLayer { alpha = 1f - featuredAlpha }) {
            TvPreview(item = previewItem, showsDescription = showsDescription)
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onFocusChanged { hasFocus = it.hasFocus }
                .onPreviewKeyEvent {
                    isUsed = true
                    false
                }
                .focusRequester(contentFocus)
                .focusRestorer(if (featured.isNotEmpty()) featuredCard else firstPoster),
        ) {
            if (featured.isNotEmpty()) {
                TvFeatured(
                    items = featured,
                    onFocused = { isInRows = false },
                    onOpen = onOpen,
                    modifier = Modifier.focusRequester(featuredCard).graphicsLayer { alpha = featuredAlpha },
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = when {
                            filters == null -> 276.dp
                            titleHeight == NoTitleHeight -> 260.dp
                            else -> 246.dp
                        }),
            ) {
                if (filters != null) {
                    TvFilterBar(filters = filters, isGrid = false, onToggleGrid = grid?.let { { it.value = true } })
                }
                if (filters != null && titleHeight != NoTitleHeight) Spacer(Modifier.height(14.dp))
                if (visibleShelves.isEmpty()) {
                    Text(
                        text = emptyText,
                        color = MutedText,
                        fontSize = 15.sp,
                        modifier = Modifier.padding(start = TvContentStart, top = 24.dp),
                    )
                }
                CompositionLocalProvider(LocalBringIntoViewSpec provides columnSpec) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        // Lets the last row also reach the top.
                        contentPadding = PaddingValues(bottom = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(30.dp),
                    ) {
                        itemsIndexed(visibleShelves, key = { _, shelf -> shelf.key }) { index, shelf ->
                            // Also without the focus: on a phone the rows are moved with the finger.
                            LaunchedEffect(shelf.key) { onShelfShown(shelves.indexOf(shelf)) }
                            CompositionLocalProvider(LocalBringIntoViewSpec provides rowSpec) {
                                TvShelfRow(
                                    shelf = shelf,
                                    titleHeight = titleHeight,
                                    isFocused = index == focusedShelf && !showsFeatured,
                                    firstPoster = if (index == 0) firstPoster else null,
                                    onFocused = { item ->
                                        focusedItem = item
                                        focusedShelf = index
                                        isInRows = true
                                        onShelfShown(shelves.indexOf(shelf))
                                    },
                                    onEndReached = onEndReached,
                                    onOpen = onOpen,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The card "Featured now" at the top of Home, the same as on the phone, Windows and the web. It
 * changes by itself while it has the focus; left and right also change it.
 */
@Composable
private fun TvFeatured(
    items: List<CatalogItem>,
    onFocused: () -> Unit,
    onOpen: (CatalogItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    var index by remember(items) { mutableIntStateOf(0) }
    var isFocused by remember { mutableStateOf(false) }
    LaunchedEffect(items, index, isFocused) {
        if (isFocused && items.size > 1) {
            delay(5_000)
            index = (index + 1) % items.size
        }
    }
    Box(
        modifier = modifier
            .padding(start = TvContentStart, end = 28.dp, top = 14.dp)
            .fillMaxWidth()
            .height(248.dp)
            .clip(FeaturedShape)
            .background(CardFallback)
            .onPreviewKeyEvent { event ->
                val next = when (event.key) {
                    Key.DirectionRight -> (index + 1) % items.size
                    // From the first one the focus goes to the menu.
                    Key.DirectionLeft -> index - 1
                    else -> -1
                }
                if (next < 0) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) index = next
                true
            }
            .tvFocusMemory()
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                onOpen(items[index])
            }
            .border(3.dp, if (isFocused) TextPrimary else Color.Transparent, FeaturedShape),
    ) {
        Crossfade(targetState = items[index], animationSpec = tween(500), label = "tvFeaturedItem") { item ->
            TvFeaturedPicture(item)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
        ) {
            repeat(items.size) { dot ->
                val isShown = dot == index
                Box(
                    modifier = Modifier
                        .size(if (isShown) 12.dp else 6.dp, 6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.White.copy(alpha = if (isShown) 1f else 0.4f)),
                )
            }
        }
    }
}

@Composable
private fun TvFeaturedPicture(item: CatalogItem) {
    Box(modifier = Modifier.fillMaxSize()) {
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current)
                .data(item.background ?: item.poster)
                .size(1280, 720)
                .crossfade(true)
                .build(),
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.horizontalGradient(0f to Color(0xEE050515), 0.52f to Color(0x88050515), 1f to Color(0x22050515)),
            ),
        )
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0f to Color.Transparent, 0.6f to Color.Transparent, 1f to Color(0xCC050515)),
            ),
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.align(Alignment.BottomStart).padding(24.dp).widthIn(max = 520.dp),
        ) {
            GlassPill(text = "Featured now")
            Text(
                text = item.name,
                color = Color.White,
                fontSize = 34.sp,
                lineHeight = 38.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(item.releaseInfo, item.imdbRating?.let { "IMDb $it" }).joinToString("  "),
                color = Color(0xFFE7E1FF),
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun TvShelfRow(
    shelf: TvShelf,
    titleHeight: Dp,
    isFocused: Boolean,
    firstPoster: FocusRequester?,
    onFocused: (CatalogItem) -> Unit,
    onEndReached: () -> Unit,
    onOpen: (CatalogItem) -> Unit,
) {
    val first = firstPoster ?: remember { FocusRequester() }
    val brightness by animateFloatAsState(if (isFocused) 1f else 0.5f, label = "tvRowBrightness")
    Column(modifier = Modifier.graphicsLayer { alpha = brightness }) {
        Box(modifier = Modifier.height(titleHeight), contentAlignment = Alignment.TopStart) {
            if (shelf.title != null) {
                Text(
                    text = shelf.title,
                    color = TextPrimary,
                    fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.padding(start = TvContentStart),
                )
            }
        }
        if (shelf.items.isEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(PosterGap),
                modifier = Modifier.padding(start = TvContentStart),
            ) {
                repeat(5) { index ->
                    Box(
                        // Something to hold the focus while it loads, or the menu would take it and open.
                        (if (index == 0) Modifier.focusRequester(first).focusable() else Modifier)
                            .size(PosterWidth, PosterHeight)
                            .clip(PosterShape)
                            .background(GlassSurface),
                    )
                }
            }
            return@Column
        }
        LazyRow(
            modifier = Modifier.focusRestorer(first),
            // Lets the last poster also reach the place of the one in focus.
            contentPadding = PaddingValues(start = TvContentStart, end = 860.dp),
            horizontalArrangement = Arrangement.spacedBy(PosterGap),
        ) {
            itemsIndexed(shelf.items, key = { _, item -> "${item.type}-${item.id}" }) { index, item ->
                TvPoster(
                    item = item,
                    modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                    onFocused = {
                        onFocused(item)
                        if (index >= shelf.items.size - 8) onEndReached()
                    },
                    onClick = { onOpen(item) },
                )
            }
            if (shelf.onSeeAll != null) {
                item(key = "see-all") {
                    Box(
                        modifier = Modifier
                            .size(PosterWidth, PosterHeight)
                            .clip(PosterShape)
                            .background(GlassSurface)
                            .tvFocusMemory()
                            .clickable(onClick = shelf.onSeeAll),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(text = "See all", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
private fun TvPoster(
    item: CatalogItem,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (isFocused) 1.13f else 1f, label = "tvPosterScale")
    Box(
        modifier = modifier
            .zIndex(if (isFocused) 1f else 0f)
            .tvFocusMemory()
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            // Scaled inside the focus target, so that the row does not move with the scale.
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .size(PosterWidth, PosterHeight)
            .clip(PosterShape)
            .background(CardFallback),
    ) {
        TvPosterPicture(item, watchedAlignment = Alignment.TopEnd)
    }
}

@Composable
private fun BoxScope.TvPosterPicture(item: CatalogItem, watchedAlignment: Alignment) {
    Text(
        text = item.name,
        color = MutedText,
        fontSize = 13.sp,
        modifier = Modifier.align(Alignment.Center).padding(8.dp),
    )
    AsyncImage(
        model = ImageRequest.Builder(LocalContext.current).data(item.poster).size(300, 440).crossfade(true).build(),
        contentDescription = item.name,
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
    )
    if (item.progress != null && item.progress > 0f) {
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(6.dp)
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0x99000000)),
        ) {
            Box(Modifier.fillMaxWidth(item.progress.coerceIn(0f, 1f)).height(4.dp).background(Color.White))
        }
    } else if (item.watched) {
        Icon(
            imageVector = Icons.Outlined.Check,
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier
                .align(watchedAlignment)
                .padding(6.dp)
                .size(18.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(AccentPurple)
                .padding(3.dp),
        )
    }
}

/** The posters in several rows, without the description of the film in focus. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvGridScreen(
    items: List<CatalogItem>,
    isLoading: Boolean,
    emptyText: String,
    contentFocus: FocusRequester,
    onOpen: (CatalogItem) -> Unit,
    onEndReached: () -> Unit,
    filters: (@Composable () -> Unit)?,
    onShowRows: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val firstPoster = remember { FocusRequester() }
    val filtersFocus = remember { FocusRequester() }
    var isInGrid by remember { mutableStateOf(false) }
    var hasTakenFocus by remember { mutableStateOf(false) }
    LaunchedEffect(items.isNotEmpty()) {
        if (items.isNotEmpty() && !hasTakenFocus) {
            delay(200)
            requestTvFocus(firstPoster)
            hasTakenFocus = true
        }
    }
    val density = LocalDensity.current
    // The row before the one in focus stays partly in sight.
    val spec = remember(density) { pinnedAt(with(density) { 170.dp.toPx() }) }
    BackHandler(enabled = isInGrid) { filtersFocus.tryFocus() }
    Column(
        modifier = modifier
            .fillMaxSize()
            // The poster in focus is a little wider than its column.
            .padding(start = TvRailWidth - 8.dp)
            .focusRequester(contentFocus)
            .focusRestorer(if (items.isEmpty()) filtersFocus else firstPoster),
    ) {
        TvFilterBar(
            filters = filters ?: {},
            isGrid = true,
            onToggleGrid = onShowRows,
            // Aligned with the first column.
            filtersOffset = 11.8.dp - (TvContentStart - 7.dp),
            modifier = Modifier
                .padding(top = 12.dp, bottom = 12.dp)
                .focusRequester(filtersFocus)
                .focusGroup(),
        )
        if (items.isEmpty()) {
            Box(modifier = Modifier.padding(start = 12.dp, top = 24.dp)) {
                if (isLoading) TvLoading() else Text(text = emptyText, color = MutedText, fontSize = 15.sp)
            }
        }
        CompositionLocalProvider(LocalBringIntoViewSpec provides spec) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(7),
                contentPadding = PaddingValues(start = 11.8.dp, end = 11.8.dp, top = 12.dp, bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(17.5.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.fillMaxSize().onFocusChanged { isInGrid = it.hasFocus },
            ) {
                gridItemsIndexed(items, key = { _, item -> "${item.type}-${item.id}" }) { index, item ->
                    TvGridPoster(
                        item = item,
                        modifier = if (index == 0) Modifier.focusRequester(firstPoster) else Modifier,
                        onFocused = { if (index >= items.size - 21) onEndReached() },
                        onClick = { onOpen(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TvGridPoster(item: CatalogItem, onFocused: () -> Unit, onClick: () -> Unit, modifier: Modifier = Modifier) {
    var isFocused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (isFocused) 1.08f else 1f, label = "tvGridScale")
    Box(
        modifier = modifier
            .zIndex(if (isFocused) 1f else 0f)
            .tvFocusMemory()
            .onFocusChanged {
                isFocused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .fillMaxWidth()
            .aspectRatio(2f / 3f)
            .clip(PosterShape)
            .background(CardFallback)
            .drawWithContent {
                drawContent()
                if (isFocused) {
                    val stroke = 3.dp.toPx()
                    drawRoundRect(
                        color = TextPrimary,
                        topLeft = Offset(stroke / 2, stroke / 2),
                        size = Size(size.width - stroke, size.height - stroke),
                        cornerRadius = CornerRadius(9.dp.toPx()),
                        style = Stroke(stroke),
                    )
                }
            },
    ) {
        TvPosterPicture(item, watchedAlignment = Alignment.TopStart)
    }
}

/** The [filters] with the button, at the right, that changes between rows and a grid. */
@Composable
private fun TvFilterBar(
    filters: @Composable () -> Unit,
    isGrid: Boolean,
    onToggleGrid: (() -> Unit)?,
    modifier: Modifier = Modifier,
    filtersOffset: Dp = 0.dp,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.fillMaxWidth()) {
        Box(modifier = Modifier.weight(1f).offset(x = filtersOffset)) { filters() }
        if (onToggleGrid != null) {
            var isFocused by remember { mutableStateOf(false) }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .padding(end = 11.8.dp)
                    .size(42.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (isFocused) TextPrimary else GlassSurface)
                    .tvFocusMemory()
                    .onFocusChanged { isFocused = it.isFocused }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onToggleGrid,
                    ),
            ) {
                Icon(
                    imageVector = if (isGrid) Icons.AutoMirrored.Outlined.ViewList else Icons.Outlined.GridView,
                    contentDescription = if (isGrid) "Show rows" else "Show grid",
                    tint = if (isFocused) DialogSurface else TextPrimary,
                    modifier = Modifier.size(if (isGrid) 21.dp else 17.dp),
                )
            }
        }
    }
}

/** Whether a section shows its posters in a grid. It is remembered on this television. */
@Composable
private fun rememberTvGridChoice(section: String): MutableState<Boolean> {
    val context = LocalContext.current
    val preferences = remember(context) { context.getSharedPreferences("tv_interface", Context.MODE_PRIVATE) }
    return remember(section) {
        val key = "grid_$section"
        val state = mutableStateOf(preferences.getBoolean(key, false))
        object : MutableState<Boolean> by state {
            override var value: Boolean
                get() = state.value
                set(value) {
                    state.value = value
                    preferences.edit().putBoolean(key, value).apply()
                }
        }
    }
}

/** Picture and description of the film in focus, at the top of the screen. */
@Composable
private fun TvPreview(item: CatalogItem?, showsDescription: Boolean) {
    var shown by remember { mutableStateOf(item) }
    LaunchedEffect(item) {
        if (item == null) return@LaunchedEffect
        // Moving fast along a row does not load a picture for every film on the way.
        if (shown != null && shown?.id != item.id) delay(180)
        shown = item
        shown = TvMetaSource.complete(item)
    }
    val film = shown ?: return
    Box(modifier = Modifier.fillMaxSize()) {
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current)
                .data(film.background)
                .size(960, 540)
                .crossfade(300)
                .build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .fillMaxWidth(0.66f)
                .height(376.dp)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    drawRect(
                        Brush.horizontalGradient(0f to Color.Transparent, 0.5f to Color.Black.copy(alpha = 0.8f), 1f to Color.Black),
                        blendMode = BlendMode.DstIn,
                    )
                    drawRect(
                        Brush.verticalGradient(0f to Color.Black, 0.55f to Color.Black, 1f to Color.Transparent),
                        blendMode = BlendMode.DstIn,
                    )
                },
        )
        if (showsDescription) Column(
            modifier = Modifier
                .padding(start = TvContentStart - 2.dp, top = 34.dp)
                .widthIn(max = 420.dp),
        ) {
            Text(
                text = film.name,
                color = TextPrimary,
                fontSize = 36.sp,
                lineHeight = 48.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TvMetaLine(film)
            Text(
                text = film.description.orEmpty(),
                color = TextPrimary,
                fontSize = 15.sp,
                lineHeight = 19.sp,
                minLines = 3,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.dp),
            )
            if (film.cast.isNotEmpty()) {
                Text(
                    text = film.cast.take(3).joinToString(", "),
                    color = MutedText,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 18.dp),
                )
            }
        }
    }
}

@Composable
private fun TvMetaLine(film: CatalogItem) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(top = 8.dp).height(18.dp),
    ) {
        val rating = film.imdbRating?.takeIf { it.isNotBlank() }
        val facts = listOfNotNull(film.runtime, film.releaseInfo?.takeIf { it != "Episode" }, film.genres.firstOrNull())
            .filter { it.isNotBlank() }
        facts.forEachIndexed { index, fact ->
            if (index > 0) Text(text = "•", color = MutedText, fontSize = 10.sp)
            Text(text = fact, color = TextPrimary, fontSize = 13.sp, maxLines = 1)
        }
        if (rating != null) {
            if (facts.isNotEmpty()) Text(text = "•", color = MutedText, fontSize = 10.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(text = rating, color = TextPrimary, fontSize = 13.sp)
                Text(
                    text = "IMDb",
                    color = Color.Black,
                    fontSize = 8.sp,
                    lineHeight = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(2.dp))
                        .background(Color(0xFFF5C518))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                )
            }
        }
    }
}

/** A button that opens its [options] in the middle of the screen. */
@Composable
internal fun TvFilter(title: String, label: String, options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    var isFocused by remember { mutableStateOf(false) }
    val color = if (isFocused) DialogSurface else TextPrimary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .height(41.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(if (isFocused) TextPrimary else GlassSurface)
            .tvFocusMemory()
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { isOpen = true }
            .padding(start = 13.dp, end = 17.dp),
    ) {
        Icon(Icons.Outlined.MoreVert, contentDescription = null, tint = color, modifier = Modifier.size(17.dp))
        Text(text = label, color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
    if (isOpen) {
        Dialog(onDismissRequest = { isOpen = false }) {
            Column(
                modifier = Modifier
                    .width(338.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(DialogSurface)
                    .padding(26.dp),
            ) {
                Text(text = title, color = TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                LazyColumn(
                    state = rememberLazyListState(maxOf(selectedIndex - 2, 0)),
                    modifier = Modifier.padding(top = 16.dp).heightIn(max = 400.dp),
                ) {
                    itemsIndexed(options) { index, option ->
                        TvOption(option, isSelected = index == selectedIndex, takesFocus = index == maxOf(selectedIndex, 0)) {
                            isOpen = false
                            if (index != selectedIndex) onSelect(index)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvOption(text: String, isSelected: Boolean, takesFocus: Boolean, onClick: () -> Unit) {
    var isFocused by remember { mutableStateOf(false) }
    val color = if (isFocused) DialogSurface else TextPrimary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .tvInitialFocus(ready = takesFocus)
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (isFocused) TextPrimary else Color.Transparent)
            .onFocusChanged { isFocused = it.isFocused }
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 17.dp),
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isSelected) Icon(Icons.Outlined.Check, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun TvFilterRow(content: @Composable () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(start = TvContentStart - 7.dp).focusRestorer(),
    ) { content() }
}

@Composable
internal fun TvDiscoverFilters(discover: CatalogWithFilters?, onSelect: (ResourceRequest) -> Unit) {
    val selectable = discover?.selectable ?: return
    TvFilterRow {
        if (selectable.types.isNotEmpty()) {
            val options = selectable.types.map { typeLabel(it.type) }
            val selected = selectable.types.indexOfFirst { it.selected }
            TvFilter("Type", options.getOrElse(selected) { "Type" }, options, selected) { onSelect(selectable.types[it].request) }
        }
        if (selectable.catalogs.isNotEmpty()) {
            val options = selectable.catalogs.map { it.name }
            val selected = selectable.catalogs.indexOfFirst { it.selected }
            TvFilter("Catalog", options.getOrElse(selected) { "Catalog" }, options, selected) { onSelect(selectable.catalogs[it].request) }
        }
        selectable.extra.filter { it.options.isNotEmpty() }.forEach { extra ->
            val options = extra.options.map { it.value ?: "All ${extra.name}s" }
            val selected = extra.options.indexOfFirst { it.selected }
            TvFilter(extra.name.replaceFirstChar { it.uppercase() }, options.getOrElse(selected) { "All ${extra.name}s" }, options, selected) {
                onSelect(extra.options[it].request)
            }
        }
    }
}

@Composable
internal fun TvLibraryFilters(library: LibraryWithFilters?, onSelect: (LibraryWithFilters.LibraryRequest) -> Unit) {
    val selectable = library?.selectable ?: return
    TvFilterRow {
        if (selectable.types.isNotEmpty()) {
            val options = selectable.types.map { typeLabel(it.type) }
            val selected = selectable.types.indexOfFirst { it.selected }
            TvFilter("Type", options.getOrElse(selected) { "All Types" }, options, selected) { onSelect(selectable.types[it].request) }
        }
        if (selectable.sorts.isNotEmpty()) {
            val options = selectable.sorts.map { librarySortLabel(it.sort) }
            val selected = selectable.sorts.indexOfFirst { it.selected }
            TvFilter("Sort", options.getOrElse(selected) { "Sort" }, options, selected) { onSelect(selectable.sorts[it].request) }
        }
    }
}

@Composable
internal fun TvLoading(modifier: Modifier = Modifier) {
    CircularProgressIndicator(color = AccentPurple, modifier = modifier.size(28.dp))
}
