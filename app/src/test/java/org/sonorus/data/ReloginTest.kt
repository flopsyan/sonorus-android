package org.sonorus.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a 401 is worth a login: each failed one counts towards the server's lockout. */
class ReloginTest {

    @Test
    fun `the first 401 logs in`() {
        assertTrue(reloginNeeded(sentCookie = "a", currentCookie = "a", password = "pw", refused = null))
    }

    @Test
    fun `a call that waited while another logged in only asks again`() {
        assertFalse(reloginNeeded(sentCookie = "a", currentCookie = "b", password = "pw", refused = null))
    }

    @Test
    fun `a refused password is not tried again until a new one is stored`() {
        assertFalse(reloginNeeded(sentCookie = "a", currentCookie = "a", password = "old", refused = "old"))
        assertTrue(reloginNeeded(sentCookie = "a", currentCookie = "a", password = "new", refused = "old"))
    }
}
