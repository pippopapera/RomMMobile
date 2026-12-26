package com.rommmobile.app.feature.search

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardCapslock
import androidx.compose.material.icons.rounded.KeyboardHide
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rommmobile.app.R
import com.rommmobile.app.core.design.*
import com.rommmobile.app.core.input.ModalScope
import com.rommmobile.app.core.input.rememberHasGamepad
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

// Constrain enlargement only inside fixed-size controls. Forms and results keep the system scale.
@Composable
internal fun DeckScale(maxScale: Float, content: @Composable () -> Unit) {
    val d = LocalDensity.current
    val scaled = remember(d, maxScale) { Density(d.density, minOf(d.fontScale, maxScale)) }
    CompositionLocalProvider(LocalDensity provides scaled, content = content)
}

private val popoLime = Color(0xFFBAF65A)
private val popoCyan = Color(0xFF51F5EA)
private val popoViolet = Color(0xFFD4BAFF)
private val deckCut = CutCornerShape(topStart = 4.dp, bottomEnd = 4.dp)

/**
 * The field is drawn and edited here. Neither it nor a key creates an Android input connection.
 * Results stay mounted while the keyboard opens, closes and changes pages.
 */
@Composable
internal fun SearchPanel(
    text: String,
    onText: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onKeyboardChange: (Boolean) -> Unit,
    results: @Composable (Boolean, () -> Unit) -> Unit,
) {
    val change by rememberUpdatedState(onKeyboardChange)
    val kb = rememberDeck(text, onText, startOpen = false, onOpen = { change(true) }) { submit ->
        change(false)
        if (submit && text.trim().length >= 2) onSubmit(text.trim())
    }
    val fieldFocus = remember { FocusRequester() }
    val deckFocus = remember { FocusRequester() }
    val hasQuery = text.trim().length >= 2
    val shown = kb.open
    val popo = RommTheme.isPopo
    val editing = shown || (popo && text.isNotEmpty())
    val inputMode = LocalInputModeManager.current
    val hasGamepad by rememberHasGamepad()
    LaunchedEffect(shown, hasQuery, hasGamepad) {
        if (shown) deckFocus.requestFocus()
        else if (!hasQuery) {
            // After a tap on the tab, the first A must already target the field.
            if (hasGamepad) inputMode.requestInputMode(InputMode.Keyboard)
            fieldFocus.requestFocus()
        }
    }
    DisposableEffect(Unit) { onDispose { change(false) } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelHeight = maxHeight
        val panelWidth = maxWidth
        val small = maxHeight < 360.dp
        val tiny = maxHeight < 270.dp
        val c = RommTheme.colors
        val rowHeight = (maxHeight * .093f).coerceIn(if (tiny) 25.dp else 30.dp, 49.dp)
        Column(Modifier.fillMaxSize().onPreviewKeyEvent { kb.physicalKey(it.nativeKeyEvent) }) {
            if (!editing) {
                RommTopBar(title = stringResource(R.string.section_search), district = if (popo) R.drawable.popo_roofs else null)
            }
            val normalHeight = if (tiny) 63.dp else if (small) 78.dp else (panelHeight * .235f).coerceIn(92.dp, 134.dp)
            if (!popo) {
                QueryLine(text, shown, fieldFocus, small, openField = kb::openDeck, clear = { onText("") },
                    modifier = Modifier.padding(horizontal = RommTheme.layout.padding, vertical = 4.dp))
                Box(Modifier.weight(1f).fillMaxWidth()) { results(shown) { kb.close() } }
            } else NetrunnerPane(shown, kb.stroke, minimum = normalHeight * 1.15f) { aside ->
                val cyan = popoCyan
                val height = if (aside && RommTheme.layout.fontScale <= 1.1f) minOf(88.dp, normalHeight) else normalHeight
                DeckScale(if (tiny) 1.1f else 1.3f) {
                    Box(Modifier.fillMaxWidth().height(if (editing) height else 58.dp)) {
                        if (editing) {
                            Image(ImageBitmap.imageResource(R.drawable.popo_roofs), null,
                                Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.65f),
                                contentScale = ContentScale.Crop, filterQuality = FilterQuality.None)
                            Box(Modifier.matchParentSize().background(Brush.horizontalGradient(
                                0f to c.background, .5f to c.background, 1f to c.background.copy(alpha = .38f))))
                        }
                        Row(Modifier.fillMaxSize().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (small) 2.dp else 5.dp)) {
                                if (editing) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                    Text(stringResource(R.string.section_search), style = MaterialTheme.typography.titleLarge,
                                        fontSize = (if (small) 17 else 24).sp, lineHeight = (if (small) 18 else 26).sp, color = c.primary)
                                    if (!small && panelWidth >= 365.dp) {
                                        Icon(PopoIcons.Paw, null, Modifier.size(13.dp), tint = cyan)
                                        Text("NETRUNNER", fontSize = 11.sp, color = cyan, fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                                    }
                                }
                                QueryLine(text, kb.open, fieldFocus, small,
                                    openField = kb::openDeck,
                                    clear = { onText(""); kb.pulse(DeckKey("clear", 17, 3)) })
                            }
                            if (editing && !aside) PopoNetrunner(
                                Modifier.padding(start = 4.dp).size(height.coerceAtMost(panelWidth * .30f)),
                                interactive = kb.open, stroke = kb.stroke,
                            )
                        }
                        if (editing) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp)
                            .background(Brush.horizontalGradient(listOf(cyan, Color(0xFF57328A), Color(0xFF153947)))))
                    }
                }
                if (!editing) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            // Text and recent searches take their measured height before the actor.
                            BoxWithConstraints(Modifier.weight(1f, fill = false).fillMaxWidth(),
                                contentAlignment = Alignment.Center) {
                                PopoNetrunner(Modifier.size(minOf(maxHeight, maxWidth * .75f, 300.dp)))
                            }
                            if (!tiny) Text(stringResource(R.string.deck_question), style = MaterialTheme.typography.titleMedium)
                            if (!small) Text(stringResource(R.string.deck_hint), color = c.onSurfaceMuted, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                if (editing) {
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        if (text.isEmpty()) Text(stringResource(R.string.deck_hint),
                            Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp), style = MaterialTheme.typography.bodyMedium,
                            color = c.onSurfaceMuted)
                        results(shown) { kb.close() }
                    }
                } else results(false) { kb.close() }
            }
            if (shown) {
                ModalScope()
                Deck(kb, deckFocus, rowHeight, kb::activate)
            }
            BackHandler(enabled = shown) { kb.close() }
        }
    }
}

