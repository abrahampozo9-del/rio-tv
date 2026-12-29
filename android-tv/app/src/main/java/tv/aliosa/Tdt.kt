package tv.aliosa

import java.text.Normalizer

/** Lo que aporta la lista de TDTChannels: señales de reserva y los canales que en IPTV-org faltan. */
object Tdt {
    const val ANDALUSIA = "Andalucía"

    /** Sus grupos que interesan en casa y la categoría que les toca. El resto son de fuera de España o de un rato. */
    private val categories = mapOf(
        "Generalistas" to "General", "Informativos" to "News", "Deportivos" to "Sports", "Infantiles" to "Kids"
    )
    private val regions = setOf(
        ANDALUSIA, "Canarias", "Cantabria", "Castilla-La Mancha", "Castilla y León", "Cataluña", "C. de Madrid",
        "C. Foral de Navarra", "C. Valenciana", "Extremadura", "Galicia", "Illes Balears", "La Rioja", "Melilla",
        "Ceuta", "País Vasco", "P. de Asturias", "R. de Murcia", "Aragón"
    )

    /** Andaluces que TDTChannels no trae. */
    private val andalusian = setOf("HuelvaTV.es")

    /**
     * Direcciones que no respondían a finales de 2026. Si la lista cambia la dirección de
     * alguno de estos canales, vuelve a salir solo.
     */
    private val silent = listOf(
        "hls/7TVGRANADA.m3u8", "hls/7TVMALAGA.m3u8", "1936/CanalLuz/", "live/huelvaconecta3live", "hkbpjryheu.m3u8",
        "stream.estecanaltv.com:8009", "5d1f649bed75c92e40481734/live_19364d50", "8081/8316/", "live/imastv-livestream",
        "network_id=12688&", "ventdelnord.tv:8080/escala/directe", "crtvg-universo-castelao", "directo.tvferrol.es",
        "riojatv/riojatvlive", "8009/ngrp:8009_all", "RERMR282dnU5eE5Z/OHY0dVFs", "directo.tuwebtv.es/canal1"
    )

    /** Radios con cámara, plenos y señales que solo emiten cuando hay algún acto. */
    private val notTv = Regex(
        """\b(RNE|Radio|Parlamento|Cortes|Corts|Junta|Legebiltzarra|Consejo|Xunta|Eventos)\b""", RegexOption.IGNORE_CASE
    )

    /** «GEO»: solo se ve desde España. «GEO CAT»: solo desde Cataluña, así que en casa no. */
    private val notes = Regex("""\s+(GEO|HD|SD)$""")

    /**
     * Junta las dos listas. Un canal es el mismo si coincide el identificador, la dirección o el nombre:
     * entonces gana la señal y la comunidad; si no está, se añade.
     */
    fun merge(channels: List<Channel>, tdt: List<Channel>): List<Channel> {
        val byId = channels.asReversed().associateBy { it.id }
        val byUrl = channels.flatMap { ch -> ch.streams.map { it.url to ch } }.toMap()
        val byName = channels.asReversed().associateBy { key(it.name) }
        val found = LinkedHashMap<Channel, MutableList<Channel>>()
        val added = LinkedHashMap<String, MutableList<Channel>>()
        for (entry in tdt) {
            // Las que llevan [ID] son plantillas de anuncios sin rellenar
            if (entry.name.endsWith("GEO CAT") || "[" in entry.streams[0].url) continue
            val known = knownId(entry)
            val group = entry.groups.firstOrNull()
            if (known == null && (group !in categories && group !in regions || notTv.containsMatchIn(entry.name))) continue
            val name = entry.name.replace(notes, "")
            val same = if (known != null) byId[known] else byUrl[entry.streams[0].url] ?: byName[key(name)]
            if (same != null) found.getOrPut(same) { mutableListOf() }.add(entry)
            else added.getOrPut(key(name)) { mutableListOf() }
                // Si IPTV-org deja de traer uno de los de siempre, sigue en su sitio con la señal de aquí
                .add(entry.copy(name = name, tvgId = known ?: entry.tvgId, guideId = entry.tvgId.ifEmpty { null }))
        }
        val old = channels.map { ch ->
            val more = found[ch] ?: return@map if (ch.id in andalusian) ch.copy(region = ANDALUSIA) else ch
            val region = more.firstNotNullOfOrNull { regionOf(it) }
            ch.copy(
                // En IPTV-org van sin tildes: «7TV Jaen»
                name = if (region == ANDALUSIA && knownId(more[0]) == null) more[0].name.replace(notes, "") else ch.name,
                streams = join(ch.streams + more.flatMap { it.streams }),
                region = region,
                guideId = more[0].tvgId.ifEmpty { ch.id }
            )
        }
        val new = added.values.map { same ->
            same[0].copy(
                groups = same[0].groups.mapNotNull { categories[it] },
                streams = join(same.flatMap { it.streams }),
                region = regionOf(same[0])
            )
        }
        return (old + new).distinctBy { it.name.lowercase() }.mapNotNull { ch ->
            val alive = ch.streams.filter { s -> silent.none { it in s.url } }
            if (alive.isEmpty()) null else ch.copy(streams = alive)
        }
    }

    /** Sin direcciones repetidas; de las iguales, la que dice con qué cabeceras hay que pedirla (PTV las exige). */
    private fun join(streams: List<Stream>) = streams.groupBy { it.url }.values.map { same ->
        same.firstOrNull { it.userAgent != null || it.referrer != null } ?: same[0]
    }

    private fun knownId(entry: Channel) = when {
        entry.name.startsWith("Canal Sur 2") -> "CanalSur2.es"
        entry.name == "Canal Sur Más Noticias" -> "CanalSurNoticias.es"
        entry.tvgId == "La2_CAT.TV" -> "La2Catalunya.es"
        else -> Live.tdtIds[entry.id]
    }

    private fun regionOf(entry: Channel) = entry.groups.firstOrNull { it in regions }

    /** El nombre sin tildes, espacios ni «TV», para comparar entre listas. */
    private fun key(name: String) = Normalizer.normalize(name.lowercase(), Normalizer.Form.NFD)
        .replace(accents, "").replace(filler, "").replace("horas", "h").filter { it in 'a'..'z' || it in '0'..'9' }.ifEmpty { name.lowercase() }

    private val accents = Regex("""\p{Mn}""")
    private val filler = Regex("""\b(tv|television|televisio|telebista|canal)\b""")
}
