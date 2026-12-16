package com.lookie.oicon.contract

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DarkIconModeTest {
    @Test
    fun backgroundColorsMatchRectangleTheme() {
        assertEquals(0xFF383838.toInt(), DarkIconMode.DARK_BACKGROUND_TOP)
        assertEquals(0xFF151515.toInt(), DarkIconMode.DARK_BACKGROUND_BOTTOM)
    }

    @Test
    fun forcesBackgroundOnlyForDefaultStyleInDarkIconMode() {
        assertTrue(DarkIconMode.shouldForceBackground(isDefaultStyle = true, isDarkIconEnabled = true))
        assertFalse(DarkIconMode.shouldForceBackground(isDefaultStyle = false, isDarkIconEnabled = true))
        assertFalse(DarkIconMode.shouldForceBackground(isDefaultStyle = true, isDarkIconEnabled = false))
    }
}
