package com.sadurni.attacca.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** Car displays get plain quotes and dashes; other words stay as they are. */
class SessionWordsTest {
    @Test
    fun typographicMarksBecomePlain() {
        assertEquals("Candy's Room", SessionWords.plain("Candy’s Room"))
        assertEquals("\"Heroes\" - live...", SessionWords.plain("“Heroes” – live…"))
    }

    @Test
    fun otherWordsStay() {
        val s = "Ça plane pour moi · Ñandú"
        assertSame(s, SessionWords.plain(s))
    }
}
