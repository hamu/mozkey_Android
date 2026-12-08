package org.mozkey.inputmethod.keyboard

/** Where a turn target lies: the finger movement that reaches it and the guide corner that shows it. */
class TurnSpot(val turn: Dir8, val corner: Dir8)

/** The two corner slots a kana can have turn targets in. */
enum class TurnSlot { DAKUTEN, HANDAKUTEN }

/**
 * Turn flick geometry: for each first direction, where the dakuten / handakuten
 * corners are. A first direction of null means the center (tap, あ段), whose
 * targets are straight diagonal flicks rather than turns.
 *
 * Only the original style exists for now; another style is one more entry here.
 */
enum class TurnPattern {
    /**
     * アルテ「オリジナル型」(the design notes §11.1 / §11.2 / §11.4 / §11.8):
     * dakuten  あ段 = up-right diagonal, い段 = left then down-left (toward the SW corner),
     *          う段 = up then left (NW), え段 = right then down (SE),
     *          お段 = down then down-right (toward the SE corner, §14.9-1);
     * handakuten on the opposite side of the same bubble: う段 = up then up-right (NE, §14.9-3),
     * お段 = down then down-left (SW, §14.9-2). Small kana use the dakuten corner.
     * い段 拗音: ゃ = back right, ゅ = up, ょ = down (cells on the sides of the bubble);
     * then "う" = left after ゅ (NW corner of its cell), down-left after ょ (SW corner).
     * 連母音 (§14.10): "う" is a place, the right cell in the key's own row (where け is),
     * after the う段 / お段 kana and after their voiced / semi-voiced corner: こう = down
     * then slanting up-right, ごう = down, down-right corner, up the right side, ぐう =
     * up, up-left corner, across to the right. Going on past the key's row away from
     * the first direction keeps "う" (the right column, §14.11).
     * 数字 (§15, §16.2): a place on the left, the き cell after the お段 kana, the mirror
     * image of the お段 "う": down, then slanting up-left to there; on up past the key's
     * row keeps the digit.
     */
    ORIGINAL {
        override fun spot(first: Dir8?, slot: TurnSlot): TurnSpot? {
            val dakuten = slot == TurnSlot.DAKUTEN
            return when (first) {
                null -> if (dakuten) TurnSpot(Dir8.NE, Dir8.NE) else TurnSpot(Dir8.NW, Dir8.NW)
                // Diagonal, so that the cells straight up / down stay free for ゅ / ょ (§13.2.1).
                Dir8.W -> if (dakuten) TurnSpot(Dir8.SW, Dir8.SW) else TurnSpot(Dir8.NW, Dir8.NW)
                // Corners are reached diagonally and the right side is left to "う" (§14.2.1);
                // the う段 dakuten stays straight left (§14.2.5).
                Dir8.N -> if (dakuten) TurnSpot(Dir8.W, Dir8.NW) else TurnSpot(Dir8.NE, Dir8.NE)
                Dir8.E -> if (dakuten) TurnSpot(Dir8.S, Dir8.SE) else TurnSpot(Dir8.N, Dir8.NE)
                Dir8.S -> if (dakuten) TurnSpot(Dir8.SE, Dir8.SE) else TurnSpot(Dir8.SW, Dir8.SW)
                else -> null
            }
        }

        override fun youonSpots(first: Dir8?): Map<Char, TurnSpot>? =
            if (first != Dir8.W) null
            else linkedMapOf(
                'ゃ' to TurnSpot(Dir8.E, Dir8.E),
                'ゅ' to TurnSpot(Dir8.N, Dir8.N),
                'ょ' to TurnSpot(Dir8.S, Dir8.S),
            )

        override fun longVowelSpot(small: Char): Pair<TurnSpot, Sector>? = when (small) {
            'ゅ' -> TurnSpot(Dir8.W, Dir8.NW) to Sector(157.5f, TurnEngine.LONG_VOWEL_HALF_DEG)
            'ょ' -> TurnSpot(Dir8.SW, Dir8.SW) to Sector(202.5f, TurnEngine.LONG_VOWEL_HALF_DEG)
            else -> null
        }

        override fun renboinPlace(first: Dir8?): Dir8? = when (first) {
            Dir8.N, Dir8.S -> Dir8.E
            else -> null
        }

        override fun numberPlace(first: Dir8?): Dir8? = if (first == Dir8.S) Dir8.W else null
    };

    /** The spot of [slot] after a first movement toward [first] (null = center), or null if none. */
    abstract fun spot(first: Dir8?, slot: TurnSlot): TurnSpot?

