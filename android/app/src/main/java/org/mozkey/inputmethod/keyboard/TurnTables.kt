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
     * アルテ「オリジナル型」(the design notes §11.1 / §11.2):
     * dakuten  あ段 = up-right diagonal, い段 = left then down (SW corner),
     *          う段 = up then left (NW), え段 = right then down (SE), お段 = down then right (SE);
     * handakuten on the opposite side of the same bubble. Small kana use the dakuten corner.
     */
    ORIGINAL {
        override fun spot(first: Dir8?, slot: TurnSlot): TurnSpot? {
            val dakuten = slot == TurnSlot.DAKUTEN
            return when (first) {
                null -> if (dakuten) TurnSpot(Dir8.NE, Dir8.NE) else TurnSpot(Dir8.NW, Dir8.NW)
                Dir8.W -> if (dakuten) TurnSpot(Dir8.S, Dir8.SW) else TurnSpot(Dir8.N, Dir8.NW)
                Dir8.N -> if (dakuten) TurnSpot(Dir8.W, Dir8.NW) else TurnSpot(Dir8.E, Dir8.NE)
                Dir8.E -> if (dakuten) TurnSpot(Dir8.S, Dir8.SE) else TurnSpot(Dir8.N, Dir8.NE)
                Dir8.S -> if (dakuten) TurnSpot(Dir8.E, Dir8.SE) else TurnSpot(Dir8.W, Dir8.SW)
                else -> null
            }
        }
    };

    /** The spot of [slot] after a first movement toward [first] (null = center), or null if none. */
    abstract fun spot(first: Dir8?, slot: TurnSlot): TurnSpot?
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
 * Later phases (拗音, 連母音, 外来音, 数字) add children below these nodes, or
 * orthogonal children next to the corner ones, in the same tree.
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
            val children = turnChildren(labels[index + 1], dir, pattern)
            if (children.isNotEmpty()) hasTurns = true
            rootChildren[dir] = TurnNode(
                output = flick.label,
                action = flick.action,
                guideAt = dir,
                children = children,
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

    /** Corner targets of [kana] reached after a first movement toward [first] (null = center). */
    private fun turnChildren(kana: Char, first: Dir8?, pattern: TurnPattern): Map<Dir8, TurnNode> {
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
            )
        }
        return result
    }
}
