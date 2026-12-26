package com.rommmobile.app.qa

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VideogameAsset
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.rommmobile.app.R
import com.rommmobile.app.core.design.*
import com.rommmobile.app.core.input.*
import com.rommmobile.app.feature.search.ClassicSuggestions
import com.rommmobile.app.feature.search.PopoSuggestions
import com.rommmobile.app.feature.search.SearchPanel

/** Offline debug fixture: runs the same Compose panel and controller translation as the Search tab. */
class PopoDeckQaActivity : ComponentActivity() {
    private val bus by lazy { GamepadBus(lifecycleScope) }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val theme = when (intent.getStringExtra("theme")) {
            "light" -> ThemeMode.LIGHT
            "dark" -> ThemeMode.DARK
            else -> ThemeMode.POPO
        }
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = theme == ThemeMode.LIGHT
            isAppearanceLightNavigationBars = theme == ThemeMode.LIGHT
        }
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            RommTheme(theme) {
                CompositionLocalProvider(LocalGamepad provides bus) {
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                        if (RommTheme.isPopo) PopoBackdrop()
                        Fixture()
                    }
                }
            }
        }
    }
    @Suppress("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        bus.remapKey(event, { super.dispatchKeyEvent(it) }, { onBackPressedDispatcher.onBackPressed() })

    @Composable private fun Fixture() {
        var query by remember { mutableStateOf("") }
        var shown by remember { mutableStateOf(false) }
        val recent = remember { mutableStateListOf("Afterglow", "Crimson Moon") }
        val games = listOf("Afterglow", "Blue Shift", "Crimson Moon", "Deep Reef", "Ember Peak", "Fern Garden", "Golden Coast", "Hypernova")
        val results = games.flatMap { game -> listOf(game, "$game II", "$game III") }.filter { it.contains(query.trim(), true) }
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                SearchPanel(query, { query = it }, { recent.remove(it); recent.add(0, it) }, { shown = it }) { open, close ->
                    if (query.trim().length < 2) {
                        val choose: (String) -> Unit = { query = it; close() }
                        val remove: (String) -> Unit = { recent.remove(it) }
                        if (RommTheme.isPopo) PopoSuggestions(query, recent, choose, remove)
                        else ClassicSuggestions(query, recent, open, choose, remove)
                    } else {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 7.dp)) {
                            if (results.isEmpty()) Text(stringResource(R.string.search_no_results, query))
                            results.forEachIndexed { index, title ->
                                Row(Modifier.fillMaxWidth().height(47.dp)
                                    .background(if (index == 0) RommTheme.colors.surface else Color.Transparent)
                                    .clickable { close() }.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(if (RommTheme.isPopo) PopoIcons.Installed else Icons.Rounded.VideogameAsset,
                                        null, Modifier.size(19.dp), tint = RommTheme.colors.primaryLighten)
                                    Spacer(Modifier.width(10.dp))
                                    Text(title, style = MaterialTheme.typography.titleSmall)
                                    Spacer(Modifier.weight(1f))
                                    Text(listOf("Dreamcast","Nintendo 64","Arcade")[index%3], style = MaterialTheme.typography.bodyMedium, color = RommTheme.colors.onSurfaceMuted)
                                }
                            }
                        }
                    }
                }
            }
            if (!shown) Row(Modifier.fillMaxWidth().height(62.dp).background(RommTheme.colors.surface), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Text("TEST OFFLINE", style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
