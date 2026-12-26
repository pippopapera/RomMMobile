package com.rommmobile.app.feature.main

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Collections
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.SdStorage
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SportsEsports
import com.rommmobile.app.core.design.RommIcon as Icon
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.sp
import com.rommmobile.app.core.design.PopoIcons
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.activity.compose.BackHandler
import com.rommmobile.app.R
import com.rommmobile.app.core.design.NavMode
import com.rommmobile.app.core.design.PadBar
import com.rommmobile.app.core.design.RommTheme
import com.rommmobile.app.core.design.StatusPill
import com.rommmobile.app.core.design.gamepadFocus
import com.rommmobile.app.core.input.GamepadAction
import com.rommmobile.app.feature.collections.CollectionsScreen
import com.rommmobile.app.feature.downloads.DownloadMiniBar
import com.rommmobile.app.feature.downloads.DownloadsScreen
import com.rommmobile.app.feature.platforms.LocalPlatformsScreen
import com.rommmobile.app.feature.platforms.PlatformsScreen
import com.rommmobile.app.feature.search.SearchScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

private val Section.icon: ImageVector
    get() = when (this) {
        Section.PLATFORMS -> Icons.Rounded.SportsEsports
        Section.COLLECTIONS -> Icons.Rounded.Collections
        Section.LOCAL -> Icons.Rounded.SdStorage
        Section.SEARCH -> Icons.Rounded.Search
        Section.DOWNLOADS -> Icons.Rounded.Download
        Section.SETTINGS -> Icons.Rounded.Settings
    }

private val Section.labelRes: Int
    get() = when (this) {
        Section.PLATFORMS -> R.string.section_platforms
        Section.COLLECTIONS -> R.string.section_collections
        Section.LOCAL -> R.string.section_local
        Section.SEARCH -> R.string.section_search
        Section.DOWNLOADS -> R.string.section_downloads
        Section.SETTINGS -> R.string.section_settings
    }

/**
 * Shell for all six sections. Rail on the left for short or wide screens,
 * bottom bar on taller compact layouts. L2/R2 cycle sections, R3 opens the queue. L1/R1 are
 * left to the letter index of whatever list is showing.
 */
@Composable
internal fun MainScaffold(
    appVm: AppViewModel,
    tabs: MutableStateFlow<HomeTabs>,
    onOpenLibrary: (LibraryRoute) -> Unit,
    onOpenGame: (Int) -> Unit,
    settings: @Composable (onBack: () -> Unit) -> Unit,
) {
    val layout = RommTheme.layout
    val selection by tabs.collectAsStateWithLifecycle()
    val section = selection.section
    fun select(destination: Section) = tabs.update { it.select(destination) }
    val onOpenDownloads: () -> Unit = { select(Section.DOWNLOADS) }
    val onBack: () -> Unit = { tabs.update { it.back() } }
    var searchKeyboard by remember { mutableStateOf(false) }
    val typing = section == Section.SEARCH && searchKeyboard
    // Screens inside Home register later so a keyboard, filter or modal gets first refusal.
    BackHandler(enabled = section != Section.PLATFORMS, onBack = onBack)
    val holder = rememberSaveableStateHolder()
    val openCount by appVm.openDownloadCount.collectAsStateWithLifecycle()

    // Silent by design: the rail highlights the section L2/R2 move between, and the queue bar
    // shows where R3 lands. Nothing is drawn here; the shell has no bar of its own.
    PadBar {
        silent(GamepadAction.PREV_SECTION) { tabs.update { it.previous() } }
        silent(GamepadAction.NEXT_SECTION) { tabs.update { it.next() } }
        silent(GamepadAction.OPEN_SEARCH) { select(Section.SEARCH) }
        silent(GamepadAction.OPEN_DOWNLOADS) { select(Section.DOWNLOADS) }
    }

    val content: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier) {
            holder.SaveableStateProvider(section.name) {
                when (section) {
                    Section.PLATFORMS -> PlatformsScreen(appVm = appVm, onOpenLibrary = onOpenLibrary, onOpenGame = onOpenGame, onOpenDownloads = onOpenDownloads)
                    Section.COLLECTIONS -> CollectionsScreen(onOpenLibrary = onOpenLibrary)
                    Section.LOCAL -> LocalPlatformsScreen(appVm = appVm, onOpenLibrary = onOpenLibrary)
                    Section.SEARCH -> SearchScreen(onOpenGame = onOpenGame, onOpenDownloads = onOpenDownloads,
                        onKeyboardChange = { searchKeyboard = it })
                    Section.DOWNLOADS -> DownloadsScreen(onBack = onBack)
                    Section.SETTINGS -> settings(onBack)
                }
            }
        }
    }

    // Keep the content at the same composition site when a rotation moves
    // the navigation controls. Recreating the active tab resets keyboard focus.
    val bottom = layout.navMode == NavMode.BOTTOM_BAR
    Row(Modifier.fillMaxSize()) {
        if (!bottom) Rail(
            mode = layout.navMode,
            selected = section,
            onSelect = ::select,
            openCount = openCount,
        )
        Column(Modifier.weight(1f).fillMaxHeight()) {
            content(Modifier.weight(1f).fillMaxWidth())
            if (!typing && !section.isUtility) DownloadMiniBar(onClick = onOpenDownloads)
            if (bottom && !typing) BottomBar(
                selected = section,
                onSelect = ::select,
                openCount = openCount,
            )
        }
    }
}

