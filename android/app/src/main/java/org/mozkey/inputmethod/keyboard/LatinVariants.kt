package org.mozkey.inputmethod.keyboard

/**
 * Other forms of an English word typed on the alphabet keyboards (design notes
 * alphabet-flick-design.md §11, plan B'): Capitalized, UPPER, lower and the same in
 * full width. Pure functions, free of Android types.
 */
object LatinVariants {

    private const val FULL_WIDTH_OFFSET = 0xFEE0

    /** ASCII letters and digits, half or full width: the characters a word is made of. */
    fun isWordChar(c: Char): Boolean {
        val h = toHalfWidth(c)
        return h in 'a'..'z' || h in 'A'..'Z' || h in '0'..'9'
    }

    /** ' and -: part of a word only between word characters (don't, e-mail). */
    fun isJoiner(c: Char): Boolean {
        val h = toHalfWidth(c)
        return h == '\'' || h == '-'
    }

    /**
     * True when text typed after [before] (the text before the cursor) would go on a
     * word that is already there, so that it cannot be followed from its start.
     */
    fun continuesWord(before: CharSequence?): Boolean {
        val last = before?.lastOrNull() ?: return false
        return isWordChar(last)
    }

    /** Printable ASCII (U+0021–U+007E) to full width; anything else is kept. */
    fun toFullWidth(text: String): String = buildString(text.length) {
        for (c in text) append(if (c in '!'..'~') (c.code + FULL_WIDTH_OFFSET).toChar() else c)
    }

    /** Full-width ASCII (U+FF01–U+FF5E) to half width; anything else is kept. */
    fun toHalfWidth(text: String): String = buildString(text.length) {
        for (c in text) append(toHalfWidth(c))
    }

    private fun toHalfWidth(c: Char): Char =
        if (c in '！'..'～') (c.code - FULL_WIDTH_OFFSET).toChar() else c

    /** First character in upper case, the rest in lower case (e-mail → E-mail), like Mozc's CapitalizeString. */
    fun capitalize(text: String): String =
        if (text.isEmpty()) text else text.substring(0, 1).uppercase() + text.substring(1).lowercase()

    /**
     * The forms offered for [word], in this order: (half width as typed, only when
     * [word] is full width) → Capitalized → UPPER → lower → full width as typed →
     * full-width Capitalized → UPPER → lower. Duplicates are dropped, and so is
     * [word] itself: it is already in the editor.
     */
    fun variants(word: String): List<String> {
        if (word.isEmpty()) return emptyList()
        val half = toHalfWidth(word)
        val halfForms = listOf(half, capitalize(half), half.uppercase(), half.lowercase())
        val forms = LinkedHashSet<String>()
        forms.addAll(halfForms)
        halfForms.mapTo(forms, ::toFullWidth)
        forms.remove(word)
        return forms.toList()
    }
}

/**
 * The word being typed on an alphabet keyboard, followed from the text the IME
 * itself commits (plan B': the text is committed at once, the IME only remembers
 * it). A word is letters and digits, with single ' or - between them; anything else
 * ends it. A trailing ' or - is kept apart in [suffix] until the word goes on.
 */
class LatinWordTracker(private val maxLength: Int = DEFAULT_MAX_LENGTH) {

    private val buffer = StringBuilder()

    /**
     * True inside a word that is not followed from its start ([suspend]) or grew
     * longer than [maxLength] (replacing it would delete a lot of text on a guess):
     * nothing is remembered until the next separator.
     */
    private var suspended = false

    /** Everything remembered since the word started: [word] followed by [suffix]. */
    val text: String get() = if (suspended) "" else buffer.toString()

    /** The word without a trailing ' or -; empty when there is none. */
    val word: String get() = text.trimEnd { LatinVariants.isJoiner(it) }

    /** A trailing ' or - (at most one). */
    val suffix: String get() = text.substring(word.length)

    val isEmpty: Boolean get() = text.isEmpty()

    /** True when committing [c] now would start a new word. */
    fun startsWord(c: Char): Boolean = !suspended && buffer.isEmpty() && LatinVariants.isWordChar(c)

    /** Follows text committed at the cursor. */
    fun commit(committed: String) {
        for (c in committed) add(c)
    }

    private fun add(c: Char) {
        when {
            LatinVariants.isWordChar(c) -> {
                if (suspended) return
                buffer.append(c)
                if (buffer.length > maxLength) suspend()
            }
            LatinVariants.isJoiner(c) -> {
                if (suspended) return
                val last = buffer.lastOrNull()
                if (last != null && LatinVariants.isWordChar(last)) buffer.append(c) else reset()
            }
            else -> reset()
        }
    }

    /** One character was deleted before the cursor. */
    fun backspace() {
        if (suspended) return
        if (buffer.isNotEmpty()) buffer.setLength(buffer.length - 1)
    }

    /** [word] was replaced by [replacement] in the editor (the suffix stays). */
    fun replaceWord(replacement: String) {
        if (suspended) return
        val keep = suffix
        buffer.setLength(0)
        buffer.append(replacement).append(keep)
    }

    /**
     * The current word did not start where the remembered text starts (it goes on
     * from text before it): forget it and ignore the rest of it, up to a separator.
     */
    fun suspend() {
        buffer.setLength(0)
        suspended = true
    }

    fun reset() {
        buffer.setLength(0)
        suspended = false
    }

    companion object {
        const val DEFAULT_MAX_LENGTH = 64
    }
}

/**
 * Tells the cursor reports of the app (InputMethodService.onUpdateSelection) caused
 * by the IME's own edits from those of anything else (a tap in the text, the app
 * changing it). Reports arrive asynchronously and may lag several edits behind, so
 * every cursor position the IME's edits should lead to is kept until a report
 * reaches it. Only positions are predicted; a wrong guess only makes a report look
 * foreign, which ends the remembered word: the safe direction.
 */
class CursorExpectation {

    /** Where the cursor should be after the IME's last edit; -1 = unknown. */
    var cursor = -1
        private set

    private val pending = ArrayDeque<Int>()

    /** Starts over from a known cursor ([selStart] == [selEnd]) or an unknown one. */
    fun sync(selStart: Int, selEnd: Int) {
        pending.clear()
        cursor = if (selStart >= 0 && selStart == selEnd) selStart else -1
    }

    /** The IME moved the cursor by [delta] characters (commit, delete, replace). */
    fun edit(delta: Int) {
        if (cursor < 0) return
        cursor = (cursor + delta).coerceAtLeast(0)
        pending.addLast(cursor)
        while (pending.size > MAX_PENDING) pending.removeFirst()
    }

    /**
     * A cursor report. Returns true when it is one of the IME's own edits; false when
     * something else moved the cursor or selected text (then this syncs to it).
     */
    fun report(selStart: Int, selEnd: Int): Boolean {
        if (selStart >= 0 && selStart == selEnd && cursor >= 0) {
            val index = pending.indexOf(selStart)
            if (index >= 0) {
                repeat(index + 1) { pending.removeFirst() }
                return true
            }
            if (pending.isEmpty() && selStart == cursor) return true
        }
        sync(selStart, selEnd)
        return false
    }

    private companion object {
        const val MAX_PENDING = 32
    }
}
