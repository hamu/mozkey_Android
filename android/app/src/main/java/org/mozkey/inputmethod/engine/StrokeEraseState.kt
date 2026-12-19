package org.mozkey.inputmethod.engine

import kotlin.math.abs

/**
 * IME-side bookkeeping for erasing the last アルテ stroke whole with a ⌫ flick
 * (アルテ design §22, W4).
 *
 * A stroke (a word stroke, or a syllable stroke) is sent to Mozc as several plain
 * character keys. To take it back, the IME sends one BACKSPACE per character it
 * added to the composition. It must never send one too many: a BACKSPACE Mozc does
 * not consume (no composition left) would delete committed text. So the IME does
 * not trust its own idea of what a stroke typed; it remembers what Mozc itself
 * showed, and checks it again before every erase:
 *
 * - [onSent] follows every key or command sent to Mozc, [onRendered] every output
 *   rendered (in the same order: the engine answers on one thread, in order). The
 *   reading of the composition (the preedit's segment keys, which are the
 *   composer's characters, also during live conversion) and whether it may be
 *   edited at its end (no segment under conversion, the caret at the end) are
 *   taken from each output.
 * - [stroke] wraps the sending of one stroke. The reading rendered right before
 *   it ([Entry.before]) and right after its last key ([Entry.after]) make an
 *   entry, but only when the stroke just added characters at the end
 *   ([Entry.after] starts with [Entry.before]): a stroke that combined with a
 *   letter left pending before it ("k" + "a" = か) is not recorded.
 * - [erasable] is the stroke a ⌫ flick would erase now: the newest entry whose
 *   [Entry.after] is exactly the current reading, while nothing is on its way and
 *   the composition is editable at its end. Anything else that changed the
 *   composition (a tap after the stroke, a conversion, a chosen candidate, the
 *   caret moved, a Zenz correction of the reading) makes it not match: no erase.
 * - The ⌫ key fires on touch-down, as always (a tap and the repeat are untouched),
 *   so by the time a flick is recognized one BACKSPACE has already gone.
 *   [beforeBackspace] notes the erasable stroke at that moment; [requestErase]
 *   (the flick, on release) asks for the rest. Once that BACKSPACE is rendered and
 *   the reading is [Entry.after] less its last character, the remaining
 *   `length - 1` BACKSPACEs are returned to be sent (by [requestErase] or by the
 *   [onRendered] that completes it). If a key was sent in between, or the reading
 *   is not as expected, nothing more is sent: the flick was a plain ⌫.
 * - [reset] when the composition is abandoned (everything on its way is dropped).
 *
 * Plain Kotlin, no Android dependencies, so it is unit-tested on the JVM.
 */
class StrokeEraseState(private val capacity: Int = CAPACITY) {

    /** A stroke whose characters are at the end of the composition: it turned [before] into [after]. */
    class Entry(val before: String, val after: String) {
        /** What the stroke added ("きょうと"). */
        val text: String
            get() = after.substring(before.length)

        /** BACKSPACEs that take it back: the characters it added. */
        val length: Int
            get() = after.codePointCount(before.length, after.length)
    }

    private class Pending(val beforeSeq: Long) {
        var afterSeq = -1L
        var resolved = false

        /** The reading before the stroke; null when it could not be edited at its end. */
        var before: String? = null
    }

    private val entries = ArrayList<Entry>()
    private val pendings = ArrayList<Pending>()

    /** Everything sent / rendered since the last [reset]. */
    private var sent = 0L
    private var rendered = 0L

    /** Keys only: a command (live conversion, Zenz) between the ⌫ and the flick does not edit. */
    private var keysSent = 0L

    private var reading = ""
    private var editable = true

    private var armed: Entry? = null
    private var armedKeys = -1L
    private var erasing: Entry? = null

    /** Strokes remembered (for tests and diagnostics). */
    val size: Int
        get() = entries.size

    /** A key ([key]) or a command was sent to Mozc; its output will come to [onRendered]. */
    fun onSent(key: Boolean) {
        sent++
        if (key) keysSent++
    }

