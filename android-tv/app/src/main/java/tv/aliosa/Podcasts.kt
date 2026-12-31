package tv.aliosa

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.xml.parsers.SAXParserFactory

/** Un pódcast. `feed` es la dirección de su lista pública de episodios (RSS); a veces no se sabe hasta abrirlo. */
data class Podcast(
    val id: String, val title: String, val author: String = "", val about: String = "", val image: String? = null,
    val feed: String? = null, val kind: String = "", val topics: List<Int> = emptyList() // los temas, solo en el catálogo de iVoox
) {
    val facts get() = listOf(author, kind).filter { it.isNotBlank() }.joinToString("  ·  ")

    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title).put("author", author).put("about", about.take(1000))
        .put("image", image).put("feed", feed).put("kind", kind)

    companion object {
        fun from(o: JSONObject) = Podcast(
            o.getString("id"), o.getString("title"), o.optString("author"), o.optString("about"),
            o.optString("image").ifEmpty { null }, o.optString("feed").ifEmpty { null }, o.optString("kind")
        )
    }
}

data class PodcastEpisode(
    val id: String, val title: String, val url: String, val about: String = "", val date: Long = 0, val seconds: Int = 0,
    val preview: Boolean = false // iVoox solo da aquí un trozo: entero es para quien paga a ese pódcast en su web
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("title", title).put("url", url).put("about", about)
        .put("date", date).put("seconds", seconds).put("preview", preview)

    companion object {
        fun from(o: JSONObject) = PodcastEpisode(
            o.getString("id"), o.getString("title"), o.getString("url"), o.optString("about"), o.optLong("date"), o.optInt("seconds"),
            o.optBoolean("preview")
        )
    }
}

/** Un episodio a medias y por qué segundo va. */
data class Listening(val podcast: Podcast, val episode: PodcastEpisode, val second: Int = 0) {
    val percent get() = if (episode.seconds > 0) (second * 100L / episode.seconds).toInt().coerceIn(0, 100) else 0
    val left get() = if (episode.seconds <= 0 || second <= 0) null else
        ((episode.seconds - second) / 60).let { if (it < 1) "Queda menos de un minuto" else if (it == 1) "Queda 1 min" else "Quedan ${Podcasts.duration(it * 60)}" }

    fun toJson(): JSONObject = JSONObject().put("podcast", podcast.toJson()).put("episode", episode.toJson()).put("second", second)

    fun intent(screen: Context): Intent = Intent(screen, ListenActivity::class.java).putExtra("listening", toJson().toString())

    companion object {
        fun from(o: JSONObject) =
            Listening(Podcast.from(o.getJSONObject("podcast")), PodcastEpisode.from(o.getJSONObject("episode")), o.optInt("second"))
        fun from(json: String?): Listening? = json?.let { from(JSONObject(it)) }
    }
}

/**
 * Los pódcast. Las listas de los más escuchados y el buscador son los públicos de Apple, sin cuenta ni clave, y el catálogo de iVoox
 * es el que se publica con la versión web (`web/ivoox.mjs`); los episodios salen del RSS de cada pódcast y el sonido, del servidor de quien lo hace. Lo que se sigue y por dónde se va se queda en el aparato.
 */
object Podcasts {
    /** Las filas de la pantalla: el nombre y el número con el que Apple llama a cada tema. */
    val TOPICS = listOf(
        "Los más escuchados en España" to null, "Noticias y actualidad" to 1489, "Historia" to 1487, "Humor" to 1303, "Crímenes y misterio" to 1488,
        "Deportes" to 1545, "Salud" to 1512, "Cultura y sociedad" to 1324, "Ciencia" to 1533, "Música" to 1310
    )
    /** Estos solo tienen fila en iVoox. */
    private val ONLY_IVOOX = listOf(
        "Cine y televisión" to 1309, "Videojuegos y ocio" to 1502, "Ficción sonora" to 1483, "Tecnología" to 1318, "Economía" to 1321,
        "Arte y libros" to 1301
    )
    private const val HALF_DAY_MS = 12 * 3600_000L
    private const val MANY = 200 // episodios que se enseñan de cada pódcast
    private const val STARTED = 30
    private const val HEARD = 1000

    // ---- Lo que se sigue y lo que está a medias ----

    private val sp get() = App.ctx.getSharedPreferences("podcasts", Context.MODE_PRIVATE)
    private fun list(key: String) = JSONArray(sp.getString(key, "[]")).let { all -> (0 until all.length()).map { all.getJSONObject(it) } }
    private fun save(key: String, all: List<JSONObject>) = sp.edit().putString(key, JSONArray(all).toString()).apply()

