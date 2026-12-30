package tv.aliosa

/**
 * El último respaldo de los canales de Mediaset y Atresmedia: la página del directo en la web de la
 * propia cadena, que se enseña entera dentro de la app (`OfficialPage`). Va detrás de todas las señales
 * de las listas. Las cadenas pueden pedir registro y solo emiten para España; eso lo decide su web.
 */
object Official {
    private const val MEDIASET = "https://www.mediasetinfinity.es/directo/"
    private const val ATRESMEDIA = "https://www.atresplayer.com/directos/"

    private class Page(val id: String, val name: String, val group: String, val url: String)

    /** Comprobadas una a una el 2026-12-27. El identificador es el de IPTV-org. */
    private val pages = listOf(
        Page("Antena3.es", "Antena 3", "General", ATRESMEDIA + "antena3/"),
        Page("LaSexta.es", "La Sexta", "General", ATRESMEDIA + "lasexta/"),
        Page("Neox.es", "Neox", "Entertainment", ATRESMEDIA + "neox/"),
        Page("Nova.es", "Nova", "Entertainment", ATRESMEDIA + "nova/"),
        Page("Mega.es", "Mega", "Entertainment", ATRESMEDIA + "mega/"),
        Page("Atreseries.es", "Atreseries", "Series", ATRESMEDIA + "atreseries/"),
        Page("Telecinco.es", "Telecinco", "General", MEDIASET + "telecinco/"),
        Page("Cuatro.es", "Cuatro", "General", MEDIASET + "cuatro/"),
        Page("FDF.es", "FDF", "Series", MEDIASET + "fdf/"),
        Page("Divinity.es", "Divinity", "Entertainment", MEDIASET + "divinity/"),
        Page("Energy.es", "Energy", "Entertainment", MEDIASET + "energy/"),
        Page("Boing.es", "Boing", "Kids", MEDIASET + "boing/"),
        Page("BeMad.es", "Be Mad", "Entertainment", MEDIASET + "bemad/")
    )

    /** Añade la página al final de las señales de cada canal, y los canales que no están en ninguna lista. */
    fun addTo(channels: List<Channel>): List<Channel> {
        val names = channels.asReversed().associateBy { key(it.name) } // si hay varios, el primero
        val found = pages.associateWith { page ->
            channels.firstOrNull { it.id == page.id } ?: names[key(page.name)]
        }
        val byChannel = found.entries.mapNotNull { (page, ch) -> ch?.let { it to page } }.toMap()
        return channels.map { ch ->
            byChannel[ch]?.let { ch.copy(streams = ch.streams + Stream(it.url, web = true)) } ?: ch
        } + pages.filter { found[it] == null }.map {
            Channel(it.name, it.id, null, listOf(it.group), listOf(Stream(it.url, web = true)))
        }
    }

    /** «Be Mad» y «BeMad», o «La Sexta» y «laSexta», son el mismo canal. */
    private fun key(name: String) = name.lowercase().filter { it.isLetterOrDigit() }
}
