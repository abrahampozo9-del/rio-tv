package tv.aliosa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckedTest {
    private fun list(vararg entries: String) = Live.entries("#EXTM3U\n" + entries.joinToString("\n"))
    private fun entry(id: String, name: String, url: String, group: String) =
        "#EXTINF:-1 tvg-id=\"$id\" group-title=\"$group\",$name\n$url"

    private val iptv = list(
        entry("La1.es@SD", "La 1", "http://a/vieja", "General"), entry("Cuatro.es@SD", "Cuatro", "http://a/cuatro", "General")
    )
    private val tdt = list(
        entry("La1.TV", "La 1", "http://b/buena", "Generalistas"), entry("La1.TV", "La 1", "http://b/otra", "Generalistas")
    )

    private fun urls(channels: List<Channel>, id: String) = channels.first { it.id == id }.streams.map { it.url }

    @Test fun primeroLasQueVanYAlFinalLasCaidas() {
        val out = Live.withSpares(iptv, emptyList(), tdt, Checked(setOf("http://b/buena"), setOf("http://a/vieja")))
        assertEquals(listOf("http://b/buena", "http://b/otra", "http://a/vieja"), urls(out, "La1.es"))
    }

    @Test fun unCanalCaidoNoSeQuita() {
        val out = Live.withSpares(iptv, emptyList(), tdt, Checked(bad = setOf("http://a/cuatro")))
        assertEquals(listOf("http://a/cuatro"), urls(out, "Cuatro.es"))
    }

    @Test fun sinRevisionElOrdenNoCambia() {
        val out = Live.withSpares(iptv, emptyList(), tdt)
        assertEquals(listOf("http://a/vieja", "http://b/buena", "http://b/otra"), urls(out, "La1.es"))
    }

    @Test fun siIptvDejaDeTraerloSigueEntreLosDeSiempre() {
        val out = Live.sections(Live.withSpares(iptv.filter { it.id != "La1.es" }, emptyList(), tdt))
        assertEquals(Live.FAVOURITES, out[0].title)
        assertTrue(out[0].channels.any { it.id == "La1.es" && it.guide == "La1.TV" })
    }
}
