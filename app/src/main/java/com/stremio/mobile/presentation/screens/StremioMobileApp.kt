package com.stremio.mobile.presentation.screens

import com.stremio.mobile.presentation.components.TvMenuEntry
import com.stremio.mobile.presentation.components.tryFocus
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.runtime.key
import com.stremio.mobile.data.model.GlobalUiStyle
import kotlinx.coroutines.delay
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.lazy.rememberLazyListState
import android.content.Context
import android.app.Activity
import androidx.compose.ui.platform.LocalContext
import com.stremio.mobile.server.formatServerErrorMessage
import com.stremio.mobile.server.StreamingServerState
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.Shadow
import com.stremio.mobile.presentation.components.LocalGlobalUiTheme
import com.stremio.mobile.presentation.components.GlobalUiTheme
import com.stremio.mobile.presentation.components.LocalGlassAlpha
import com.stremio.mobile.core.theme.*
import com.stremio.mobile.data.model.CatalogItem
import com.stremio.mobile.data.model.LiquidGlassTuning
import com.stremio.mobile.presentation.components.*
import com.stremio.mobile.presentation.navigation.AppView
import com.stremio.mobile.presentation.navigation.toAppView
import com.stremio.mobile.presentation.navigation.toSection
import com.stremio.mobile.presentation.state.MainSection
import com.stremio.mobile.presentation.viewmodel.MainViewModel
import com.stremio.mobile.update.UpdateInfo
import com.stremio.mobile.update.UpdateState
import java.io.File
import kotlin.math.roundToInt

/** Screens stacked in the app, only one of them in use at a time. */
private enum class AppLayer { Main, Search, Details, AddonDetails, Streams, ProfilePicker, Player }

