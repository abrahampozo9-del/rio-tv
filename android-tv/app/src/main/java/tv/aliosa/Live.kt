package tv.aliosa

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/** Una dirección donde se emite un canal, con las cabeceras que pida. `web`: no es una señal, sino la página oficial. */
data class Stream(
    val url: String, val userAgent: String? = null, val referrer: String? = null, val web: Boolean = false
) {

    fun toJson(): JSONObject = JSONObject().put("url", url).put("ua", userAgent).put("ref", referrer).put("web", web)

    companion object {
        fun listToJson(streams: List<Stream>) = JSONArray(streams.map { it.toJson() }).toString()

        fun listFromJson(json: String): List<Stream> = JSONArray(json).let { arr ->
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Stream(o.getString("url"), o.optString("ua").ifEmpty { null }, o.optString("ref").ifEmpty { null },
                    o.optBoolean("web"))
            }
        }
    }
}

/** Un canal. `streams` lleva la señal principal y, detrás, las de reserva. */
data class Channel(
    val name: String,
    val tvgId: String,
    val logo: String?,
    val groups: List<String>,
    val streams: List<Stream>,
    val restricted: Boolean = false, // «Geo-blocked»: solo se ve desde su país o región
    val partTime: Boolean = false, // «Not 24/7»
    val region: String? = null, // la comunidad de los canales locales
    private val guideId: String? = null
) {
    /** El identificador sin la variante: La1.es@SD es La1.es. */
    val id get() = tvgId.substringBefore("@")

    /** El identificador con el que sale en la programación. */
    val guide get() = guideId ?: id
}

/** Un bloque de la lista. Arriba/abajo cambia de canal dentro del bloque desde el que se entró. */
data class Section(val title: String, val channels: List<Channel>)

object Live {
    /**
     * La primera lista: los canales que más se ven en casa, en este orden. Van por su
     * identificador en IPTV-org, que no cambia aunque cambie el nombre («La 1», «La 1 HD»…).
     */
    private val favourites = listOf(
        "La1", "La2", "Antena3", "Antena3Internacional", "Cuatro", "Telecinco", "LaSexta", "LaSeptima",
        "CanalSurAndalucia", "CanalSur2", "CanalSurNoticias",
        "24Horas", "Historia", "DMAX", "Neox", "Nova", "Mega", "Atreseries", "AtreseriesInternacional",
        "FDF", "Energy", "Divinity", "BeMad", "DKISS", "Trece", "Teledeporte", "Clan", "Boing"
    ).map { "$it.es" }

    /** Los de siempre que además se buscan en su temática: ahí salen también, los primeros. */
    private val alsoIn = mapOf(
        "Teledeporte" to "Deporte", "Clan" to "Infantil", "Boing" to "Infantil", "24Horas" to "Noticias",
        "CanalSurNoticias" to "Noticias", "Historia" to "Documentales", "DMAX" to "Documentales"
    ).mapKeys { "${it.key}.es" }

    /** Los mismos canales en TDTChannels, de donde salen señales de reserva y la programación. */
    val tdtIds = mapOf(
        "La1.TV" to "La1.es", "La2.TV" to "La2.es", "Cuatro.TV" to "Cuatro.es", "Telecinco.TV" to "Telecinco.es",
        "LaSeptima.TV" to "LaSeptima.es", "CanalSurA.TV" to "CanalSurAndalucia.es", "24Horas.TV" to "24Horas.es",
        "DMax.TV" to "DMAX.es", "Energy.TV" to "Energy.es", "Divinity.TV" to "Divinity.es",
        "Bemad.TV" to "BeMad.es", "DKISS.TV" to "DKISS.es", "13.TV" to "Trece.es", "TDP.TV" to "Teledeporte.es",
        "Clan.TV" to "Clan.es", "Boing.TV" to "Boing.es"
    )