@Composable
internal fun QueryLine(text: String, open: Boolean, focus: FocusRequester, small: Boolean,
                      openField: (Boolean) -> Unit, clear: () -> Unit,
                      caption: String = stringResource(R.string.search_placeholder), modifier: Modifier = Modifier) {
    var focused by remember { mutableStateOf(false) }
    val c = RommTheme.colors
    val popo = RommTheme.isPopo
    val cyan = if (popo) popoCyan else c.primary
    val shape = if (popo) deckCut else MaterialTheme.shapes.medium
    val scroll = rememberScrollState()
    LaunchedEffect(text, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    DeckScale(if (small) 1.35f else 1.65f) {
        Row(modifier.fillMaxWidth().height(if (small) 35.dp else 44.dp)
            .clip(shape).background(if (popo) Color(0xFF101D32) else c.surface)
            .border(if (open || focused) 2.dp else 1.dp, if (open || focused) c.primary else c.gray, shape),
            verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).fillMaxHeight().focusRequester(focus).onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent {
                    if (!open && it.nativeKeyEvent.keyCode in confirmCodes) {
                        if (it.nativeKeyEvent.action == KeyEvent.ACTION_UP) openField(true)
                        true
                    } else false
                }
                .clickable { openField(false) }.padding(start = 10.dp, end = 5.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(if (popo) PopoIcons.Search else Icons.Rounded.Search, null, Modifier.size(20.dp), tint = cyan)
                Row(Modifier.weight(1f).horizontalScroll(scroll, enabled = false), verticalAlignment = Alignment.CenterVertically) {
                    if (open && text.isEmpty()) Box(Modifier.width(2.dp).height(18.dp).background(cyan))
                    Text(text.ifEmpty { caption }, maxLines = 1, style = MaterialTheme.typography.bodyLarge,
                        color = if (text.isEmpty()) c.onSurfaceMuted else c.onSurface)
                    if (open && text.isNotEmpty()) Box(Modifier.width(2.dp).height(18.dp).background(cyan))
                }
            }
            if (text.isNotEmpty()) Icon(if (popo) PopoIcons.Close else Icons.Rounded.Close, stringResource(R.string.action_clear),
                Modifier.fillMaxHeight().width(40.dp).then(if (popo) Modifier else Modifier.gamepadFocusIcon())
                    .clickable(onClick = clear).padding(10.dp), tint = cyan)
        }
    }
}

private val confirmCodes = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_BUTTON_A,
    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)

