package tv.aliosa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlutoTest {
    private fun channel(name: String, id: String, group: String, url: String = "https://lista.example/$id.m3u8") =
        Channel(name, id, null, listOf(group), listOf(Stream(url)))

    private fun titles(all: List<Section>, name: String) =
        all.filter { s -> s.channels.any { it.name == name } }.map { it.title }

    @Test fun `el que ya estaba en la lista no se repite y conserva su senal`() {
        val old = channel("Curro Jimenez", "CurroJimenez.us@Spain", "Undefined", "https://lista.example/plu-5f1acd36779de70007a680d1.m3u8")
        val all = Pluto.addTo(listOf(old))
        val curro = all.single { it.name == "Curro Jiménez" }
        assertEquals(listOf(false, true), curro.streams.map { it.web })
        assertEquals("https://pluto.tv/es/watch/live-tv/30574/", curro.streams.last().url)
        assertEquals(160, all.size)
        assertEquals(listOf("Series"), titles(Live.sections(all), "Curro Jiménez"))
    }

    @Test fun `cada canal de Pluto sale una sola vez y ninguno se queda sin categoria`() {
        val all = Pluto.addTo(emptyList())
        assertEquals(160, all.distinctBy { it.name }.size)
        val sections = Live.sections(all)
        assertEquals(160, sections.sumOf { it.channels.size })
        assertFalse(sections.any { it.title == "Otros canales" })
        assertEquals("Paramount Network de Pluto TV", sections.first { it.title == "Cine" }.channels.first().name)
    }

    @Test fun `los demas canales van delante de los de Pluto`() {
        val all = Pluto.addTo(listOf(channel("Zeta Cine", "Zeta.es", "Movies")))
        assertEquals("Zeta Cine", Live.sections(all).first { it.title == "Cine" }.channels.first().name)
    }

    @Test fun `Teledeporte, Clan y Boing salen en los de siempre y en su tematica`() {
        val all = Live.sections(Pluto.addTo(listOf(
            channel("Teledeporte", "Teledeporte.es", "Sports"), channel("Clan", "Clan.es", "Kids"),
            channel("Boing", "Boing.es", "Kids"), channel("La 1", "La1.es", "General"))))
        assertEquals(listOf(Live.FAVOURITES, "Deporte"), titles(all, "Teledeporte"))
        assertEquals(listOf(Live.FAVOURITES, "Infantil"), titles(all, "Clan"))
        assertEquals(listOf(Live.FAVOURITES, "Infantil"), titles(all, "Boing"))
        assertEquals(listOf(Live.FAVOURITES), titles(all, "La 1"))
        assertTrue(all.first { it.title == "Infantil" }.channels.take(2).map { it.name } == listOf("Clan", "Boing"))
    }
}
