package org.mozkey.inputmethod.settings

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mozkey.inputmethod.keyboard.ArteLayout

/** 機能キーの幅: the stored percent, the slider's steps and the layouts' scale. */
class FunctionKeyWidthSettingsTest {

    /** SharedPreferences in memory; a value of another type throws as the real one does. */
    private class MemoryPrefs : SharedPreferences {
        val values = HashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = HashMap(values)
        override fun getString(key: String, defValue: String?): String? =
            if (key in values) values[key] as String? else defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            @Suppress("UNCHECKED_CAST")
            if (key in values) values[key] as MutableSet<String>? else defValues
        override fun getInt(key: String, defValue: Int): Int = if (key in values) values[key] as Int else defValue
        override fun getLong(key: String, defValue: Long): Long = if (key in values) values[key] as Long else defValue
        override fun getFloat(key: String, defValue: Float): Float = if (key in values) values[key] as Float else defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean =
            if (key in values) values[key] as Boolean else defValue
        override fun contains(key: String): Boolean = key in values
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {}

        override fun edit(): SharedPreferences.Editor = MemoryEditor(this)
    }

    private class MemoryEditor(private val prefs: MemoryPrefs) : SharedPreferences.Editor {
        private val pending = HashMap<String, Any?>()
        private fun put(key: String, value: Any?): SharedPreferences.Editor {
            pending[key] = value
            return this
        }
        override fun putString(key: String, value: String?): SharedPreferences.Editor = put(key, value)
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = put(key, values)
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = put(key, value)
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = put(key, value)
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = put(key, value)
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = put(key, value)
        override fun remove(key: String): SharedPreferences.Editor {
            pending.remove(key)
            prefs.values.remove(key)
            return this
        }
        override fun clear(): SharedPreferences.Editor {
            prefs.values.clear()
            return this
        }
        override fun commit(): Boolean {
            prefs.values.putAll(pending)
            return true
        }
        override fun apply() {
            prefs.values.putAll(pending)
        }
    }

    @Test
    fun rangeAndDefault() {
        assertEquals("function_key_width_percent", FunctionKeyWidth.KEY)
        assertEquals(FunctionKeyWidth.KEY, Prefs.KEY_FUNCTION_KEY_WIDTH)
        assertEquals(100, FunctionKeyWidth.DEFAULT_PERCENT)
        assertEquals(70, FunctionKeyWidth.MIN_PERCENT)
        assertEquals(110, FunctionKeyWidth.MAX_PERCENT)
        assertEquals(5, FunctionKeyWidth.STEP_PERCENT)
        // The default and both ends are slider positions.
        val step = FunctionKeyWidth.STEP_PERCENT
        assertEquals(0, (FunctionKeyWidth.MAX_PERCENT - FunctionKeyWidth.MIN_PERCENT) % step)
        assertEquals(0, (FunctionKeyWidth.DEFAULT_PERCENT - FunctionKeyWidth.MIN_PERCENT) % step)
        // The ends are the layouts' (the layouts clamp to the same range), the default exactly 1.
        assertEquals(1f, FunctionKeyWidth.scaleOf(FunctionKeyWidth.DEFAULT_PERCENT))
        assertEquals(ArteLayout.MIN_FUNCTION_SCALE, FunctionKeyWidth.scaleOf(FunctionKeyWidth.MIN_PERCENT))
        assertEquals(ArteLayout.MAX_FUNCTION_SCALE, FunctionKeyWidth.scaleOf(FunctionKeyWidth.MAX_PERCENT))
    }

    @Test
    fun valuesAreKeptOnTheStepsWithinTheRange() {
        assertEquals(70, FunctionKeyWidth.step(70))
        assertEquals(110, FunctionKeyWidth.step(110))
        assertEquals(70, FunctionKeyWidth.step(0))
        assertEquals(70, FunctionKeyWidth.step(-50))
        assertEquals(70, FunctionKeyWidth.step(Int.MIN_VALUE))
        assertEquals(110, FunctionKeyWidth.step(150))
        assertEquals(110, FunctionKeyWidth.step(Int.MAX_VALUE))
        assertEquals(100, FunctionKeyWidth.step(101))
        assertEquals(100, FunctionKeyWidth.step(102))
        assertEquals(105, FunctionKeyWidth.step(103))
        assertEquals(85, FunctionKeyWidth.step(87))
        for (p in FunctionKeyWidth.MIN_PERCENT..FunctionKeyWidth.MAX_PERCENT step FunctionKeyWidth.STEP_PERCENT) {
            assertEquals(p, FunctionKeyWidth.step(p))
            assertEquals(p / 100f, FunctionKeyWidth.scaleOf(p))
        }
        assertEquals(0.7f, FunctionKeyWidth.scaleOf(10))
        assertEquals(1.1f, FunctionKeyWidth.scaleOf(500))
    }

    @Test
    fun readsAndWritesTheStoredPercent() {
        val prefs = MemoryPrefs()
        // Nothing stored: the standard.
        assertEquals(100, FunctionKeyWidth.read(prefs))
        assertFalse(prefs.contains(FunctionKeyWidth.KEY))
        FunctionKeyWidth.write(prefs, 85)
        assertEquals(85, prefs.values[FunctionKeyWidth.KEY])
        assertEquals(85, FunctionKeyWidth.read(prefs))
        // Written on the nearest step in range.
        FunctionKeyWidth.write(prefs, 200)
        assertEquals(110, prefs.values[FunctionKeyWidth.KEY])
        FunctionKeyWidth.write(prefs, 3)
        assertEquals(70, prefs.values[FunctionKeyWidth.KEY])
        FunctionKeyWidth.write(prefs, 93)
        assertEquals(95, prefs.values[FunctionKeyWidth.KEY])
        assertEquals(95, FunctionKeyWidth.read(prefs))
        // An odd value stored by other means reads as a slider position.
        prefs.values[FunctionKeyWidth.KEY] = 88
        assertEquals(90, FunctionKeyWidth.read(prefs))
        prefs.values[FunctionKeyWidth.KEY] = 1000
        assertEquals(110, FunctionKeyWidth.read(prefs))
        prefs.values[FunctionKeyWidth.KEY] = -1
        assertEquals(70, FunctionKeyWidth.read(prefs))
        // A value of another type reads as the standard.
        prefs.values[FunctionKeyWidth.KEY] = "80"
        assertEquals(100, FunctionKeyWidth.read(prefs))
        prefs.values[FunctionKeyWidth.KEY] = 0.8f
        assertEquals(100, FunctionKeyWidth.read(prefs))
        // The reset writes the default back.
        FunctionKeyWidth.write(prefs, FunctionKeyWidth.DEFAULT_PERCENT)
        assertEquals(100, FunctionKeyWidth.read(prefs))
    }

    /** The slider is active with the アルテ layouts only (the 10-key is reached from them). */
    @Test
    fun appliesToTheArteLayoutsOnly() {
        assertFalse(KanaLayout.FLICK.functionKeyWidthApplies)
        assertFalse(KanaLayout.QWERTY.functionKeyWidthApplies)
        assertTrue(KanaLayout.ARTE.functionKeyWidthApplies)
        assertTrue(KanaLayout.ARTE_KAI.functionKeyWidthApplies)
        assertTrue(KanaLayout.ARTE_ZIGZAG.functionKeyWidthApplies)
        assertTrue(KanaLayout.ARTE_ZIGZAG5.functionKeyWidthApplies)
    }
}