@Composable
internal fun PopoSuggestions(text: String, recent: List<String>, choose: (String) -> Unit, remove: (String) -> Unit) {
    val c = RommTheme.colors
    val cyan = if (RommTheme.isPopo) popoCyan else c.primary
    val terms = recent.filter { it.contains(text.trim(), ignoreCase = true) }
    if (terms.isEmpty() && text.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (text.isNotEmpty()) Text(stringResource(if (text.trim().isEmpty()) R.string.deck_hint else R.string.deck_more),
            color = c.onSurfaceMuted, style = MaterialTheme.typography.bodyMedium)
        if (terms.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            terms.forEach { term ->
                Row(Modifier.background(if (RommTheme.isPopo) Color(0xFF142A41) else c.surface, deckCut), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.gamepadFocusRing(deckCut).clickable { choose(term) }.padding(start = 9.dp, end = 5.dp).height(36.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Icon(PopoIcons.History, null, Modifier.size(16.dp), tint = cyan)
                        Text(term, color = cyan, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
                    }
                    Icon(PopoIcons.Close, stringResource(R.string.action_delete),
                        Modifier.gamepadFocusRing(deckCut).clickable { remove(term) }.size(32.dp).padding(8.dp), tint = c.onSurfaceMuted)
                }
            }
        }
    }
}

@Composable
internal fun InlineDeck(
    text: String,
    onText: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onStroke: (Int) -> Unit = {},
) {
    val kb = rememberDeck(text, onText) { onClose() }
    val focus = remember { FocusRequester() }
    ModalScope()
    BackHandler { kb.close() }
    val pad by rememberHasGamepad()
    LaunchedEffect(Unit) { kb.pad = pad; focus.requestFocus() }
    LaunchedEffect(kb.stroke) { onStroke(kb.stroke) }
    BoxWithConstraints(modifier.fillMaxWidth().onPreviewKeyEvent { kb.physicalKey(it.nativeKeyEvent) }) {
        val base = (RommTheme.layout.heightDp * .087f).dp.coerceIn(26.dp, 48.dp)
        val cap = if (constraints.hasBoundedHeight) minOf(((maxHeight - 65.dp) / 4).coerceAtLeast(27.dp), ((maxHeight - 16.dp) / 4).coerceAtLeast(20.dp)) else base
        Deck(kb, focus, minOf(base, cap), kb::activate)
    }
}

@Composable
internal fun Deck(kb: Keyboard, focus: FocusRequester, rowHeight: androidx.compose.ui.unit.Dp,
                 press: (DeckKey, String?) -> Unit, actionLabel: String? = null) {
    val c = RommTheme.colors
    val popo = RommTheme.isPopo
    val surface = if (popo) Color(0xFF0A1021) else c.background
    val maxScale = when {
        rowHeight < 28.dp -> 1.04f
        rowHeight < 34.dp || RommTheme.layout.widthDp < 390 -> 1.15f
        else -> 1.25f
    }
    DeckScale(maxScale) {
        Column(Modifier.fillMaxWidth().background(surface).focusRequester(focus).focusable()
            .padding(horizontal = 6.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = 690.dp).fillMaxWidth()) {
                if (popo) Row(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    repeat(4) { i ->
                        val lit = kb.highlighted.isNotEmpty() && (kb.stroke and 3) == i
                        Box(Modifier.weight(1f).height(3.dp).background(
                            (if (i % 2 == 0) popoLime else popoCyan).copy(alpha = if (lit) 1f else .50f)))
                    }
                } else Spacer(Modifier.height(7.dp))
                kb.rows.forEachIndexed { index, row ->
                    Row(Modifier.fillMaxWidth().height(rowHeight)) {
                        if (index == 1) Spacer(Modifier.weight(1f))
                        val selected = if (kb.pad && kb.tool < 0 && kb.line == index) kb.selected else null
                        row.forEach { key ->
                            DeckButton(
                                kb, key, index, rowHeight, press, actionLabel,
                                marked = selected == key,
                                highlighted = kb.highlighted == key.command,
                            )
                        }
                        if (index == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

// Keep gesture state in the same row and slot. Only the keys changing their
// selection or press feedback need to rebuild their modifiers and labels.
@Composable
private fun RowScope.DeckButton(
    kb: Keyboard,
    key: DeckKey,
    index: Int,
    rowHeight: androidx.compose.ui.unit.Dp,
    press: (DeckKey, String?) -> Unit,
    actionLabel: String?,
    marked: Boolean,
    highlighted: Boolean,
) {
    val c = RommTheme.colors
    val popo = RommTheme.isPopo
    val inNumbers = kb.page != DeckPage.LETTERS
    val cmd = key.command
    val interactions = remember { MutableInteractionSource() }
    val held by interactions.collectIsPressedAsState()
    var repeating by remember { mutableStateOf(false) }
    val fire by rememberUpdatedState {
        kb.pad = false
        kb.line = index
        kb.x = key.center
        press(key, null)
    }
    val input = if (cmd == "delete") Modifier.pointerInput(key) {
        detectTapGestures(onPress = {
            coroutineScope {
                repeating = true
                fire()
                val job = launch {
                    delay(420)
                    while (true) { fire(); delay(88) }
                }
                try { tryAwaitRelease() } finally { job.cancel(); repeating = false }
            }
        })
    } else Modifier.clickable(interactionSource = interactions, indication = null) { fire() }
    val hit = held || repeating || highlighted
    val uppercase = if (popo) !inNumbers else kb.capsLock
    val description = when (cmd) {
        "shift" -> stringResource(R.string.deck_caps_lock)
        "delete" -> stringResource(R.string.deck_delete)
        "mode" -> stringResource(if (inNumbers) R.string.deck_letters else R.string.deck_numbers)
        "symbols" -> stringResource(R.string.deck_symbols)
        "search" -> actionLabel ?: stringResource(R.string.section_search)
        "hide" -> stringResource(R.string.deck_hide)
        "space" -> stringResource(R.string.deck_space)
        else -> if (uppercase) cmd.uppercase() else cmd
    }
    val label = when (cmd) {
        "mode" -> if (inNumbers) "ABC" else "123"
        "symbols" -> if (kb.page == DeckPage.SYMBOLS) "123" else "#+="
        else -> description
    }
    val button = Modifier.weight(key.units.toFloat()).fillMaxHeight()
        .focusProperties { canFocus = false }
        .clearAndSetSemantics {
            contentDescription = description
            if (cmd == "shift") {
                role = Role.Switch
                toggleableState = ToggleableState(kb.capsLock)
            } else {
                role = Role.Button
                selected = marked
            }
            onClick { press(key, null); true }
        }
        .then(input)
        .padding(horizontal = 2.dp, vertical = if (rowHeight < 28.dp) 1.dp else 2.dp)
    if (!popo) {
        ClassicKeyFace(button, cmd, label, rowHeight, marked, hit, cmd == "shift" && kb.capsLock,
            showSearchIcon = cmd == "search" && actionLabel == null)
        return
    }

    val kind = when (cmd) {
        "hide", "delete" -> popoCyan
        "search" -> c.primary
        "shift", "symbols", "mode" -> popoViolet
        else -> c.onSurface
    }
    val accent = when {
        hit -> if (key.zone % 2 == 0) popoLime else popoCyan
        marked -> popoCyan
        cmd == "search" -> c.primary
        else -> null
    }
    val face = accent ?: when (kind) {
        popoViolet -> Color(0xFF382954)
        popoCyan -> Color(0xFF143D50)
        else -> Color(0xFF1E2E49)
    }
    val fg = if (accent == null) kind else c.background
    val shade = when {
        accent != null -> accent.copy(alpha = .46f)
        kind == popoViolet -> Color(0xFF765899)
        kind == popoCyan -> Color(0xFF248292)
        else -> Color(0xFF3D5575)
    }
    Box(button
        .padding(top = if (hit) 2.dp else 0.dp)
        .clip(deckCut).background(shade)
        .padding(bottom = if (hit) 1.dp else if (rowHeight < 28.dp) 2.dp else 3.dp).background(face, deckCut)
        .border(1.dp, if (accent != null) accent else shade, deckCut),
        contentAlignment = Alignment.Center) {
        when (cmd) {
            "shift" -> {
                Icon(PopoIcons.Up, null, Modifier.size(20.dp), tint = fg)
                CapsLockLed(kb.capsLock, Modifier.matchParentSize())
            }
            "delete", "hide" -> DeckGlyph(cmd, fg)
            else -> {
                val size = when {
                    rowHeight < 34.dp -> if (cmd.length > 1) 12 else 15
                    cmd.length > 1 -> if (RommTheme.layout.widthDp < 390) 13 else 16
                    else -> 20
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (cmd == "search" && actionLabel == null && RommTheme.layout.widthDp >= 420) Icon(PopoIcons.Search, null, Modifier.size(16.dp), tint = fg)
                    Text(label, style = MaterialTheme.typography.titleMedium, color = fg,
                        fontSize = size.sp, lineHeight = (size + 1).sp, maxLines = 1, overflow = TextOverflow.Clip)
                }
            }
        }
    }
}

@Composable
private fun ClassicKeyFace(
    modifier: Modifier,
    command: String,
    label: String,
    rowHeight: androidx.compose.ui.unit.Dp,
    marked: Boolean,
    pressed: Boolean,
    capsLock: Boolean,
    showSearchIcon: Boolean,
) {
    val c = RommTheme.colors
    val shape = MaterialTheme.shapes.medium
    val special = command.length > 1 && command != "space"
    val face = when {
        pressed -> c.onSurface
        marked -> if (c.isDark) c.primaryLighten else c.primary
        command == "search" -> if (c.isDark) c.primaryDarken else c.primaryLighten
        capsLock -> c.secondaryLighten
        special -> c.primary.copy(alpha = .14f).compositeOver(c.toplayer)
        c.isDark -> c.toplayer
        else -> c.surface
    }
    val ink = when {
        pressed -> c.surface
        marked -> c.background
        command == "search" -> c.white
        capsLock -> c.primaryDarken
        special -> if (c.isDark) c.secondaryLighten else c.primary
        else -> c.onSurface
    }
    val outline = if (marked) c.onSurface else c.onSurface.copy(alpha = .10f)
    Box(modifier.background(face, shape).border(if (marked) 2.dp else 1.dp, outline, shape),
        contentAlignment = Alignment.Center) {
        val icon = when (command) {
            "shift" -> if (capsLock) Icons.Rounded.KeyboardCapslock else Icons.Rounded.ArrowUpward
            "delete" -> Icons.AutoMirrored.Rounded.Backspace
            "hide" -> Icons.Rounded.KeyboardHide
            else -> null
        }
        val compact = rowHeight < 34.dp
        if (icon != null) {
            Icon(icon, null, Modifier.size(if (compact) 18.dp else 22.dp), tint = ink)
        } else {
            val size = when {
                command.length == 1 -> if (compact) 15 else 20
                compact -> 12
                RommTheme.layout.widthDp < 390 -> 13
                else -> 15
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (showSearchIcon && RommTheme.layout.widthDp >= 420) {
                    Icon(Icons.Rounded.Search, null, Modifier.size(16.dp), tint = ink)
                }
                Text(label, style = MaterialTheme.typography.titleMedium, color = ink,
                    fontSize = size.sp, lineHeight = (size + 1).sp, maxLines = 1, softWrap = false)
            }
        }
    }
}

// The dark bezel keeps the light legible over both the cyan gamepad focus
// and the lime press feedback. Drawing over the key leaves its hit area intact.
@Composable
private fun CapsLockLed(active: Boolean, modifier: Modifier) {
    Canvas(modifier) {
        val side = minOf(10.dp.toPx(), size.width * .21f, size.height * .55f)
        val unit = (side / 6f).coerceAtLeast(1f)
        val inset = minOf(4.dp.toPx(), size.height * .16f)
        val corner = Offset(size.width - inset - side, inset)
        val center = corner + Offset(side / 2, side / 2)
        if (active) {
            val radius = side * 1.15f
            drawCircle(Brush.radialGradient(listOf(popoLime.copy(alpha = .8f), Color.Transparent),
                center, radius), radius, center)
        }
        drawRect(Color(0xFF080D1C), corner, Size(side, side))
        val lamp = corner + Offset(unit, unit)
        val inner = side - 2 * unit
        drawRect(if (active) popoLime else Color(0xFF48516A), lamp, Size(inner, inner))
        if (active) drawRect(Color(0xFFF2FFD8), lamp, Size(inner * .65f, unit))
    }
}

@Composable
private fun DeckGlyph(command: String, color: Color) {
    val shape = if (command == "delete") listOf(
        "   #########", "  ##      ##", " ##  #  # ##", "##    ##  ##",
        "##    ##  ##", " ##  #  # ##", "  ##      ##", "   #########"
    ) else listOf(
        "############", "#          #", "# # # # #  #", "#          #", "#  ######  #",
        "############", "            ", "   ######   ", "    ####    ", "     ##     "
    )
    Canvas(Modifier.size(24.dp, 20.dp)) {
        val u = minOf(size.width / 12, size.height / 10)
        shape.forEachIndexed { y, row ->
            row.forEachIndexed { x, ch ->
                if (ch == '#') drawRect(color, Offset(u * x, u * (y + (10 - shape.size) / 2)), Size(u, u))
            }
        }
    }
}
