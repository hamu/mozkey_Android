package org.mozkey.inputmethod.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Plan B' of the alphabet word variants (design notes alphabet-flick-design.md §11). */
class LatinVariantsTest {

    // ---------------------------------------------------------------- variants

    @Test
    fun lowerCaseWord() {
        assertEquals(listOf("Hello", "HELLO", "ｈｅｌｌｏ", "Ｈｅｌｌｏ", "ＨＥＬＬＯ"), LatinVariants.variants("hello"))
    }

    @Test
    fun capitalizedAndUpperCaseWords() {
        assertEquals(listOf("HELLO", "hello", "Ｈｅｌｌｏ", "ＨＥＬＬＯ", "ｈｅｌｌｏ"), LatinVariants.variants("Hello"))
        assertEquals(listOf("Hello", "hello", "ＨＥＬＬＯ", "Ｈｅｌｌｏ", "ｈｅｌｌｏ"), LatinVariants.variants("HELLO"))
    }

    @Test
    fun mixedCaseWordOffersAllForms() {
        assertEquals(
            listOf("Iphone", "IPHONE", "iphone", "ｉＰｈｏｎｅ", "Ｉｐｈｏｎｅ", "ＩＰＨＯＮＥ", "ｉｐｈｏｎｅ"),
            LatinVariants.variants("iPhone"),
        )
    }

    @Test
    fun neverTheWordItselfAndNoDuplicates() {
        for (word in listOf("hello", "Hello", "HELLO", "iPhone", "i", "I", "abc123", "don't", "e-mail", "2026", "ｈｅｌｌｏ")) {
            val forms = LatinVariants.variants(word)
            assertFalse(word, word in forms)
            assertEquals(word, forms.size, forms.toSet().size)
        }
    }

    @Test
    fun oneLetter() {
        assertEquals(listOf("I", "ｉ", "Ｉ"), LatinVariants.variants("i"))
        assertEquals(listOf("i", "Ｉ", "ｉ"), LatinVariants.variants("I"))
    }

    @Test
    fun digitsAndJoiners() {
        assertEquals(listOf("Abc123", "ABC123", "ａｂｃ１２３", "Ａｂｃ１２３", "ＡＢＣ１２３"), LatinVariants.variants("abc123"))
        assertEquals(listOf("Don't", "DON'T", "ｄｏｎ＇ｔ", "Ｄｏｎ＇ｔ", "ＤＯＮ＇Ｔ"), LatinVariants.variants("don't"))
        assertEquals("E-mail", LatinVariants.variants("e-mail").first())
        assertEquals(listOf("２０２６"), LatinVariants.variants("2026"))
    }

    @Test
    fun fullWidthWordAlsoOffersHalfWidth() {
        assertEquals(listOf("hello", "Hello", "HELLO", "Ｈｅｌｌｏ", "ＨＥＬＬＯ"), LatinVariants.variants("ｈｅｌｌｏ"))
    }

    @Test
    fun emptyWordHasNoVariants() {
        assertEquals(emptyList<String>(), LatinVariants.variants(""))
    }

    @Test
    fun widthConversion() {
        assertEquals("ＡＢＣｘｙｚ０９＇－", LatinVariants.toFullWidth("ABCxyz09'-"))
        assertEquals("ABCxyz09'-", LatinVariants.toHalfWidth("ＡＢＣｘｙｚ０９＇－"))
        assertEquals("あ ", LatinVariants.toFullWidth("あ "))
    }

    @Test
    fun capitalize() {
        assertEquals("E-mail", LatinVariants.capitalize("e-MAIL"))
        assertEquals("123abc", LatinVariants.capitalize("123ABC"))
        assertEquals("", LatinVariants.capitalize(""))
    }

    @Test
    fun characterClasses() {
        for (c in "azAZ09ａＺ０") assertTrue("$c", LatinVariants.isWordChar(c))
        for (c in " .,@_/'\"-あ") assertFalse("$c", LatinVariants.isWordChar(c))
        assertTrue(LatinVariants.isJoiner('\''))
        assertTrue(LatinVariants.isJoiner('-'))
        assertFalse(LatinVariants.isJoiner('_'))
        assertTrue(LatinVariants.continuesWord("foo b"))
        assertFalse(LatinVariants.continuesWord("foo "))
        assertFalse(LatinVariants.continuesWord(""))
        assertFalse(LatinVariants.continuesWord(null))
    }

    // ------------------------------------------------------------- word tracker

    private fun tracker(vararg typed: String) = LatinWordTracker().apply { typed.forEach { commit(it) } }

    @Test
    fun followsLettersAndDigits() {
        val t = tracker("h", "e", "l", "l", "o", "1")
        assertEquals("hello1", t.word)
        assertEquals("", t.suffix)
    }

