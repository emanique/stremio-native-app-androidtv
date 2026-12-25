package com.stremio.mobile.presentation.screens

import com.stremio.mobile.presentation.components.tvTextFieldKeys
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stremio.mobile.core.theme.AccentPurple
import com.stremio.mobile.core.theme.DialogSurface
import com.stremio.mobile.core.theme.MutedText
import com.stremio.mobile.core.theme.TextPrimary
import com.stremio.mobile.data.repository.AccountProfile
import com.stremio.mobile.presentation.components.ProfileImage
import com.stremio.mobile.presentation.components.ThemedButton
import com.stremio.mobile.presentation.components.ThemedCard
import com.stremio.mobile.presentation.components.ThemedTextButton

data class AccountProfilesUiState(
    val profiles: List<AccountProfile> = emptyList(),
    val isLoading: Boolean = false,
    val error: String? = null,
)

class AccountProfilesActions(
    val onLoad: () -> Unit,
    /** Opens "Who's watching?", the only place where the profile is switched. */
    val onOpenPicker: () -> Unit,
    val onSwitch: (AccountProfile, pin: String) -> Unit,
    /** Creates a profile when the given one is null. */
    val onSave: (AccountProfile?, name: String, avatar: Int?, pin: String) -> Unit,
    val onDelete: (AccountProfile) -> Unit,
)

@Composable
fun AccountProfilesScreen(state: AccountProfilesUiState, actions: AccountProfilesActions, onBack: () -> Unit) {
    var editing by remember { mutableStateOf<AccountProfile?>(null) }
    var isCreating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<AccountProfile?>(null) }

    LaunchedEffect(Unit) { actions.onLoad() }

    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsHeader(title = "Profiles", onBack = onBack)
        Text(
            "The profiles of your Stremio account, the same as in the web player and on the computer. They share the add-ons; each one has its own library and progress.",
            color = MutedText,
            fontSize = 12.sp,
        )
        state.error?.let { Text(it, color = Color(0xFFE57373), fontSize = 13.sp) }
        if (state.isLoading) Text("Loading...", color = MutedText, fontSize = 13.sp)

        state.profiles.forEach { profile ->
            ThemedCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 16.dp) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ProfileImage(profile.imageUrl, profile.name, 48.dp)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(profile.name, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            val details = listOfNotNull(
                                if (profile.isMaster) "Main profile" else null,
                                if (profile.hasPin) "PIN" else null,
                            )
                            if (details.isNotEmpty()) Text(details.joinToString(" · "), color = MutedText, fontSize = 12.sp)
                        }
                        if (profile.isCurrent) Text("In use", color = AccentPurple, fontSize = 13.sp)
                    }
                    Row {
                        ThemedTextButton("Edit", { editing = profile }, enabled = !state.isLoading)
                        if (!profile.isMaster && !profile.isCurrent) {
                            ThemedTextButton("Delete", { deleting = profile }, enabled = !state.isLoading)
                        }
                    }
                }
            }
        }
        if (state.profiles.isNotEmpty()) {
            ThemedButton(
                text = "Switch profile",
                onClick = actions.onOpenPicker,
                enabled = !state.isLoading,
                modifier = Modifier.fillMaxWidth(),
            )
            ThemedButton(
                text = "New profile",
                onClick = { isCreating = true },
                enabled = !state.isLoading,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    if (isCreating || editing != null) {
        val profile = editing
        var name by remember(profile) { mutableStateOf(profile?.name.orEmpty()) }
        var avatar by remember(profile) { mutableStateOf(if (profile == null) 0 else profile.avatar) }
        var pin by remember(profile) { mutableStateOf("") }
        val close = {
            isCreating = false
            editing = null
        }
        ProfileDialog(
            title = if (profile == null) "New profile" else "Edit profile",
            confirm = "Save",
            isValid = name.isNotBlank(),
            onConfirm = {
                close()
                actions.onSave(profile, name.trim(), avatar, pin)
            },
            onDismiss = close,
        ) {
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.tvTextFieldKeys().fillMaxWidth())
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(AccountProfile.AVATAR_COUNT) { index ->
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .border(2.dp, if (avatar == index) AccentPurple else Color.Transparent, CircleShape)
                            .clickable { avatar = index }
                            .padding(4.dp),
                    ) { ProfileImage(AccountProfile.avatarUrl(index), "", 48.dp) }
                }
            }
            PinField(pin, "PIN (optional)") { pin = it }
        }
    }

    deleting?.let { profile ->
        ProfileDialog(
            title = "Delete ${profile.name}?",
            confirm = "Delete",
            isValid = true,
            onConfirm = {
                deleting = null
                actions.onDelete(profile)
            },
            onDismiss = { deleting = null },
        ) {
            Text(
                "The profile, its library and its progress are deleted from the Stremio account, on every device. The films in the server's cache are kept.",
                color = MutedText,
                fontSize = 14.sp,
            )
        }
    }
}

@Composable
internal fun ProfileDialog(
    title: String,
    confirm: String,
    isValid: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { content() } },
        confirmButton = { ThemedButton(text = confirm, onClick = onConfirm, enabled = isValid) },
        dismissButton = { ThemedTextButton("Cancel", onDismiss) },
        containerColor = DialogSurface,
    )
}

@Composable
internal fun PinField(value: String, label: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { text -> onChange(text.filter { it.isDigit() }) },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.tvTextFieldKeys().fillMaxWidth(),
    )
}
