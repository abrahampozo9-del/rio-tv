package tv.aliosa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfficialTest {
    private fun channel(name: String, id: String) =
        Channel(name, id, null, listOf("General"), listOf(Stream("https://lista.example/$name.m3u8")))

    @Test fun `la pagina oficial va detras de las senales de la lista`() {
        val telecinco = Official.addTo(listOf(channel("Telecinco", "Telecinco.es@SD"))).first { it.name == "Telecinco" }
        assertEquals(listOf(false, true), telecinco.streams.map { it.web })
        assertEquals("https://www.mediasetinfinity.es/directo/telecinco/", telecinco.streams.last().url)
    }

    @Test fun `los que faltan en las listas se anaden solo con su pagina`() {
        val all = Official.addTo(listOf(channel("Telecinco", "Telecinco.es"), channel("La 1", "La1.es")))
        val antena3 = all.first { it.name == "Antena 3" }
        assertTrue(antena3.streams.single().web)
        assertEquals(1, all.count { it.name == "Telecinco" })
        assertEquals(14, all.size) // los 13 de las cadenas y La 1
        assertFalse(all.first { it.name == "La 1" }.streams.any { it.web })
    }

    @Test fun `se reconocen por el nombre si cambia el identificador`() {
        val all = Official.addTo(listOf(channel("BeMad", "Otro.es"), channel("laSexta", "")))
        assertEquals(2, all.first { it.name == "BeMad" }.streams.size)
        assertEquals(2, all.first { it.name == "laSexta" }.streams.size)
        assertEquals(13, all.size)
    }

    @Test fun `la senal internacional no se confunde con la nacional`() {
        val all = Official.addTo(listOf(channel("Antena 3 Internacional", "Antena3Internacional.es")))
        assertFalse(all.first { it.name == "Antena 3 Internacional" }.streams.any { it.web })
        val names = Live.sections(all).first().channels.map { it.name }
        assertTrue(names.indexOf("Antena 3") < names.indexOf("Antena 3 Internacional"))
    }

    @Test fun `la pagina es lo ultimo y no se recuerda`() {
        val zapper = LiveZapper(listOf(2, 1), 0)
        assertEquals(LiveZapper.Next.SPARE, zapper.failed(0))
        assertEquals(1, zapper.stream)
        zapper.working(0, remember = false)
        zapper.zap(1)
        zapper.zap(-1)
        assertEquals(0, zapper.stream) // se vuelve a empezar por la señal normal
    }
}