    val followed: List<Podcast> get() = list("followed").map { Podcast.from(it) }
    fun follows(podcast: Podcast) = followed.any { it.id == podcast.id }
    fun follow(podcast: Podcast, yes: Boolean) =
        save("followed", (listOfNotNull(podcast.takeIf { yes }) + followed.filter { it.id != podcast.id }).map { it.toJson() })

    /** Lo último que se escuchó, delante. */
    val started: List<Listening> get() = list("started").map { Listening.from(it) }
    val heard: Set<String> get() = JSONArray(sp.getString("heard", "[]")).let { all -> (0 until all.length()).mapTo(linkedSetOf()) { all.getString(it) } }

    /** Apunta por dónde va. Los primeros segundos no cuentan, y con menos de un minuto por delante se da por escuchado. */
    fun remember(podcast: Podcast, episode: PodcastEpisode, positionMs: Long, durationMs: Long) {
        val total = if (durationMs > 0) (durationMs / 1000).toInt() else episode.seconds
        val second = (positionMs / 1000).toInt()
        if (second < 10) return
        val done = total > 0 && total - second < minOf(60, total / 10)
        val others = started.filter { it.episode.id != episode.id }
        val now = Listening(podcast, episode.copy(seconds = total), second)
        save("started", (if (done) others else (listOf(now) + others).take(STARTED)).map { it.toJson() })
        val before = heard
        if (done != episode.id in before) sp.edit().putString(
            "heard", JSONArray((if (done) before + episode.id else before - episode.id).toList().takeLast(HEARD)).toString()
        ).apply()
    }

    // ---- Lo que hay ----

    /** Los más escuchados de un tema. */
    suspend fun top(topic: Int?): List<Podcast> = kept(
        "${topic ?: "todos"}.json", "https://itunes.apple.com/es/rss/toppodcasts/limit=30/${topic?.let { "genre=$it/" } ?: ""}json", ::parseTop
    )

    /** El catálogo de iVoox, por orden de escucha. Cambia una vez al día. Los que no son de iVoox van sin temas: solo sirven para buscar. */
    suspend fun ivoox(): List<Podcast> = kept("ivoox.json", "https://abrahampozo9-del.github.io/rio-tv/ivoox.json", ::parseIvoox)

    /** Lo que se baja se guarda medio día; sin internet vale lo de antes. */
    private suspend fun kept(name: String, url: String, parse: (String) -> List<Podcast>): List<Podcast> = withContext(Dispatchers.IO) {
        val file = File(File(App.ctx.cacheDir, "podcasts").apply { mkdirs() }, name)
        if (file.exists() && System.currentTimeMillis() - file.lastModified() in 0 until HALF_DAY_MS) try {
            return@withContext parse(file.readText())
        } catch (_: Exception) {
        }
        try {
            val text = get(url)
            parse(text).also { file.writeText(text) }
        } catch (e: Exception) {
            if (e is CancellationException || !file.exists()) throw e
            parse(file.readText())
        }
    }

    fun parseIvoox(json: String): List<Podcast> = JSONObject(json).getJSONArray("podcasts").let { all ->
        (0 until all.length()).map { all.getJSONObject(it) }.map { o ->
            val topics = o.getJSONArray("topics")
            Podcast.from(o).copy(topics = (0 until topics.length()).map { topics.getInt(it) })
        }
    }

    /**
     * Cada pódcast, en un solo sitio: los de iVoox, en las filas de iVoox, salvo los que ya están entre los más escuchados de España.
     * `rows` va en el orden de `TOPICS`; la que no haya llegado, vacía.
     */
    fun mix(rows: List<List<Podcast>>, ivoox: List<Podcast>): List<Pair<String, List<Podcast>>> {
        val names = ivoox.associate { it.id to plainName(it.title) } // una vez: son más de mil
        fun keys(all: List<Podcast>) = all.flatMapTo(hashSetOf()) { listOf(it.id, names[it.id] ?: plainName(it.title)) }
        fun Set<String>.has(p: Podcast) = p.id in this || (names[p.id] ?: plainName(p.title)) in this
        val top = keys(rows.first())
        val theirs = keys(ivoox)
        val used = hashSetOf<String>()
        fun own(topic: Int?) = ivoox.asSequence().filter { (topic == null || topic in it.topics) && it.id !in used && !top.has(it) }
            .take(if (topic == null) 40 else 60).toList().onEach { used += it.id }
        return listOf(TOPICS[0].first to rows[0], "Los más escuchados de iVoox" to own(null)) +
            TOPICS.zip(rows).drop(1).flatMap { (topic, all) ->
                listOf(topic.first to all.filter { !theirs.has(it) }, "${topic.first}, en iVoox" to own(topic.second))
            } + ONLY_IVOOX.map { (title, topic) -> "$title, en iVoox" to own(topic) }
    }

