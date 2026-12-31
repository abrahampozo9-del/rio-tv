package tv.aliosa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CastStatsTest {
    @Test fun `no opina del wifi con pocos trozos ni con los muy pequeños`() {
        val s = CastStats()
        s.toTv(1000, 1)
        repeat(7) { s.toTv(1_000_000, 1_000_000_000) }
        assertNull(s.wifi())
        s.toTv(1_000_000, 4_000_000_000)
        assertEquals(8_000_000L, s.wifi())
        assertEquals(2, Playable.castFor(s.wifi()!!))
        assertEquals(listOf(0, 1, 2, 3, 2), listOf(12_000_000L, 9_000_000L, 6_000_000L, 2_000_000L, 0L).map { Playable.castFor(it) })
    }

    @Test fun `dice la calidad que pone en la lista del PC`() {
        val s = CastStats()
        s.list("#EXTM3U\n#EXTINF:3,\n0.ts")
        assertEquals("", s.picture)
        s.list("#EXTM3U\n#EXT-X-STREAM-INF:AVERAGE-BANDWIDTH=9,BANDWIDTH=3552000,CODECS=\"avc1\",RESOLUTION=1280x720\nmain.m3u8")
        assertEquals("720p (HD) · 4 Mbps", s.picture)
        s.list("#EXT-X-STREAM-INF:BANDWIDTH=7552000,RESOLUTION=1920x804")
        assertEquals("1080p (Full HD) · 8 Mbps", s.picture)
        assertEquals("4K con HDR", Playable.picture(3840, hdr = true))
    }
}
