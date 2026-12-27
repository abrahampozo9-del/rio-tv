package tv.aliosa

import org.junit.Assert.assertEquals
import org.junit.Test

class SubtitlesTest {
    private fun kind(language: String, label: String? = null, forced: Boolean = false, default: Boolean = false) =
        Subtitles.Kind(language, label, forced, default)

    private fun offered(vararg all: Subtitles.Kind) =
        Subtitles.names(all.toList()).let { names -> Subtitles.order(names).map { names[it] } }

    @Test fun `la de pocas frases sin marcar va detras de la completa`() {
        val names = Subtitles.names(listOf(kind("español", default = true), kind("español"), kind("inglés")))
        assertEquals(listOf("español (solo carteles)", "español", "inglés"), names)
        assertEquals(listOf(1, 0, 2), Subtitles.order(names))
    }

    @Test fun `marcada por el archivo o por su titulo`() {
        assertEquals(
            listOf("español", "español (solo carteles)", "inglés"),
            offered(kind("español", forced = true, default = true), kind("español"), kind("inglés"))
        )
        assertEquals(
            listOf("español", "español (solo carteles)", "inglés", "inglés (solo carteles)"),
            offered(
                kind("español", "Subtitulos forzados Castellano", default = true), kind("español", "Subtitulos completos Castellano"),
                kind("inglés", "Subtitulos forzados Ingles"), kind("inglés", "Subtitulos completos Ingles")
            )
        )
    }

    @Test fun `dos iguales se pueden elegir las dos`() = assertEquals(
        listOf("español", "español 2", "español (solo carteles)", "inglés"),
        offered(kind("inglés"), kind("español"), kind("español"), kind("español", forced = true, default = true))
    )

    @Test fun `una sola, o en otro idioma`() {
        assertEquals(listOf("español"), offered(kind("español", default = true)))
        assertEquals(listOf("francés", "alemán"), offered(kind("francés"), kind("alemán")))
    }
}
