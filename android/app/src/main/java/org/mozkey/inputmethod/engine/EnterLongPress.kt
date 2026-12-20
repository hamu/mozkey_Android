package org.mozkey.inputmethod.engine

/**
 * ⏎ held down (全部確定, design notes commit-all-longpress-design.md).
 *
 * A tap on ⏎ while composing is Mozc's VIRTUAL_ENTER: in the conversion state (live
 * conversion included) the mobile keymap maps it to CommitOnlyFirstSegment, so a long
 * sentence takes one tap per segment. Holding ⏎ instead sends `SessionCommand.SUBMIT`
 * (Session::Commit): every segment left is committed at once, as it is shown (a pending
 * live conversion or a visible Zenz correction included), as one entry of Mozc's undo
 * stack, so the commit undo (↶ 戻す) takes the whole of it back.
 *
 * Nothing composed: the long press is not taken, so ⏎ fires on release as before
 * (a line break or the editor action). The same on every keyboard: only the kana
 * keyboards ever compose, and the alphabet and symbol keyboards never do.
 *
 * Plain Kotlin, no Android or protobuf dependencies, so it is unit-tested on the JVM.
 */
object EnterLongPress {

    enum class Action {
        /** Commit every segment left (SessionCommand.SUBMIT). The long press is taken. */
        COMMIT_ALL,

        /** Not taken: ⏎ fires on release exactly like a tap. */
        NONE,
    }

    /**
     * [composing]: a Mozc preedit is shown, or a command for it is still on its way
     * (the same test ⏎'s tap uses to choose between VIRTUAL_ENTER and a line break).
     */
    fun action(composing: Boolean, engineReady: Boolean): Action =
        if (composing && engineReady) Action.COMMIT_ALL else Action.NONE
}
