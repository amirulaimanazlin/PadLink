package com.padlink.app.input

import com.padlink.app.net.InputEvent

/**
 * Turns what the phone's on-screen keyboard does into keystrokes for the PC.
 *
 * Keyboards like Gboard don't just send letters: they keep the current word "composing" and
 * keep replacing it (suggestions, autocorrect, swipe typing, voice). The PC only understands
 * keystrokes, so each replacement is sent as the difference: backspaces for what changed at the
 * end, then the new characters. Independent of Android so it can be unit-tested.
 */
class ImeTextTracker(private val emit: (InputEvent) -> Unit) {

    /** The word the keyboard is composing, as already typed on the PC. */
    var composing = ""
        private set

    fun setComposing(text: String) {
        replace(composing, text)
        composing = text
    }

    fun commit(text: String) {
        replace(composing, text)
        composing = ""
    }

    fun finishComposing() {
        composing = ""
    }

    /** The keyboard deleted [before] characters before the cursor and [after] after it. */
    fun delete(before: Int, after: Int) {
        // The cursor sits at the end of the composing word, so deletions eat into it first.
        val fromComposing = minOf(before, codePoints(composing))
        if (fromComposing > 0) composing = dropLastCodePoints(composing, fromComposing)
        repeat(before.coerceIn(0, MAX_DELETE)) { emit(InputEvent.Key("backspace")) }
        repeat(after.coerceIn(0, MAX_DELETE)) { emit(InputEvent.Key("delete")) }
    }

    /** A key that moves the cursor or otherwise ends the current word. */
    fun key(event: InputEvent.Key) {
        composing = ""
        emit(event)
    }

    private fun replace(old: String, new: String) {
        var prefix = old.commonPrefixWith(new).length
        // Don't split an emoji (surrogate pair) down the middle.
        if (prefix > 0 && Character.isHighSurrogate(old.getOrElse(prefix - 1) { ' ' }) &&
            prefix < old.length
        ) prefix--
        val removed = codePoints(old.substring(prefix))
        repeat(removed) { emit(InputEvent.Key("backspace")) }
        val added = new.substring(prefix)
        if (added.isNotEmpty()) emit(InputEvent.Text(added))
    }

    private companion object {
        const val MAX_DELETE = 200

        fun codePoints(s: String) = s.codePointCount(0, s.length)

        fun dropLastCodePoints(s: String, n: Int): String =
            s.substring(0, s.offsetByCodePoints(s.length, -n))
    }
}
