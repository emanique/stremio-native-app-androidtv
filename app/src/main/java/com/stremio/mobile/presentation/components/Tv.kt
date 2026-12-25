package com.stremio.mobile.presentation.components

import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.Icons
import com.stremio.mobile.core.theme.overlayTint
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.zIndex
import androidx.compose.animation.core.animateFloatAsState
import com.stremio.mobile.core.isTelevision
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.border
import androidx.compose.foundation.Indication
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stremio.mobile.core.theme.AccentPurple
import com.stremio.mobile.core.theme.AppThemes
import com.stremio.mobile.core.theme.DialogSurface
import com.stremio.mobile.core.theme.MutedText
import com.stremio.mobile.core.theme.TextPrimary
import com.stremio.mobile.presentation.navigation.AppView
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** True on a television, where the app is used with a remote control instead of touch. */
val LocalIsTv = staticCompositionLocalOf { false }

/** Focus target of the main button in the player, focused when its controls appear. */
val LocalTvPlayRequester = staticCompositionLocalOf<FocusRequester?> { null }

/** Width of the closed menu. The narrow one is for phones with the television style. */
val TvRailWidth: Dp
    @Composable get() = if (LocalConfiguration.current.screenWidthDp >= 600) 108.dp else 64.dp

/** Makes the focused element visible from the sofa. Changes nothing on phones, unless [forced]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TvEnvironment(forced: Boolean = false, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val isTv = forced || remember(context) { context.isTelevision() }
    if (!isTv) {
        content()
        return
    }
    val focusColor = if (AppThemes.current.isLight) AccentPurple else Color.White
    CompositionLocalProvider(
        LocalIsTv provides true,
        LocalIndication provides TvFocusIndication(isPill = false),
        LocalRippleConfiguration provides RippleConfiguration(
            color = focusColor,
            rippleAlpha = RippleAlpha(
                draggedAlpha = 0.3f,
                focusedAlpha = 0.38f,
                hoveredAlpha = 0.2f,
                pressedAlpha = 0.45f,
            ),
        ),
        content = content,
    )
}

/** Draws a ring over the focused element. */
private data class TvFocusIndication(
    private val isPill: Boolean,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        RingNode(interactionSource, isPill)

    private class RingNode(
        private val interactionSource: InteractionSource,
        private val isPill: Boolean,
    ) : Modifier.Node(), DrawModifierNode {
        private var focused = false
        private var pressed = false

        override fun onAttach() {
            coroutineScope.launch {
                interactionSource.interactions.collect { interaction ->
                    when (interaction) {
                        is FocusInteraction.Focus -> focused = true
                        is FocusInteraction.Unfocus -> focused = false
                        is PressInteraction.Press -> pressed = true
                        is PressInteraction.Release, is PressInteraction.Cancel -> pressed = false
                    }
                    invalidateDraw()
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            if (!focused && !pressed) return
            // Read here so that changing the theme keeps the ring of the element in focus.
            val color = if (AppThemes.current.isLight) AccentPurple else Color.White
            val stroke = 3.dp.toPx()
            val halfHeight = size.minDimension / 2
            val radius = CornerRadius(if (isPill) halfHeight else minOf(16.dp.toPx(), halfHeight))
            drawRoundRect(color.copy(alpha = if (pressed) 0.28f else 0.14f), cornerRadius = radius)
            // A dark line inside keeps the ring visible over light pictures and buttons.
            drawRoundRect(
                color = Color.Black.copy(alpha = 0.7f),
                topLeft = Offset(stroke * 1.5f, stroke * 1.5f),
                size = Size(size.width - stroke * 3, size.height - stroke * 3),
                cornerRadius = radius,
                style = Stroke(stroke),
            )
            drawRoundRect(
                color = color,
                topLeft = Offset(stroke / 2, stroke / 2),
                size = Size(size.width - stroke, size.height - stroke),
                cornerRadius = radius,
                style = Stroke(stroke),
            )
        }
    }
}

/** The usual indication of a phone control, or the focus ring of a round one on a television. */
@Composable
fun tvIndicationOr(phoneIndication: Indication?): Indication? =
    if (LocalIsTv.current) TvFocusIndication(isPill = true) else phoneIndication

/** The element takes the focus once it is [ready], as the most likely choice of its screen. */
@Composable
fun Modifier.tvInitialFocus(ready: Boolean): Modifier {
    if (!LocalIsTv.current) return this
    val requester = remember { FocusRequester() }
    LaunchedEffect(ready) {
        if (ready) {
            delay(200)
            requester.tryFocus()
        }
    }
    return focusRequester(requester)
}

/** The element is not reached by the remote control, for example what the Back key already does. */
@Composable
fun Modifier.tvSkipFocus(): Modifier =
    if (LocalIsTv.current) focusProperties { canFocus = false } else this

private class TvLayerFocus {
    var last: FocusRequester? = null
}

private val LocalTvLayerFocus = compositionLocalOf<TvLayerFocus?> { null }

internal fun FocusRequester.tryFocus(): Boolean = runCatching { requestFocus() }.getOrDefault(false)

/** Focuses the first target that accepts it, waiting for it to be on screen. */
suspend fun requestTvFocus(vararg requesters: FocusRequester?) {
    repeat(10) {
        if (requesters.any { it?.tryFocus() == true }) return
        delay(60)
    }
}

/**
 * One of the screens stacked in the app. On a television only the [active] one holds the focus,
 * always has some element focused, and goes back to the last one used when it returns to the top.
 */
@Composable
fun TvFocusLayer(active: Boolean, content: @Composable () -> Unit) {
    if (!LocalIsTv.current) {
        content()
        return
    }
    val requester = remember { FocusRequester() }
    val layerFocus = remember { TvLayerFocus() }
    var hasFocus by remember { mutableStateOf(false) }
    // Android focuses the first element when the screen above closes, so the choice is kept apart.
    var lastBeforeLeaving by remember { mutableStateOf<FocusRequester?>(null) }
    LaunchedEffect(active) {
        if (!active) {
            lastBeforeLeaving = layerFocus.last
        } else if (lastBeforeLeaving != null) {
            delay(150)
            lastBeforeLeaving?.tryFocus()
            lastBeforeLeaving = null
        }
    }
    val view = LocalView.current
    // When the player closes, its video view takes the Android focus with it and no key arrives.
    LaunchedEffect(active) {
        while (active) {
            if (!view.hasFocus()) {
                view.requestFocus()
                layerFocus.last?.tryFocus()
            }
            delay(200)
        }
    }
    LaunchedEffect(active, hasFocus) {
        while (active && !hasFocus) {
            delay(120)
            if (layerFocus.last?.tryFocus() != true) {
                layerFocus.last = null
                requester.tryFocus()
            }
        }
    }
    CompositionLocalProvider(LocalTvLayerFocus provides layerFocus) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onFocusChanged { hasFocus = it.hasFocus }
                .focusRequester(requester)
                .focusProperties {
                    onEnter = { if (!active) cancelFocusChange() }
                    onExit = { if (active) cancelFocusChange() }
                }
                .focusGroup(),
        ) {
            content()
        }
    }
}