    /** Canales de otras comunidades: la app está pensada para Andalucía, así que van al final. */
    private val elsewhere = Regex(
        "Catalunya|Canarias|Television Canaria|^3Cat|^TV3|^El 33|^ETB|^TVG|^Galicia TV|^Telemadrid|" +
            "^Onda Madrid|Canal Extremadura|^SX3|^Esport3|^A Punt|^Bon Dia TV|^Beteve", RegexOption.IGNORE_CASE
    )
    private val categoryNames = mapOf(
        "General" to "Locales", "News" to "Noticias", "Sports" to "Deporte",
        "Movies" to "Cine", "Kids" to "Infantil", "Music" to "Música",
        "Series" to "Series", "Documentary" to "Documentales", "Comedy" to "Comedia",
        "Entertainment" to "Entretenimiento", "Public" to "Públicas",
        "Weather" to "El tiempo", "Classic" to "Clásicos", "Education" to "Educación",
        "Travel" to "Viajes", "Cooking" to "Cocina", "Religious" to "Religión",
        "Animation" to "Animación", "Culture" to "Cultura", "Business" to "Economía",
        "Science" to "Ciencia", "Lifestyle" to "Estilo de vida", "Outdoor" to "Naturaleza",
        "Auto" to "Motor", "Telenovelas" to "Telenovelas", "Crime" to "Crimen y misterio",
        "SciFi" to "Ciencia ficción", "Reality" to "Reality", "Horror" to "Terror"
    )
    private val categoryOrder = listOf(
        Tdt.ANDALUSIA,
        "Deporte", "Cine", "Series", "Telenovelas", "Crimen y misterio", "Comedia", "Noticias", "Infantil",
        "Documentales", "Entretenimiento", "Reality", "Cocina", "Estilo de vida", "Motor", "Música",
        "Ciencia ficción", "Animación", "Terror", "Públicas", "Locales"
    )

    private const val LIST = "https://iptv-org.github.io/iptv/countries/es.m3u"
    private const val SPARE_IPTV = "https://raw.githubusercontent.com/iptv-org/iptv/master/streams/es.m3u"
    private const val SPARE_TDT = "https://www.tdtchannels.com/lists/tv.m3u8"

    /** Lo que deja `canales/revisar.py`: qué señales iban y cuáles no en la última revisión. */
    private val checkedList get() = "${Updater.feed}/canales.json"

    private var ready: Pair<List<Long>, List<Section>>? = null // de cuándo son los archivos y lo que salió de ellos
    private val loading = Mutex()

    /** La lista de canales lista para enseñar. Se prepara una vez y vale mientras no cambien los archivos. */
    suspend fun load(): List<Section> = loading.withLock {
        withContext(Dispatchers.IO) {
            val list = async { Download.file("canales.m3u", LIST, HOUR_MS, 48 * HOUR_MS, HEADER) }
            // Las señales de reserva ayudan, pero sin ellas también se ve la tele
            val spares = listOf(
                Triple("reserva1.m3u", SPARE_IPTV, HEADER), Triple("reserva2.m3u", SPARE_TDT, HEADER),
                Triple("canales.json", checkedList, "{")
            ).map { (name, url, start) ->
                async {
                    try {
                        Download.file(name, url, 12 * HOUR_MS, 7 * 24 * HOUR_MS, start)
                    } catch (_: IOException) {
                        null
                    }
                }
            }
            val files = listOf(list.await()) + spares.awaitAll()
            val dates = files.map { it?.lastModified() ?: 0 }
            ready?.takeIf { it.first == dates }?.let { return@withContext it.second }
            val (iptv, tdt) = files.subList(1, 3).map { it?.let { f -> entries(f.readText()) }.orEmpty() }
            val checked = Checked.read(files[3])
            val sections = sections(Pluto.addTo(Official.addTo(withSpares(parse(files[0]!!.readText()), iptv, tdt, checked))))
            if (sections.isEmpty()) throw IOException("la lista ha llegado vacía")
            ready = dates to sections
            sections
        }
    }

    /** Lista principal: sin canales a ratos ni restringidos (salvo los de siempre) y sin repetidos. */
    fun parse(text: String): List<Channel> = entries(text)
        // En los de siempre, «restringido» quiere decir «solo desde España»: en casa valen
        .filter { !it.partTime && (!it.restricted || it.id in favourites) }
        .distinctBy { it.name.lowercase() }
        .sortedBy { it.name.lowercase() }