@Composable
fun StremioMobileApp(viewModel: MainViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val streamsState by viewModel.streamsState.collectAsStateWithLifecycle()
    val serverSelection by viewModel.serverSelection.collectAsStateWithLifecycle()
    val accountProfiles by viewModel.accountProfiles.collectAsStateWithLifecycle()
    val accountProfilesActions = remember(viewModel) {
        AccountProfilesActions(
            onLoad = viewModel::loadAccountProfiles,
            onOpenPicker = viewModel::openProfilePicker,
            onSwitch = viewModel::switchAccountProfile,
            onSave = viewModel::saveAccountProfile,
            onDelete = viewModel::deleteAccountProfile,
        )
    }
    val isPlayerOpen by viewModel.isPlayerOpen.collectAsStateWithLifecycle()
    val isProfilePickerOpen by viewModel.isProfilePickerOpen.collectAsStateWithLifecycle()
    var isManageProfilesRequested by remember { mutableStateOf(false) }
    val rootGlobalTheme = remember(
        state.globalUiStyle,
        state.glassEffectsMode,
        state.globalGlassAlpha,
        state.glassHapticsEnabled,
        state.hapticsIntensity,
        state.liquidGlassTuning,
        state.adaptiveGlassContrast,
    ) {
        GlobalUiTheme(
            style = state.globalUiStyle,
            glassEffectsMode = state.glassEffectsMode,
            glassAlpha = state.globalGlassAlpha,
            hapticsEnabled = state.glassHapticsEnabled,
            hapticsIntensity = state.hapticsIntensity,
            liquidGlassTuning = state.liquidGlassTuning,
            adaptiveGlassContrast = state.adaptiveGlassContrast,
        )
    }

    StremioMobileTheme(appFont = state.selectedFont) {
        CompositionLocalProvider(
            LocalGlobalUiTheme provides rootGlobalTheme,
            LocalGlassAlpha provides state.globalGlassAlpha,
        ) {
            TvEnvironment(forced = state.globalUiStyle == GlobalUiStyle.TV) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(StremioBackgroundBrush),
            ) {
            val isTvLayout = isTvLayout()
            var tvMenuRequest by remember { mutableStateOf<TvMenuEntry?>(null) }
            val tvDetailsFocus = remember { FocusRequester() }
            val tvSearchFocus = remember { FocusRequester() }
            val tvSearchMenuFocus = remember { FocusRequester() }
            var isTvSearchMenuOpen by remember { mutableStateOf(false) }
            val currentProfile = accountProfiles.profiles.firstOrNull { it.isCurrent }
            val openItem: (CatalogItem) -> Unit = if (isTvLayout) viewModel::openTvDetails else viewModel::openDetails
            val topLayer = when {
                isPlayerOpen -> AppLayer.Player
                isProfilePickerOpen -> AppLayer.ProfilePicker
                streamsState.isOpen -> AppLayer.Streams
                state.selectedAddonDetails != null -> AppLayer.AddonDetails
                state.selectedDetails != null -> AppLayer.Details
                state.account.isAuthenticated && state.isSearchOpen -> AppLayer.Search
                else -> AppLayer.Main
            }
            TvFocusLayer(active = topLayer == AppLayer.Main) {
            if (state.account.isAuthenticated) {
                BoardScreen(
                    tvMenuRequest = tvMenuRequest,
                    onTvMenuRequestHandled = { tvMenuRequest = null },
                    isProfilePickerOpen = isProfilePickerOpen,
                    isManageProfilesRequested = isManageProfilesRequested,
                    onManageProfilesHandled = { isManageProfilesRequested = false },
                    state = state,
                    onRefresh = viewModel::refreshCatalogs,
                    onOpenSearch = viewModel::openSearch,
                    onSelectSection = viewModel::selectSection,
                    onOpenDetails = openItem,
                    onCloseDetails = viewModel::closeDetails,
                    onToggleLibrary = viewModel::toggleLibrary,
                    onOpenContinueWatching = if (isTvLayout) viewModel::openTvDetails else viewModel::openContinueWatching,
                    onOpenStreams = viewModel::openStreams,
                    onStartServer = viewModel::startServer,
                    onStopServer = viewModel::stopServer,
                    onCheckServer = viewModel::checkServerWorking,
                    onLogout = viewModel::logout,
                    onCloseDiscoverCatalog = viewModel::closeDiscoverCatalog,
                    onLoadMoreDiscover = viewModel::loadMoreDiscover,
                    onOpenDiscoverCatalog = viewModel::openDiscoverCatalog,
                    onShelfVisible = viewModel::onShelfVisible,
                    onSelectLibraryFilter = viewModel::selectLibraryFilter,
                    onSelectDiscoverFilter = viewModel::selectDiscoverFilter,
                    onUpdateProfileSettings = viewModel::updateProfileSettings,
                    onUpdateServerSettings = viewModel::updateStreamingServerSettings,
                    serverSelection = serverSelection,
                    onUseServer = viewModel::useServer,
                    onAddServer = viewModel::addServer,
                    onRemoveServer = viewModel::removeServer,
                    onServerSettingsChanged = viewModel::reloadServerSettings,
                    accountProfiles = accountProfiles,
                    accountProfilesActions = accountProfilesActions,
                    onAuthenticateTrakt = viewModel::authenticateTrakt,
                    onLogoutTrakt = viewModel::logoutTrakt,
                    onInstallTraktAddon = viewModel::installTraktAddon,
                    onSetAutoStartOnBoot = viewModel::setAutoStartOnBoot,
                    onSetServerInForeground = viewModel::setServerInForeground,
                    onSetMobileDataWarning = viewModel::setMobileDataWarning,
                    onSetKeepScreenOn = viewModel::setKeepScreenOn,
                    onSetSeedingEnabled = viewModel::setSeedingEnabled,
                    onSelectAddonsFilter = viewModel::selectAddonsFilter,
                    onOpenAddonDetails = viewModel::openAddonDetails,
                    onInstallAddon = viewModel::installAddon,
                    onUninstallAddon = viewModel::uninstallAddon,
                    onInstallAddonByUrl = viewModel::installAddonByUrl,
                    onSetMinSeedsThreshold = viewModel::setMinSeedsThreshold,
                    onSetMinDownloadSpeedBps = viewModel::setMinDownloadSpeedBps,
                    onSetPreferredQuality = viewModel::setPreferredQuality,
                    onSetGlobalUiStyle = viewModel::setGlobalUiStyle,
                    onSetPlayerUiStyle = viewModel::setPlayerUiStyle,
                    onSetGlassEffectsMode = viewModel::setGlassEffectsMode,
                    onSetAutoSwitchOnDeadStream = viewModel::setAutoSwitchOnDeadStream,
                    onSetGlobalGlassAlpha = viewModel::setGlobalGlassAlpha,
                    onSetAdaptiveGlassContrastEnabled = viewModel::setAdaptiveGlassContrastEnabled,
                    onSetGlassHapticsEnabled = viewModel::setGlassHapticsEnabled,
                    onSetHapticsIntensity = viewModel::setHapticsIntensity,
                    onSetLiquidGlassTuning = viewModel::setLiquidGlassTuning,
                    onResetLiquidGlassTuning = viewModel::resetLiquidGlassTuning,
                    onSetSelectedFont = viewModel::setSelectedFont,
                    onSetAnalyticsEnabled = viewModel::setAnalyticsEnabled,
                    onShowAnalyticsDisclosure = viewModel::showAnalyticsDisclosure,
                    onSetAutoUpdateEnabled = viewModel::setAutoUpdateEnabled,
                    onCheckForUpdates = { viewModel.checkForUpdates(manual = true) },
                    onDownloadAndInstallUpdate = viewModel::downloadAndInstallUpdate,
                    onInstallDownloadedUpdate = viewModel::installDownloadedUpdate,
                    onIgnoreUpdate = viewModel::ignoreUpdate,
                )
            } else {
                AuthFlow(
                    isLoading = state.account.isLoading,
                    error = state.account.error,
                    onLogin = viewModel::login,
                    onFacebookLogin = viewModel::loginWithFacebook,
                    onFacebookLoginError = viewModel::setAccountError,
                    onSignup = viewModel::signup,
                    onAuthKey = viewModel::loginWithAuthKey,
                    onClearError = viewModel::clearAccountError,
                )
            }

            }

            TvFocusLayer(active = topLayer == AppLayer.Search) {
            if (isTvLayout && state.account.isAuthenticated && state.isSearchOpen) {
                BackHandler { if (isTvSearchMenuOpen) viewModel.clearSearch() else tvSearchMenuFocus.tryFocus() }
                TvSearchScreen(
                    query = state.searchQuery,
                    results = state.searchResults,
                    shelves = state.searchShelves,
                    contentFocus = tvSearchFocus,
                    onQueryChange = viewModel::search,
                    onOpen = openItem,
                )
                TvNavigationRail(
                    selected = TvMenuEntry.Search,
                    content = tvSearchFocus,
                    entryFocus = tvSearchMenuFocus,
                    profileName = currentProfile?.name,
                    profileImage = currentProfile?.imageUrl,
                    onFocusChanged = { isTvSearchMenuOpen = it },
                    onSelect = { entry ->
                        if (entry == TvMenuEntry.Search) {
                            tvSearchFocus.tryFocus()
                        } else {
                            viewModel.clearSearch()
                            tvMenuRequest = entry
                        }
                    },
                )
            } else if (state.account.isAuthenticated && state.isSearchOpen) {
                SearchResultsScreen(
                    query = state.searchQuery,
                    results = state.searchResults,
                    shelves = state.searchShelves,
                    onQueryChange = viewModel::search,
                    onOpenDetails = openItem,
                    onOpenDiscoverCatalog = viewModel::openDiscoverCatalog,
                    onBack = viewModel::clearSearch,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            }

            TvFocusLayer(active = topLayer == AppLayer.Details) {
            state.selectedDetails?.takeUnless { isTvLayout }?.let { details ->
                BackHandler(onBack = viewModel::closeDetails)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x99000000))
                        .tvSkipFocus()
                        .clickable(
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null
                        ) { viewModel.closeDetails() }
                ) {
                    DetailSheet(
                        details = details,
                        inLibrary = state.library.items.any { it.id == details.item.id && it.type == details.item.type },
                        onBack = viewModel::closeDetails,
                        onToggleLibrary = { viewModel.toggleLibrary(details.item) },
                        onOpenStreams = { viewModel.openStreams(details.item) },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .tvSkipFocus()
                            .clickable(
                                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                indication = null
                            ) {} // Block click propagation
                    )
                }
            }

            }

            TvFocusLayer(active = topLayer == AppLayer.AddonDetails) {
            state.selectedAddonDetails?.let { details ->
                BackHandler(onBack = viewModel::closeAddonDetails)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x99000000))
                        .tvSkipFocus()
                        .clickable(
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null
                        ) { viewModel.closeAddonDetails() }
                ) {
                    AddonDetailsSheet(
                        details = details,
                        onBack = viewModel::closeAddonDetails,
                        onInstall = viewModel::installAddon,
                        onUninstall = viewModel::uninstallAddon,
                        onUpgrade = viewModel::upgradeAddon,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .tvSkipFocus()
                            .clickable(
                                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                indication = null
                            ) {} // Block click propagation
                    )
                }
            }

            }

            if (streamsState.isResuming && !streamsState.isOpen && !isPlayerOpen) {
                BackHandler(onBack = viewModel::cancelContinueWatching)
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xCC000000))
                        .clickable(
                            interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                            indication = null
                        ) {},
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    androidx.compose.material3.CircularProgressIndicator(color = Color.White)
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(text = "Opening the last source…", color = Color.White)
                }
            }

            TvFocusLayer(active = topLayer == AppLayer.Streams) {
            val streamsItem = streamsState.forItem
            if (isTvLayout && streamsState.isOpen && streamsItem != null) {
                BackHandler {
                    if (streamsState.isSeries && streamsState.selectedVideoId != null) {
                        viewModel.backToEpisodes()
                    } else {
                        viewModel.closeTvDetails()
                    }
                }
                TvDetailsScreen(
                    contentFocus = tvDetailsFocus,
                    item = streamsItem,
                    details = state.selectedDetails,
                    streams = streamsState,
                    preferredQuality = state.preferredQuality,
                    onToggleLibrary = {
                        state.selectedDetails?.let { viewModel.toggleLibrary(it.item, inLibrary = it.inLibrary) }
                    },
                    onToggleWatched = viewModel::toggleWatched,
                    onToggleRating = viewModel::toggleRating,
                    onSelectStream = viewModel::playStream,
                    onSelectEpisode = viewModel::selectEpisode,
                    onSelectSeason = viewModel::selectSeason,
                    onSelectProvider = viewModel::selectStreamProvider,
                    onSelectSort = viewModel::selectStreamSortCriterion,
                )
                TvNavigationRail(
                    selected = null,
                    content = tvDetailsFocus,
                    profileName = currentProfile?.name,
                    profileImage = currentProfile?.imageUrl,
                    onSelect = { entry ->
                        viewModel.closeTvDetails()
                        if (entry != TvMenuEntry.Search) viewModel.clearSearch()
                        tvMenuRequest = entry
                    },
                )
            } else if (streamsState.isOpen) {
                BackHandler {
                    if (streamsState.isSeries && streamsState.selectedVideoId != null) {
                        viewModel.backToEpisodes()
                    } else {
                        viewModel.closeStreams()
                    }
                }
                StreamsSheet(
                    state = streamsState,
                    preferredQuality = state.preferredQuality,
                    onBack = {
                        if (streamsState.isSeries && streamsState.selectedVideoId != null) {
                            viewModel.backToEpisodes()
                        } else {
                            viewModel.closeStreams()
                        }
                    },
                    onSelect = viewModel::playStream,
                    onSelectEpisode = viewModel::selectEpisode,
                    onSelectSeason = viewModel::selectSeason,
                    onSelectProvider = viewModel::selectStreamProvider,
                    onSelectSortCriterion = viewModel::selectStreamSortCriterion,
                    modifier = Modifier.fillMaxSize(),
                )
            }

            }

            if (isProfilePickerOpen) {
                TvFocusLayer(active = topLayer == AppLayer.ProfilePicker) {
                    ProfilePickerScreen(
                        state = accountProfiles,
                        onSwitch = viewModel::switchAccountProfile,
                        onManage = {
                            isManageProfilesRequested = true
                            viewModel.closeProfilePicker()
                        },
                        onLogout = viewModel::logout,
                        onClose = viewModel::closeProfilePicker,
                    )
                }
            }

            if (state.showMobileDataWarning) {
                var disableWarning by remember { mutableStateOf(false) }
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = viewModel::cancelMobileDataPlayback,
                    title = {
                        Text(
                            text = "Mobile Data Warning",
                            color = TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = "You are currently connected to mobile data. Streaming video may consume a significant amount of data. Do you want to continue?",
                                color = MutedText,
                                fontSize = 14.sp
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { disableWarning = !disableWarning },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                androidx.compose.material3.Checkbox(
                                    checked = disableWarning,
                                    onCheckedChange = { disableWarning = it },
                                    colors = androidx.compose.material3.CheckboxDefaults.colors(
                                        checkedColor = AccentPurple,
                                        uncheckedColor = MutedText,
                                        checkmarkColor = OnAccent,
                                    ),
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "Don't show this warning again",
                                    color = TextPrimary,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(
                            onClick = {
                                if (disableWarning) {
                                    viewModel.setMobileDataWarning(false)
                                }
                                viewModel.confirmMobileDataPlayback()
                            }
                        ) {
                            Text(text = "Stream Anyway", color = AccentPurple, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(
                            onClick = viewModel::cancelMobileDataPlayback
                        ) {
                            Text(text = "Cancel", color = MutedText)
                        }
                    },
                    containerColor = DialogSurface,
                    shape = RoundedCornerShape(20.dp),
                )
            }

            // A remote server is retried by itself: when a TV box turns on, its network comes later.
            var isServerErrorClosed by remember { mutableStateOf(false) }
            LaunchedEffect(state.server) {
                if (state.server is StreamingServerState.Ready) isServerErrorClosed = false
                if (state.server is StreamingServerState.Failed && !serverSelection.isLocal) {
                    delay(10_000)
                    viewModel.startServer()
                }
            }
            if (state.server is StreamingServerState.Failed && !isServerErrorClosed) {
                val context = LocalContext.current
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = {
                        if (serverSelection.isLocal) (context as? Activity)?.finish() else isServerErrorClosed = true
                    },
                    title = {
                        Text(
                            text = "Streaming Server Error",
                            color = TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Text(
                            text = formatServerErrorMessage((state.server as StreamingServerState.Failed).message),
                            color = MutedText,
                            fontSize = 14.sp
                        )
                    },
                    confirmButton = {
                        androidx.compose.material3.TextButton(
                            onClick = viewModel::startServer
                        ) {
                            Text(text = "Retry", color = AccentPurple, fontWeight = FontWeight.Bold)
                        }
                    },
                    dismissButton = {
                        androidx.compose.material3.TextButton(
                            onClick = {
                                if (serverSelection.isLocal) {
                                    (context as? Activity)?.finish()
                                } else {
                                    // Another server is only chosen in the settings, never by accident here.
                                    isServerErrorClosed = true
                                }
                            }
                        ) {
                            Text(text = if (serverSelection.isLocal) "Exit" else "Close", color = MutedText)
                        }
                    },
                    containerColor = DialogSurface,
                    shape = RoundedCornerShape(20.dp),
                )
            }

            when (val update = state.updateState) {
                is UpdateState.Available -> {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = viewModel::dismissUpdateDialog,
                        title = {
                            Text(
                                text = "New Update Available",
                                color = TextPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "Version ${update.info.versionName} is ready to install.",
                                    color = TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = update.info.releaseNotes.ifBlank { "A new version of Stremio is available." },
                                    color = MutedText,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    maxLines = 8,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        },
                        confirmButton = {
                            androidx.compose.material3.TextButton(
                                onClick = { viewModel.downloadAndInstallUpdate(update.info) }
                            ) {
                                Text(text = "Install", color = AccentPurple, fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(
                                onClick = viewModel::dismissUpdateDialog
                            ) {
                                Text(text = "Not Now", color = MutedText)
                            }
                        },
                        containerColor = DialogSurface,
                        shape = RoundedCornerShape(20.dp),
                    )
                }
                is UpdateState.NeedsInstallPermission -> InstallPermissionDialog(
                    text = "Android needs your permission before version ${update.info.versionName} can be installed. " +
                        "On the next screen, turn it on for Stremio Native and come back: the update goes on by itself.",
                    onAllow = viewModel::allowInstalls,
                    onLater = viewModel::dismissUpdateDialog,
                )
                is UpdateState.Downloading -> {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = {},
                        title = {
                            Text(
                                text = "Downloading Update...",
                                color = TextPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(overlayTint(0.12f)),
                                ) {
                                    val progress = update.progress?.coerceIn(0f, 1f) ?: 0f
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(progress)
                                            .height(8.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(AccentPurple),
                                    )
                                }
                                Text(
                                    text = if (update.progress != null) {
                                        "${(update.progress * 100f).roundToInt()}%"
                                    } else {
                                        "${update.bytesRead / (1024L * 1024L)} MB downloaded"
                                    },
                                    color = MutedText,
                                    fontSize = 12.sp
                                )
                            }
                        },
                        confirmButton = {},
                        containerColor = DialogSurface,
                        shape = RoundedCornerShape(20.dp),
                    )
                }
                is UpdateState.ReadyToInstall -> {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = viewModel::dismissUpdateDialog,
                        title = {
                            Text(
                                text = "Ready to Install",
                                color = TextPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Text(
                                text = "The update has been downloaded. Press Install to launch the system installer.",
                                color = MutedText,
                                fontSize = 14.sp
                            )
                        },
                        confirmButton = {
                            androidx.compose.material3.TextButton(
                                onClick = { viewModel.installDownloadedUpdate(update) }
                            ) {
                                Text(text = "Install", color = AccentPurple, fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            androidx.compose.material3.TextButton(
                                onClick = viewModel::dismissUpdateDialog
                            ) {
                                Text(text = "Later", color = MutedText)
                            }
                        },
                        containerColor = DialogSurface,
                        shape = RoundedCornerShape(20.dp),
                    )
                }
                is UpdateState.Error -> if (update.duringInstall) {
                    androidx.compose.material3.AlertDialog(
                        onDismissRequest = viewModel::dismissUpdateDialog,
                        title = {
                            Text(
                                text = "Update Not Installed",
                                color = TextPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Text(
                                text = "${update.message}\n\nThe update is offered again the next time the app opens.",
                                color = MutedText,
                                fontSize = 14.sp
                            )
                        },
                        confirmButton = {
                            androidx.compose.material3.TextButton(
                                onClick = viewModel::dismissUpdateDialog
                            ) {
                                Text(text = "Close", color = AccentPurple, fontWeight = FontWeight.Bold)
                            }
                        },
                        containerColor = DialogSurface,
                        shape = RoundedCornerShape(20.dp),
                    )
                }
                else -> Unit
            }

            // After the check for updates, which has a question of its own when there is one.
            val asksInstallPermission by viewModel.askInstallPermission.collectAsStateWithLifecycle()
            val isUpdateSettled = state.updateState is UpdateState.UpToDate ||
                (state.updateState as? UpdateState.Error)?.duringInstall == false
            if (asksInstallPermission && isUpdateSettled) {
                InstallPermissionDialog(
                    text = "The app updates itself, and Android needs your permission for that. " +
                        "On the next screen, turn it on for Stremio Native and come back. This is asked only once.",
                    onAllow = viewModel::allowInstalls,
                    onLater = viewModel::dismissInstallPermissionPrompt,
                )
            }

            if (isPlayerOpen) {
                val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
                PlayerScreen(
                    player = viewModel.getPlayer(),
                    activeUri = playbackState.activeUri,
                    title = playbackState.title ?: "Stream",
                    onAttachView = viewModel::attachPlayerView,
                    onDetachView = viewModel::detachPlayerView,
                    onBack = viewModel::closePlayer,
                    getSubtitlePrefs = viewModel::getSubtitlePrefs,
                    onSubtitlePrefsChanged = viewModel::updateSubtitlePrefs,
                    profileSettings = state.profileSettings,
                    getPlayerStreamState = viewModel::getPlayerStreamState,
                    onAudioTrackSelected = viewModel::rememberAudioTrack,
                    onSubtitleTrackSelected = viewModel::rememberSubtitleTrack,
                    onSubtitlesDisabled = viewModel::rememberSubtitlesDisabled,
                    onSubtitleStyleChanged = viewModel::rememberSubtitleStyle,
                    onLocalSubtitlePicked = viewModel::importLocalSubtitle,
                    nextVideo = state.nextVideo,
                    showNextVideoPopup = state.showNextVideoPopup,
                    onDismissNextVideoPopup = viewModel::dismissNextVideoPopup,
                    onPlayNext = { state.nextVideo?.let(viewModel::playNextVideo) },
                    isSeries = streamsState.isSeries,
                    episodes = streamsState.episodes,
                    currentVideoId = streamsState.selectedVideoId,
                    onLoadEpisodes = viewModel::loadPlayerEpisodes,
                    onPlayEpisode = viewModel::playEpisode,
                    onTick = viewModel::onPlayerTick,
                    onSeekReported = viewModel::onPlayerSeek,
                    onPausedChanged = viewModel::onPlayerPausedChanged,
                    onEnded = viewModel::onPlaybackEnded,
                    showNoSeedsBanner = state.showNoSeedsBanner,
                    noSeedsReason = state.noSeedsReason,
                    onPlayNextBestStream = { viewModel.playNextBestStream() },
                    globalUiStyle = if (state.playerUiStyle == "global") state.globalUiStyle else state.playerUiStyle,
                    glassEffectsMode = state.glassEffectsMode,
                    globalGlassAlpha = state.globalGlassAlpha,
                    adaptiveGlassContrast = state.adaptiveGlassContrast,
                    glassHapticsEnabled = state.glassHapticsEnabled,
                    hapticsIntensity = state.hapticsIntensity,
                    liquidGlassTuning = state.liquidGlassTuning,
                )
            }
            }
        }
    }
}
}

@Composable
private fun BoardScreen(
    tvMenuRequest: TvMenuEntry?,
    onTvMenuRequestHandled: () -> Unit,
    state: com.stremio.mobile.presentation.state.MainUiState,
    onRefresh: () -> Unit,
    onOpenSearch: () -> Unit,
    onSelectSection: (MainSection) -> Unit,
    onOpenDetails: (CatalogItem) -> Unit,
    onCloseDetails: () -> Unit,
    onToggleLibrary: (CatalogItem) -> Unit,
    onOpenContinueWatching: (CatalogItem) -> Unit,
    onOpenStreams: (CatalogItem) -> Unit,
    onStartServer: () -> Unit,
    onStopServer: () -> Unit,
    onCheckServer: () -> Unit,
    onLogout: () -> Unit,
    onLoadMoreDiscover: () -> Unit,
    onCloseDiscoverCatalog: () -> Unit,
    onOpenDiscoverCatalog: (com.stremio.core.types.addon.ResourceRequest, String) -> Unit,
    onShelfVisible: (Int) -> Unit,
    onSelectLibraryFilter: (com.stremio.core.models.LibraryWithFilters.LibraryRequest) -> Unit,
    onSelectDiscoverFilter: (com.stremio.core.types.addon.ResourceRequest) -> Unit,
    onUpdateProfileSettings: (com.stremio.core.types.profile.Profile.Settings) -> Unit,
    onUpdateServerSettings: (com.stremio.core.models.StreamingServer.Settings) -> Unit,
    serverSelection: com.stremio.mobile.server.ServerSelection,
    isProfilePickerOpen: Boolean,
    isManageProfilesRequested: Boolean,
    onManageProfilesHandled: () -> Unit,
    onUseServer: (String) -> Unit,
    onAddServer: (String) -> Boolean,
    onRemoveServer: (String) -> Unit,
    onServerSettingsChanged: () -> Unit,
    accountProfiles: AccountProfilesUiState,
    accountProfilesActions: AccountProfilesActions,
    onAuthenticateTrakt: (Context) -> Unit,
    onLogoutTrakt: () -> Unit,
    onInstallTraktAddon: () -> Unit,
    onSetAutoStartOnBoot: (Boolean) -> Unit,
    onSetServerInForeground: (Boolean) -> Unit,
    onSetMobileDataWarning: (Boolean) -> Unit,
    onSetKeepScreenOn: (Boolean) -> Unit,
    onSetSeedingEnabled: (Boolean) -> Unit,
    onSelectAddonsFilter: (com.stremio.core.types.addon.ResourceRequest) -> Unit,
    onOpenAddonDetails: (String) -> Unit,
    onInstallAddon: (com.stremio.mobile.data.model.AddonItem) -> Unit,
    onUninstallAddon: (com.stremio.mobile.data.model.AddonItem) -> Unit,
    onInstallAddonByUrl: (String) -> Boolean,
    onSetMinSeedsThreshold: (Int) -> Unit,
    onSetMinDownloadSpeedBps: (Long) -> Unit,
    onSetPreferredQuality: (String) -> Unit,
    onSetGlobalUiStyle: (String) -> Unit,
    onSetPlayerUiStyle: (String) -> Unit,
    onSetGlassEffectsMode: (String) -> Unit,
    onSetAutoSwitchOnDeadStream: (Boolean) -> Unit,
    onSetGlobalGlassAlpha: (Float) -> Unit,
    onSetAdaptiveGlassContrastEnabled: (Boolean) -> Unit,
    onSetGlassHapticsEnabled: (Boolean) -> Unit,
    onSetHapticsIntensity: (String) -> Unit,
    onSetLiquidGlassTuning: (LiquidGlassTuning) -> Unit,
    onResetLiquidGlassTuning: () -> Unit,
    onSetSelectedFont: (AppFont) -> Unit,
    onSetAnalyticsEnabled: (Boolean) -> Unit,
    onShowAnalyticsDisclosure: () -> Unit,
    onSetAutoUpdateEnabled: (Boolean) -> Unit,
    onCheckForUpdates: () -> Unit,
    onDownloadAndInstallUpdate: (UpdateInfo) -> Unit,
    onInstallDownloadedUpdate: (UpdateState.ReadyToInstall) -> Unit,
    onIgnoreUpdate: (String) -> Unit,
) {
    var settingsSubScreen by rememberSaveable { mutableStateOf(SettingsSubScreen.Main) }
    var lastSettingsOpened by rememberSaveable { mutableStateOf<SettingsSubScreen?>(null) }

    LaunchedEffect(state.selectedSection) {
        if (state.selectedSection != MainSection.Settings) {
            settingsSubScreen = SettingsSubScreen.Main
        }
    }

    val tvLayout = isTvLayout()
    // As in the Stremio app for Android TV, Back opens the menu, and leaves the app from there.
    val tvMenuFocus = remember { FocusRequester() }
    var isTvMenuOpen by remember { mutableStateOf(false) }
    var isTvCalendarOpen by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = tvLayout && !isTvMenuOpen) { tvMenuFocus.tryFocus() }
    LaunchedEffect(state.account.authKey) { accountProfilesActions.onLoad() }
    val currentProfile = accountProfiles.profiles.firstOrNull { it.isCurrent }
    LaunchedEffect(isManageProfilesRequested) {
        if (isManageProfilesRequested) {
            isTvCalendarOpen = false
            onSelectSection(MainSection.Settings)
            lastSettingsOpened = SettingsSubScreen.Profiles
            settingsSubScreen = SettingsSubScreen.Profiles
            onManageProfilesHandled()
        }
    }
    BackHandler(
        enabled = (state.selectedSection == MainSection.Settings && settingsSubScreen != SettingsSubScreen.Main) ||
                (state.selectedSection == MainSection.Discover && state.discoverCatalogRequest != null && (!tvLayout || state.isDiscoverSeeAll))
    ) {
        if (state.selectedSection == MainSection.Settings && settingsSubScreen != SettingsSubScreen.Main) {
            settingsSubScreen = SettingsSubScreen.Main
        } else if (state.selectedSection == MainSection.Discover && state.discoverCatalogRequest != null) {
            onCloseDiscoverCatalog()
        }
    }

    val globalTheme = remember(
        state.globalUiStyle,
        state.glassEffectsMode,
        state.globalGlassAlpha,
        state.glassHapticsEnabled,
        state.hapticsIntensity,
        state.liquidGlassTuning,
        state.adaptiveGlassContrast,
    ) {
        GlobalUiTheme(
            style = state.globalUiStyle,
            glassEffectsMode = state.glassEffectsMode,
            glassAlpha = state.globalGlassAlpha,
            hapticsEnabled = state.glassHapticsEnabled,
            hapticsIntensity = state.hapticsIntensity,
            liquidGlassTuning = state.liquidGlassTuning,
            adaptiveGlassContrast = state.adaptiveGlassContrast,
        )
    }

    val realGlassEnabled = state.globalUiStyle == "modern" && state.glassEffectsMode != "static"
    val appBackdrop = if (realGlassEnabled) {
        rememberLayerBackdrop {
            drawContent()
        }
    } else {
        null
    }
    val contentBackdrop = if (realGlassEnabled) {
        rememberLayerBackdrop {
            drawContent()
        }
    } else {
        null
    }

    val isTv = LocalIsTv.current
    val posterColumns = if (isTv) 7 else 3
    val listState = rememberLazyListState()
    val contentFocus = remember { FocusRequester() }
    var wasProfilePickerOpen by remember { mutableStateOf(false) }
    LaunchedEffect(isProfilePickerOpen) {
        if (isTv && wasProfilePickerOpen && !isProfilePickerOpen) {
            // Without this the focus falls on the menu, where Back leaves the app.
            delay(300)
            requestTvFocus(contentFocus)
        }
        wasProfilePickerOpen = isProfilePickerOpen
    }
    var shownSubScreen by remember { mutableStateOf(settingsSubScreen) }
    LaunchedEffect(settingsSubScreen) {
        if (settingsSubScreen != shownSubScreen) {
            // A settings page opens at its top, with the remote control on it.
            shownSubScreen = settingsSubScreen
            listState.scrollToItem(0)
            if (isTv && state.selectedSection == MainSection.Settings && settingsSubScreen != SettingsSubScreen.Main) {
                delay(200)
                requestTvFocus(contentFocus)
            }
        }
    }
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val isAddonsSettingsPage = state.selectedSection == MainSection.Settings &&
            settingsSubScreen == SettingsSubScreen.Addons
    CompositionLocalProvider(
        LocalGlobalUiTheme provides globalTheme,
        LocalGlassAlpha provides state.globalGlassAlpha,
        LocalGlobalBackdrop provides appBackdrop
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (appBackdrop != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .layerBackdrop(appBackdrop)
                        .background(StremioBackgroundBrush)
                )
            }

            if (tvLayout && isTvCalendarOpen) {
                TvCalendarScreen(contentFocus = contentFocus, onOpen = onOpenDetails)
            } else if (tvLayout && state.selectedSection != MainSection.Settings) {
                TvSections(
                    state = state,
                    contentFocus = contentFocus,
                    onOpenDetails = onOpenDetails,
                    onOpenDiscoverCatalog = onOpenDiscoverCatalog,
                    onShelfVisible = onShelfVisible,
                    onLoadMoreDiscover = onLoadMoreDiscover,
                    onSelectDiscoverFilter = onSelectDiscoverFilter,
                    onSelectLibraryFilter = onSelectLibraryFilter,
                )
            } else LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (contentBackdrop != null) Modifier.layerBackdrop(contentBackdrop) else Modifier)
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(start = if (isTv) TvRailWidth else 0.dp)
                    // After the padding: a target that also covers the menu is not at its right,
                    // and the remote control could not go from the menu to the content.
                    .focusRequester(contentFocus)
                    .tvScrollKeys(listState),
            contentPadding = PaddingValues(bottom = if (isTv) 40.dp else BottomBarSpace + navBottom),
            verticalArrangement = Arrangement.spacedBy(if (isAddonsSettingsPage) 10.dp else 27.dp),
        ) {
            if (isTv && state.selectedSection == MainSection.Settings) {
                item { Spacer(modifier = Modifier.height(4.dp)) }
            } else {
                item {
                    BoardHeader(
                        onOpenSearch = onOpenSearch,
                        profile = currentProfile,
                        onSwitchProfile = accountProfilesActions.onOpenPicker,
                    )
                }
            }
            when (state.selectedSection) {
                MainSection.Home -> {
                    val featuredItems = featuredItems(state.boardShelves)
                    if (featuredItems.isNotEmpty()) {
                        item(contentType = "hero") {
                            FeaturedHeroPager(
                                items = featuredItems,
                                onClick = { item -> onOpenDetails(item) },
                            )
                        }
                    }
                    if (state.continueWatching.items.isNotEmpty() || state.continueWatching.isLoading) {
                        item(contentType = "shelf") {
                            PosterShelf(
                                shelf = state.continueWatching,
                                mode = ShelfMode.Continue,
                                onItemClick = onOpenContinueWatching
                            )
                        }
                    }
                    state.boardShelves.forEachIndexed { index, shelf ->
                        item(key = shelf.seeAllRequest?.toString() ?: shelf.title, contentType = "shelf") {
                            val shelfKey = shelf.seeAllRequest ?: shelf.title
                            LaunchedEffect(shelfKey) {
                                onShelfVisible(index)
                            }
                            PosterShelf(
                                shelf = shelf,
                                mode = if (shelf.type == "series") ShelfMode.Series else ShelfMode.Movie,
                                onItemClick = onOpenDetails,
                                onSeeAllClick = {
                                    shelf.seeAllRequest?.let { req ->
                                        onOpenDiscoverCatalog(req, shelf.title)
                                    }
                                }
                            )
                        }
                    }
                }

                MainSection.Discover -> {
                    item {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .padding(horizontal = 16.dp)
                                .fillMaxWidth()
                        ) {
                            if (state.isDiscoverSeeAll) {
                                ThemedIconButton(
                                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                                    contentDescription = "Back",
                                    onClick = { onCloseDiscoverCatalog() },
                                    modifier = Modifier
                                        .size(36.dp),
                                    containerColor = GlassSurface,
                                )
                            }
                            Text(
                                text = if (state.isDiscoverSeeAll) state.discoverCatalogTitle ?: "Discover" else "Discover",
                                color = TextPrimary,
                                fontSize = 22.sp,
                                lineHeight = 27.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                    }
                    item {
                        DiscoverFiltersRow(
                            discoverCatalogWithFilters = state.discoverCatalogWithFilters,
                            backdrop = appBackdrop,
                            onSelectRequest = onSelectDiscoverFilter
                        )
                    }
                    if (state.discoverCatalog.isLoading) {
                        item { LoadingRow() }
                    } else if (state.discoverCatalog.error != null) {
                        item { EmptyState(state.discoverCatalog.error) }
                    } else {
                        val items = state.discoverCatalog.items
                        val chunks = items.chunked(posterColumns)
                        chunks.forEach { rowItems ->
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    rowItems.forEach { item ->
                                        Box(modifier = Modifier.weight(1f)) {
                                            PosterTile(
                                                item = item,
                                                mode = if (item.type == "series") ShelfMode.Series else ShelfMode.Movie,
                                                onClick = { onOpenDetails(item) }
                                            )
                                        }
                                    }
                                    repeat(posterColumns - rowItems.size) {
                                        Box(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }

                MainSection.Library -> {
                    item { SectionTitle("Library") }
                    item {
                        LibraryFiltersRow(
                            libraryWithFilters = state.libraryWithFilters,
                            backdrop = appBackdrop,
                            onSelectRequest = onSelectLibraryFilter
                        )
                    }
                    val items = state.library.items
                    if (items.isEmpty()) {
                        item { EmptyState("Add movies and series from details to build your library.") }
                    } else {
                        val chunks = items.chunked(posterColumns)
                        chunks.forEach { rowItems ->
                            item {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    rowItems.forEach { item ->
                                        Box(modifier = Modifier.weight(1f)) {
                                            PosterTile(
                                                item = item,
                                                mode = if (item.type == "series") ShelfMode.Series else ShelfMode.Movie,
                                                onClick = { onOpenDetails(item) }
                                            )
                                        }
                                    }
                                    repeat(posterColumns - rowItems.size) {
                                        Box(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }

                MainSection.Settings -> {
                    when (settingsSubScreen) {
                        SettingsSubScreen.Main -> {
                            item {
                                SettingsPanel(
                                    email = state.account.email,
                                    profile = currentProfile,
                                    onSwitchProfile = accountProfilesActions.onOpenPicker,
                                    onLogout = onLogout,
                                    onNavigateTo = {
                                        lastSettingsOpened = it
                                        settingsSubScreen = it
                                    },
                                    lastOpened = lastSettingsOpened,
                                )
                            }
                        }
                        SettingsSubScreen.Addons -> {
                            item {
                                AddonsHeaderAndControls(
                                    state = state.addons,
                                    backdrop = appBackdrop,
                                    onBack = { settingsSubScreen = SettingsSubScreen.Main },
                                    onSelectFilter = onSelectAddonsFilter,
                                    onInstallByUrl = onInstallAddonByUrl,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                            when {
                                state.addons.isLoading -> item { LoadingRow() }
                                state.addons.error != null -> item { EmptyState(state.addons.error) }
                                state.addons.items.isEmpty() -> item {
                                    EmptyState(
                                        if (state.addons.isBrowsingRemote) "No addons found in this catalog." else "No addons installed."
                                    )
                                }
                                else -> {
                                    items(
                                        items = state.addons.items,
                                        key = { addon -> addon.transportUrl },
                                        contentType = { "addon-row" },
                                    ) { addon ->
                                        AddonRow(
                                            addon = addon,
                                            onClick = { onOpenAddonDetails(addon.transportUrl) },
                                            onInstall = { onInstallAddon(addon) },
                                            onUninstall = { onUninstallAddon(addon) },
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                        )
                                    }
                                }
                            }
                        }
                        SettingsSubScreen.General -> {
                            item {
                                GeneralSettingsScreen(
                                    isAuthenticated = state.account.isAuthenticated,
                                    isTraktAuthenticated = state.isTraktAuthenticated,
                                    onAuthenticateTrakt = onAuthenticateTrakt,
                                    onLogoutTrakt = onLogoutTrakt,
                                    onInstallTraktAddon = onInstallTraktAddon,
                                    onBack = { settingsSubScreen = SettingsSubScreen.Main }
                                )
                            }
                        }
                        SettingsSubScreen.Interface -> {
                            item {
                                InterfaceSettingsScreen(
                                    settings = state.profileSettings,
                                    globalUiStyle = state.globalUiStyle,
                                    glassEffectsMode = state.glassEffectsMode,
                                    globalGlassAlpha = state.globalGlassAlpha,
                                    adaptiveGlassContrast = state.adaptiveGlassContrast,
                                    glassHapticsEnabled = state.glassHapticsEnabled,
                                    hapticsIntensity = state.hapticsIntensity,
                                    selectedFont = state.selectedFont,
                                    onUpdateSettings = onUpdateProfileSettings,
                                    onSetGlobalUiStyle = onSetGlobalUiStyle,
                                    onSetGlassEffectsMode = onSetGlassEffectsMode,
                                    onSetGlobalGlassAlpha = onSetGlobalGlassAlpha,
                                    onSetAdaptiveGlassContrastEnabled = onSetAdaptiveGlassContrastEnabled,
                                    onSetGlassHapticsEnabled = onSetGlassHapticsEnabled,
                                    onSetHapticsIntensity = onSetHapticsIntensity,
                                    onSetSelectedFont = onSetSelectedFont,
                                    onNavigateToLiquidGlassLab = { settingsSubScreen = SettingsSubScreen.LiquidGlassLab },
                                    onBack = { settingsSubScreen = SettingsSubScreen.Main }
                                )
                            }
                        }
                        SettingsSubScreen.Player -> {
                            item {
                                PlayerSettingsScreen(
                                    settings = state.profileSettings,
                                    playerUiStyle = state.playerUiStyle,
                                    onSetPlayerUiStyle = onSetPlayerUiStyle,
                                    onUpdateSettings = onUpdateProfileSettings,
                                    onBack = { settingsSubScreen = SettingsSubScreen.Main }
                                )
                            }
                        }
                        SettingsSubScreen.Streaming -> {
                            item {
                                StreamingSettingsScreen(
                                    serverState = state.server,
                                    serverSelection = serverSelection,
                                    onUseServer = onUseServer,
                                    onAddServer = onAddServer,
                                    onRemoveServer = onRemoveServer,
                                    serverSettings = state.serverSettings,
                                    isSeedingEnabled = state.isSeedingEnabled,
                                    minSeedsThreshold = state.minSeedsThreshold,
                                    minDownloadSpeedBps = state.minDownloadSpeedBps,
                                    preferredQuality = state.preferredQuality,
                                    isAutoSwitchOnDeadStream = state.isAutoSwitchOnDeadStream,
                                    onUpdateServerSettings = onUpdateServerSettings,
                                    onSetSeedingEnabled = onSetSeedingEnabled,
                                    onSetMinSeedsThreshold = onSetMinSeedsThreshold,
                                    onSetMinDownloadSpeedBps = onSetMinDownloadSpeedBps,
                                    onSetPreferredQuality = onSetPreferredQuality,
                                    onSetAutoSwitchOnDeadStream = onSetAutoSwitchOnDeadStream,
                                    onBack = { settingsSubScreen = SettingsSubScreen.Main }
                                )
                            }
                        }
                        SettingsSubScreen.ServerConfig -> {
                            item {
                                ServerConfigScreen(
                                    serverUrl = serverSelection.selected,
                                    onServerSettingsChanged = onServerSettingsChanged,
                                    onBack = { settingsSubScreen = SettingsSubScreen.Main }
                                )
                            }
                        }
                        SettingsSubScreen.Profiles -> {
                            item {
                                AccountProfilesScreen(
                                    state = accountProfiles,
                                    actions = accountProfilesActions,
                                    onBack = { settingsSubScreen = SettingsSubScreen.Main }
                                )
                            }
                        }
                        SettingsSubScreen.Android -> {
                            item {
                                AndroidSettingsScreen(
                                    isAutoStartOnBoot = state.isAutoStartOnBoot,
                                    onSetAutoStartOnBoot = onSetAutoStartOnBoot,
                                    isServerInForeground = state.isServerInForeground,
                                    onSetServerInForeground = onSetServerInForeground,
                                    isMobileDataWarning = state.isMobileDataWarning,
                                    onSetMobileDataWarning = onSetMobileDataWarning,
                                    isKeepScreenOn = state.isKeepScreenOn,
                                    onSetKeepScreenOn = onSetKeepScreenOn,
                                    onBack = { settingsSubScreen = SettingsSubScreen.Main }
                                )
                            }
                        }
                        SettingsSubScreen.LiquidGlassLab -> {
                            item {
                                LiquidGlassDevScreen(
                                    globalUiStyle = state.globalUiStyle,
                                    glassEffectsMode = state.glassEffectsMode,
                                    globalGlassAlpha = state.globalGlassAlpha,
                                    tuning = state.liquidGlassTuning,
                                    onSetGlobalUiStyle = onSetGlobalUiStyle,
                                    onSetGlassEffectsMode = onSetGlassEffectsMode,
                                    onSetGlobalGlassAlpha = onSetGlobalGlassAlpha,
                                    onSetLiquidGlassTuning = onSetLiquidGlassTuning,
                                    onResetLiquidGlassTuning = onResetLiquidGlassTuning,
                                    onBack = { settingsSubScreen = SettingsSubScreen.Interface }
                                )
                            }
                        }
                        SettingsSubScreen.Info -> {
                            item {
                                InfoSettingsScreen(
                                    serverVersion = state.serverVersion,
                                    serverConfigPath = state.serverConfigPath,
                                    serverCachePath = state.serverCachePath,
                                    updateState = state.updateState,
                                    isAutoUpdateEnabled = state.isAutoUpdateEnabled,
                                    onSetAutoUpdateEnabled = onSetAutoUpdateEnabled,
                                    onCheckForUpdates = onCheckForUpdates,
                                    onDownloadAndInstallUpdate = onDownloadAndInstallUpdate,
                                    onInstallDownloadedUpdate = onInstallDownloadedUpdate,
                                    onIgnoreUpdate = onIgnoreUpdate,
                                    onBack = { settingsSubScreen = SettingsSubScreen.Main }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (isTv) {
            val openTvMenuEntry: (TvMenuEntry) -> Unit = { entry ->
                if (entry != TvMenuEntry.Search && entry != TvMenuEntry.Profile) isTvCalendarOpen = entry == TvMenuEntry.Calendar
                when (entry) {
                    TvMenuEntry.Search -> onOpenSearch()
                    TvMenuEntry.Calendar -> {
                        settingsSubScreen = SettingsSubScreen.Main
                        onSelectSection(MainSection.Home)
                    }
                    TvMenuEntry.Addons -> {
                        onSelectSection(MainSection.Settings)
                        lastSettingsOpened = SettingsSubScreen.Addons
                        settingsSubScreen = SettingsSubScreen.Addons
                    }
                    TvMenuEntry.Profile -> accountProfilesActions.onOpenPicker()
                    else -> {
                        settingsSubScreen = SettingsSubScreen.Main
                        entry.view?.let { onSelectSection(it.toSection()) }
                    }
                }
            }
            LaunchedEffect(tvMenuRequest) {
                if (tvMenuRequest != null) {
                    openTvMenuEntry(tvMenuRequest)
                    onTvMenuRequestHandled()
                }
            }
            TvNavigationRail(
                selected = when {
                    isTvCalendarOpen -> TvMenuEntry.Calendar
                    isAddonsSettingsPage -> TvMenuEntry.Addons
                    state.selectedSection == MainSection.Settings && settingsSubScreen == SettingsSubScreen.Profiles ->
                        TvMenuEntry.Profile
                    else -> TvMenuEntry.entries.first { it.view == state.selectedSection.toAppView() }
                },
                content = contentFocus,
                entryFocus = tvMenuFocus,
                profileName = currentProfile?.name,
                profileImage = currentProfile?.imageUrl,
                onFocusChanged = { isTvMenuOpen = it },
                onSelect = openTvMenuEntry,
            )
        } else {
            StremioBottomBar(
                selectedView = state.selectedSection.toAppView(),
                backdrop = contentBackdrop ?: appBackdrop,
                onSelect = { onSelectSection(it.toSection()) },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }
}
}

@Composable
private fun FilterChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val backgroundColor = if (selected) AccentPurple else GlassSurface
    val textColor = if (selected) OnAccent else MutedText
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(99.dp))
            .background(backgroundColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

internal fun librarySortLabel(sort: com.stremio.core.models.LibraryWithFilters.Sort): String = when (sort) {
    com.stremio.core.models.LibraryWithFilters.Sort.LAST_WATCHED -> "Last Watched"
    com.stremio.core.models.LibraryWithFilters.Sort.NAME -> "Name (A-Z)"
    com.stremio.core.models.LibraryWithFilters.Sort.NAME_REVERSE -> "Name (Z-A)"
    com.stremio.core.models.LibraryWithFilters.Sort.TIMES_WATCHED -> "Times Watched"
    com.stremio.core.models.LibraryWithFilters.Sort.WATCHED -> "Watched"
    com.stremio.core.models.LibraryWithFilters.Sort.NOT_WATCHED -> "Not Watched"
    else -> sort.name ?: "Unknown"
}

/** The titles of the card at the top of Home: the first ones of its first catalog, as on every app. */
private fun featuredItems(shelves: List<com.stremio.mobile.data.model.CatalogShelf>): List<CatalogItem> =
    shelves.firstOrNull()?.items?.take(5).orEmpty()

@Composable
private fun TvSections(
    state: com.stremio.mobile.presentation.state.MainUiState,
    contentFocus: FocusRequester,
    onOpenDetails: (CatalogItem) -> Unit,
    onOpenDiscoverCatalog: (com.stremio.core.types.addon.ResourceRequest, String) -> Unit,
    onShelfVisible: (Int) -> Unit,
    onLoadMoreDiscover: () -> Unit,
    onSelectDiscoverFilter: (com.stremio.core.types.addon.ResourceRequest) -> Unit,
    onSelectLibraryFilter: (com.stremio.core.models.LibraryWithFilters.LibraryRequest) -> Unit,
) {
    // Each section starts with its own focus and scroll position.
    key(state.selectedSection) {
        when (state.selectedSection) {
            MainSection.Discover -> TvBrowseScreen(
                shelves = listOf(state.discoverCatalog.toTvShelf(key = "discover").copy(title = null)),
                emptyText = state.discoverCatalog.error ?: "Nothing in this catalog.",
                contentFocus = contentFocus,
                onOpen = onOpenDetails,
                onEndReached = onLoadMoreDiscover,
                filters = { TvDiscoverFilters(state.discoverCatalogWithFilters, onSelectDiscoverFilter) },
                gridKey = "discover",
            )
            MainSection.Library -> TvBrowseScreen(
                shelves = state.library.items.groupBy { it.type }.map { (type, items) ->
                    TvShelf(key = type, title = typeLabel(type), items = items)
                },
                emptyText = "Add movies and series from details to build your library.",
                contentFocus = contentFocus,
                onOpen = onOpenDetails,
                filters = { TvLibraryFilters(state.libraryWithFilters, onSelectLibraryFilter) },
                gridKey = "library",
            )
            else -> {
                val continueWatching = listOf(state.continueWatching.toTvShelf(key = "continue"))
                TvBrowseScreen(
                    shelves = continueWatching + state.boardShelves.mapIndexed { index, shelf ->
                        val request = shelf.seeAllRequest
                        shelf.toTvShelf(
                            key = "$index-${request ?: shelf.title}",
                            onSeeAll = request?.let { { onOpenDiscoverCatalog(it, shelf.title) } },
                        )
                    },
                    emptyText = "Install an add-on with catalogs to see films here.",
                    contentFocus = contentFocus,
                    onOpen = onOpenDetails,
                    onShelfShown = { onShelfVisible(it - continueWatching.size) },
                    featured = featuredItems(state.boardShelves),
                )
            }
        }
    }
}

/** The layout of the Stremio app for Android TV, which needs a wide screen. */
@Composable
private fun isTvLayout(): Boolean = LocalIsTv.current && LocalConfiguration.current.screenWidthDp >= 600

internal fun typeLabel(type: String?): String {
    return when (val t = type?.lowercase()) {
        null -> "All Types"
        "movie" -> "Movies"
        "series" -> "Series"
        "anime" -> "Anime"
        "channel" -> "Channels"
        else -> t.replaceFirstChar { if (it.isLowerCase()) it.titlecase(java.util.Locale.ROOT) else it.toString() }
    }
}

@Composable
fun DropdownFilter(
    label: String,
    options: List<String>,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    backdrop: LayerBackdrop?,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val theme = LocalGlobalUiTheme.current
    val useRealGlass = theme.style == "modern" && theme.glassEffectsMode == "full" && backdrop != null
    Box(modifier = modifier) {
        val backgroundColor = GlassSurface
        val textColor = TextPrimary
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(99.dp))
                .background(backgroundColor)
                .clickable { expanded = true }
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = label,
                color = textColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Icon(
                imageVector = androidx.compose.material.icons.Icons.Default.ArrowDropDown,
                contentDescription = null,
                tint = MutedText,
                modifier = Modifier.size(16.dp)
            )
        }

        val menuModifier = if (useRealGlass) {
            Modifier
                .width(180.dp)
                .drawBackdropSafe(
                    backdrop = backdrop,
                    shape = { RoundedCornerShape(12.dp) },
                    effects = {
                        vibrancy()
                        blur(16.dp.toPx())
                        lens(
                            refractionHeight = 8.dp.toPx(),
                            refractionAmount = 16.dp.toPx(),
                            depthEffect = true,
                            chromaticAberration = true
                        )
                    },
                    highlight = { Highlight.Ambient.copy(alpha = 0.5f) },
                    shadow = {
                        Shadow(
                            radius = 16.dp,
                            offset = DpOffset(0.dp, 4.dp),
                            color = Color.Black.copy(alpha = 0.3f)
                        )
                    },
                    onDrawSurface = {
                        drawRoundRect(Color(0x85131220))
                    }
                )
        } else {
            Modifier
                .width(180.dp)
                .background(if (theme.style == "modern") Color(0xEE141422) else GlassSurface)
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = menuModifier
        ) {
            options.forEachIndexed { index, option ->
                val isSelected = index == selectedIndex
                DropdownMenuItem(
                    text = {
                        Text(
                            text = option,
                            color = if (isSelected) TextPrimary else MutedText,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            fontSize = 14.sp
                        )
                    },
                    onClick = {
                        onSelectIndex(index)
                        expanded = false
                    },
                    modifier = Modifier.background(if (isSelected) AccentPurple.copy(alpha = 0.15f) else Color.Transparent)
                )
            }
        }
    }
}

@Composable
private fun LibraryFiltersRow(
    libraryWithFilters: com.stremio.core.models.LibraryWithFilters?,
    backdrop: LayerBackdrop?,
    onSelectRequest: (com.stremio.core.models.LibraryWithFilters.LibraryRequest) -> Unit
) {
    if (libraryWithFilters == null) return

    val selectable = libraryWithFilters.selectable
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        // Types dropdown
        if (selectable.types.isNotEmpty()) {
            item {
                val options = selectable.types.map { typeLabel(it.type) }
                val selectedIndex = selectable.types.indexOfFirst { it.selected }
                val selectedLabel = if (selectedIndex >= 0) options[selectedIndex] else "All Types"
                DropdownFilter(
                    label = selectedLabel,
                    options = options,
                    selectedIndex = selectedIndex,
                    onSelectIndex = { index -> onSelectRequest(selectable.types[index].request) },
                    backdrop = backdrop
                )
            }
        }

        // Sorts dropdown
        if (selectable.sorts.isNotEmpty()) {
            item {
                val options = selectable.sorts.map { librarySortLabel(it.sort) }
                val selectedIndex = selectable.sorts.indexOfFirst { it.selected }
                val selectedLabel = if (selectedIndex >= 0) options[selectedIndex] else "Sort"
                DropdownFilter(
                    label = selectedLabel,
                    options = options,
                    selectedIndex = selectedIndex,
                    onSelectIndex = { index -> onSelectRequest(selectable.sorts[index].request) },
                    backdrop = backdrop
                )
            }
        }
    }
}

@Composable
private fun DiscoverFiltersRow(
    discoverCatalogWithFilters: com.stremio.core.models.CatalogWithFilters?,
    backdrop: LayerBackdrop?,
    onSelectRequest: (com.stremio.core.types.addon.ResourceRequest) -> Unit
) {
    if (discoverCatalogWithFilters == null) return

    val selectable = discoverCatalogWithFilters.selectable
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        // Types dropdown
        if (selectable.types.isNotEmpty()) {
            item {
                val options = selectable.types.map { typeLabel(it.type) }
                val selectedIndex = selectable.types.indexOfFirst { it.selected }
                val selectedLabel = if (selectedIndex >= 0) options[selectedIndex] else "Type"
                DropdownFilter(
                    label = selectedLabel,
                    options = options,
                    selectedIndex = selectedIndex,
                    onSelectIndex = { index -> onSelectRequest(selectable.types[index].request) },
                    backdrop = backdrop
                )
            }
        }

        // Catalogs dropdown
        if (selectable.catalogs.isNotEmpty()) {
            item {
                val options = selectable.catalogs.map { it.name }
                val selectedIndex = selectable.catalogs.indexOfFirst { it.selected }
                val selectedLabel = if (selectedIndex >= 0) options[selectedIndex] else "Catalog"
                DropdownFilter(
                    label = selectedLabel,
                    options = options,
                    selectedIndex = selectedIndex,
                    onSelectIndex = { index -> onSelectRequest(selectable.catalogs[index].request) },
                    backdrop = backdrop
                )
            }
        }

        // Extra Options dropdowns (usually Genre)
        selectable.extra.forEach { selectableExtra ->
            if (selectableExtra.options.isNotEmpty()) {
                item {
                    val options = selectableExtra.options.map { it.value ?: "All ${selectableExtra.name}s" }
                    val selectedIndex = selectableExtra.options.indexOfFirst { it.selected }
                    val selectedLabel = if (selectedIndex >= 0) options[selectedIndex] else "All ${selectableExtra.name}s"
                    DropdownFilter(
                        label = selectedLabel,
                        options = options,
                        selectedIndex = selectedIndex,
                        onSelectIndex = { index -> onSelectRequest(selectableExtra.options[index].request) },
                        backdrop = backdrop
                    )
                }
            }
        }
    }
}

@Composable
private fun InstallPermissionDialog(text: String, onAllow: () -> Unit, onLater: () -> Unit) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onLater,
        title = {
            Text(
                text = "Allow Updates",
                color = TextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = { Text(text = text, color = MutedText, fontSize = 14.sp) },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = onAllow) {
                Text(text = "Allow", color = AccentPurple, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(onClick = onLater) {
                Text(text = "Later", color = MutedText)
            }
        },
        containerColor = DialogSurface,
        shape = RoundedCornerShape(20.dp),
    )
}
