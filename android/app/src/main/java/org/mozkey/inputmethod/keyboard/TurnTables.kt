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
     * 連母音 (§11.9 / §14.2): "う" on the right side of the う段 / お段 bubble; お段 = down
     * then right, う段 = up then down-right (right also accepted); the same way again
     * after the voiced / semi-voiced corner (ご → right, ぐ / ぷ → down-right).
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

        override fun renboinSpot(first: Dir8?, parent: TurnSlot?): Pair<TurnSpot, Sector?>? = when (first) {
            Dir8.S -> TurnSpot(Dir8.E, Dir8.E) to null
            Dir8.N -> if (parent == null) {
                // Down-right (official figure) and right (the guide) both count, but not the
                // way back to the middle after a long up flick (≈270°, §14.2.3).
                TurnSpot(Dir8.SE, Dir8.E) to Sector(TurnEngine.RENBOIN_UP_CENTER_DEG, TurnEngine.RENBOIN_UP_HALF_DEG)
            } else {
                // After ぐ / ぷ only the default sector, so that moving back right still undoes ぐ.
                TurnSpot(Dir8.SE, Dir8.E) to null
            }
            else -> null
        }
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
     * 連母音 "う" after a first movement toward [first]: below the plain kana when
     * [parent] is null, otherwise below the target in that slot (ご, ぽ, ぐ, ぷ). The
     * move, its guide place and the accepted sector (null = the default); null where
     * the first direction has no 連母音 (only the う段 and お段 have them).
     */
    abstract fun renboinSpot(first: Dir8?, parent: TurnSlot?): Pair<TurnSpot, Sector?>?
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
 * "う" on the right side of their bubble, also below their voiced / semi-voiced corner
 * targets (not below ゔ or small kana). [EXTRAS] adds the few 外来音 (てぃ, でぃ) on
 * directions left free. Every first direction with targets is judged with the cell
 * rules, so the う段 / え段 / お段 follow the same rules as the い段 (§14.4.5 (a)).
 *
 * Phase 5 (数字) will add children in the same tree.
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
     * they send in the plain flick style.
     */
    fun build(
        labels: String,
        action: KeyAction,
        flicks: List<Flick?>,
        pattern: TurnPattern = TurnPattern.ORIGINAL,
    ): TurnNode? {
        var hasTurns = false
        val rootChildren = LinkedHashMap<Dir8, TurnNode>()
        for (index in Key.LEFT..Key.DOWN) {
            val flick = flicks.getOrNull(index) ?: continue
            val dir = Dir8.ofFlick(index)
            val kana = labels[index + 1]
            val youon = pattern.youonSpots(dir)
            val children = withExtras(
                kana,
                when {
                    youon != null -> cellChildren(kana, dir, youon, pattern)
                    pattern.renboinSpot(dir, null) != null -> vowelChildren(kana, dir, pattern)
                    else -> turnChildren(kana, dir, pattern, cellMode = true)
                },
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
            val below = if (hasRenboin && voiced) renboin(target.output, first, target.slot, pattern) else null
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
            renboin(kana.toString(), first, null, pattern)?.let { (dir, node) ->
                if (dir !in result) result[dir] = node // the tests check there are no collisions
            }
        }
        return result
    }

    /**
     * The 連母音 [base] + "う" below [base] (slot [parent], null = the plain kana): a
     * corner mark, drawn on the right side of the frame (never a [GuideStyle.CELL], which
     * the flick grid would take for a place, §14.1.3).
     */
    private fun renboin(base: String, first: Dir8, parent: TurnSlot?, pattern: TurnPattern): Pair<Dir8, TurnNode>? {
        val (spot, sector) = pattern.renboinSpot(first, parent) ?: return null
        val output = base + LONG_VOWEL
        val codes = FlickCodes.encode(output) ?: return null
        return spot.turn to TurnNode(
            output = output,
            action = KeyAction.MozcSequence(codes),
            mark = LONG_VOWEL,
            style = GuideStyle.CORNER_MARK,
            guideAt = spot.corner,
            cellMode = true,
            accept = sector,
        )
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