    /** Añade a cada canal las otras direcciones donde también se emite, y los canales que solo están en TDTChannels. */
    fun withSpares(
        channels: List<Channel>, iptv: List<Channel>, tdt: List<Channel>, checked: Checked = Checked()
    ): List<Channel> {
        val byId = iptv.groupBy { it.tvgId }
        val known = channels.map { ch ->
            // Las que llevan [ID] son plantillas de anuncios sin rellenar
            val extra = byId[ch.tvgId].orEmpty().flatMap { it.streams }.filter { "[" !in it.url }
            ch.copy(streams = (ch.streams + extra).distinctBy { it.url })
        }
        return Tdt.merge(known, tdt).map { it.copy(streams = checked.sort(it.streams).take(MAX_STREAMS)) }
            .sortedBy { it.name.lowercase() }
    }

    private val notes = Regex("""\s*(\(\d+[pi]\)|\[[^\]]*\]|\(Spain\))""") // «(1080p)», «[Geo-blocked]»

    /** Lee una lista .m3u entera, tal cual. */
    fun entries(text: String): List<Channel> {
        val out = mutableListOf<Channel>()
        var info: String? = null
        var userAgent: String? = null
        var referrer: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.startsWith("#EXTINF") -> {
                    info = line; userAgent = null; referrer = null
                }
                // Algunos canales (p. ej. DMAX) solo emiten si se les pide con estas cabeceras
                line.startsWith("#EXTVLCOPT:http-user-agent=") -> userAgent = line.substringAfter("=")
                line.startsWith("#EXTVLCOPT:http-referrer=") -> referrer = line.substringAfter("=")
                line.isNotEmpty() && !line.startsWith("#") && info != null -> {
                    val full = info.substringAfterLast(",").trim()
                    val name = full.replace(notes, "").trim()
                    if (name.isNotEmpty()) out.add(Channel(
                        name = name,
                        tvgId = attribute(info, "tvg-id"),
                        logo = attribute(info, "tvg-logo").ifEmpty { null },
                        groups = attribute(info, "group-title").split(";").map { it.trim() }.filter { it.isNotEmpty() },
                        streams = listOf(Stream(line, userAgent, referrer)),
                        restricted = full.contains("Geo-blocked", true),
                        partTime = full.contains("Not 24/7", true)
                    ))
                    info = null
                }
            }
        }
        return out
    }

    private fun attribute(line: String, name: String) =
        line.substringAfter(" $name=\"", "").substringBefore('"')

    /** Nombre corto para la tarjeta y para el rótulo al cambiar de canal. */
    fun label(ch: Channel) = shortNames[ch.name] ?: ch.name

    private val shortNames = mapOf(
        "Antena 3 Internacional" to "Antena 3 Int.",
        "La Septima" to "La Séptima",
        "Canal Sur Andalucia" to "Canal Sur",
        "Atreseries Internacional" to "Atreseries Int.",
        "La 2 Catalunya" to "La 2 Cataluña"
    )

    /** Primero los de siempre; después Andalucía y el resto por categorías; al final, otras comunidades. */
    fun sections(channels: List<Channel>): List<Section> {
        val byId = channels.asReversed().associateBy { it.id } // si hay varios, el primero
        val main = favourites.mapNotNull { byId[it] }
        val rest = channels - main.toSet()
        val out = mutableListOf<Section>()
        if (main.isNotEmpty()) {
            out.add(Section(FAVOURITES, main))
        }
        val byCat = sortedMapOf<String, MutableList<Channel>>(compareBy(
            { if (it == ELSEWHERE) 1000 else categoryOrder.indexOf(it).let { i -> if (i < 0) 999 else i } }, { it }
        ))
        for (ch in main) alsoIn[ch.id]?.let { byCat.getOrPut(it) { mutableListOf() }.add(ch) }
        for (ch in Pluto.arrange(rest)) {
            val labels = if (ch.region == Tdt.ANDALUSIA) listOf(Tdt.ANDALUSIA)
            else if (ch.region != null || elsewhere.containsMatchIn(ch.name)) listOf(ELSEWHERE)
            else ch.groups.mapNotNull { categoryNames[it] }.ifEmpty { listOf(OTHERS) }
            for (label in labels) byCat.getOrPut(label) { mutableListOf() }.add(ch)
        }
        byCat.forEach { (title, list) -> out.add(Section(title, list)) }
        return out
    }

    const val FAVOURITES = "Los de siempre"
    private const val ELSEWHERE = "Otras comunidades"
    private const val MAX_STREAMS = 5
    private const val HEADER = "#EXTM3U"
    private const val HOUR_MS = 3_600_000L
    private const val OTHERS = "Otros canales"
}