    /** Para comparar nombres: sin tildes, mayúsculas ni signos. */
    fun plainName(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "").lowercase().replace(SIGNS, " ").trim()
    private val MARKS = Regex("\\p{M}+")
    private val SIGNS = Regex("[^\\p{L}\\p{N}]+")

    /** Los del catálogo que llevan todas las palabras, en el nombre o en quien lo hace. */
    fun matching(all: List<Podcast>, words: String): List<Podcast> {
        val wanted = plainName(words).split(' ').filter { it.isNotEmpty() }
        return if (wanted.isEmpty()) emptyList() else all.filter { p -> plainName("${p.title} ${p.author}").let { name -> wanted.all { it in name } } }
    }

    /** Delante, los que se llaman como lo que se busca; después, los demás, sin repetir. */
    fun merge(words: String, all: List<Podcast>): List<Podcast> {
        val wanted = plainName(words)
        return all.distinctBy { it.id }.distinctBy { it.feed ?: it.id }.partition { plainName(it.title).startsWith(wanted) }.let { it.first + it.second }
    }

    fun parseTop(json: String): List<Podcast> {
        val all = JSONObject(json).getJSONObject("feed").optJSONArray("entry") ?: return emptyList()
        return (0 until all.length()).map { all.getJSONObject(it) }.map { o ->
            fun label(name: String) = o.optJSONObject(name)?.optString("label") ?: ""
            fun attribute(name: String, what: String) = o.optJSONObject(name)?.optJSONObject("attributes")?.optString(what) ?: ""
            val images = o.optJSONArray("im:image")
            Podcast(
                attribute("id", "im:id"), label("im:name"), label("im:artist"), label("summary"),
                images?.optJSONObject(images.length() - 1)?.optString("label")?.let(::bigger), kind = attribute("category", "label")
            )
        }.filter { it.id.isNotEmpty() && spanish("${it.title} ${it.about}") && "erótic" !in it.title.lowercase() }
    }

    private val ES = "el los las una con del para por y en es más como su lo al se".split(" ").toSet()
    private val OTHERS = listOf(
        "els amb les i per és dels més seva seu hem aquest que's als et són sempre sense quan ja", "the and of with to you for is your in on we",
        "uma com não os e da do em são você"
    ).map { it.split(" ").toSet() }
    private val CATALAN = Regex("[àèòç]|^[ldsn]'|·")

    /** En las listas de España también hay pódcast en catalán o en inglés, y Apple no dice el idioma: se nota en las palabras cortas. */
    fun spanish(text: String): Boolean {
        val words = text.lowercase().replace('’', '\'').split(Regex("[^\\p{L}'·]+"))
        val es = words.count { it in ES }
        return OTHERS.none { other -> words.count { it in other } > es } && words.count { it in OTHERS[0] || CATALAN.containsMatchIn(it) } <= es
    }

    /** Apple da la carátula del tamaño que se le pida. */
    private fun bigger(image: String) = image.replace(Regex("/\\d+x\\d+bb\\.\\w+$"), "/600x600bb.jpg")

