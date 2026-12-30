package org.mozkey.inputmethod.engine

import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.KeyEvent
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.Request
import org.mozc.android.inputmethod.japanese.protobuf.ProtoCommands.SessionCommand
import org.mozkey.inputmethod.settings.KanaLayout

/** Builders for the protocol messages this client sends. */
object MozcMessages {

    fun charKey(codePoint: Int): KeyEvent =
        KeyEvent.newBuilder().setKeyCode(codePoint).build()

    /**
     * [text] typed into the composition as it is, not through the romaji table
     * (input_style AS_IS, as Mozc's own half-width ten-key setting does): a turn flick
     * digit stays a half-width digit and extends the text being composed (design notes
     * §16.1.3). Not DIRECT_INPUT, which Mozc echoes back unconsumed when nothing is
     * being composed.
     */
    fun asIsKey(text: String): KeyEvent = KeyEvent.newBuilder()
        .setKeyCode(text.codePointAt(0))
        .setKeyString(text)
        .setInputStyle(KeyEvent.InputStyle.AS_IS)
        .build()

    fun specialKey(key: KeyEvent.SpecialKey): KeyEvent =
        KeyEvent.newBuilder().setSpecialKey(key).build()

    fun command(type: SessionCommand.CommandType): SessionCommand =
        SessionCommand.newBuilder().setType(type).build()

    fun submitCandidate(id: Int): SessionCommand =
        SessionCommand.newBuilder()
            .setType(SessionCommand.CommandType.SUBMIT_CANDIDATE)
            .setId(id)
            .build()

    /**
     * Mobile request. The romaji table decides how key codes are interpreted:
     * the flick table maps one ASCII code per kana (see data/preedit/flick-hiragana.tsv),
     * the QWERTY table is ordinary romaji tuned for touch keyboards. アルテ sends the
     * same lower-case romaji as QWERTY, so it shares that table.
     */
    fun mobileRequest(layout: KanaLayout): Request {
        val builder = Request.newBuilder()
            .setMixedConversion(true)
            .setZeroQuerySuggestion(true)
            .setUpdateInputModeFromSurroundingText(false)
            .setAutoPartialSuggestion(true)
            .setSpaceOnAlphanumeric(Request.SpaceOnAlphanumeric.SPACE_OR_CONVERT_KEEPING_COMPOSITION)
        when (layout) {
            KanaLayout.FLICK -> builder
                .setSpecialRomanjiTable(Request.SpecialRomanjiTable.FLICK_TO_HIRAGANA)
                .setKanaModifierInsensitiveConversion(true)
                .setCrossingEdgeBehavior(Request.CrossingEdgeBehavior.DO_NOTHING)
            KanaLayout.QWERTY, KanaLayout.ARTE, KanaLayout.ARTE_KAI, KanaLayout.ARTE_ZIGZAG,
            KanaLayout.ARTE_ZIGZAG5 -> builder
                .setSpecialRomanjiTable(Request.SpecialRomanjiTable.QWERTY_MOBILE_TO_HIRAGANA)
                .setKanaModifierInsensitiveConversion(false)
                .setCrossingEdgeBehavior(Request.CrossingEdgeBehavior.COMMIT_WITHOUT_CONSUMING)
        }
        return builder.build()
    }
}
