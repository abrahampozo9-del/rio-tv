package tv.aliosa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastsTest {
    private fun feed(items: String, more: String = "") = Podcasts.parseFeed(
        """<?xml version="1.0" encoding="UTF-8"?><rss xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd" version="2.0"><channel>
        <title>Uno</title><itunes:author>Yo</itunes:author><description><![CDATA[De <b>todo</b>]]></description>$more
        <image><title>otro</title><url>https://x/no.jpg</url></image><itunes:image href="https://x/si.jpg"/>$items</channel></rss>""".byteInputStream()
    )
    private fun item(n: Int, date: String, more: String = "") =
        "<item><title>E$n</title><guid>g$n</guid><pubDate>$date</pubDate><enclosure url=\"https://x/$n.mp3?a=1&amp;b=2\" type=\"audio/mpeg\"/>$more</item>"

    @Test fun `los datos del podcast y el mas nuevo delante`() {
        val f = feed(item(1, "Sat, 19 Dec 2026 12:45:00 +0100") + item(2, "Sat, 26 Dec 2026 12:45:00 +0100", "<itunes:duration>01:15:22</itunes:duration>"))
        assertEquals(listOf("Uno", "Yo", "De <b>todo</b>", "https://x/si.jpg"), listOf(f.title, f.author, f.about, f.image))
        assertEquals(listOf("E2", "E1"), f.episodes.map { it.title })
        assertEquals("https://x/2.mp3?a=1&b=2", f.episodes[0].url)
        assertEquals(4522, f.episodes[0].seconds)
    }

    @Test fun `los que van por capitulos, desde el primero`() {
        val f = feed(item(1, "Sat, 19 Dec 2026 12:45:00 GMT") + item(2, "Sat, 26 Dec 2026 12:45:00 GMT"), "<itunes:type>serial</itunes:type>")
        assertEquals(listOf("E1", "E2"), f.episodes.map { it.title })
    }

    @Test fun `de una lista enorme quedan los 200 mas nuevos`() {
        val f = feed((1..1000).joinToString("") { item(it, "${it % 28 + 1} Jan ${1000 + it} 10:00:00 +0000") })
        assertEquals(200, f.episodes.size)
        assertEquals("E1000", f.episodes.first().title)
        assertEquals("E801", f.episodes.last().title)
    }

    @Test fun `sin sonido no es un episodio`() = assertTrue(feed("<item><title>Aviso</title></item>").episodes.isEmpty())

    @Test fun `ivoox solo da un trozo de los de pago`() {
        val paid = "<description><![CDATA[<a href='https://go.ivoox.com/rf/1'>Escucha este episodio completo</a>]]></description>"
        val f = feed("<item><title>P</title><enclosure url=\"https://www.ivoox.com/p_mf_1_feed_1.mp3\" type=\"audio/mpeg\"/>$paid</item>" + item(1, "", paid))
        assertEquals(listOf(true, false), f.episodes.map { it.preview })
    }

    @Test fun `fechas de todas las formas`() {
        val t = 1_798_285_500_000L // 26 dic 2026, 12:45 en Madrid
        for (d in listOf("Sat, 26 Dec 2026 12:45:00 +0100", "Sat, 26 Dec 2026 11:45:00 GMT", "26 Dec 2026 11:45 +0000", "2026-12-26T12:45:00+01:00",
            "2026-12-26T11:45:00Z", "2026-12-26T11:45:00.000Z")) assertEquals(d, t, Podcasts.date(d))
        assertEquals(0, Podcasts.date("ayer"))
        assertEquals(0, Podcasts.date(null))
    }

    @Test fun `duraciones`() {
        assertEquals(listOf(3277, 3235, 4522, 0, 0), listOf("3277", "53:55", "01:15:22", "", "x").map { Podcasts.seconds(it) })
        assertEquals(listOf("1 min", "53 min", "1 h", "1 h 15 min"), listOf(20, 3200, 3600, 4522).map { Podcasts.duration(it) })
    }

    @Test fun `en espanol`() {
        assertTrue(Podcasts.spanish("El Partidazo de COPE es el programa deportivo de radio más influyente de España"))
        assertTrue(Podcasts.spanish("WORLDCAST"))
        assertFalse(Podcasts.spanish("Tu diràs - L'hora a hora. El programa d'esports de RAC1 amb els protagonistes i tota l'actualitat"))
        assertFalse(Podcasts.spanish("Tot costa. Tractem l'esport amb rigor, però sense renunciar a l'entreteniment"))
        assertFalse(Podcasts.spanish("El búnquer. En Peyu, Jair Domínguez i Neus Rossell, quan ja estan cansats d'haver sigut ciutadans exemplars"))
        assertFalse(Podcasts.spanish("La Renaixença"))
        assertTrue(Podcasts.spanish("Nadie Sabe Nada. Andreu Buenafuente y Berto Romero improvisan"))
        assertFalse(Podcasts.spanish("Dish. Nick and Angela welcome guests to the table with food and stories"))
    }

    @Test fun `la pagina de ivoox lleva a su rss`() {
        assertEquals("https://feeds.ivoox.com/feed_fg_f19701_filtro_1.xml", Podcasts.feedOf("https://www.ivoox.com/podcast-documentales-sonoros_sq_f19701_1.html"))
        assertEquals("https://x/rss", Podcasts.feedOf("https://x/rss"))
        val shared = "¡Te recomiendo que escuches este podcast de iVoox! La Orden Podcast  https://go.ivoox.com/sq/1670243 "
        assertEquals("https://feeds.ivoox.com/feed_fg_f11670243_filtro_1.xml", Podcasts.feedOf(Podcasts.link(shared)!!))
        assertEquals(null, Podcasts.link("la orden"))
    }

    private fun p(id: String, title: String, vararg topics: Int) = Podcast(id, title, feed = "https://x/$id", topics = topics.toList())

    @Test fun `cada uno en un solo sitio, sin repetir los de ivoox y los de apple`() {
        val rows = Podcasts.TOPICS.map { (_, topic) ->
            when (topic) {
                null -> listOf(p("1", "Uno"))
                1487 -> listOf(p("1", "Uno"), p("2", "Dos"), p("9", "¡Tres!"), p("4", "Cuatro"))
                else -> emptyList()
            }
        }
        val many = (100..160).map { p("$it", "P$it", 1487) }
        val mixed = Podcasts.mix(rows, listOf(p("1", "Uno", 1487), p("2", "Dos", 1487), p("3", "Trés", 1487)) + many).toMap()
        assertEquals(listOf("1"), mixed["Los más escuchados en España"]!!.map { it.id })
        assertEquals(listOf("2", "3", "100"), mixed["Los más escuchados de iVoox"]!!.take(3).map { it.id })
        assertEquals(listOf("4"), mixed["Historia"]!!.map { it.id })
        assertEquals((138..160).map { "$it" }, mixed["Historia, en iVoox"]!!.map { it.id })
    }

    @Test fun `buscar sin tildes y sin repetir`() {
        val all = listOf(p("1", "Desorden mundial"), p("2", "La Órden Podcast"), p("2", "La Orden Podcast"))
        assertEquals(listOf("2", "1"), Podcasts.merge("la orden", Podcasts.matching(all, "Orden") ).map { it.id })
        assertTrue(Podcasts.matching(all, "  ").isEmpty())
    }
}