/** Outlines a filled button while it has the focus, where a change of its colour is not enough. */
@Composable
fun Modifier.tvFocusOutline(): Modifier {
    if (!LocalIsTv.current) return this
    var focused by remember { mutableStateOf(false) }
    return onFocusChanged { focused = it.isFocused }.border(
        width = 3.dp,
        color = if (focused) TextPrimary else Color.Transparent,
        shape = RoundedCornerShape(percent = 50),
    )
}

/** A picture grows a little while it has the focus. */
@Composable
fun Modifier.tvFocusScale(): Modifier {
    if (!LocalIsTv.current) return this
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, label = "tvFocusScale")
    return onFocusChanged { focused = it.isFocused }
        .zIndex(if (focused) 1f else 0f)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
}

/** The [TvFocusLayer] comes back to this element if it was the last one focused. */
@Composable
fun Modifier.tvFocusMemory(): Modifier {
    val layerFocus = LocalTvLayerFocus.current ?: return this
    val requester = remember { FocusRequester() }
    return focusRequester(requester).onFocusChanged { if (it.isFocused) layerFocus.last = requester }
}

/**
 * Sliders take the four arrows of the remote control, so the focus could never leave them. Up and
 * down leave the slider; left and right can be given another step.
 */
@Composable
fun Modifier.tvSliderKeys(onLeft: (() -> Unit)? = null, onRight: (() -> Unit)? = null): Modifier {
    if (!LocalIsTv.current) return this
    val focusManager = LocalFocusManager.current
    var focused by remember { mutableStateOf(false) }
    val ring = Modifier.border(
        width = 3.dp,
        color = if (focused) Color.White else Color.Transparent,
        shape = RoundedCornerShape(percent = 50),
    )
    return onFocusChanged { focused = it.hasFocus }.then(ring).onPreviewKeyEvent { event ->
        val action: (() -> Unit)? = when (event.key) {
            Key.DirectionUp -> ({ focusManager.moveFocus(FocusDirection.Up) })
            Key.DirectionDown -> ({ focusManager.moveFocus(FocusDirection.Down) })
            Key.DirectionLeft -> onLeft
            Key.DirectionRight -> onRight
            else -> null
        }
        if (action != null && event.type == KeyEventType.KeyDown) action()
        action != null
    }
}

