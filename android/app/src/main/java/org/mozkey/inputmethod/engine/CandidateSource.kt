package org.mozkey.inputmethod.engine

/**
 * Which of Mozc's two candidate lists the candidate bar shows for one output.
 *
 * A Mozc output can carry both `all_candidate_words` (every candidate of the
 * converter's current segment) and `candidate_window` (one page of them). The
 * bar normally shows `all_candidate_words`, which holds more than one page.
 *
 * During live conversion (`live_conversion` or `live_conversion_pending`) the two
 * lists come from different converters: the real converter stays in CONVERSION, so
 * `all_candidate_words` is the conversion list of its first segment, while the
 * session replaces `candidate_window` with a passive SUGGESTION page built on a
 * cloned context (session.cc `AttachLiveConversionSuggestionCandidateWindow`). A
 * `SUBMIT_CANDIDATE` during live conversion is resolved against that suggestion
 * page only (`Session::CommitCandidate`): an id that is not on it is ignored
 * (`DoNothing`), and an id that happens to be on it commits the suggestion with
 * that id, not the candidate that was tapped. So while live conversion is shown,
 * the bar must show `candidate_window`, the only list whose ids Mozc accepts.
 *
 * Plain Kotlin, no Android or protobuf types, so it is unit-tested on the JVM.
 */
object CandidateSource {

    enum class Source { ALL_CANDIDATE_WORDS, CANDIDATE_WINDOW, NONE }

    /**
     * [liveConversion] / [liveConversionPending]: the output's flags of the same name.
     * [hasAllCandidateWords] / [hasCandidateWindow]: the list is present and not empty.
     */
    fun pick(
        liveConversion: Boolean,
        liveConversionPending: Boolean,
        hasAllCandidateWords: Boolean,
        hasCandidateWindow: Boolean,
    ): Source = when {
        liveConversion || liveConversionPending ->
            if (hasCandidateWindow) Source.CANDIDATE_WINDOW else Source.NONE
        hasAllCandidateWords -> Source.ALL_CANDIDATE_WORDS
        hasCandidateWindow -> Source.CANDIDATE_WINDOW
        else -> Source.NONE
    }
}
