package tv.aliosa

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayableTest {
    @Test fun `por Tailscale se esta fuera de casa`() {
        assertTrue(Playable.isAway("http://100.101.102.103:8096"))
        assertTrue(Playable.isAway("http://pc-casa.tail1234.ts.net:8096"))
    }

    @Test fun `en el wifi de casa no`() {
        assertFalse(Playable.isAway("http://192.168.1.50:8096"))
        assertFalse(Playable.isAway("http://100.200.1.1:8096"))
        assertFalse(Playable.isAway(""))
    }
}