/**
 * With the arrows a text field only moves its cursor, so the focus could never leave it sideways.
 * On a television the on-screen keyboard has its own arrows for the cursor.
 */
@Composable
fun Modifier.tvTextFieldKeys(): Modifier {
    if (!LocalIsTv.current) return this
    val focusManager = LocalFocusManager.current
    return onPreviewKeyEvent { event ->
        val direction = when (event.key) {
            Key.DirectionUp -> FocusDirection.Up
            Key.DirectionDown -> FocusDirection.Down
            Key.DirectionLeft -> FocusDirection.Left
            Key.DirectionRight -> FocusDirection.Right
            else -> null
        }
        if (direction != null && event.type == KeyEventType.KeyDown) focusManager.moveFocus(direction)
        direction != null
    }
}

/** For a clickable row with a button inside: right goes to the button and left comes back to the row. */
@Composable
fun Modifier.tvInnerButtonKeys(): Modifier {
    if (!LocalIsTv.current) return this
    val focusManager = LocalFocusManager.current
    var isRowFocused by remember { mutableStateOf(false) }
    return onFocusChanged { isRowFocused = it.isFocused }.onPreviewKeyEvent { event ->
        when {
            event.type != KeyEventType.KeyDown -> false
            isRowFocused && event.key == Key.DirectionRight -> focusManager.moveFocus(FocusDirection.Enter)
            !isRowFocused && event.key == Key.DirectionLeft -> focusManager.moveFocus(FocusDirection.Exit)
            else -> false
        }
    }
}

/** Up and down scroll the list where it has nothing else to focus, for example in a page of figures. */
@Composable
fun Modifier.tvScrollKeys(listState: LazyListState): Modifier {
    if (!LocalIsTv.current) return this
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val step = with(LocalDensity.current) { 220.dp.toPx() }
    return focusProperties {
        onExit = {
            val isVertical = requestedFocusDirection == FocusDirection.Up || requestedFocusDirection == FocusDirection.Down
            if (isVertical) cancelFocusChange()
        }
    }.onPreviewKeyEvent { event ->
        val isDown = event.key == Key.DirectionDown
        if (event.type != KeyEventType.KeyDown || (!isDown && event.key != Key.DirectionUp)) {
            false
        } else {
            if (!focusManager.moveFocus(if (isDown) FocusDirection.Down else FocusDirection.Up)) {
                scope.launch { listState.animateScrollBy(if (isDown) step else -step) }
            }
            true
        }
    }.focusGroup()
}