    /** Busca a la vez en el catálogo de iVoox y en Apple. */
    suspend fun search(words: String): List<Podcast> = withContext(Dispatchers.IO) {
        address(words)?.let { return@withContext listOf(it) }
        val own = async {
            try {
                matching(ivoox(), words).take(30)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        }
        val others = try {
            everywhere(words)
        } catch (e: IOException) {
            own.await().ifEmpty { throw e }
        }
        merge(words, own.await() + others)
    }

    /** Si el buscador de Apple no contesta, el de fyyd.de, que también es abierto. */
    private suspend fun everywhere(words: String): List<Podcast> {
        val q = URLEncoder.encode(words.trim(), "UTF-8")
        repeat(3) {
            try {
                return parseApple(get("https://itunes.apple.com/search?term=$q&media=podcast&country=ES&lang=es_es&limit=30"))
            } catch (_: IOException) {
                delay(700) // rechaza algunas y a la siguiente contesta
            }
        }
        return parseFyyd(get("https://api.fyyd.de/0.2/search/podcast?title=$q&count=30"))
    }

    /** También vale pegar una dirección: la del RSS o la de la página del pódcast en iVoox o en Apple. */
    private fun address(words: String): Podcast? {
        val url = link(words) ?: return null
        Regex("^https?://podcasts\\.apple\\.com/.*/id(\\d+)").find(url)?.let { found ->
            return parseApple(get("https://itunes.apple.com/lookup?id=${found.groupValues[1]}&country=ES")).firstOrNull()
        }
        val feed = feedOf(url)
        return open(feed) { parseFeed(it) }.let { Podcast(feed, it.title.ifEmpty { feed }, it.author, it.about, it.image, feed) }
    }

    /** La primera dirección que haya: al compartir, iVoox la manda dentro de un mensaje («¡Te recomiendo que escuches…!»). */
    fun link(words: String) = Regex("https?://\\S+").find(words)?.value

    /** iVoox no enseña el RSS en su página, pero lleva el mismo número. En el enlace corto de compartir va sin el 1 de delante. */
    fun feedOf(url: String): String {
        val number = Regex("ivoox\\.com/.*_sq_f(\\d+)_").find(url)?.groupValues?.get(1)
            ?: Regex("go\\.ivoox\\.com/sq/(\\d+)").find(url)?.let { "1${it.groupValues[1]}" }
        return number?.let { "https://feeds.ivoox.com/feed_fg_f${it}_filtro_1.xml" } ?: url
    }

    fun parseApple(json: String): List<Podcast> = JSONObject(json).getJSONArray("results").let { all ->
        (0 until all.length()).map { all.getJSONObject(it) }.filter { it.optString("feedUrl").isNotEmpty() }.map {
            Podcast(
                it.getLong("collectionId").toString(), it.getString("collectionName"), it.optString("artistName"),
                image = it.optString("artworkUrl600").ifEmpty { null }, feed = it.getString("feedUrl"), kind = it.optString("primaryGenreName")
            )
        }
    }

    fun parseFyyd(json: String): List<Podcast> = JSONObject(json).getJSONArray("data").let { all ->
        (0 until all.length()).map { all.getJSONObject(it) }
            .filter { it.optString("xmlURL").isNotEmpty() && it.optString("language", "es").startsWith("es") }.map {
            Podcast(
                it.getString("xmlURL"), it.getString("title"), it.optString("author"), it.optString("description"),
                it.optString("imgURL").ifEmpty { null }, it.getString("xmlURL")
            )
        }
    }

    class Feed(val title: String, val author: String, val about: String, val image: String?, val episodes: List<PodcastEpisode>)

    /** El pódcast ya completo y sus episodios. */
    suspend fun open(podcast: Podcast): Pair<Podcast, List<PodcastEpisode>> = withContext(Dispatchers.IO) {
        val address = podcast.feed ?: parseApple(get("https://itunes.apple.com/lookup?id=${podcast.id}&country=ES")).firstOrNull()?.feed
            ?: throw IOException("sin episodios")
        val feed = open(address) { parseFeed(it) }
        podcast.copy(feed = address, about = podcast.about.ifBlank { feed.about }, image = podcast.image ?: feed.image) to feed.episodes
    }

    /** Lee el RSS según llega: algunos pasan de mil episodios y no hace falta tenerlos todos en la memoria. */
    fun parseFeed(input: InputStream): Feed {
        val reader = FeedReader()
        SAXParserFactory.newInstance().newSAXParser().parse(input, reader)
        val newest = reader.newest()
        // Los que se cuentan por capítulos se escuchan desde el primero
        return Feed(reader.title, reader.author, reader.about, reader.image, if (reader.serial) newest.reversed() else newest)
    }

    private class FeedReader : DefaultHandler() {
        var title = ""
        var author = ""
        var about = ""
        var image: String? = null
        var serial = false
        private val found = mutableListOf<PodcastEpisode>()
        private val text = StringBuilder()
        private val path = ArrayDeque<String>()
        private var item: MutableMap<String, String>? = null

        /** Los de la misma fecha, o sin ella, en el orden en que venían. */
        fun newest(): List<PodcastEpisode> = found.sortedByDescending { it.date }.take(MANY)

        override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader("")) // nada de fuera

        override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
            text.setLength(0)
            path.addLast(qName)
            when (qName) {
                "item" -> item = mutableMapOf()
                "enclosure" -> item?.let {
                    val type = attributes.getValue("type").orEmpty()
                    if ("url" !in it && !type.startsWith("image")) it["url"] = attributes.getValue("url").orEmpty().trim()
                }
                "itunes:image" -> if (item == null) image = attributes.getValue("href")
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (text.length < 4000) text.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String) {
            path.removeLast()
            val value = text.toString().trim()
            text.setLength(0)
            val now = item
            if (now == null) {
                if (path.lastOrNull() == "channel") when (qName) {
                    "title" -> title = value
                    "itunes:author" -> author = value
                    "description" -> about = value
                    "itunes:type" -> serial = value.equals("serial", ignoreCase = true)
                }
                return
            }
            if (qName != "item") {
                if (path.lastOrNull() == "item" && value.isNotEmpty()) now[qName] = value
                return
            }
            item = null
            val url = now["url"].orEmpty()
            if (!url.startsWith("http")) return // aún sin publicar, o solo texto
            found += PodcastEpisode(
                now["guid"] ?: url, now["title"] ?: now["itunes:title"] ?: "Sin título", url,
                (now["description"] ?: now["itunes:summary"] ?: "").take(3000), date(now["pubDate"]), seconds(now["itunes:duration"]),
                "ivoox.com" in url && now["description"].orEmpty().contains("Escucha este episodio completo</a>")
            )
            if (found.size >= 2 * MANY) newest().let { found.clear(); found += it }
        }
    }

