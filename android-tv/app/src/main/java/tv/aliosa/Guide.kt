package tv.aliosa

import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.GZIPInputStream

data class Programme(val start: Long, val end: Long, val title: String) {
    /** Cuánto lleva emitido, en tanto por ciento. */
    fun progress(now: Long = System.currentTimeMillis()): Int =
        if (end <= start) 0 else ((now - start) * 100 / (end - start)).toInt().coerceIn(1, 99)
}

/**
 * Qué están echando. Sale de TDTChannels y, para los canales que ahí faltan, de la guía dobleM.
 * De las señales internacionales (Antena 3, Atreseries) no hay: no echan lo mismo que en España.
 */
object Guide {
    private const val URL = "https://www.tdtchannels.com/epg/TV.xml.gz"
    private const val EXTRA_URL = "https://raw.githubusercontent.com/davidmuma/EPG_dobleM/master/guiatv.xml.gz"
    private val extraIds = mapOf(
        "La Sexta HD" to "LaSexta.es", "Neox" to "Neox.es", "Nova" to "Nova.es", "Mega" to "Mega.es",
        "Historia" to "Historia.es"
    )
    private const val HOUR_MS = 3_600_000L

    @Volatile private var programmes: Map<String, List<Programme>> = emptyMap()
    private var loadedAt = 0L
    private val loading = Mutex()

    /** Baja la programación si hace falta. Sin ella la app funciona igual, así que no falla nunca. */
    suspend fun load() = loading.withLock {
        withContext(Dispatchers.IO) {
            if (System.currentTimeMillis() - loadedAt < 3 * HOUR_MS && programmes.isNotEmpty()) return@withContext
            val main = read {
                Download.file("programacion1.txt", URL, 6 * HOUR_MS, 24 * HOUR_MS) { input, to ->
                    to.writeText(parse(GZIPInputStream(input.buffered()), System.currentTimeMillis()))
                }
            }
            if (main.isNotEmpty()) {
                programmes = main + programmes.filterKeys { it !in main }
                loadedAt = System.currentTimeMillis()
            }
            programmes = programmes + read {
                Download.file("programacion2.txt", EXTRA_URL, 12 * HOUR_MS, 48 * HOUR_MS) { input, to ->
                    to.writeText(pick(GZIPInputStream(input.buffered())))
                }
            }
        }
    }

    private fun read(file: () -> File): Map<String, List<Programme>> = try {
        readPicked(file().readText())
    } catch (_: Exception) {
        emptyMap()
    }

    /**
     * La guía dobleM ocupa casi 100 MB: se lee según llega, se apuntan solo los canales que hacen
     * falta y se deja de bajar en cuanto están todos. Una línea por programa: canal, inicio, fin y título.
     */
    fun pick(input: InputStream): String {
        val out = StringBuilder()
        val done = mutableSetOf<String>()
        var reading: String? = null // canal por el que va
        var pending: String? = null // programa al que le falta el título
        val lines = input.bufferedReader(Charsets.UTF_8)
        while (true) {
            val line = lines.readLine()?.trim() ?: break
            if (line.startsWith("<programme ")) {
                val id = extraIds[attribute(line, "channel")]
                if (id != reading) {
                    reading?.let { done.add(it) }
                    if (done.size == extraIds.size) break
                    reading = id
                }
                pending = id?.let { "$it\t${time(attribute(line, "start"))}\t${time(attribute(line, "stop"))}" }
            } else if (pending != null && line.startsWith("<title")) {
                val title = line.substringAfter(">").substringBefore("</title>")
                    .replace(episode, "")
                    .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
                    .replace("&amp;", "&")
                out.append(pending).append('\t').append(title).append('\n')
                pending = null
            }
        }
        return out.toString()
    }

    private val episode = Regex("""\s+T\d+(\s+E\d+)?(\s+·.*)?$""") // temporada y episodio

    private fun attribute(line: String, name: String): String =
        line.substringAfter(" $name=\"", "").substringBefore('"')

    fun readPicked(text: String): Map<String, List<Programme>> {
        val out = mutableMapOf<String, MutableList<Programme>>()
        for (line in text.lineSequence()) {
            val parts = line.split('\t')
            if (parts.size != 4) continue
            val start = parts[1].toLongOrNull() ?: continue
            val end = parts[2].toLongOrNull() ?: continue
            out.getOrPut(key(parts[0])) { mutableListOf() }.add(Programme(start, end, parts[3]))
        }
        out.values.forEach { list -> list.sortBy { it.start } }
        return out
    }

    /**
     * De la guía de TDTChannels se guardan solo los próximos dos días, con el mismo formato que `pick`:
     * leer el original entero cada vez que se abre la app es lento en el Chromecast.
     */
    fun parse(input: InputStream, now: Long): String {
        val out = StringBuilder()
        val xml = Xml.newPullParser()
        xml.setInput(input, "UTF-8")
        var pending: String? = null
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType != XmlPullParser.START_TAG) continue
            if (xml.name == "programme") {
                val start = time(xml.getAttributeValue(null, "start"))
                val end = time(xml.getAttributeValue(null, "stop"))
                val wanted = end > now && start < now + 48 * HOUR_MS
                pending = if (wanted) "${xml.getAttributeValue(null, "channel")}\t$start\t$end" else null
            } else if (xml.name == "title" && pending != null) {
                out.append(pending).append('\t').append(xml.nextText().trim().replace(blanks, " ")).append('\n')
                pending = null
            }
        }
        return out.toString()
    }

    private val blanks = Regex("""\s+""")

    /** «20261225203000 +0100» en milisegundos; 0 si no se entiende. SimpleDateFormat tarda diez veces más. */
    fun time(text: String?): Long {
        if (text == null || text.length < 14) return 0
        fun number(from: Int, to: Int): Int {
            var n = 0
            for (i in from until to) n = n * 10 + (text[i] - '0')
            return n
        }
        if ((0 until 14).any { text[it] !in '0'..'9' }) return 0
        val month = number(4, 6)
        // Los años empiezan en marzo: así el 29 de febrero cae al final y no estorba
        val year = number(0, 4) - if (month <= 2) 1 else 0
        val dayOfYear = (153 * (month + if (month > 2) -3 else 9) + 2) / 5 + number(6, 8) - 1
        val days = year * 365L + year / 4 - year / 100 + year / 400 + dayOfYear - 719_468
        val zone = if (text.length >= 20 && (15 until 20).all { it == 15 || text[it] in '0'..'9' })
            (number(16, 18) * 60 + number(18, 20)) * (if (text[15] == '-') -1 else 1) else 0
        return (days * 1440 + number(8, 10) * 60 + number(10, 12) - zone) * 60_000 + number(12, 14) * 1000
    }

    /** El mismo nombre para un canal en las dos webs: «Bemad.TV» y «BeMad.es» son «bemad». */
    private fun key(id: String): String =
        (Live.tdtIds[id] ?: id).substringBeforeLast(".").replace("_", "").lowercase()

    fun now(channelId: String, now: Long = System.currentTimeMillis()): Programme? =
        programmes[key(channelId)]?.firstOrNull { now in it.start until it.end }

    fun next(channelId: String, now: Long = System.currentTimeMillis()): Programme? =
        programmes[key(channelId)]?.firstOrNull { it.start > now }

    fun hour(time: Long): String = SimpleDateFormat("H:mm", Locale("es", "ES"))
        .apply { timeZone = TimeZone.getTimeZone("Europe/Madrid") }.format(Date(time))
}