/** Entries of the menu of a television, in the order of the Stremio app for Android TV. */
enum class TvMenuEntry(val label: String, val icon: ImageVector, val view: AppView?) {
    Search("Search", Icons.Outlined.Search, null),
    Home("Home", Icons.Outlined.Home, AppView.Home),
    Discover("Discover", Icons.Outlined.Explore, AppView.Discover),
    Library("Library", Icons.Outlined.VideoLibrary, AppView.Library),
    Calendar("Calendar", Icons.Outlined.CalendarMonth, null),
    Addons("Addons", Icons.Outlined.Extension, null),
    Settings("Settings", Icons.Outlined.Settings, AppView.Settings),
    Profile("Profile", Icons.Outlined.AccountCircle, null),
}

/**
 * Sections of the app at the left of the screen, where the remote control reaches them from any row.
 * Only the icons are shown until the menu has the focus; it then opens over the screen, with the names.
 * The details belong to no section, so there [selected] is null and the focus enters at Home.
 */
@Composable
fun TvNavigationRail(
    selected: TvMenuEntry?,
    content: FocusRequester?,
    entryFocus: FocusRequester = remember { FocusRequester() },
    profileName: String? = null,
    profileImage: String? = null,
    onFocusChanged: (Boolean) -> Unit = {},
    onSelect: (TvMenuEntry) -> Unit,
) {
    var isOpen by remember { mutableStateOf(false) }
    val width by animateDpAsState(if (isOpen) 218.dp else TvRailWidth, label = "tvMenuWidth")
    val shade by animateFloatAsState(if (isOpen) 0.5f else 0f, label = "tvMenuShade")
    val isTall = LocalConfiguration.current.screenHeightDp >= 500
    val entryHeight = if (isTall) 53.dp else 40.dp
    val panel = AppThemes.current.background

    @Composable
    fun Entry(entry: TvMenuEntry) {
        var isFocused by remember { mutableStateOf(false) }
        val color = when {
            isFocused -> panel
            entry == selected -> AccentPurple
            else -> TextPrimary
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .then(if (entry == (selected ?: TvMenuEntry.Home)) Modifier.focusRequester(entryFocus) else Modifier)
                .fillMaxWidth()
                .height(entryHeight)
                .clip(RoundedCornerShape(10.dp))
                .background(if (isFocused) TextPrimary else Color.Transparent)
                .onFocusChanged { isFocused = it.isFocused }
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onSelect(entry) }
                .padding(start = if (isTall) 15.dp else 9.dp),
        ) {
            if (entry == TvMenuEntry.Profile && profileImage != null) {
                AsyncImage(
                    model = profileImage,
                    contentDescription = entry.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(26.dp).clip(CircleShape),
                )
            } else {
                Icon(imageVector = entry.icon, contentDescription = entry.label, tint = color, modifier = Modifier.size(26.dp))
            }
            if (isOpen) {
                Text(
                    text = if (entry == TvMenuEntry.Profile) profileName ?: entry.label else entry.label,
                    color = color,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().drawBehind { drawRect(panel.copy(alpha = shade)) }) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .width(width)
                .background(if (isOpen) panel else Color.Transparent)
                .onFocusChanged {
                    isOpen = it.hasFocus
                    onFocusChanged(it.hasFocus)
                }
                .focusProperties {
                    onEnter = { entryFocus.tryFocus() }
                    onExit = {
                        if (requestedFocusDirection == FocusDirection.Right) content?.tryFocus()
                    }
                }
                .focusGroup()
                .padding(
                    start = if (isTall) 22.dp else 10.dp,
                    end = if (isTall) 20.dp else 10.dp,
                    top = if (isTall) 23.dp else 14.dp,
                    bottom = 12.dp,
                ),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(start = if (isTall) 7.dp else 1.dp),
            ) {
                StremioMark(modifier = Modifier.size(42.dp))
                if (isOpen) {
                    StremioName(fontSize = 14.sp)
                }
            }
            Spacer(Modifier.height(if (isTall) 34.dp else 10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(if (isTall) 11.dp else 2.dp)) {
                TvMenuEntry.entries.filter { it != TvMenuEntry.Profile }.forEach { Entry(it) }
            }
            Spacer(Modifier.weight(1f))
            Entry(TvMenuEntry.Profile)
        }
    }
}
