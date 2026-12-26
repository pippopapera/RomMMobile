package com.rommmobile.app.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.rommmobile.app.R
import com.rommmobile.app.core.design.EmptyState
import com.rommmobile.app.core.design.PillShape
import com.rommmobile.app.core.design.RommTheme
import com.rommmobile.app.core.design.RommTopBar
import com.rommmobile.app.core.design.SectionHeader
import com.rommmobile.app.core.design.gamepadFocusRing
import com.rommmobile.app.core.input.rememberHasGamepad
import com.rommmobile.app.data.db.RecentSearchDao
import com.rommmobile.app.data.db.RecentSearchEntity
import com.rommmobile.app.data.repo.LibrarySource
import com.rommmobile.app.feature.library.LibraryContent
import com.rommmobile.app.feature.library.libraryViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SearchViewModel @Inject constructor(private val dao: RecentSearchDao) : ViewModel() {
    val recent: StateFlow<List<String>> = dao.observeRecent().map { l -> l.map { it.term } }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    fun remember(term: String) = viewModelScope.launch { if (term.length >= 2) dao.upsert(RecentSearchEntity(term.trim(), System.currentTimeMillis())) }
    fun forget(term: String) = viewModelScope.launch { dao.delete(term) }
}

@Composable
fun SearchScreen(onOpenGame: (Int) -> Unit, onOpenDownloads: () -> Unit, onKeyboardChange: (Boolean) -> Unit = {}) {
    val searchVm: SearchViewModel = hiltViewModel()
    val vm = libraryViewModel(LibrarySource.Search)
    val recent by searchVm.recent.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    var text by rememberSaveable { mutableStateOf(state.searchTerm) }
    var showSort by remember { mutableStateOf(false) }
    fun query(value: String) { text = value; vm.setSearchTerm(value) }
    // A saved query outlives the pager when Android reclaims the process.
    LaunchedEffect(vm) {
        if (vm.state.value.searchTerm != text) vm.setSearchTerm(text)
    }
    val hasQuery = text.trim().length >= 2
    val results: @Composable (Modifier, Boolean) -> Unit = { modifier, keyboardOpen ->
        LaunchedEffect(text) { kotlinx.coroutines.delay(1500); searchVm.remember(text.trim()) }
        LibraryContent(
            vm = vm, modifier = modifier, showPlatform = true,
            onOpenGame = onOpenGame, onOpenDownloads = onOpenDownloads,
            showSort = showSort, onShowSort = { showSort = it },
            emptyMessage = stringResource(R.string.search_no_results, text),
            handleDownloadsShortcut = false, searchDeckOpen = keyboardOpen,
        )
    }
    if (RommTheme.isPopo) {
        PopoSearchPanel(text, ::query, { searchVm.remember(it) }, onKeyboardChange) { keyboardOpen, dismiss ->
            if (hasQuery) results(Modifier.fillMaxSize(), keyboardOpen)
            else PopoSuggestions(text, recent, { query(it); dismiss() }, { searchVm.forget(it) })
        }
    } else {
        Column(Modifier.fillMaxSize()) {
            RommTopBar(title = stringResource(R.string.section_search))
            ClassicSearchField(text, ::query, { searchVm.remember(text.trim()) })
            if (hasQuery) results(Modifier.weight(1f), false)
            else ClassicSuggestions(recent, ::query, { searchVm.forget(it) })
        }
    }
}

@Composable
private fun ClassicSearchField(text: String, onChange: (String) -> Unit, onSubmit: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val hasPad by rememberHasGamepad()
    // Let handheld users browse suggestions without opening the keyboard on entry.
    LaunchedEffect(hasPad) { if (!hasPad && text.isEmpty()) focus.requestFocus() }
    OutlinedTextField(
        value = text,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text(stringResource(R.string.search_placeholder)) },
        leadingIcon = { Icon(Icons.Rounded.Search, null) },
        trailingIcon = {
            if (text.isNotEmpty()) IconButton(onClick = { onChange("") }) {
                Icon(Icons.Rounded.Close, stringResource(R.string.action_clear))
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide(); onSubmit() }),
        modifier = Modifier.fillMaxWidth().padding(horizontal = RommTheme.layout.padding, vertical = 4.dp)
            .focusRequester(focus).nativeFieldKeys(),
    )
}

@Composable
private fun ClassicSuggestions(recent: List<String>, choose: (String) -> Unit, remove: (String) -> Unit) {
    if (recent.isEmpty()) {
        EmptyState(Icons.Rounded.Search, stringResource(R.string.search_hint_title), subtitle = stringResource(R.string.search_hint_body))
        return
    }
    val colors = RommTheme.colors
    SectionHeader(stringResource(R.string.search_recent))
    FlowRow(
        Modifier.padding(horizontal = RommTheme.layout.padding),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        recent.forEach { term ->
            Row(
                Modifier.gamepadFocusRing(PillShape).clip(PillShape).background(colors.surface)
                    .clickable { choose(term) }.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.History, null, tint = colors.onSurfaceMuted, modifier = Modifier.height(14.dp))
                Spacer(Modifier.padding(2.dp))
                Text(term, style = MaterialTheme.typography.labelLarge)
                IconButton(onClick = { remove(term) }, modifier = Modifier.height(24.dp)) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.action_delete), modifier = Modifier.height(12.dp))
                }
            }
        }
    }
}
