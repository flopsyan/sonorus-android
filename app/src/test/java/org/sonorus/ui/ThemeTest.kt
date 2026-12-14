package org.sonorus.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.sonorus.ui.theme.ThemeMode

class ThemeTest {

    @Test
    fun `a stored theme comes back as the same mode`() {
        for (mode in ThemeMode.entries) assertEquals(mode, themeOf(mode.name.lowercase()))
    }

    @Test
    fun `nothing stored or something unknown is Dunkel`() {
        assertEquals(ThemeMode.DARK, themeOf(null))
        assertEquals(ThemeMode.DARK, themeOf("sepia"))
    }
}
