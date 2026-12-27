package tv.aliosa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ItemTest {
    private fun movie(position: Long, minutes: Long) = Item(
        "1", "Dune", "Movie", 2021, null, null, null, null, position * MINUTE, minutes * MINUTE, null
    )

    @Test fun `lo que falta por ver`() {
        assertNull(movie(0, 100).left)
        assertNull(movie(10, 0).left) // no se sabe cuánto dura
        assertEquals("Quedan 1 h 15 min", movie(25, 100).left)
        assertEquals("Quedan 1 h", movie(40, 100).left)
        assertEquals("Queda 1 min", movie(99, 100).left)
        assertEquals("Queda menos de un minuto", movie(100, 100).left)
    }

    @Test fun `la linea de datos`() {
        assertEquals("2021  ·  2 h 35 min", movie(0, 155).details)
        assertEquals("2021", movie(0, 0).details)
    }

    @Test fun `la edad recomendada`() {
        assertEquals("+12", Heading.age("ES-12"))
        assertEquals("+16", Heading.age("16"))
        assertEquals("TP", Heading.age("ES-A"))
        assertNull(Heading.age("PG-13"))
        assertNull(Heading.age(null))
    }

    @Test fun `la raya del programa`() {
        assertEquals(50, Programme(1000, 3000, "").progress(2000))
        assertEquals(99, Programme(1000, 3000, "").progress(9000))
        assertEquals(0, Programme(3000, 3000, "").progress(3000))
    }

    @Test fun `parones y arranques`() {
        val w = Watch()
        w.open(0); w.ready(1); w.shown(800); w.play(800) // cargada de antes: cuenta cuando se ve
        w.shown(900)
        w.buffering(5000, asked = true); w.ready(5500) // ha avanzado: no es un corte
        w.buffering(10_000); w.ready(12_000)
        assertEquals(800, w.lastStartMs)
        assertEquals(1, w.stalls)
        assertEquals(2000, w.stalledMs)
    }

    private companion object {
        const val MINUTE = 60 * 10_000_000L
    }
}
