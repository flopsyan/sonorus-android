package org.sonorus.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.sonorus.player.SPEEDS

class FormatTest {

    @Test
    fun `a speed is written the German way`() {
        assertEquals(listOf("0,5×", "0,75×", "1×", "1,25×", "1,5×", "1,75×", "2×"), SPEEDS.map(Fmt::speed))
    }
}
