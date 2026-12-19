package com.padlink.app.input

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import com.padlink.app.net.InputEvent
import com.padlink.app.net.Modifier

/**
 * An invisible view that receives the on-screen keyboard (and any hardware keyboard plugged into
 * the phone) and forwards everything to the PC instead of keeping the text.
 */
@SuppressLint("ViewConstructor")
class KeyCaptureView(context: Context, private val tracker: ImeTextTracker) : View(context) {

    init {
        // Only focusable while the keyboard is open, so nothing is captured (or sent) otherwise.
        isFocusable = false
        isFocusableInTouchMode = false
    }

    fun showKeyboard() {
        isFocusable = true
        isFocusableInTouchMode = true
        requestFocus()
        post {
            val imm = context.getSystemService(InputMethodManager::class.java)
            imm.showSoftInput(this, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** Makes the keyboard forget the word it was composing (e.g. after "c" became Ctrl+C). */
    fun resetIme() {
        tracker.finishComposing()
        context.getSystemService(InputMethodManager::class.java).restartInput(this)
    }

    fun hideKeyboard() {
        val imm = context.getSystemService(InputMethodManager::class.java)
        imm.hideSoftInputFromWindow(windowToken, 0)
        clearFocus()
        isFocusable = false
        isFocusableInTouchMode = false
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE or
            EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        outAttrs.initialSelStart = 0
        outAttrs.initialSelEnd = 0
        return Connection()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        handleKey(event) || super.onKeyDown(keyCode, event)

    override fun onKeyMultiple(keyCode: Int, repeatCount: Int, event: KeyEvent): Boolean {
        // Some tools (e.g. "adb shell input text") deliver text as one multi-character event.
        val chars = event.characters
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN && !chars.isNullOrEmpty()) {
            tracker.commit(chars)
            return true
        }
        return super.onKeyMultiple(keyCode, repeatCount, event)
    }

    /** Returns true if the key was sent to the PC. */
    private fun handleKey(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        val mods = buildSet {
            if (event.isCtrlPressed) add(Modifier.Ctrl)
            if (event.isAltPressed) add(Modifier.Alt)
            if (event.isShiftPressed) add(Modifier.Shift)
            if (event.isMetaPressed) add(Modifier.Win)
        }
        namedKey(event.keyCode)?.let { name ->
            tracker.key(InputEvent.Key(name, mods))
            return true
        }
        // Characters: type them, unless Ctrl/Alt/Win is held (then it's a shortcut like Ctrl+C).
        val shortcut = mods.any { it != Modifier.Shift }
        val metaForChar = if (shortcut) 0 else event.metaState
        val ch = event.getUnicodeChar(metaForChar)
        if (ch == 0 || ch and KeyCharacterMapCombining != 0) return false
        val s = String(Character.toChars(ch))
        if (shortcut) tracker.key(InputEvent.Key(s.lowercase(), mods)) else tracker.commit(s)
        return true
    }

    private inner class Connection : BaseInputConnection(this, false) {
        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            tracker.commit(text.toString())
            return true
        }

        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
            tracker.setComposing(text.toString())
            return true
        }

        override fun finishComposingText(): Boolean {
            tracker.finishComposing()
            return true
        }

        override fun setComposingRegion(start: Int, end: Int) = false

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            tracker.delete(beforeLength, afterLength)
            return true
        }

        override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
            tracker.delete(beforeLength, afterLength)
            return true
        }

        override fun sendKeyEvent(event: KeyEvent): Boolean {
            handleKey(event)
            return true
        }

        override fun performEditorAction(editorAction: Int): Boolean {
            tracker.key(InputEvent.Key("enter"))
            return true
        }

        // We keep no text, so the keyboard has nothing to re-read or re-compose.
        override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence = ""
        override fun getTextAfterCursor(n: Int, flags: Int): CharSequence = ""
        override fun getSelectedText(flags: Int): CharSequence? = null
    }

    private companion object {
        const val KeyCharacterMapCombining = 0x80000000.toInt() // KeyCharacterMap.COMBINING_ACCENT

        fun namedKey(code: Int): String? = when (code) {
            KeyEvent.KEYCODE_DEL -> "backspace"
            KeyEvent.KEYCODE_FORWARD_DEL -> "delete"
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "enter"
            KeyEvent.KEYCODE_TAB -> "tab"
            KeyEvent.KEYCODE_ESCAPE -> "escape"
            KeyEvent.KEYCODE_DPAD_LEFT -> "left"
            KeyEvent.KEYCODE_DPAD_RIGHT -> "right"
            KeyEvent.KEYCODE_DPAD_UP -> "up"
            KeyEvent.KEYCODE_DPAD_DOWN -> "down"
            KeyEvent.KEYCODE_MOVE_HOME -> "home"
            KeyEvent.KEYCODE_MOVE_END -> "end"
            KeyEvent.KEYCODE_PAGE_UP -> "pageup"
            KeyEvent.KEYCODE_PAGE_DOWN -> "pagedown"
            KeyEvent.KEYCODE_INSERT -> "insert"
            in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> "f${code - KeyEvent.KEYCODE_F1 + 1}"
            else -> null
        }
    }
}
