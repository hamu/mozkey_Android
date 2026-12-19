package org.mozkey.inputmethod.engine

/**
 * A stand-in for Mozc and the service around [StrokeEraseState] (design §22), as
 * MozkeyInputMethodService drives it: keys and commands go out one by one, their
 * outputs come back later and in order ([render]), and a BACKSPACE with nothing
 * composed is applied to the committed text unless it is one of the erase's own
 * (`applyUnconsumed = false`, then it is only counted in [dropped]).
 *
 * Keys are kana typed as is ("き"), except the one pending-roman rule the tests need:
 * "k" followed by "a" makes "か".
 */
internal class FakeStrokeMozc(val state: StrokeEraseState = StrokeEraseState()) {

    /** What Mozc is composing. */
    var composer = ""
        private set

    /** Text already committed to the editor (must never shrink through the erase). */
    var committed = ""

    /** The composition is under conversion (a highlighted segment). */
    var converting = false

    /** The caret is not at the end of the composition. */
    var caretMoved = false

    /** Erase BACKSPACEs Mozc did not consume (dropped by the service). */
    var dropped = 0
        private set

    /** Outputs not rendered yet: the reading and whether it was editable at its end. */
    private val outputs = ArrayDeque<Pair<String, Boolean>>()

    private fun output() {
        outputs.addLast(composer to (composer.isEmpty() || !converting && !caretMoved))
    }

    fun key(text: String) {
        state.onSent(key = true)
        composer = if (composer.endsWith("k") && text == "a") composer.dropLast(1) + "か" else composer + text
        output()
    }

    /** A command that does not change the composition (live conversion, a Zenz poll). */
    fun command() {
        state.onSent(key = false)
        output()
    }

    /** A command that commits the whole composition (a candidate chosen). */
    fun commitCommand() {
        state.onSent(key = false)
        committed += composer
        composer = ""
        converting = false
        caretMoved = false
        output()
    }

    fun backspace(applyUnconsumed: Boolean = true) {
        state.onSent(key = true)
        if (composer.isEmpty()) {
            if (applyUnconsumed) committed = StrokeEraseState.dropLast(committed) else dropped++
        } else {
            composer = StrokeEraseState.dropLast(composer)
        }
        output()
    }

    /** One stroke: its letters as one batch of keys ([MozkeyInputMethodService.onStroke]). */
    fun stroke(vararg letters: String) = state.stroke { letters.forEach(::key) }

    /** The word [word] as one stroke, a key per kana. */
    fun strokeWord(word: String) = stroke(*word.map { it.toString() }.toTypedArray())

    /** ⌫ pressed (fires on touch-down). */
    fun backspaceDown() {
        state.beforeBackspace()
        backspace()
    }

    /** ⌫ flicked to the left and released. */
    fun flick() = erase(state.requestErase())

    private fun erase(count: Int) = repeat(count) { backspace(applyUnconsumed = false) }

    /** Renders the oldest output; an erase it completes sends its BACKSPACEs. */
    fun render() {
        val (reading, editable) = outputs.removeFirst()
        erase(state.onRendered(reading, editable))
    }

    fun renderAll() {
        while (outputs.isNotEmpty()) render()
    }

    val pending: Int
        get() = outputs.size

    /** A whole ⌫ flick with every output answered in time. */
    fun eraseStroke() {
        backspaceDown()
        renderAll()
        flick()
        renderAll()
    }

    /** Drops everything on its way and the state (the service's abandonComposition). */
    fun abandon() {
        outputs.clear()
        composer = ""
        converting = false
        caretMoved = false
        state.reset()
    }
}
