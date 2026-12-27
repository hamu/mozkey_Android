package org.mozkey.inputmethod.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** The 空白キー setting (design notes space-width-design.md): full-width unless chosen otherwise. */
class SpaceWidthTest {

    @Test
    fun storedValues() {
        // Nothing stored (every install before this setting): full-width, as before.
        assertEquals(SpaceWidth.FULL, SpaceWidth.fromStored(null))
        assertEquals(SpaceWidth.FULL, SpaceWidth.fromStored("full"))
        assertEquals(SpaceWidth.HALF, SpaceWidth.fromStored("half"))
        assertEquals(SpaceWidth.FULL, SpaceWidth.fromStored(""))
        assertEquals(SpaceWidth.FULL, SpaceWidth.fromStored("HALF"))
        for (width in SpaceWidth.entries) assertEquals(width, SpaceWidth.fromStored(width.stored))
    }
}
