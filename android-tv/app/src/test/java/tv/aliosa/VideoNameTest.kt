package tv.aliosa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoNameTest {
    private fun movie(file: String, title: String, year: Int?) =
        assertEquals(VideoName(title, year, null, null, null), VideoName.parse(file))

    private fun episode(file: String, title: String, season: Int, episode: Int, name: String?, vararg folders: String) =
        assertEquals(VideoName(title, null, season, episode, name), VideoName.parse(file, folders.toList()))

    @Test fun movies() {
        movie("Dune.2021.2160p.UHD.BluRay.x265.mkv", "Dune", 2021)
        movie("Dune Parte Dos (2024) [4K HDR].mkv", "Dune Parte Dos", 2024)
        movie("2001 Una odisea del espacio (1968).mkv", "2001 Una odisea del espacio", 1968)
        movie("1917.mkv", "1917", null)
        movie("1917.2019.1080p.mkv", "1917", 2019)
        movie("Blade Runner 2049 (2017).mp4", "Blade Runner 2049", 2017)
        movie("Los_otros_720p.avi", "Los otros", null)
        movie("El Hobbit - Un viaje inesperado [BluRay 1080p].mkv", "El Hobbit - Un viaje inesperado", null)
        movie("Mr. Nobody (2009).mkv", "Mr. Nobody", 2009)
        movie("Ocho apellidos vascos.mkv", "Ocho apellidos vascos", null)
        movie("(500) dias juntos (2009).mkv", "(500) dias juntos", 2009)
        movie("[1080p].mkv", "[1080p]", null)
        movie("Dual.mkv", "Dual", null)
        movie("300.mkv", "300", null)
    }

    @Test fun episodes() {
        episode("Breaking.Bad.S01E02.1080p.WEB-DL.mkv", "Breaking Bad", 1, 2, null)
        episode("La casa de papel 1x03 Efectuar lo acordado.mkv", "La casa de papel", 1, 3, "Efectuar lo acordado")
        episode("Aida T2E10.avi", "Aida", 2, 10, null)
        episode("The Last of Us - Temporada 1 [HDTV 1080p][Cap.102].mkv", "The Last of Us - Temporada 1", 1, 2, null)
        episode("S02E05.mkv", "Dark", 2, 5, null, "Series", "Dark", "Season 2")
        episode("Dark - S01E01 - Secretos.mkv", "Dark", 1, 1, "Secretos", "Dark", "Temporada 1")
        episode("12x01.mkv", "Serie", 12, 1, null)
    }

    @Test fun leftovers() {
        assertTrue(Disk.isMovie("Pelis/Dune.mkv"))
        assertTrue(Disk.isMovie("Pelis/The Sampler.mkv"))
        assertFalse(Disk.isMovie("Pelis/dune-sample.mkv"))
        assertFalse(Disk.isMovie("Pelis/._Dune.mkv"))
        assertFalse(Disk.isMovie("\$RECYCLE.BIN/x.mkv"))
        assertFalse(Disk.isMovie(".Trashes/x.mkv"))
    }

    @Test fun `en el movil solo lo que parece una pelicula`() {
        val film = 100 * 60_000L
        assertTrue(Disk.isDownloaded("Download/Dune (2021).mkv", film, 0))
        assertTrue(Disk.isDownloaded("Movies/Telegram/La casa 1x02.mp4", 42 * 60_000L, 0))
        assertTrue(Disk.isDownloaded("Download/Dune.mkv", 0, 4_000_000_000))
        assertFalse(Disk.isDownloaded("Download/recorte.mp4", 0, 5_000_000))
        assertFalse(Disk.isDownloaded("Download/anuncio.mp4", 60_000, 900_000_000))
        assertFalse(Disk.isDownloaded("DCIM/Camera/VID_1.mp4", film, 0))
        assertFalse(Disk.isDownloaded("Movies/Screenrecorder/x.mp4", film, 0))
        assertFalse(Disk.isDownloaded("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/x.mp4", film, 0))
    }
}