    /** Sends one stroke ([send] sends its keys through the usual path, each calling [onSent]). */
    fun stroke(send: () -> Unit) {
        val pending = Pending(sent)
        if (rendered == sent) resolve(pending)
        pendings.add(pending)
        send()
        if (sent == pending.beforeSeq) {
            // Nothing went out (the engine is not ready).
            pendings.remove(pending)
            return
        }
        pending.afterSeq = sent
        if (rendered == sent) finish(pending)
    }

    /**
     * An output was rendered. [reading]: its preedit's segment keys joined ("" = no
     * composition); [editable]: no segment under conversion and the caret at the end
     * (true without a composition). Returns how many BACKSPACEs to send now for an
     * erase waiting for this output (0 = none).
     */
    fun onRendered(reading: String, editable: Boolean): Int {
        rendered++
        this.reading = reading
        this.editable = editable
        // The composition ended (committed, or deleted): nothing to erase in it any more.
        if (reading.isEmpty()) entries.clear()
        for (pending in pendings) {
            if (!pending.resolved && pending.beforeSeq == rendered) resolve(pending)
        }
        val done = pendings.filter { it.afterSeq == rendered }
        for (pending in done) finish(pending)
        pendings.removeAll(done)
        return tryErase()
    }

    /** The stroke a ⌫ flick would erase now, or null. */
    fun erasable(): Entry? {
        if (rendered != sent || pendings.isNotEmpty() || erasing != null) return null
        if (!editable || reading.isEmpty()) return null
        return entries.lastOrNull { it.after == reading }
    }

    /** The ⌫ key is about to send its BACKSPACE (on touch-down): remembers what a flick would erase. */
    fun beforeBackspace() {
        armed = erasable()
        armedKeys = keysSent + 1
    }

    /**
     * The ⌫ flick was recognized (on release). Returns how many more BACKSPACEs to
     * send now; 0 also when they are sent later (from [onRendered]) or not at all.
     */
    fun requestErase(): Int {
        val entry = armed ?: return 0
        armed = null
        // Exactly the ⌫ of this touch went out since: nothing typed in between.
        if (keysSent != armedKeys) return 0
        erasing = entry
        return tryErase()
    }

    /** Forgets everything (the composition was abandoned; outputs on their way are dropped). */
    fun reset() {
        entries.clear()
        pendings.clear()
        sent = 0
        rendered = 0
        keysSent = 0
        reading = ""
        editable = true
        armed = null
        armedKeys = -1
        erasing = null
    }

    private fun resolve(pending: Pending) {
        pending.resolved = true
        pending.before = if (editable) reading else null
    }

    private fun finish(pending: Pending) {
        val before = pending.before ?: return
        if (!pending.resolved || !editable) return
        if (reading.length <= before.length || !reading.startsWith(before)) return
        entries.add(Entry(before, reading))
        while (entries.size > capacity) entries.removeAt(0)
    }

    private fun tryErase(): Int {
        val entry = erasing ?: return 0
        if (rendered != sent) return 0
        erasing = null
        // The ⌫ of the touch took the last character of the stroke, and nothing else changed.
        if (!editable || reading != dropLast(entry.after)) return 0
        val index = entries.indexOfLast { it === entry }
        // The stroke was a single character: that ⌫ took all of it (the entries are gone with the composition).
        if (index < 0) return 0
        while (entries.size > index) entries.removeAt(entries.size - 1)
        return entry.length - 1
    }

    companion object {
        /** Strokes remembered at most (older ones are forgotten). */
        const val CAPACITY = 64

        /** [text] without its last character (code point). */
        fun dropLast(text: String): String =
            if (text.isEmpty()) text else text.substring(0, text.offsetByCodePoints(text.length, -1))

        /**
         * The ⌫ flick (KeyboardView): to the left, at least [threshold] (the flick
         * distance) and more sideways than up or down.
         */
        fun isEraseFlick(dx: Float, dy: Float, threshold: Float): Boolean =
            dx <= -threshold && abs(dx) >= abs(dy)

        /** The guide bubble shows once the finger is this part of the flick distance to the left. */
        const val HINT_FRACTION = 1f / 3f
    }
}
