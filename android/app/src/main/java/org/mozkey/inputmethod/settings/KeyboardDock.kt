package org.mozkey.inputmethod.settings

/**
 * Where the input view (candidate bar and keyboard together) sits across the
 * screen. [CENTER] is the full width; [LEFT] / [RIGHT] shrink it to a share of
 * the width and push it to that side, for one-handed use.
 */
enum class KeyboardDock(val stored: String) {
    LEFT("left"),
    CENTER("center"),
    RIGHT("right");

    /**
     * Layout weights (left space, panel, right space) for a horizontal row whose
     * weights add up to 100. [widthPercent] is only used when docked to a side.
     * Kept free of Android types so it can be tested on the host.
     */
    fun weights(widthPercent: Int): FloatArray {
        val panel = widthPercent.coerceIn(Prefs.MIN_DOCK_WIDTH_PERCENT, Prefs.MAX_DOCK_WIDTH_PERCENT).toFloat()
        return when (this) {
            LEFT -> floatArrayOf(0f, panel, 100f - panel)
            CENTER -> floatArrayOf(0f, 100f, 0f)
            RIGHT -> floatArrayOf(100f - panel, panel, 0f)
        }
    }

    companion object {
        /** Anything unknown (or missing) reads as [CENTER]. */
        fun fromStored(value: String?): KeyboardDock = entries.firstOrNull { it.stored == value } ?: CENTER
    }
}
