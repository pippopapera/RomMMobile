package com.rommmobile.app.feature.search

import android.content.ClipboardManager
import android.view.KeyEvent
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay

/** Shared key handling for global search, folder filters and the form editor. */
@Stable
internal class Keyboard(text: String, val form: Boolean, startOpen: Boolean, private val address: Boolean = false) {
    var open by mutableStateOf(startOpen)
    var buffer by mutableStateOf(DeckText(text))
        private set
    var onText: (String) -> Unit = {}
    var onOpen: () -> Unit = {}
    var onClose: (Boolean) -> Unit = {}
    var paste: () -> String? = { null }
    // A row of cursor and clipboard controls sits above the letter rows on forms.
    var tool by mutableIntStateOf(-1)
    private val limit = if (form) Int.MAX_VALUE else 120

    fun sync(text: String) {
        if (text != buffer.text) buffer = DeckText(text)
    }

    private fun update(value: DeckText) {
        val changed = buffer.text != value.text
        buffer = value
        if (changed) onText(value.text)
    }

    fun place(index: Int) = update(buffer.place(index))

    fun toolAction(index: Int) {
        when (index) {
            0 -> update(buffer.move(false))
            1 -> update(buffer.move(true))
            2 -> update(buffer.selectAll())
            3 -> paste()?.let { update(buffer.replace(it, limit)) }
            4 -> update(DeckText(""))
        }
    }

    fun openDeck(pad: Boolean) {
        this.pad = pad
        if (!open) {
            if (address) page = addressPage(buffer.text)
            open = true
            onOpen()
        }
    }

    fun close(submit: Boolean = false) {
        dismiss()
        onClose(submit)
    }

    var page by mutableStateOf(DeckPage.LETTERS)
    // The lock belongs to this on-screen keyboard session, across all pages.
    var capsLock by mutableStateOf(false)
        private set
    var stroke by mutableIntStateOf(0)
    var highlighted by mutableStateOf("")
    var pad by mutableStateOf(false)
    var line by mutableIntStateOf(0)
    var x by mutableFloatStateOf(1f)
    var pendingCloseCode: Int? = null
    val rows by derivedStateOf { deckRows(page, address) }
    val selected get() = rows[line].nearest(x)

    fun move(dx: Int, dy: Int) {
        pad = true
        if (tool >= 0) {
            if (dx != 0) tool = (tool + dx + 5) % 5
            if (dy > 0) tool = -1
            return
        }
        if (form && line == 0 && dy < 0) {
            tool = (x / 4f).toInt().coerceIn(0, 4)
            return
        }
        if (dy != 0) line = (line + dy).coerceIn(0, rows.lastIndex)
        if (dx != 0) {
            val row = rows[line]
            x = row[(row.indexOf(selected) + dx + row.size) % row.size].center
        }
    }

    fun pulse(key: DeckKey) {
        stroke = ((stroke and -4) + 4) or key.zone
        highlighted = key.command
    }

    private fun dismiss() {
        // Keep edits but drop any cursor selection when reopening the same field.
        if (form) buffer = DeckText(buffer.text)
        tool = -1
        pendingCloseCode = null
        open = false
        stroke = 0
        capsLock = false
        page = DeckPage.LETTERS
        pad = false
        x = 1f
        line = 0
        highlighted = ""
    }

    fun activate(key: DeckKey, physical: String? = null) {
        tool = -1
        val cmd = key.command
        pulse(key)
        when (cmd) {
            "hide" -> close()
            "search" -> close(true)
            "shift" -> capsLock = !capsLock
            "mode" -> page = if (page == DeckPage.LETTERS) DeckPage.NUMBERS else DeckPage.LETTERS
            "symbols" -> page = if (page == DeckPage.NUMBERS) DeckPage.SYMBOLS else DeckPage.NUMBERS
            "delete" -> update(buffer.erase())
            else -> {
                val value = physical ?: when {
                    cmd == "space" -> " "
                    capsLock -> cmd.uppercase()
                    else -> cmd
                }
                update(buffer.replace(value, limit))
            }
        }
    }