    /**
     * Small ゃ ゅ ょ after a first movement toward [first]: the move that selects each
     * (turn) and the side of the frame its cell is drawn on (corner). Null where the
     * first direction has no 拗音 (only the い段 has them).
     */
    abstract fun youonSpots(first: Dir8?): Map<Char, TurnSpot>?

    /** "う" after the small kana [small]: the move, its guide corner and accepted sector; null if none (ゃ). */
    abstract fun longVowelSpot(small: Char): Pair<TurnSpot, Sector>?

    /**
     * 連母音 "う" after a first movement toward [first], below the plain kana and below
     * its voiced / semi-voiced corner (ご, ぽ, ぐ, ぷ): the side of the flick grid whose
     * cell, in the key's own row and on past it away from [first], selects it by place
     * ([GuideStyle.PLACE_MARK], design notes §14.10, §14.11); null where the first
     * direction has no 連母音 (only the う段 and お段).
     */
    abstract fun renboinPlace(first: Dir8?): Dir8?

    /**
     * The digit of the key after a first movement toward [first]: the side of the flick
     * grid whose cell, in the key's own row and on past it away from [first], selects
     * it by place ([GuideStyle.PLACE_MARK], design notes §16.2); null where the first
     * direction has no digit (only the お段 has one).
     */
    abstract fun numberPlace(first: Dir8?): Dir8?
}

/**
 * Builds the turn flick tree of a 12-key kana key from rules plus an exception
 * table, so the few hundred possible nodes never have to be written by hand.
 *
 * Phase 1 (TFSi) rules, applied to the kana at the center and at each flick target:
 *  - a kana with a voiced form gets it in the dakuten slot,
 *  - a kana with a semi-voiced form (は行) gets it in the handakuten slot,
 *  - あ行 and や行 kana get their small form in the dakuten slot
 *    (っ is left to the trim flick and ゎ is not offered).
 * [OVERRIDES] replaces the rule result for single kana.
 *
 * Phase 3 (拗音・拗長音, design notes §13): the い段 kana of [YOUON_BASES] and their
 * voiced / semi-voiced forms get the cells ゃ ゅ ょ, and ゅ / ょ get "う" below them.
 * The whole い段 subtree is judged with the cell rules ([TurnNode.cellMode]).
 *
 * Phase 4 (連母音・外来音, design notes §14): the う段 / お段 kana of [RENBOIN_BASES] get
 * "う" as a place on the right of the guide (the け cell, §14.10), also below their
 * voiced / semi-voiced corner targets (not below ゔ or small kana). [EXTRAS] adds the few 外来音 (てぃ, でぃ) on
 * directions left free. Every first direction with targets is judged with the cell
 * rules, so the う段 / え段 / お段 follow the same rules as the い段 (§14.4.5 (a)).
 *
 * Phase 5 (数字, design notes §16): the お段 kana of every key in [NUMBERS] gets the
 * key's digit as a place on the left of the guide (the き cell), only below the plain
 * お段 kana (not below ご, ぽ, ぉ, ょ). The わ key gets a tree for its 0 alone. Built
 * without them (`numbers = false`) the tree is exactly the Phase 1–4 one.
 */
object TurnTables {

    /** One turn target before it is placed: what it types, which slot it takes and its guide mark. */
    class Target(val output: String, val slot: TurnSlot, val mark: String)

    const val MARK_DAKUTEN = "゛"
    const val MARK_HANDAKUTEN = "゜"
    const val MARK_SMALL = "小"

    /** What a trim flick types (design notes §12.5). */
    const val TRIM_OUTPUT = "っ"

    /**
     * The trim flick action: "っ" as key codes (`h` + `` ` ``), so it goes through
     * Mozc like a typed kana and does not commit the text being composed.
     */
    val TRIM_ACTION: KeyAction = KeyAction.MozcSequence(
        checkNotNull(FlickCodes.encode(TRIM_OUTPUT)) { "no key codes for $TRIM_OUTPUT" }
    )

    /** Kana whose small form is a turn target. */
    private const val SMALL_TARGETS = "あいうえおやゆよ"

    /**
     * い段 kana that form 拗音 (design notes §13.4), listed rather than derived. Their
     * voiced / semi-voiced forms (ぎ じ ぢ び ぴ) get the same 拗音 below them.
     */
    const val YOUON_BASES = "きしちにひみり"

    /**
     * The turn flick digits, keyed by the kana at the center of the key (not by the
     * お段 kana, so や's よ and わ's 〜 need no special case): the phone keypad order
     * (design notes §16.3, §16.9-1). Typed as is, half-width (§16.1).
     */
    val NUMBERS: Map<Char, String> = mapOf(
        'あ' to "1", 'か' to "2", 'さ' to "3", 'た' to "4", 'な' to "5",
        'は' to "6", 'ま' to "7", 'や' to "8", 'ら' to "9", 'わ' to "0",
    )

