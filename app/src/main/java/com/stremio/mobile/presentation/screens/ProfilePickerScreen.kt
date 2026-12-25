package com.stremio.mobile.presentation.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stremio.mobile.core.theme.AccentPurple
import com.stremio.mobile.core.theme.MutedText
import com.stremio.mobile.core.theme.StremioBackgroundBrush
import com.stremio.mobile.core.theme.TextPrimary
import com.stremio.mobile.data.repository.AccountProfile
import com.stremio.mobile.presentation.components.LocalIsTv
import com.stremio.mobile.presentation.components.ProfileImage
import com.stremio.mobile.presentation.components.ThemedButton
import com.stremio.mobile.presentation.components.ThemedTextButton
import com.stremio.mobile.presentation.components.tvFocusMemory
import com.stremio.mobile.presentation.components.tvFocusScale
import com.stremio.mobile.presentation.components.tvInitialFocus

/** "Who's watching?", as in the Windows app: the only screen where the profile is switched. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfilePickerScreen(
    state: AccountProfilesUiState,
    onSwitch: (AccountProfile, pin: String) -> Unit,
    onManage: () -> Unit,
    onLogout: () -> Unit,
    onClose: () -> Unit,
) {
    var pinFor by remember { mutableStateOf<AccountProfile?>(null) }
    BackHandler(onBack = onClose)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(StremioBackgroundBrush)
            // The screen below must not get the touches.
            .then(
                if (LocalIsTv.current) {
                    Modifier
                } else {
                    Modifier.clickable(remember { MutableInteractionSource() }, indication = null) {}
                },
            )
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            Text(
                "Who's watching?",
                color = TextPrimary,
                fontSize = 30.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                state.profiles.forEach { profile ->
                    PickerProfile(
                        profile = profile,
                        onClick = {
                            when {
                                state.isLoading -> Unit
                                profile.isCurrent -> onClose()
                                profile.hasPin -> pinFor = profile
                                else -> onSwitch(profile, "")
                            }
                        },
                    )
                }
            }
            Text(
                text = state.error ?: if (state.isLoading) "Loading..." else "",
                color = if (state.error != null) Color(0xFFE57373) else MutedText,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
                ThemedButton(text = "Manage profiles", onClick = onManage)
                ThemedTextButton("Log out", onLogout)
            }
        }
    }

    pinFor?.let { profile ->
        var pin by remember(profile) { mutableStateOf("") }
        ProfileDialog(
            title = "PIN of ${profile.name}",
            confirm = "Switch",
            isValid = pin.isNotEmpty(),
            onConfirm = {
                pinFor = null
                onSwitch(profile, pin)
            },
            onDismiss = { pinFor = null },
        ) { PinField(pin, "PIN") { pin = it } }
    }
}

@Composable
private fun PickerProfile(profile: AccountProfile, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val outline = when {
        focused && LocalIsTv.current -> TextPrimary
        profile.isCurrent -> AccentPurple
        else -> Color.Transparent
    }
    Column(
        // The picture takes the focus of the remote; a touch on the name also counts.
        modifier = Modifier.width(112.dp).pointerInput(onClick) { detectTapGestures { onClick() } },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .tvInitialFocus(ready = profile.isCurrent)
                .tvFocusMemory()
                .tvFocusScale()
                .onFocusChanged { focused = it.isFocused }
                .border(3.dp, outline, CircleShape)
                .padding(5.dp)
                .clip(CircleShape)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    // On a television the ring around the picture is enough.
                    indication = if (LocalIsTv.current) null else LocalIndication.current,
                    onClick = onClick,
                ),
        ) { ProfileImage(profile.imageUrl, profile.name, 92.dp) }
        Text(profile.name, color = TextPrimary, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            listOfNotNull("Admin".takeIf { profile.isMaster }, "PIN".takeIf { profile.hasPin }).joinToString(" \u00b7 "),
            color = AccentPurple,
            fontSize = 12.sp,
        )
    }
}