    fun physicalKey(event: KeyEvent): Boolean {
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        val ch = event.unicodeChar
        if (event.isCtrlPressed || event.isMetaPressed) {
            if (code == KeyEvent.KEYCODE_V || (form && code == KeyEvent.KEYCODE_A)) {
                if (down && event.repeatCount == 0) {
                    openDeck(false)
                    toolAction(if (code == KeyEvent.KEYCODE_V) 3 else 2)
                }
                return true
            }
            return false
        }
        if (form && (code == KeyEvent.KEYCODE_MOVE_HOME || code == KeyEvent.KEYCODE_MOVE_END || code == KeyEvent.KEYCODE_FORWARD_DEL)) {
            if (down) {
                openDeck(false)
                when (code) {
                    KeyEvent.KEYCODE_FORWARD_DEL -> update(buffer.erase(true))
                    else -> place(if (code == KeyEvent.KEYCODE_MOVE_HOME) 0 else buffer.text.length)
                }
            }
            return true
        }
        if (open && code in KeyEvent.KEYCODE_DPAD_UP..KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (down) when (code) {
                KeyEvent.KEYCODE_DPAD_LEFT -> move(-1, 0)
                KeyEvent.KEYCODE_DPAD_RIGHT -> move(1, 0)
                KeyEvent.KEYCODE_DPAD_UP -> move(0, -1)
                else -> move(0, 1)
            }
            return true
        }
        if (open && (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_BUTTON_A)) {
            if (tool >= 0) {
                if (down && (event.repeatCount == 0 || tool < 2)) toolAction(tool)
                return true
            }
            // End the gesture here. Otherwise a long press delivers UP to the newly
            // focused search field (or the first game) and immediately activates it.
            val key = selected
            val closes = key.command == "hide" || key.command == "search"
            if (down && event.repeatCount == 0) {
                pad = true
                pendingCloseCode = if (closes) code else null
                if (!closes) activate(key)
            } else if (down && key.command == "delete" && pendingCloseCode == null) {
                activate(key)
            } else if (event.action == KeyEvent.ACTION_UP && pendingCloseCode == code) {
                pendingCloseCode = null
                if (closes && !event.isCanceled) activate(key)
            }
            return true
        }
        if (open && (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_ESCAPE || code == KeyEvent.KEYCODE_BUTTON_B)) {
            if (event.action == KeyEvent.ACTION_UP) close()
            return true
        }
        if (open && (code == KeyEvent.KEYCODE_ENTER || code == KeyEvent.KEYCODE_NUMPAD_ENTER)) {
            if (event.action == KeyEvent.ACTION_UP) close(true)
            return true
        }
        val name = when {
            code == KeyEvent.KEYCODE_DEL -> "delete"
            ch == 32 -> "space"
            ch in 33..65535 && !ch.toChar().isISOControl() -> ch.toChar().lowercase()
            else -> return false
        }
        if (down) {
            openDeck(false)
            val key = rows.flatten().find { it.command == name }
                ?: DeckPage.entries.flatMap { deckRows(it).flatten() }.find { it.command == name }
                ?: DeckKey(name, 10, 2)
            activate(key, ch.toChar().toString())
        }
        return true
    }
}

@Composable
internal fun rememberDeck(
    text: String,
    onText: (String) -> Unit,
    form: Boolean = false,
    startOpen: Boolean = true,
    address: Boolean = false,
    onOpen: () -> Unit = {},
    onClose: (Boolean) -> Unit,
): Keyboard {
    val context = LocalContext.current
    val kb = remember(form, address) { Keyboard(text, form, startOpen, address) }
    // A folder may reject an illegal character without changing its own state.
    val needsSync = kb.buffer.text != text
    SideEffect {
        if (needsSync) kb.sync(text)
        kb.onText = onText
        kb.onOpen = onOpen
        kb.onClose = onClose
        kb.paste = {
            // Access the clipboard only in response to Paste or Ctrl+V. Never dereference URIs.
            context.getSystemService(ClipboardManager::class.java)?.primaryClip
                ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
        }
    }
    LaunchedEffect(kb.stroke) {
        if (kb.highlighted.isNotEmpty()) { delay(135); kb.highlighted = "" }
    }
    return kb
}