    /** What a 拗長音 / 連母音 adds, and its guide mark. */
    const val LONG_VOWEL = "う"

    /**
     * う段 / お段 kana that take a 連母音 "う" (design notes §14.2.4), listed rather than
     * derived. Their voiced / semi-voiced rule targets (ご, ぽ, ぐ, ぷ …) get it too.
     */
    const val RENBOIN_BASES = "おこそとのほもよろ" + "うくすつぬふむゆる"

    /**
     * A 外来音 target placed by hand (design notes §14.4, mozkey's own extension, not
     * part of the official TFEi): below the first-direction kana when [under] is null,
     * otherwise below its child with that output.
     */
    class Extra(val under: String?, val turn: Dir8, val corner: Dir8, val output: String, val mark: String)

    /**
     * 外来音, keyed by the first-direction kana (design notes §14.4.4, group A only,
     * §14.9-4). They only take directions no rule uses; the tests check none is dropped.
     */
    val EXTRAS: Map<Char, List<Extra>> = mapOf(
        'て' to listOf(
            Extra(null, Dir8.N, Dir8.NE, "てぃ", "ぃ"),
            Extra("で", Dir8.E, Dir8.E, "でぃ", "ぃ"),
        ),
    )

    /**
     * Exceptions to the rules, keyed by the plain kana. う has both a small form and a
     * voiced form: ぅ takes the dakuten corner like the rest of あ行 (official rule) and
     * ゔ moves to the opposite corner. (Not covered by the official notes; tentative.)
     */
    val OVERRIDES: Map<Char, List<Target>> = mapOf(
        'う' to listOf(
            Target("ぅ", TurnSlot.DAKUTEN, MARK_SMALL),
            Target("ゔ", TurnSlot.HANDAKUTEN, MARK_DAKUTEN),
        ),
    )

    private val voiced: Map<Char, Char> = FlickCodes.DAKUTEN_PAIRS.entries.associate { (v, p) -> p to v }
    private val semiVoiced: Map<Char, Char> = FlickCodes.HANDAKUTEN_PAIRS.entries.associate { (v, p) -> p to v }
    private val small: Map<Char, Char> = FlickCodes.SMALL_PAIRS.entries
        .filter { it.value in SMALL_TARGETS }
        .associate { (s, p) -> p to s }

    /** The turn targets of one plain kana, by rule or from [OVERRIDES]. */
    fun targetsOf(kana: Char): List<Target> {
        OVERRIDES[kana]?.let { return it }
        return buildList {
            voiced[kana]?.let { add(Target(it.toString(), TurnSlot.DAKUTEN, MARK_DAKUTEN)) }
            semiVoiced[kana]?.let { add(Target(it.toString(), TurnSlot.HANDAKUTEN, MARK_HANDAKUTEN)) }
            small[kana]?.let { add(Target(it.toString(), TurnSlot.DAKUTEN, MARK_SMALL)) }
        }
    }

    /**
     * The turn tree of a flick key, or null when no kana of the key has turn targets
     * (such keys keep the plain flick behavior in both styles).
     *
     * [labels] are the five characters (center, left, up, right, down) as given to
     * the layout, [action] the tap action and [flicks] the plain flick targets; the
     * first level of the tree reuses them so tap and plain flicks send exactly what
     * they send in the plain flick style. Without [numbers] the digits are left out
     * (the numbers setting is off, design notes §16.9-6).
     */
    fun build(
        labels: String,
        action: KeyAction,
        flicks: List<Flick?>,
        pattern: TurnPattern = TurnPattern.ORIGINAL,
        numbers: Boolean = true,
    ): TurnNode? {
        val digit = if (numbers) NUMBERS[labels[0]] else null
        var hasTurns = false
        val rootChildren = LinkedHashMap<Dir8, TurnNode>()
        for (index in Key.LEFT..Key.DOWN) {
            val flick = flicks.getOrNull(index) ?: continue
            val dir = Dir8.ofFlick(index)
            val kana = labels[index + 1]
            val youon = pattern.youonSpots(dir)
            val children = withNumber(
                withExtras(
                    kana,
                    when {
                        youon != null -> cellChildren(kana, dir, youon, pattern)
                        pattern.renboinPlace(dir) != null -> vowelChildren(kana, dir, pattern)
                        else -> turnChildren(kana, dir, pattern, cellMode = true)
                    },
                ),
                digit,
                pattern.numberPlace(dir),
            )
            if (children.isNotEmpty()) hasTurns = true
            rootChildren[dir] = TurnNode(
                output = flick.label,
                action = flick.action,
                guideAt = dir,
                children = children,
                // Every first direction is judged with the cell rules (design notes §13.2,
                // §14.2.1-3, §14.4.5 (a)); the center targets (が) keep the plain rules.
                cellMode = children.isNotEmpty(),
            )
        }
        val centerTargets = turnChildren(labels[0], null, pattern)
        if (centerTargets.isNotEmpty()) hasTurns = true
        for ((dir, node) in centerTargets) {
            // Center targets are diagonal and flicks orthogonal, so they never collide;
            // the unit tests check it rather than crashing the keyboard here.
            if (dir !in rootChildren) rootChildren[dir] = node
        }
        if (!hasTurns) return null
        return TurnNode(output = labels[0].toString(), action = action, children = rootChildren)
    }