@Composable
private fun Modifier.sectionFocus(selected: Int, requesters: List<FocusRequester>): Modifier {
    var hasFocus by remember { mutableStateOf(false) }
    // L2/R2 replace the content. Compose can relocate the cursor to the bar when the
    // previously focused card disappears. Keep it on the active tab across subsequent
    // switches, without moving focus out of the content or trapping D-pad navigation.
    LaunchedEffect(selected, hasFocus) {
        if (hasFocus) requesters[selected].requestFocus()
    }
    return this
        .onFocusChanged { hasFocus = it.hasFocus }
        .focusProperties { onEnter = { requesters[selected].requestFocus() } }
        .focusGroup()
}

@Composable
private fun Rail(
    mode: NavMode,
    selected: Section,
    onSelect: (Section) -> Unit,
    openCount: Int,
) {
    val colors = RommTheme.colors
    val requesters = remember { List(Section.entries.size) { FocusRequester() } }
    // Fit all six items inside the usable height, excluding system bars, overscan and margins.
    BoxWithConstraints(Modifier.fillMaxHeight().width(mode.railWidth).background(colors.surface)) {
        val short = maxHeight < 355.dp
        val labels = mode.showLabels && maxHeight >= 435.dp && RommTheme.layout.fontScale <= 1.25f
        val padding = if (short) 4.dp else 8.dp
        val gap = if (short) 2.dp else 4.dp
        val count = Section.entries.size
        val available = maxHeight - padding * 2 - gap * (count - 1)
        val itemHeight = minOf(if (labels) 64.dp else 42.dp, (available / count).coerceAtLeast(1.dp))
        Column(
            Modifier.fillMaxSize().sectionFocus(selected.ordinal, requesters).padding(vertical = padding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (RommTheme.isPopo && available - itemHeight * count >= 40.dp) {
                Icon(PopoIcons.Cat, null, tint = colors.primary, modifier = Modifier.padding(bottom = 12.dp).size(28.dp))
            }
            Section.entries.forEachIndexed { i, section ->
                if (i > 0) Spacer(Modifier.height(gap))
                if (section == Section.DOWNLOADS) Spacer(Modifier.weight(1f))
                RailItem(
                    icon = section.icon,
                    label = stringResource(section.labelRes),
                    selected = selected == section,
                    showLabel = labels,
                    badge = openCount.takeIf { section == Section.DOWNLOADS && it > 0 }?.toString(),
                    onClick = { onSelect(section) },
                    modifier = Modifier.height(itemHeight).focusRequester(requesters[i]),
                )
            }
        }
    }
}

@Composable
private fun RailItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    showLabel: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
) {
    val colors = RommTheme.colors
    val shape = MaterialTheme.shapes.large
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp)
            // Scale alone says where the cursor is, so it is a touch stronger than on a cover; a
            // label sliding in underneath only made the item jump in height on every pass.
            .gamepadFocus(shape, scale = 1.12f)
            .clip(shape)
            .background(if (selected && RommTheme.isPopo) colors.primary else if (selected) colors.primary.copy(alpha = 0.22f) else colors.surface)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            Icon(icon, contentDescription = label, tint = if (RommTheme.isPopo) { if(selected) colors.background else colors.primaryLighten } else if (selected) colors.primaryLighten else colors.onSurface, modifier = Modifier.size(24.dp))
            if (badge != null) {
                StatusPill(badge, colors.primaryDarken, modifier = Modifier.align(Alignment.TopEnd).padding(start = 14.dp))
            }
        }
        if (showLabel) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = if (RommTheme.isPopo && selected) colors.background else if (selected) colors.primaryLighten else colors.onSurfaceMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

