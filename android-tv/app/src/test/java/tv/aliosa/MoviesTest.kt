package tv.aliosa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MoviesTest {
    private fun movie(id: String, name: String, year: Int? = null) = Item(id, name, "Movie", year, null, null, null, null, 0, 0, null)
    private fun episode(id: String, series: String, season: Int, number: Int) =
        Item(id, "Título", "Episode", null, null, series, number, season, 0, 0, null)

    private val pc = listOf(movie("1", "Dune", 2021), movie("2", "Dune: Parte Dos", 2024), movie("3", "Avatar: El sentido del agua", 2022))

    @Test fun `el nombre del archivo no trae signos ni tildes`() {
        assertEquals("2", Movies.same(movie("usb:a", "Dune Parte Dos"), pc)?.id)
        assertEquals("3", Movies.same(movie("usb:b", "Avatar El Sentido Del Agua", 2023), pc)?.id)
    }

    @Test fun `no se confunde con otra`() {
        assertEquals("1", Movies.same(movie("usb:a", "Dune"), pc)?.id)
        assertNull(Movies.same(movie("usb:a", "Dune", 1984), pc))
        assertNull(Movies.same(movie("usb:a", "Gladiator"), pc))
        assertNull(Movies.same(movie("usb:a", "Dune"), pc + movie("4", "Dune", 1984)))
    }

    @Test fun `los episodios, por serie, temporada y numero`() {
        val all = listOf(episode("1", "Pequeñas mentiras", 1, 1), episode("2", "Pequeñas mentiras", 2, 1))
        assertEquals("2", Movies.same(episode("usb:a", "Pequenas Mentiras", 2, 1), all)?.id)
        assertNull(Movies.same(episode("usb:a", "Pequenas Mentiras", 3, 1), all))
    }

    @Test fun `una copia de Blu-ray pesa demasiado`() {
        val hours = 2 * 3600 * 10_000_000L
        assertEquals(true, Movies.isHeavy(32_000_000_000, hours))
        assertEquals(false, Movies.isHeavy(6_000_000_000, hours))
        assertEquals(false, Movies.isHeavy(32_000_000_000, 0)) // no se sabe cuánto dura
    }
}