    /**
     * Corner targets of [kana] reached after a first movement toward [first] (null =
     * center), judged with the cell rules when [cellMode].
     */
    private fun turnChildren(
        kana: Char,
        first: Dir8?,
        pattern: TurnPattern,
        cellMode: Boolean = false,
    ): Map<Dir8, TurnNode> {
        val result = LinkedHashMap<Dir8, TurnNode>()
        for (target in targetsOf(kana)) {
            val spot = pattern.spot(first, target.slot) ?: continue
            // Every output must be typeable as key codes; a target that is not is dropped
            // (the unit tests make sure none is).
            val codes = FlickCodes.encode(target.output) ?: continue
            if (spot.turn in result) continue // first rule wins; the tests check there are no collisions
            result[spot.turn] = TurnNode(
                output = target.output,
                action = KeyAction.MozcSequence(codes),
                mark = target.mark,
                style = GuideStyle.CORNER_MARK,
                guideAt = spot.corner,
                cellMode = cellMode,
            )
        }
        return result
    }

    /**
     * Children of an う段 / お段 kana (design notes §14.2 / §14.3), all judged with the
     * cell rules: the corner targets as in [turnChildren], and for [RENBOIN_BASES] the
     * 連母音 "う", also below the voiced / semi-voiced rule targets (ごう, ぷう). Targets
     * from [OVERRIDES] (ゔ, ぅ) and small kana get no "う".
     */
    private fun vowelChildren(kana: Char, first: Dir8, pattern: TurnPattern): Map<Dir8, TurnNode> {
        val hasRenboin = kana in RENBOIN_BASES
        val result = LinkedHashMap<Dir8, TurnNode>()
        for (target in targetsOf(kana)) {
            val spot = pattern.spot(first, target.slot) ?: continue
            val codes = FlickCodes.encode(target.output) ?: continue
            if (spot.turn in result) continue
            val voiced = kana !in OVERRIDES && (
                target.output.single() in FlickCodes.DAKUTEN_PAIRS ||
                    target.output.single() in FlickCodes.HANDAKUTEN_PAIRS
                )
            val below = if (hasRenboin && voiced) renboin(target.output, first, pattern) else null
            result[spot.turn] = TurnNode(
                output = target.output,
                action = KeyAction.MozcSequence(codes),
                mark = target.mark,
                style = GuideStyle.CORNER_MARK,
                guideAt = spot.corner,
                children = below?.let { mapOf(it) } ?: emptyMap(),
                cellMode = true,
            )
        }
        if (hasRenboin) {
            renboin(kana.toString(), first, pattern)?.let { (dir, node) ->
                if (dir !in result) result[dir] = node // the tests check there are no collisions
            }
        }
        return result
    }

    /**
     * The 連母音 [base] + "う" below [base]: a [GuideStyle.PLACE_MARK] keyed by the side
     * of its place (the け cell, design notes §14.10), chosen by place and never by
     * turning; the guide draws it on the right side of the guide, in the key's row.
     */
    private fun renboin(base: String, first: Dir8, pattern: TurnPattern): Pair<Dir8, TurnNode>? {
        val side = pattern.renboinPlace(first) ?: return null
        val output = base + LONG_VOWEL
        val codes = FlickCodes.encode(output) ?: return null
        return side to TurnNode(
            output = output,
            action = KeyAction.MozcSequence(codes),
            mark = LONG_VOWEL,
            style = GuideStyle.PLACE_MARK,
            guideAt = side,
            cellMode = true,
        )
    }

