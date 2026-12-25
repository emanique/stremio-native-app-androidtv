package com.stremio.mobile.presentation.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.stremio.mobile.core.theme.AccentPurple
import com.stremio.mobile.core.theme.GlassSurface
import com.stremio.mobile.core.theme.MutedText
import com.stremio.mobile.core.theme.StremioBackgroundBrush
import com.stremio.mobile.core.theme.TextPrimary
import com.stremio.mobile.data.model.CatalogItem
import com.stremio.mobile.data.model.CatalogShelf
import com.stremio.mobile.presentation.components.TvRailWidth
import com.stremio.mobile.presentation.components.requestTvFocus
import com.stremio.mobile.presentation.components.tvTextFieldKeys

/** Search of a television: the field gives way to the description of the film once a result is in focus. */
@Composable
internal fun TvSearchScreen(
    query: String,
    results: CatalogShelf,
    shelves: List<CatalogShelf>,
    contentFocus: FocusRequester,
    onQueryChange: (String) -> Unit,
    onOpen: (CatalogItem) -> Unit,
) {
    var fieldValue by remember { mutableStateOf(TextFieldValue(query, TextRange(query.length))) }
    var isInResults by remember { mutableStateOf(false) }
    var isSubmitted by remember { mutableStateOf(false) }
    val field = remember { FocusRequester() }
    val firstResults = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val hasResults = shelves.isNotEmpty() && query.isNotBlank()

    LaunchedEffect(Unit) { requestTvFocus(field) }
    LaunchedEffect(isSubmitted, hasResults) {
        if (isSubmitted && hasResults) {
            requestTvFocus(firstResults)
            isSubmitted = false
        }
    }
    BackHandler(enabled = isInResults) { runCatching { field.requestFocus() } }

    Box(modifier = Modifier.fillMaxSize().background(StremioBackgroundBrush)) {
        if (hasResults) {
            TvBrowseScreen(
                shelves = shelves.mapIndexed { index, shelf -> shelf.toTvShelf(key = "$index-${shelf.title}") },
                emptyText = "",
                contentFocus = firstResults,
                onOpen = onOpen,
                modifier = Modifier.onFocusChanged { isInResults = it.hasFocus },
                takesFocus = false,
                showsDescription = isInResults,
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.align(Alignment.Center).padding(start = TvRailWidth),
            ) {
                when {
                    results.isLoading -> TvLoading()
                    query.isNotBlank() -> Text(
                        text = results.error ?: "No results for \"$query\".",
                        color = MutedText,
                        fontSize = 16.sp,
                    )
                    else -> {
                        Icon(Icons.Outlined.Movie, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(38.dp))
                        Text(text = "Movies, series and more", color = TextPrimary, fontSize = 16.sp)
                    }
                }
            }
        }
        OutlinedTextField(
            value = fieldValue,
            onValueChange = {
                val hasChanged = it.text != fieldValue.text
                fieldValue = it
                if (hasChanged) onQueryChange(it.text)
            },
            placeholder = { Text(text = "You can search anything...", color = MutedText, fontSize = 16.sp) },
            leadingIcon = {
                Icon(Icons.Outlined.Search, contentDescription = null, tint = TextPrimary, modifier = Modifier.size(22.dp))
            },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                keyboard?.hide()
                isSubmitted = true
            }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = GlassSurface,
                unfocusedContainerColor = GlassSurface,
                focusedBorderColor = Color.Transparent,
                unfocusedBorderColor = Color.Transparent,
                cursorColor = AccentPurple,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary,
            ),
            modifier = Modifier
                .tvTextFieldKeys()
                .focusRequester(contentFocus)
                .focusRequester(field)
                .fillMaxWidth()
                .padding(start = TvRailWidth + TvContentStart, end = 24.dp, top = 17.dp)
                .alpha(if (isInResults) 0f else 1f),
        )
    }
}