    /** «1:15:22», «53:55» o «3277». */
    fun seconds(text: String?): Int {
        val parts = text?.trim()?.split(":")?.map { it.toDoubleOrNull()?.toInt() ?: return 0 } ?: return 0
        return parts.fold(0) { all, n -> all * 60 + n }.coerceAtLeast(0)
    }

    /** La fecha del RSS («Sat, 26 Dec 2026 12:45:00 +0100») o la de internet, que algunos ponen («2026-12-31T01:45:00+01:00»). */
    fun date(text: String?): Long {
        val t = text?.trim()?.replace(Regex("^[A-Za-z]+,\\s*"), "")?.replace(Regex("Z$"), "+0000")
            ?.replace(Regex("([+-]\\d\\d):(\\d\\d)$"), "$1$2")?.replace(Regex("(\\d\\d:\\d\\d:\\d\\d)\\.\\d+"), "$1") ?: return 0
        for (form in listOf("d MMM yyyy HH:mm:ss Z", "d MMM yyyy HH:mm Z", "yyyy-MM-dd'T'HH:mm:ssZ", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd")) try {
            return SimpleDateFormat(form, Locale.US).parse(t)?.time ?: continue
        } catch (_: ParseException) {
        }
        return 0
    }

    fun duration(seconds: Int): String = (seconds / 60).let {
        if (it < 60) "${maxOf(1, it)} min" else if (it % 60 == 0) "${it / 60} h" else "${it / 60} h ${it % 60} min"
    }

    /** «26 dic»; si es de otro año, también el año. */
    fun day(date: Long, now: Long = System.currentTimeMillis()): String? {
        if (date <= 0) return null
        val es = Locale("es", "ES")
        val year = SimpleDateFormat("yyyy", es)
        val same = year.format(Date(date)) == year.format(Date(now))
        return SimpleDateFormat(if (same) "d MMM" else "d MMM yyyy", es).format(Date(date)).replace(".", "")
    }

    const val OFFLINE = "No se han podido cargar los pódcast. Mira la conexión a internet."

    private fun get(url: String) = open(url) { it.readBytes().decodeToString() }

    /** Android no sigue solo una redirección de http a https, y en los pódcast hay muchas. */
    private fun <T> open(url: String, read: (InputStream) -> T): T {
        var address = URL(url)
        repeat(6) {
            val conn = address.openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = 10_000
                conn.readTimeout = 20_000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", AGENT)
                val code = conn.responseCode
                if (code in 200..299) return conn.inputStream.use(read)
                if (code !in 300..399) throw IOException("HTTP $code")
                address = URL(address, conn.getHeaderField("Location") ?: throw IOException("HTTP $code"))
                if (address.protocol != "https" && address.protocol != "http") throw IOException("HTTP $code")
            } finally {
                conn.disconnect()
            }
        }
        throw IOException("demasiadas redirecciones")
    }

    const val AGENT = "RioTV"
}
