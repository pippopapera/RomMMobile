package com.rommmobile.app.feature.search

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onInterceptKeyBeforeSoftKeyboard
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rommmobile.app.R
import com.rommmobile.app.core.design.DialogPadRemap
import com.rommmobile.app.core.design.LocalScreenMargin
import com.rommmobile.app.core.design.RommTheme
import com.rommmobile.app.core.input.LocalGamepad
import com.rommmobile.app.core.input.LogicalButton
import com.rommmobile.app.core.input.ModalScope
import com.rommmobile.app.core.input.rememberHasGamepad

/** Keep Android's editor in the classic UI. Only the deck owns a separate editing window. */
@Composable
internal fun DeckField(
    value: String,
    onValueChange: (String) -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    sensitive: Boolean = false,
    placeholder: String? = null,
    error: String? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    next: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
    condensed: Boolean = false,
) {
    if (!RommTheme.isPopo) {
        // Keep the cursor after the prefilled scheme. Never save credentials to a Bundle.
        var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
        val hasPad by rememberHasGamepad()
        val keyboard = LocalSoftwareKeyboardController.current
        val manager = LocalFocusManager.current
        OutlinedTextField(
            value = field.copy(text = value),
            onValueChange = { edit ->
                val changed = edit.text != field.text
                field = edit
                if (changed) onValueChange(edit.text)
            },
            modifier = modifier.nativeFieldKeys(),
            label = { Text(title) },
            placeholder = placeholder?.let { hint -> @Composable { Text(hint) } },
            leadingIcon = leadingIcon,
            isError = error != null,
            supportingText = error?.let { message -> @Composable { Text(message) } },
            singleLine = true,
            visualTransformation = if (sensitive) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (sensitive) KeyboardType.Password else keyboardType,
                imeAction = if (next) ImeAction.Next else ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = {
                keyboard?.hide()
                if (hasPad && sensitive) manager.moveFocus(FocusDirection.Down)
            }),
        )
        return
    }
    val c = RommTheme.colors
    val hasPad by rememberHasGamepad()
    val focus = remember { FocusRequester() }
    val manager = LocalFocusManager.current
    val inputMode = LocalInputModeManager.current
    var focused by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var restore by remember { mutableIntStateOf(0) }
    LaunchedEffect(restore) {
        if (restore == 0) return@LaunchedEffect
        if (hasPad || restore == 2) inputMode.requestInputMode(InputMode.Keyboard)
        focus.requestFocus()
        if (restore == 2) manager.moveFocus(FocusDirection.Down)
        restore = 0
    }

    val border = when {
        error != null -> c.red
        focused || editing -> c.primary
        else -> c.gray
    }
    val edit = stringResource(R.string.deck_edit)
    val shape = MaterialTheme.shapes.small
    Column(modifier) {
        Row(Modifier.fillMaxWidth().heightIn(min = if (condensed) 39.dp else 50.dp)
            .focusRequester(focus).onFocusChanged { focused = it.isFocused }
            .clip(shape).background(c.surface)
            .border(if (focused || editing) 2.dp else 1.dp, border, shape)
            .semantics { if (sensitive) password() }
            .clickable(onClickLabel = edit) { editing = true }
            .padding(horizontal = 10.dp, vertical = if (condensed) 1.dp else 5.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            leadingIcon?.invoke()
            Column(Modifier.weight(1f)) {
                Text(title, color = if (focused || editing) c.primary else c.onSurfaceMuted,
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (value.isEmpty()) placeholder.orEmpty() else mask(value, sensitive),
                    style = MaterialTheme.typography.bodyLarge, maxLines = 1,
                    color = if (value.isEmpty()) c.onSurfaceMuted else c.onSurface, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Rounded.Keyboard, null, Modifier.size(20.dp), tint = if (focused) c.primary else c.onSurfaceMuted)
        }
        if (error != null) Text(error, style = MaterialTheme.typography.bodySmall, color = c.red)
    }

    if (editing) EditorWindow(value, onValueChange, title, sensitive, next) { submit ->
        editing = false
        restore = if (submit && next) 2 else 1
    }
}

/** A mapped B dismisses the IME first. With the IME hidden it stays a normal Back. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Modifier.nativeFieldKeys(): Modifier {
    val manager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val pad = LocalGamepad.current
    val imeVisible = WindowInsets.isImeVisible
    return onInterceptKeyBeforeSoftKeyboard { event ->
        val back = event.key == Key.Back || pad.logicalFor(event.nativeKeyEvent.keyCode) == LogicalButton.B
        if (imeVisible && back && event.type == KeyEventType.KeyDown) {
            keyboard?.hide()
            manager.clearFocus()
        }
        imeVisible && back
    }.onPreviewKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            Key.DirectionDown -> manager.moveFocus(FocusDirection.Down)
            Key.DirectionUp -> manager.moveFocus(FocusDirection.Up)
            else -> false
        }
    }
}

private fun mask(text: String, sensitive: Boolean) = if (sensitive) "•".repeat(text.length) else text

@Composable
private fun EditorWindow(
    value: String, onValueChange: (String) -> Unit, title: String,
    sensitive: Boolean, next: Boolean, finish: (Boolean) -> Unit,
) {
    ModalScope()
    Dialog(onDismissRequest = { finish(false) }, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
    )) {
        DialogPadRemap { finish(false) }
        val kb = rememberDeck(value, onValueChange, form = true, onClose = finish)
        val focus = remember { FocusRequester() }
        val hasPad by rememberHasGamepad()
        val c = RommTheme.colors
        val popo = RommTheme.isPopo
        val accent = if (popo) Color(0xFF51F5EA) else c.primary
        LaunchedEffect(Unit) {
            kb.pad = hasPad
            focus.requestFocus()
        }
        BoxWithConstraints(Modifier.fillMaxSize()
            .clickable(interactionSource = null, indication = null) { finish(false) }
            .windowInsetsPadding(WindowInsets.safeDrawing).padding(LocalScreenMargin.current)
            .onPreviewKeyEvent { kb.physicalKey(it.nativeKeyEvent) }, contentAlignment = Alignment.BottomCenter) {
            val small = maxHeight < 320.dp
            val rowHeight = ((maxHeight - (if (small) 108.dp else 137.dp)) / 4).coerceIn(18.dp, 49.dp)
            val h = when {
                small -> 54.dp
                popo -> (maxHeight - rowHeight * 4 - 75.dp).coerceIn(72.dp, 136.dp)
                else -> 72.dp
            }
            DeckScale(if (small) 1.2f else 1.35f) {
                Column(Modifier.widthIn(max = 690.dp).fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium).background(c.background)
                    .border(1.dp, accent.copy(alpha = .7f), MaterialTheme.shapes.medium)
                    .focusProperties { canFocus = false }
                    .clickable(interactionSource = null, indication = null) {}) {
                    Row(Modifier.fillMaxWidth().height(h).padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(title, modifier = Modifier.padding(start = 2.dp), color = c.primary,
                                fontSize = if (small) 13.sp else 16.sp, lineHeight = if (small) 15.sp else 20.sp,
                                style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            EditorLine(kb, sensitive, small, accent)
                        }
                        if (popo) PopoNetrunner(Modifier.padding(start = 5.dp).size(h), true, kb.stroke)
                    }
                    EditorTools(kb, small, accent)
                    Deck(kb, focus, rowHeight, kb::activate,
                        stringResource(if (next) R.string.action_next else R.string.action_done))
                }
            }
        }
    }
}

@Composable
private fun EditorTools(kb: Keyboard, small: Boolean, accent: Color) {
    val c = RommTheme.colors
    val tools = listOf(Icons.AutoMirrored.Rounded.KeyboardArrowLeft to R.string.deck_left,
        Icons.AutoMirrored.Rounded.KeyboardArrowRight to R.string.deck_right, Icons.Rounded.SelectAll to R.string.deck_all,
        Icons.Rounded.ContentPaste to R.string.deck_paste, Icons.Rounded.Close to R.string.action_clear)
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).height(if (small) 28.dp else 38.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        tools.forEachIndexed { index, (icon, description) ->
            val selected = kb.pad && kb.tool == index
            val color = if (selected) MaterialTheme.colorScheme.onPrimary else accent
            val label = stringResource(description)
            Row(Modifier.weight(if (index in 2..3) 2f else 1f).fillMaxHeight()
                .clip(MaterialTheme.shapes.small)
                .background(if (selected) c.primary else c.surface)
                .focusProperties { canFocus = false }
                .clickable { kb.pad = false; kb.tool = -1; kb.toolAction(index) },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                val showLabel = index in 2..3 && RommTheme.layout.widthDp >= 390 && RommTheme.layout.fontScale <= 1.15f
                val shortLabel = index == 2 && RommTheme.layout.widthDp < 590
                Icon(icon, if (showLabel && !shortLabel) null else label, Modifier.size(18.dp), tint = color)
                if (showLabel) Text(if (shortLabel) stringResource(R.string.deck_all_short) else label, color = color, modifier = Modifier.padding(start = 3.dp),
                    style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun EditorLine(kb: Keyboard, sensitive: Boolean, small: Boolean, accent: Color) {
    val c = RommTheme.colors
    val value = kb.buffer
    val shown = mask(value.text, sensitive)
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    val scroll = rememberScrollState()
    LaunchedEffect(layout, value.cursor, scroll.viewportSize, scroll.maxValue) {
        val result = layout ?: return@LaunchedEffect
        if (result.layoutInput.text.text != shown || scroll.viewportSize <= 0) return@LaunchedEffect
        val x = result.getCursorRect(value.cursor).left.toInt()
        val start = scroll.value
        when {
            x < start -> scroll.scrollTo(x)
            x > start + scroll.viewportSize - 6 -> scroll.scrollTo(x - scroll.viewportSize + 6)
        }
    }
    Box(Modifier.fillMaxWidth().height(if (small) 32.dp else 39.dp)
        .background(c.surface, MaterialTheme.shapes.small)
        .border(1.dp, accent, MaterialTheme.shapes.small)
        .padding(horizontal = 8.dp)
        .semantics { if (sensitive) password() }
        .pointerInput(kb) {
            detectTapGestures(
                onLongPress = { kb.toolAction(2) },
                onTap = { p -> layout?.let { kb.place(it.getOffsetForPosition(p.copy(x = p.x + scroll.value))) } }
            )
        }.horizontalScroll(scroll), contentAlignment = Alignment.CenterStart) {
        Text(shown, style = MaterialTheme.typography.bodyLarge, color = c.onSurface,
            maxLines = 1, softWrap = false, onTextLayout = { layout = it },
            modifier = Modifier.padding(end = 4.dp)
                .background(if (value.all) accent.copy(alpha = .35f) else Color.Transparent)
                .drawWithContent {
                    drawContent()
                    val l = layout ?: return@drawWithContent
                    if (!value.all && l.layoutInput.text.text == shown) {
                        val rect = l.getCursorRect(value.cursor)
                        drawLine(accent, rect.topLeft, rect.bottomLeft, 2.dp.toPx())
                    }
                })
    }
}
