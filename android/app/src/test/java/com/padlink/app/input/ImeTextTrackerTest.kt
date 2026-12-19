package com.padlink.app.input

import com.padlink.app.net.InputEvent
import org.junit.Assert.assertEquals
import org.junit.Test

class ImeTextTrackerTest {
    private val events = mutableListOf<InputEvent>()
    private val ime = ImeTextTracker { events += it }

    private val bs = InputEvent.Key("backspace")
    private fun text(s: String) = InputEvent.Text(s)

    /** What the PC's text box would contain after the events so far. */
    private fun screen(): String {
        val sb = StringBuilder()
        for (e in events) when (e) {
            is InputEvent.Text -> sb.append(e.text)
            is InputEvent.Key -> if (e.key == "backspace" && sb.isNotEmpty()) {
                val cut = if (sb.length >= 2 && Character.isLowSurrogate(sb.last())) 2 else 1
                sb.setLength(sb.length - cut)
            }
            else -> Unit
        }
        return sb.toString()
    }

    @Test fun plainCommitTypesText() {
        ime.commit("hi")
        assertEquals(listOf(text("hi")), events)
    }

    @Test fun composingAWordLetterByLetterSendsOnlyNewLetters() {
        ime.setComposing("h"); ime.setComposing("he"); ime.setComposing("hel")
        assertEquals(listOf(text("h"), text("e"), text("l")), events)
    }

    @Test fun autocorrectReplacesOnlyTheChangedEnd() {
        ime.setComposing("t"); ime.setComposing("te"); ime.setComposing("teh")
        events.clear()
        ime.commit("the")
        assertEquals(listOf(bs, bs, text("he")), events)
    }

    @Test fun fullSentenceWithAutocorrectEndsUpRight() {
        ime.setComposing("I"); ime.commit("I"); ime.commit(" ")
        ime.setComposing("l"); ime.setComposing("lo"); ime.setComposing("lov"); ime.setComposing("lvoe")
        ime.commit("love"); ime.commit(" ")
        ime.setComposing("it"); ime.finishComposing(); ime.commit("!")
        assertEquals("I love it!", screen())
    }

    @Test fun backspaceWhileComposingShrinksTheWord() {
        ime.setComposing("cat")
        ime.setComposing("ca")
        assertEquals("ca", screen())
        assertEquals("ca", ime.composing)
    }

    @Test fun deleteSurroundingTextEatsIntoComposing() {
        ime.setComposing("dog")
        ime.delete(1, 0)
        assertEquals("do", ime.composing)
        ime.setComposing("dot")
        assertEquals("dot", screen())
    }

    @Test fun deleteWithNothingComposingStillSendsBackspaces() {
        ime.commit("ab")
        ime.delete(2, 0)
        assertEquals("", screen())
    }

    @Test fun emojiIsDeletedAsOneCharacter() {
        ime.setComposing("a😀") // a😀
        ime.setComposing("a")
        assertEquals(listOf(text("a😀"), bs), events)
        assertEquals("a", screen())
    }

    @Test fun swappingOneEmojiForAnotherDoesNotSplitIt() {
        ime.setComposing("😀") // 😀
        ime.setComposing("😁") // 😁 (same high surrogate)
        assertEquals("😁", screen())
        assertEquals(1, events.count { it == bs })
    }

    @Test fun keyEndsTheComposingWord() {
        ime.setComposing("abc")
        ime.key(InputEvent.Key("left"))
        ime.setComposing("x")
        assertEquals(listOf(text("abc"), InputEvent.Key("left"), text("x")), events)
    }
}
