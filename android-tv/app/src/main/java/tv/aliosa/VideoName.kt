package tv.aliosa

/** Lo que se saca del nombre de un archivo: «Dune.2021.1080p.mkv» es «Dune», de 2021. */
data class VideoName(val title: String, val year: Int?, val season: Int?, val episode: Int?, val episodeTitle: String?) {

    val isEpisode get() = episode != null

    companion object {
        private val extension = Regex("\\.[A-Za-z0-9]{2,4}$")
        // S01E02, T1E2, 1x02 y, como en muchas descargas españolas, Cap.102 (temporada 1, episodio 2)
        private val episodes = listOf(
            Regex("(?i)(?<![a-z0-9])[st](\\d{1,2})[ ._-]*e(\\d{1,3})(?!\\d)"),
            Regex("(?i)(?<![a-z0-9])(\\d{1,2})x(\\d{2,3})(?!\\d)"),
            Regex("(?i)(?<![a-z0-9])cap(?:[ií]tulo)?[ ._]*(\\d{1,2})(\\d{2})(?!\\d)")
        )
        private val year = Regex("(?<!\\d)(19[2-9]\\d|20[0-4]\\d)(?!\\d)")
        // Desde aquí, el nombre ya solo habla de la calidad del archivo
        private val quality = Regex(
            "(?i)(?<![a-z0-9])(2160p|1080[pi]|720p|576p|480p|4k|uhd|hdr(10)?|blu-?ray|b[dr]-?rip|bdremux|remux|web-?dl|web-?rip|" +
                "hdtv|hd-?rip|dvd-?rip|dvd|[xh][ .]?26[45]|hevc|xvid|divx|castellano|spanish|dual|multi|vose|ac3|dts)(?![a-z0-9])"
        )
        private val blanks = Regex("\\s+")
        private val seasonFolder = Regex("(?i)^(season|temporada|temp|s|t)[ ._-]*(\\d{1,2})$")

        /** `folders` son las carpetas en las que está, de fuera a dentro. */
        fun parse(file: String, folders: List<String> = emptyList()): VideoName {
            val base = file.replace(extension, "")
            val mark = episodes.firstNotNullOfOrNull { it.find(base) }
            if (mark != null) {
                val own = tidy(base.substring(0, mark.range.first))
                val above = folders.lastOrNull { !seasonFolder.matches(it.trim()) }?.let { tidy(it) }.orEmpty()
                return VideoName(
                    title = own.ifEmpty { above }.ifEmpty { "Serie" },
                    year = null,
                    season = mark.groupValues[1].toInt(), episode = mark.groupValues[2].toInt(),
                    episodeTitle = tidy(base.substring(mark.range.last + 1)).ifEmpty { null }
                )
            }
            // El último año: «2001 Una odisea del espacio (1968)». Si abre el nombre, es parte del título
            val found = year.findAll(base).lastOrNull { it.range.first > 0 && tidy(base.substring(0, it.range.first)).isNotEmpty() }
            val title = tidy(if (found != null) base.substring(0, found.range.first) else base)
            return VideoName(title.ifEmpty { base }, found?.value?.toInt(), null, null, null)
        }

        private fun tidy(text: String): String {
            var t = text.substringBefore("[")
            quality.find(t)?.let { t = t.substring(0, it.range.first) }
            // Los puntos y guiones bajos hacen de espacios solo si no hay espacios de verdad
            if (!t.trim().contains(' ')) t = t.replace('.', ' ')
            return t.replace('_', ' ').replace(blanks, " ")
                .trimStart(' ', '-', '.', '–', ')', ']').trimEnd(' ', '-', '.', '–', '(', '{')
        }
    }
}
