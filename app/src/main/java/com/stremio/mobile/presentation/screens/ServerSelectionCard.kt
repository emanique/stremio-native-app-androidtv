package com.stremio.mobile.presentation.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import com.stremio.mobile.server.FoundServer
import com.stremio.mobile.server.ServerSearch
import kotlinx.coroutines.launch
import com.stremio.mobile.presentation.components.tvTextFieldKeys
import com.stremio.mobile.core.theme.overlayTint
import com.stremio.mobile.core.theme.TextPrimary
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stremio.mobile.core.theme.AccentPurple
import com.stremio.mobile.core.theme.MutedText
import com.stremio.mobile.presentation.components.ThemedButton
import com.stremio.mobile.presentation.components.ThemedCard
import com.stremio.mobile.presentation.components.ThemedTextButton
import com.stremio.mobile.server.ServerSelection
import com.stremio.mobile.server.ServerSelectionStore

@Composable
fun ServerSelectionCard(
    selection: ServerSelection,
    onUse: (String) -> Unit,
    onAdd: (String) -> Boolean,
    onRemove: (String) -> Unit,
) {
    var newServer by rememberSaveable { mutableStateOf("") }
    var isInvalid by rememberSaveable { mutableStateOf(false) }

    ThemedCard(modifier = Modifier.fillMaxWidth(), cornerRadius = 20.dp) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Streaming server", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            Text(
                "Server used for playback and the MyPlaylist add-on.",
                color = MutedText,
                fontSize = 12.sp,
            )
            selection.servers.forEach { url ->
                val inUse = url == selection.selected
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = when (url) {
                                ServerSelectionStore.LOCAL_URL -> "This device"
                                else -> "Central server"
                            },
                            color = if (inUse) AccentPurple else TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(url, color = MutedText, fontSize = 11.sp)
                    }
                    if (inUse) {
                        Text("In use", color = AccentPurple, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
                    } else {
                        ThemedTextButton(text = "Use", onClick = { onUse(url) })
                        if (url != ServerSelectionStore.LOCAL_URL) {
                            ThemedTextButton(text = "Delete", onClick = { onRemove(url) })
                        }
                    }
                }
            }
            NetworkSearch(selection = selection, onUse = onUse)
            OutlinedTextField(
                value = newServer,
                onValueChange = {
                    newServer = it
                    isInvalid = false
                },
                modifier = Modifier.tvTextFieldKeys().fillMaxWidth(),
                label = { Text("Add streaming server") },
                placeholder = { Text("http://192.168.1.10:11470", color = MutedText) },
                supportingText = if (isInvalid) {
                    { Text("This is not a valid http or https address.") }
                } else {
                    null
                },
                isError = isInvalid,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    errorTextColor = TextPrimary,
                    focusedBorderColor = AccentPurple,
                    unfocusedBorderColor = overlayTint(0.3f),
                    focusedLabelColor = MutedText,
                    unfocusedLabelColor = MutedText,
                    cursorColor = AccentPurple,
                ),
            )
            ThemedButton(
                onClick = {
                    if (onAdd(newServer)) newServer = "" else isInvalid = true
                },
                enabled = newServer.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("Save")
            }
        }
    }
}

/** Finds the central servers of the local network, so that no address has to be typed. */
@Composable
private fun NetworkSearch(selection: ServerSelection, onUse: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isSearching by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<FoundServer>?>(null) }
    var isRefused by remember { mutableStateOf(false) }
    val firstUse = remember { FocusRequester() }
    val searchButton = remember { FocusRequester() }
    val firstOther = found.orEmpty().firstOrNull { ServerSearch.addressFor(it, selection) != selection.selected }

    fun search() {
        isRefused = false
        isSearching = true
        found = null
        scope.launch {
            try {
                found = ServerSearch.search(context)
            } finally {
                isSearching = false
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) search() else isRefused = true
    }

    ThemedButton(
        onClick = {
            val needsPermission = Build.VERSION.SDK_INT >= 37 &&
                context.checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED
            // Never disabled while it searches: on a TV the focus would be lost.
            if (!isSearching) {
                if (needsPermission) permission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK) else search()
            }
        },
        // With a remote control, Down would skip the small "Use" button and open the keyboard.
        modifier = Modifier
            .focusRequester(searchButton)
            .focusProperties { if (firstOther != null) down = firstUse }
            .fillMaxWidth(),
    ) {
        Text(if (isSearching) "Searching the network\u2026" else "Search for servers on the network")
    }
    val message = when {
        isRefused -> "Without the local network permission the app cannot look for servers."
        found?.isEmpty() == true -> "No central server found. It has to be on and on the same network as this device."
        else -> null
    }
    if (message != null) Text(message, color = MutedText, fontSize = 12.sp)
    found.orEmpty().forEach { server ->
        val address = ServerSearch.addressFor(server, selection)
        val inUse = address == selection.selected
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "${server.name} (v${server.version})",
                    color = if (inUse) AccentPurple else TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(address, color = MutedText, fontSize = 11.sp)
            }
            if (inUse) {
                Text("In use", color = AccentPurple, fontSize = 13.sp, modifier = Modifier.padding(start = 8.dp))
            } else {
                ThemedTextButton(
                    text = "Use",
                    onClick = {
                        // This button goes away: without this the focus would jump to the menu.
                        searchButton.requestFocus()
                        onUse(address)
                    },
                    modifier = if (server == firstOther) Modifier.focusRequester(firstUse) else Modifier,
                )
            }
        }
    }
}