@Composable
private fun BottomBar(
    selected: Section,
    onSelect: (Section) -> Unit,
    openCount: Int,
) {
    val colors = RommTheme.colors
    val layout = RommTheme.layout
    val requesters = remember { List(Section.entries.size) { FocusRequester() } }
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .height(if(RommTheme.isPopo) 62.dp else layout.bottomBarHeight)
            .then(if (RommTheme.isPopo) Modifier.drawBehind { drawLine(colors.primaryLighten.copy(alpha=.45f), Offset.Zero, Offset(size.width,0f), 2.dp.toPx()) } else Modifier)
            .sectionFocus(selected.ordinal, requesters)
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Section.entries.forEachIndexed { i, section ->
            BottomItem(
                section.icon, stringResource(section.labelRes), selected == section,
                Modifier.weight(1f).focusRequester(requesters[i]),
                badge = openCount.takeIf { section == Section.DOWNLOADS && it > 0 }?.toString(),
                onClick = { onSelect(section) },
            )
        }
    }
}

@Composable
private fun BottomItem(icon: ImageVector, label: String, selected: Boolean, modifier: Modifier, badge: String? = null, onClick: () -> Unit) {
    val colors = RommTheme.colors
    val shape = MaterialTheme.shapes.large
    Column(
        modifier
            .padding(horizontal = 2.dp, vertical = 5.dp)
            .gamepadFocus(shape, scale = 1.12f)
            .clip(shape)
            .then(if(RommTheme.isPopo && selected) Modifier.background(colors.primary) else Modifier)
            .clickable(onClick = onClick)
            .padding(vertical = if(RommTheme.isPopo) 3.dp else 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .then(if (RommTheme.isPopo) Modifier else Modifier.clip(CircleShape).background(if (selected) colors.primary.copy(alpha = 0.22f) else colors.surface))
                .padding(horizontal = if(RommTheme.isPopo) 6.dp else 14.dp, vertical = 3.dp)
        ) {
            Icon(icon, contentDescription = label, tint = if (RommTheme.isPopo) { if(selected) colors.background else colors.primaryLighten } else if (selected) colors.primaryLighten else colors.onSurface, modifier = Modifier.size(24.dp))
            if (badge != null) StatusPill(badge, colors.primaryDarken, modifier = Modifier.align(Alignment.TopEnd))
        }
        if (!RommTheme.isPopo || (RommTheme.layout.widthDp >= 420 && RommTheme.layout.fontScale <= 1.1f)) Text(label, style = MaterialTheme.typography.labelSmall, overflow = TextOverflow.Ellipsis, color = if (RommTheme.isPopo && selected) colors.background else if (selected) colors.primaryLighten else colors.onSurfaceMuted, maxLines = 1)
    }
}