    /**
     * [children] of a first-direction kana with the key's [digit] added on [side] (the
     * お段 only, design notes §16.3), where that side is free; the tests check it is.
     * A place like the 連母音 "う" (the き cell, §16.2), with nothing below it.
     */
    private fun withNumber(children: Map<Dir8, TurnNode>, digit: String?, side: Dir8?): Map<Dir8, TurnNode> {
        if (digit == null || side == null || side in children) return children
        val result = LinkedHashMap(children)
        result[side] = TurnNode(
            output = digit,
            action = KeyAction.MozcAsIs(digit),
            mark = digit,
            style = GuideStyle.PLACE_MARK,
            guideAt = side,
            cellMode = true,
        )
        return result
    }

    /** [children] of the first-direction kana [kana] with its [EXTRAS] added where their direction is free. */
    private fun withExtras(kana: Char, children: Map<Dir8, TurnNode>): Map<Dir8, TurnNode> {
        val extras = EXTRAS[kana] ?: return children
        val result = LinkedHashMap(children)
        for (extra in extras) {
            val codes = FlickCodes.encode(extra.output) ?: continue
            val node = TurnNode(
                output = extra.output,
                action = KeyAction.MozcSequence(codes),
                mark = extra.mark,
                style = GuideStyle.CORNER_MARK,
                guideAt = extra.corner,
                cellMode = true,
            )
            if (extra.under == null) {
                if (extra.turn !in result) result[extra.turn] = node // the tests check none is dropped
                continue
            }
            val (key, parent) = result.entries.firstOrNull { it.value.output == extra.under } ?: continue
            if (extra.turn in parent.children) continue
            result[key] = TurnNode(
                output = parent.output,
                action = parent.action,
                label = parent.label,
                mark = parent.mark,
                style = parent.style,
                guideAt = parent.guideAt,
                children = LinkedHashMap(parent.children).apply { put(extra.turn, node) },
                cellMode = parent.cellMode,
                accept = parent.accept,
            )
        }
        return result
    }

    /**
     * Children of an い段 kana (design notes §13.3 / §13.4), all judged with the cell
     * rules: the corner targets as in [turnChildren], and for [YOUON_BASES] the
     * cells ゃ ゅ ょ, also below the voiced / semi-voiced corner targets (ぎゃ, ぴょう).
     */
    private fun cellChildren(
        kana: Char,
        first: Dir8,
        youon: Map<Char, TurnSpot>,
        pattern: TurnPattern,
    ): Map<Dir8, TurnNode> {
        val hasYouon = kana in YOUON_BASES
        val result = LinkedHashMap<Dir8, TurnNode>()
        for (target in targetsOf(kana)) {
            val spot = pattern.spot(first, target.slot) ?: continue
            val codes = FlickCodes.encode(target.output) ?: continue
            if (spot.turn in result) continue
            val voiced = target.output.single() in FlickCodes.DAKUTEN_PAIRS ||
                target.output.single() in FlickCodes.HANDAKUTEN_PAIRS
            result[spot.turn] = TurnNode(
                output = target.output,
                action = KeyAction.MozcSequence(codes),
                mark = target.mark,
                style = GuideStyle.CORNER_MARK,
                guideAt = spot.corner,
                children = if (hasYouon && voiced) youonCells(target.output, youon, pattern) else emptyMap(),
                cellMode = true,
            )
        }
        if (hasYouon) {
            for ((dir, cell) in youonCells(kana.toString(), youon, pattern)) {
                if (dir !in result) result[dir] = cell // the tests check there are no collisions
            }
        }
        return result
    }

    /** The cells [base] + ゃ/ゅ/ょ, each with its "う" where the small kana has a long form. */
    private fun youonCells(base: String, youon: Map<Char, TurnSpot>, pattern: TurnPattern): Map<Dir8, TurnNode> {
        val result = LinkedHashMap<Dir8, TurnNode>()
        for ((small, spot) in youon) {
            val output = base + small
            val codes = FlickCodes.encode(output) ?: continue
            val longChildren = LinkedHashMap<Dir8, TurnNode>()
            pattern.longVowelSpot(small)?.let { (longSpot, sector) ->
                val longOutput = output + LONG_VOWEL
                FlickCodes.encode(longOutput)?.let { longCodes ->
                    longChildren[longSpot.turn] = TurnNode(
                        output = longOutput,
                        action = KeyAction.MozcSequence(longCodes),
                        mark = LONG_VOWEL,
                        style = GuideStyle.CORNER_MARK,
                        guideAt = longSpot.corner,
                        cellMode = true,
                        accept = sector,
                    )
                }
            }
            result[spot.turn] = TurnNode(
                output = output,
                action = KeyAction.MozcSequence(codes),
                mark = small.toString(),
                style = GuideStyle.CELL,
                guideAt = spot.corner,
                children = longChildren,
                cellMode = true,
            )
        }
        return result
    }
}