    @Test
    fun separatorsEndTheWord() {
        for (sep in listOf(" ", ".", ",", "?", "!", ":", "@", "/", "_", "\"", "(", "\n")) {
            val t = tracker("a", "b", sep)
            assertTrue(sep, t.isEmpty)
            t.commit("c")
            assertEquals(sep, "c", t.word)
        }
    }

    @Test
    fun joinersOnlyInsideAWord() {
        assertEquals("don't", tracker("d", "o", "n", "'", "t").word)
        assertEquals("e-mail", tracker("e", "-", "m", "a", "i", "l").word)
        // Trailing: kept apart, not part of the word.
        val trailing = tracker("r", "o", "c", "k", "'")
        assertEquals("rock", trailing.word)
        assertEquals("'", trailing.suffix)
        // Leading or doubled: a separator.
        assertTrue(tracker("'").isEmpty)
        assertEquals("ab", tracker("-", "a", "b").word)
        assertTrue(tracker("a", "-", "-").isEmpty)
    }

    @Test
    fun backspaceShortensTheWord() {
        val t = tracker("h", "e", "l", "p")
        t.backspace()
        assertEquals("hel", t.word)
        t.backspace(); t.backspace(); t.backspace()
        assertTrue(t.isEmpty)
        t.backspace() // into text before the word: stays empty
        assertTrue(t.isEmpty)
        val joined = tracker("e", "-", "m")
        joined.backspace()
        assertEquals("e", joined.word)
        assertEquals("-", joined.suffix)
    }

    @Test
    fun replaceKeepsTheSuffixAndTypingGoesOn() {
        val t = tracker("r", "o", "c", "k", "'")
        t.replaceWord("ROCK")
        assertEquals("ROCK", t.word)
        assertEquals("'", t.suffix)
        t.commit("n")
        assertEquals("ROCK'n", t.word)
        val plain = tracker("h", "i")
        plain.replaceWord("Hi")
        plain.commit("s")
        assertEquals("His", plain.word)
    }

    @Test
    fun suspendedUntilASeparator() {
        val t = tracker("a")
        t.suspend()
        assertTrue(t.isEmpty)
        t.commit("b")
        t.commit("'")
        t.commit("c")
        t.backspace()
        t.replaceWord("X")
        assertTrue(t.isEmpty)
        assertFalse(t.startsWord('d'))
        t.commit(" ")
        assertTrue(t.startsWord('d'))
        t.commit("d")
        assertEquals("d", t.word)
    }

    @Test
    fun tooLongWordIsNotOffered() {
        val t = LatinWordTracker(maxLength = 4)
        t.commit("abcd")
        assertEquals("abcd", t.word)
        t.commit("e")
        assertTrue(t.isEmpty)
        t.commit("f")
        assertTrue(t.isEmpty)
        t.commit(" g")
        assertEquals("g", t.word)
    }

    @Test
    fun startsWord() {
        val t = LatinWordTracker()
        assertTrue(t.startsWord('a'))
        assertTrue(t.startsWord('1'))
        assertFalse(t.startsWord('-'))
        assertFalse(t.startsWord(' '))
        t.commit("a")
        assertFalse(t.startsWord('b'))
        t.reset()
        assertTrue(t.isEmpty)
        assertTrue(t.startsWord('b'))
    }

    // -------------------------------------------------------- cursor expectation

    @Test
    fun ownEditsAreRecognizedEvenWhenReportsLag() {
        val c = CursorExpectation()
        c.sync(10, 10)
        c.edit(1); c.edit(1); c.edit(1) // 11, 12, 13
        assertTrue(c.report(11, 11))
        assertTrue(c.report(13, 13)) // 12 was skipped (coalesced)
        assertTrue(c.report(13, 13)) // repeated report of the same place
        c.edit(-1)
        assertTrue(c.report(12, 12))
        assertEquals(12, c.cursor)
    }

    @Test
    fun foreignMovesAndSelectionsAreNotOwn() {
        val c = CursorExpectation()
        c.sync(5, 5)
        c.edit(1) // 6
        assertFalse(c.report(2, 2)) // a tap elsewhere
        assertEquals(2, c.cursor) // synced to it
        c.edit(1)
        assertTrue(c.report(3, 3))
        assertFalse(c.report(1, 3)) // a selection
        assertEquals(-1, c.cursor)
        c.edit(1) // unknown: nothing predicted
        assertFalse(c.report(4, 4))
        assertEquals(4, c.cursor)
    }

    @Test
    fun unknownStartSyncsOnTheFirstReport() {
        val c = CursorExpectation()
        c.sync(-1, -1)
        c.edit(1)
        assertFalse(c.report(7, 7))
        c.edit(1)
        assertTrue(c.report(8, 8))
    }

    @Test
    fun replacementDeltaIsPredicted() {
        val c = CursorExpectation()
        c.sync(5, 5) // after "hello"
        c.edit("ｈｅｌｌｏ".length - "hello".length)
        assertTrue(c.report(5, 5))
        c.edit(" ".length)
        assertTrue(c.report(6, 6))
    }
}
