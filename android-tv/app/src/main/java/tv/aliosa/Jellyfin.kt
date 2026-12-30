package tv.aliosa

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.util.LruCache
import android.widget.ImageView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

object Prefs {
    private fun sp(c: Context): SharedPreferences = c.getSharedPreferences("aliosa", Context.MODE_PRIVATE)
    var server: String
        get() = sp(App.ctx).getString("server", "")!!.trimEnd('/')
        set(v) = sp(App.ctx).edit().putString("server", v.trim().trimEnd('/')).apply()
    var user: String
        get() = sp(App.ctx).getString("user", "")!!
        set(v) = sp(App.ctx).edit().putString("user", v).apply()
    var token: String?
        get() = sp(App.ctx).getString("token", null)
        set(v) = sp(App.ctx).edit().putString("token", v).apply()
    var userId: String?
        get() = sp(App.ctx).getString("userId", null)
        set(v) = sp(App.ctx).edit().putString("userId", v).apply()
    fun position(itemId: String): Long = sp(App.ctx).getLong("pos_$itemId", 0)
    fun savePosition(itemId: String, ticks: Long) = sp(App.ctx).edit().apply {
        if (ticks > 0) putLong("pos_$itemId", ticks) else remove("pos_$itemId")
    }.apply()
    /** Si la web de una cadena ya ha dado el vídeo aquí alguna vez: la próxima, la página se tapa mientras carga. */
    fun officialSeen(host: String): Boolean = sp(App.ctx).getBoolean("official_$host", false)
    fun saveOfficialSeen(host: String) = sp(App.ctx).edit().putBoolean("official_$host", true).apply()
    /** Las cámaras de casa. Se escriben en la tele y no salen de ella. */
    var cameras: List<Camera>
        get() {
            val p = sp(App.ctx)
            p.getString("cameras", null)?.let { return Camera.listFromJson(it) }
            // La 2.6 guardaba una sola
            val address = p.getString("cameraAddress", "")!!
            return if (address.isEmpty()) emptyList() else listOf(Camera(
                "Casa", address, p.getString("cameraUser", "")!!, p.getString("cameraPass", "")!!, p.getInt("cameraStream", -1)
            ))
        }
        set(v) = sp(App.ctx).edit().putString("cameras", Camera.listToJson(v))
            .remove("cameraAddress").remove("cameraUser").remove("cameraPass").remove("cameraStream").apply()
    var lastCamera: Int
        get() = sp(App.ctx).getInt("lastCamera", 0)
        set(v) = sp(App.ctx).edit().putInt("lastCamera", v).apply()
    /** Se enseñan las películas del disco USB. Se activa en «Ajustes». */
    var disk: Boolean
        get() = sp(App.ctx).getBoolean("disk", false)
        set(v) = sp(App.ctx).edit().putBoolean("disk", v).apply()
    // En el móvil la lista es más larga (el Chromecast), así que lleva su propia respuesta y se pregunta una vez a todos
    private val SHARE get() = Phone.text("share2", "shareCast")
    private val ASK get() = Phone.text("askShare", "askShareCast")
    /** Si ha aceptado compartir datos técnicos (Reports), y si hay que preguntárselo al llegar al inicio. */
    var share: Boolean
        get() = sp(App.ctx).getBoolean(SHARE, false)
        set(v) = sp(App.ctx).edit().putBoolean(SHARE, v).remove("share").apply()
    /** Aceptó la lista de la 3.10, que era más corta: hay que volver a preguntar. */
    val sharedBefore: Boolean get() = sp(App.ctx).getBoolean("share", false)
    var askShare: Boolean
        get() = sp(App.ctx).getBoolean(ASK, Phone.on)
        set(v) = sp(App.ctx).edit().putBoolean(ASK, v).apply()
    /** El PC al que lleva la conexión privada (Tunnel) y el usuario con el que se entra en él. */
    var privatePc: String
        get() = sp(App.ctx).getString("privatePc", "")!!
        set(v) = sp(App.ctx).edit().putString("privatePc", v).apply()
    var privateUser: String
        get() = sp(App.ctx).getString("privateUser", "")!!
        set(v) = sp(App.ctx).edit().putString("privateUser", v).apply()
    /** La calidad (Playable.castProfile) que aguantó cada Chromecast. A la semana se vuelve a probar con la mejor. */
    fun castQuality(device: String): Int =
        if (System.currentTimeMillis() - sp(App.ctx).getLong("castAt_$device", 0) in 0..7 * 24 * 3600_000L) sp(App.ctx).getInt("cast_$device", 0) else 0
    fun saveCastQuality(device: String, quality: Int) =
        sp(App.ctx).edit().putInt("cast_$device", quality).putLong("castAt_$device", System.currentTimeMillis()).apply()
    /** En el móvil, ya se preguntó si puede ver los vídeos guardados. */
    var askedVideos: Boolean
        get() = sp(App.ctx).getBoolean("askedVideos", false)
        set(v) = sp(App.ctx).edit().putBoolean("askedVideos", v).apply()
    var lastExit: Long
        get() = sp(App.ctx).getLong("lastExit", 0)
        set(v) = sp(App.ctx).edit().putLong("lastExit", v).apply()
    /** Si el servidor es el que recibe esos datos, y lo último que se le mandó. */
    var reportsHere: Boolean
        get() = sp(App.ctx).getBoolean("reportsHere", false)
        set(v) = sp(App.ctx).edit().putBoolean("reportsHere", v).apply()
    var reportsSent: Int
        get() = sp(App.ctx).getInt("reportsSent", 0)
        set(v) = sp(App.ctx).edit().putInt("reportsSent", v).apply()
    /** De lo que hay en el disco no lleva la cuenta ningún servidor: cuándo se vio y si se terminó. */
    fun diskTime(itemId: String): Long = sp(App.ctx).getLong("when_$itemId", 0)
    fun diskSeen(itemId: String): Boolean = sp(App.ctx).getBoolean("seen_$itemId", false)
    fun saveDisk(itemId: String, now: Long, finished: Boolean) = sp(App.ctx).edit().apply {
        putLong("when_$itemId", now)
        if (finished) putBoolean("seen_$itemId", true)
    }.apply()
    /** Se eligió empezar sin películas, solo con la tele. */
    var onlyTv: Boolean
        get() = sp(App.ctx).getBoolean("onlyTv", false)
        set(v) = sp(App.ctx).edit().putBoolean("onlyTv", v).apply()
    var bigText: Boolean
        get() = sp(App.ctx).getBoolean("bigText", false)
        set(v) = sp(App.ctx).edit().putBoolean("bigText", v).apply()
    /** Último canal visto en TV y la lista desde la que se vio. */
    var lastChannel: String?
        get() = sp(App.ctx).getString("lastChannel", null)
        set(v) = sp(App.ctx).edit().putString("lastChannel", v).apply()
    var lastSection: String?
        get() = sp(App.ctx).getString("lastSection", null)
        set(v) = sp(App.ctx).edit().putString("lastSection", v).apply()
    val deviceId: String
        get() {
            var id = sp(App.ctx).getString("deviceId", null)
            if (id == null) {
                id = UUID.randomUUID().toString()
                sp(App.ctx).edit().putString("deviceId", id).apply()
            }
            return id
        }
    val loggedIn: Boolean get() = !token.isNullOrEmpty() && !userId.isNullOrEmpty()
}

data class Item(
    val id: String,
    val name: String,
    val type: String,
    val year: Int?,
    val overview: String?,
    val seriesName: String?,
    val indexNumber: Int?,
    val parentIndexNumber: Int?,
    val positionTicks: Long,
    val runtimeTicks: Long,
    val playedPercentage: Double?,
    val seriesId: String? = null,
    val played: Boolean = false,
    val genres: List<String> = emptyList(),
    val rating: String? = null, // para qué edad: «12», «TP»
    val score: Double = 0.0, // nota del público, de 0 a 10; 0, sin nota
    val added: String? = null, // cuándo se añadió
    // Esto solo se sabe al pedir la película suelta
    val quality: String? = null, // «4K HDR»
    val languages: String? = null, // «Audio en español e inglés  ·  Subtítulos en español»
    // Dónde están sus imágenes en el servidor. Llevan una marca que cambia con la imagen, y así no se queda la vieja
    val poster: String? = null,
    val backdrop: String? = null,
    val logo: String? = null,
    val still: String? = null
) {
    /** El nombre en grande: de un episodio, el de su serie. */
    val title get() = seriesName ?: name

    /** Cuánto falta, si está empezada. */
    val left: String?
        get() {
            val minutes = (runtimeTicks - positionTicks) / 10_000_000 / 60
            return when {
                positionTicks <= 0 || runtimeTicks <= 0 || minutes < 0 -> null
                minutes < 1 -> "Queda menos de un minuto"
                minutes == 1L -> "Queda 1 min"
                else -> "Quedan ${duration(minutes)}"
            }
        }


    val progressPercent: Int
        get() = when {
            playedPercentage != null -> playedPercentage.toInt().coerceIn(0, 100)
            runtimeTicks > 0 && positionTicks > 0 -> (positionTicks * 100 / runtimeTicks).toInt().coerceIn(0, 100)
            else -> 0
        }
    /** Lo que dura. */
    val length: String? get() = (runtimeTicks / 10_000_000 / 60).takeIf { it > 0 }?.let { duration(it) }
    /** Una línea para la ficha: episodio, año, duración. */
    val details: String
        get() {
            return listOfNotNull(
                parentIndexNumber?.let { s -> indexNumber?.let { e -> "T$s E$e" } },
                name.takeIf { seriesName != null },
                year?.toString(),
                length
            ).joinToString("  ·  ")
        }

    fun toBundle() = Bundle().apply {
        putString("id", id); putString("name", name); putString("type", type)
        putInt("year", year ?: -1); putString("overview", overview); putString("seriesName", seriesName)
        putInt("index", indexNumber ?: -1); putInt("parentIndex", parentIndexNumber ?: -1)
        putLong("pos", positionTicks); putLong("runtime", runtimeTicks); putString("seriesId", seriesId)
        putStringArrayList("genres", ArrayList(genres)); putString("rating", rating); putDouble("score", score)
        putString("poster", poster); putString("backdrop", backdrop); putString("logo", logo); putString("still", still)
    }

    companion object {
        fun from(b: Bundle) = Item(
            id = b.getString("id")!!, name = b.getString("name") ?: "", type = b.getString("type") ?: "",
            year = b.getInt("year", -1).takeIf { it > 0 },
            overview = b.getString("overview"), seriesName = b.getString("seriesName"),
            indexNumber = b.getInt("index", -1).takeIf { it >= 0 },
            parentIndexNumber = b.getInt("parentIndex", -1).takeIf { it >= 0 },
            positionTicks = b.getLong("pos"), runtimeTicks = b.getLong("runtime"),
            playedPercentage = null, seriesId = b.getString("seriesId"),
            genres = b.getStringArrayList("genres").orEmpty(), rating = b.getString("rating"), score = b.getDouble("score"),
            poster = b.getString("poster"), backdrop = b.getString("backdrop"), logo = b.getString("logo"), still = b.getString("still")
        )

        private fun duration(minutes: Long) = when {
            minutes < 60 -> "$minutes min"
            minutes % 60 == 0L -> "${minutes / 60} h"
            else -> "${minutes / 60} h ${minutes % 60} min"
        }
    }
}

object Jellyfin {
    /** Último aviso de "reproducción parada", que puede seguir viajando al servidor. */
    @Volatile private var stopReport: Job? = null

    /** Espera (como mucho 4 s) a que el servidor sepa dónde se paró, antes de volver a preguntarle. */
    private suspend fun awaitStopReport() {
        withTimeoutOrNull(4000) { stopReport?.join() }
    }

    fun authHeader(t: String? = Prefs.token): String {
        val base = "MediaBrowser Client=\"Aliosa TV\", Device=\"${Phone.text("Chromecast", "Movil")}\", " +
            "DeviceId=\"${Prefs.deviceId}\", Version=\"2\""
        return if (t.isNullOrEmpty()) base else "$base, Token=\"$t\""
    }

    private fun request(
        method: String, path: String, body: JSONObject? = null,
        server: String = Prefs.server, token: String? = Prefs.token
    ): String {
        val conn = URL(server + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.useCaches = false
        conn.connectTimeout = 10000
        conn.readTimeout = 20000
        conn.setRequestProperty("Authorization", authHeader(token))
        conn.setRequestProperty("Accept", "application/json")
        if (body != null) {
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
        if (code !in 200..299) throw RuntimeException("HTTP $code")
        return text
    }

    fun get(path: String): String = request("GET", path)

    /** Deja un texto en la carpeta de registros del servidor. */
    fun sendLog(text: String) {
        val conn = URL(Prefs.server + "/ClientLog/Document").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 10_000
        conn.readTimeout = 20_000
        conn.doOutput = true
        conn.setRequestProperty("Authorization", authHeader())
        conn.setRequestProperty("Content-Type", "text/plain")
        conn.outputStream.use { it.write(text.toByteArray()) }
        val code = conn.responseCode
        conn.disconnect()
        if (code !in 200..299) throw IOException("HTTP $code")
    }

    suspend fun login(server: String, user: String, pass: String) = withContext(Dispatchers.IO) {
        val address = normalize(server)
        val body = JSONObject().put("Username", user).put("Pw", pass)
        val res = JSONObject(request("POST", "/Users/AuthenticateByName", body, address, null))
        // Solo se cambia lo guardado cuando ha ido bien: un error al teclear no cierra la sesión
        Prefs.server = address
        Prefs.reportsHere = false // hasta comprobarlo otra vez (Reports.connect)
        Prefs.token = res.getString("AccessToken")
        Prefs.userId = res.getJSONObject("User").getString("Id")
        Prefs.user = user
    }

    /** Admite la dirección escrita sin «http://» o sin puerto, como 192.168.1.50. */
    fun normalize(server: String): String {
        val s = server.trim().trimEnd('/')
        if (s.contains("://")) return s
        return if (s.contains(":")) "http://$s" else "http://$s:8096"
    }

    /** Si Jellyfin no reconoce una película la llama como su archivo: «Título [1080p]…» es «Título». */
    fun cleanName(name: String): String = name.substringBefore("[").trim().ifEmpty { name }

    private fun parseItems(arr: JSONArray): List<Item> = (0 until arr.length()).map { i ->
        val o = arr.getJSONObject(i)
        val ud = o.optJSONObject("UserData")
        val position = ud?.optLong("PlaybackPositionTicks", 0) ?: 0
        val id = o.getString("Id")
        val own = o.optJSONObject("ImageTags")
        fun text(name: String) = o.optString(name).ifEmpty { null }
        fun image(owner: String?, kind: String, tag: String?) =
            if (owner.isNullOrEmpty() || tag.isNullOrEmpty()) null else "/Items/$owner/Images/$kind?tag=$tag"
        fun first(name: String) = o.optJSONArray(name)?.optString(0)
        Item(
            id = id,
            name = cleanName(o.optString("Name", "Sin título")),
            type = o.optString("Type", ""),
            year = if (o.has("ProductionYear")) o.optInt("ProductionYear") else null,
            overview = o.optString("Overview").ifEmpty { null },
            seriesName = o.optString("SeriesName").ifEmpty { null },
            indexNumber = if (o.has("IndexNumber")) o.optInt("IndexNumber") else null,
            parentIndexNumber = if (o.has("ParentIndexNumber")) o.optInt("ParentIndexNumber") else null,
            // Si el servidor ha perdido el minuto, vale el que se apuntó en la tele
            // (en lo ya visto no: se terminó, quizá en otro aparato)
            positionTicks = if (position > 0 || ud?.optBoolean("Played") == true) position else Prefs.position(id),
            runtimeTicks = o.optLong("RunTimeTicks", 0),
            playedPercentage = ud?.let { if (position > 0 && it.has("PlayedPercentage")) it.optDouble("PlayedPercentage") else null },
            seriesId = o.optString("SeriesId").ifEmpty { null },
            played = ud?.optBoolean("Played") ?: false,
            genres = o.optJSONArray("Genres")?.let { g -> (0 until g.length()).map { g.getString(it) } }.orEmpty(),
            rating = text("OfficialRating"),
            score = o.optDouble("CommunityRating", 0.0),
            added = text("DateCreated"),
            quality = quality(o.optJSONArray("MediaStreams")),
            languages = languages(o.optJSONArray("MediaStreams")),
            // De un episodio, las de su serie
            poster = image(text("SeriesId"), "Primary", text("SeriesPrimaryImageTag")) ?: image(id, "Primary", own?.optString("Primary")),
            backdrop = image(id, "Backdrop", first("BackdropImageTags"))
                ?: image(text("ParentBackdropItemId"), "Backdrop", first("ParentBackdropImageTags")),
            logo = image(id, "Logo", own?.optString("Logo")) ?: image(text("ParentLogoItemId"), "Logo", text("ParentLogoImageTag")),
            still = image(id, "Primary", own?.optString("Primary")).takeIf { o.optString("Type") == "Episode" }
        )
    }

    /** «4K HDR», «HD» o nada, según la pista de vídeo. */
    private fun quality(streams: JSONArray?): String? {
        val video = (0 until (streams?.length() ?: 0)).map { streams!!.getJSONObject(it) }
            .firstOrNull { it.optString("Type") == "Video" } ?: return null
        val size = when {
            video.optInt("Width") >= 3000 -> "4K"
            video.optInt("Width") >= 1200 -> "HD"
            else -> null
        }
        return listOfNotNull(size, "HDR".takeIf { video.optString("VideoRange") == "HDR" }).joinToString(" ").ifEmpty { null }
    }

    /** En qué idiomas se puede oír y leer. Los que el archivo no dice no se inventan. */
    private fun languages(streams: JSONArray?): String? {
        val all = (0 until (streams?.length() ?: 0)).map { streams!!.getJSONObject(it) }
        fun names(type: String) = all.filter { it.optString("Type") == type }.map { it.optString("Language") }
            .filter { it.isNotEmpty() && it != "und" }
            .map { Locale.forLanguageTag(it).getDisplayLanguage(Locale("es")).lowercase() }.distinct()
            .sortedBy { listOf("español", "inglés").indexOf(it).let { i -> if (i < 0) 9 else i } }.take(3)
        return listOf("Audio" to names("Audio"), "Subtítulos" to names("Subtitle")).filter { it.second.isNotEmpty() }
            .joinToString("  ·  ") { (what, which) -> "$what: ${which.joinToString(", ")}" }.ifEmpty { null }
    }

    suspend fun item(itemId: String): Item = withContext(Dispatchers.IO) {
        awaitStopReport()
        val uid = Prefs.userId ?: throw RuntimeException("Sin sesión")
        parseItems(JSONArray().put(JSONObject(request("GET", "/Users/$uid/Items/$itemId")))).first()
    }

    /** Los tráileres de una película (nombre y dirección), en el idioma en que Jellyfin guarda sus datos. */
    suspend fun trailers(itemId: String): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val uid = Prefs.userId ?: throw RuntimeException("Sin sesión")
        val found = JSONObject(request("GET", "/Users/$uid/Items/$itemId")).optJSONArray("RemoteTrailers") ?: JSONArray()
        (0 until found.length()).map { found.getJSONObject(it) }.map { it.optString("Name") to it.optString("Url") }
    }

    suspend fun items(includeTypes: String): List<Item> = withContext(Dispatchers.IO) {
        awaitStopReport()
        val uid = Prefs.userId ?: throw RuntimeException("Sin sesión")
        val q = "IncludeItemTypes=$includeTypes&Recursive=true&Fields=$FIELDS" +
            "&SortBy=SortName&SortOrder=Ascending"
        val res = JSONObject(request("GET", "/Users/$uid/Items?$q"))
        parseItems(res.optJSONArray("Items") ?: JSONArray())
    }

    /** Lo último añadido al catálogo, o null si está vacío. */
    suspend fun latest(): Item? = withContext(Dispatchers.IO) {
        val uid = Prefs.userId ?: throw RuntimeException("Sin sesión")
        val q = "IncludeItemTypes=Movie,Series&Recursive=true&ImageTypes=Backdrop" +
            "&SortBy=DateCreated&SortOrder=Descending&Limit=1"
        val res = JSONObject(request("GET", "/Users/$uid/Items?$q"))
        parseItems(res.optJSONArray("Items") ?: JSONArray()).firstOrNull()
    }

    suspend fun resume(): List<Item> = withContext(Dispatchers.IO) {
        awaitStopReport()
        val uid = Prefs.userId ?: throw RuntimeException("Sin sesión")
        val res = JSONObject(
            request("GET", "/Users/$uid/Items/Resume?Limit=30&Fields=$FIELDS&MediaTypes=Video")
        )
        parseItems(res.optJSONArray("Items") ?: JSONArray())
    }

    suspend fun episodes(seriesId: String): List<Item> = withContext(Dispatchers.IO) {
        awaitStopReport()
        val uid = Prefs.userId ?: throw RuntimeException("Sin sesión")
        val res = JSONObject(request("GET", "/Shows/$seriesId/Episodes?userId=$uid&Fields=Overview"))
        parseItems(res.optJSONArray("Items") ?: JSONArray())
    }

    private const val FIELDS = "Overview,Genres,DateCreated"

    private fun sized(path: String, size: String) = Prefs.server + path + (if ("?" in path) "&" else "?") + size

    fun posterUrl(item: Item): String =
        sized(item.poster ?: "/Items/${item.seriesId ?: item.id}/Images/Primary", "maxHeight=450")

    fun backdropUrl(item: Item, width: Int = 1280): String =
        sized(item.backdrop ?: "/Items/${item.seriesId ?: item.id}/Images/Backdrop", "maxWidth=$width&quality=85")

    /** Apaisada, para «Continuar viendo» y la lista de episodios: el fotograma del episodio o el fondo de la película. */
    fun wideUrl(item: Item): String = item.still?.let { sized(it, "maxWidth=480&quality=85") } ?: backdropUrl(item, 480)

    /** El título dibujado, como en el cartel. No todas lo tienen. */
    fun logoUrl(item: Item): String? = item.logo?.let { sized(it, "maxWidth=600") }

    /**
     * Devuelve la URL reproducible (directa o transcodificada HLS) para un ítem. Hay que pedirla con `authHeader`.
     * Llega tal cual siempre que se puede; `convert` es para lo que la tele no ha sabido reproducir así.
     * `voices`, para «Voces claras»: qué pista de sonido se estaba oyendo, que tiene que llegar con todos sus canales.
     */
    suspend fun playbackUrl(item: Item, convert: Convert = Convert.NOTHING, voices: Int? = null): Pair<String, String> = withContext(Dispatchers.IO) {
        val uid = Prefs.userId ?: throw RuntimeException("Sin sesión")
        val audio = Playable.audioCodecs()
        val body = JSONObject()
            .put("UserId", uid)
            .put("DeviceProfile", Playable.profile(convert, audio, surround51 = voices != null))
            .put("StartTimeTicks", item.positionTicks)
            .put("IsPlayback", true)
            .put("AutoOpenLiveStream", true)
            // Sin subtítulos: para incrustarlos, el PC tarda un minuto o más antes de dar la primera imagen
            .put("MediaSourceId", item.id)
            .put("SubtitleStreamIndex", -1)
        if (convert != Convert.NOTHING) body.put("EnableDirectPlay", false).put("EnableDirectStream", false)
            .put(if (convert == Convert.ALL) "AllowVideoStreamCopy" else "AllowAudioStreamCopy", false)
        fun ask() = JSONObject(request("POST", "/Items/${item.id}/PlaybackInfo", body))
        var res = ask()
        fun source() = res.optJSONArray("MediaSources")?.optJSONObject(0)
        val wanted = voices?.let { position -> source()?.let { Playable.audioIndex(it, position) } }
        // Con otra pista de sonido que sí suene, no hace falta convertir nada
        (wanted ?: source()?.takeIf { !it.optBoolean("SupportsDirectPlay") }?.let { Playable.otherAudio(it, audio) })?.let {
            body.put("AudioStreamIndex", it)
            res = ask()
        }
        val sessionId = res.optString("PlaySessionId", "")
        source()?.let { src ->
            val direct = src.optString("DirectStreamUrl")
            val trans = src.optString("TranscodingUrl")
            val path = when {
                src.optBoolean("SupportsDirectPlay") && direct.isNotEmpty() -> direct
                trans.isNotEmpty() -> trans.replace(Regex("&Subtitle(StreamIndex|Method)=[^&]*"), "")
                direct.isNotEmpty() -> direct
                else -> ""
            }
            if (path.isNotEmpty()) {
                val url = if (path.startsWith("http")) path else Prefs.server + path
                return@withContext url to sessionId
            }
        }
        // Último recurso: stream directo
        val kind = if (item.type == "Audio") "Audio" else "Videos"
        "${Prefs.server}/$kind/${item.id}/stream?static=true" to sessionId
    }

    /** Lo mismo para un Chromecast, que lo pide a este móvil (CastServer): siempre por trozos, y convertido si hace falta. */
    suspend fun castUrl(item: Item, quality: Int = 0, audio: Int? = null): Pair<String, String> = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("UserId", Prefs.userId ?: throw RuntimeException("Sin sesión"))
            .put("DeviceProfile", Playable.castProfile(quality))
            .put("StartTimeTicks", item.positionTicks).put("IsPlayback", true).put("MediaSourceId", item.id)
            .put("SubtitleStreamIndex", -1).put("EnableDirectPlay", false).put("EnableDirectStream", false)
        if (audio != null) body.put("AudioStreamIndex", audio)
        val res = JSONObject(request("POST", "/Items/${item.id}/PlaybackInfo", body))
        val path = res.optJSONArray("MediaSources")?.optJSONObject(0)?.optString("TranscodingUrl").orEmpty()
        if (path.isEmpty()) throw IOException("El PC no puede convertirla")
        Prefs.server + path.replace(Regex("&Subtitle(StreamIndex|Method)=[^&]*"), "") to res.optString("PlaySessionId", "")
    }

    private const val TEST_BYTES = 3_000_000

    /** A cuántos bits por segundo llega ahora lo del PC. Tarda tres segundos como mucho; si no llega nada, 0. */
    suspend fun speed(): Long = withContext(Dispatchers.IO) {
        val conn = URL("${Prefs.server}/Playback/BitrateTest?Size=$TEST_BYTES").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 5_000
            conn.readTimeout = 3_000
            conn.setRequestProperty("Authorization", authHeader())
            conn.setRequestProperty("Accept-Encoding", "identity")
            val buffer = ByteArray(32 * 1024)
            var bytes = 0L
            conn.inputStream.use { from ->
                // Al principio la conexión aún está cogiendo velocidad: eso no cuenta
                var began = System.nanoTime()
                var warm = 0L
                while (true) {
                    val n = from.read(buffer)
                    if (n < 0) break
                    bytes += n
                    if (warm == 0L && bytes >= TEST_BYTES / 4) {
                        warm = bytes
                        began = System.nanoTime()
                    }
                    if (System.nanoTime() - began > 3_000_000_000) break
                }
                (bytes - warm) * 8 * 1_000_000_000 / (System.nanoTime() - began).coerceAtLeast(1)
            }
        } catch (_: IOException) {
            0
        } finally {
            conn.disconnect()
        }
    }

    /** La primera pista de sonido en alguno de esos idiomas. Null si no hay. */
    suspend fun audioTrack(itemId: String, languages: List<String>): Int? = withContext(Dispatchers.IO) {
        val uid = Prefs.userId ?: throw RuntimeException("Sin sesión")
        val streams = JSONObject(request("GET", "/Users/$uid/Items/$itemId")).optJSONArray("MediaStreams") ?: JSONArray()
        val wanted = languages.map(::threeLetters)
        (0 until streams.length()).map { streams.getJSONObject(it) }
            .firstOrNull { it.optString("Type") == "Audio" && threeLetters(it.optString("Language")) in wanted }?.optInt("Index")
    }

    /** «es», «es-ES» y «spa» son lo mismo. */
    private fun threeLetters(language: String) = try {
        Locale.forLanguageTag(language).isO3Language.ifEmpty { language }
    } catch (_: java.util.MissingResourceException) {
        language
    }

    /** El archivo tal cual, sin que el PC tenga que convertir nada. */
    fun isDirect(url: String) = url.contains("static=true", ignoreCase = true)

    /** Avisa de que se ha parado; sigue aunque se cierre la pantalla del reproductor. */
    fun reportStopped(itemId: String, sessionId: String, positionTicks: Long) {
        stopReport = CoroutineScope(Dispatchers.IO).launch {
            report(Event.STOP, itemId, sessionId, positionTicks, paused = true)
        }
    }

    /** Que el PC deje de convertir lo que ya no se va a ver. */
    fun stopConverting(sessionId: String) {
        if (sessionId.isEmpty()) return
        CoroutineScope(Dispatchers.IO).launch {
            try {
                request("DELETE", "/Videos/ActiveEncodings?deviceId=${Prefs.deviceId}&playSessionId=$sessionId")
            } catch (_: Exception) {
                // El servidor lo acaba parando él solo
            }
        }
    }

    enum class Event(val path: String) {
        START("/Sessions/Playing"),
        PROGRESS("/Sessions/Playing/Progress"),
        STOP("/Sessions/Playing/Stopped")
    }

    /** Cuenta al servidor por dónde va la reproducción. Si falla, no se molesta a quien está viendo. */
    suspend fun report(event: Event, itemId: String, sessionId: String, positionTicks: Long, paused: Boolean) {
        withContext(Dispatchers.IO) {
            try {
                val body = JSONObject()
                    .put("ItemId", itemId)
                    .put("PlaySessionId", sessionId)
                    .put("PositionTicks", positionTicks)
                    .put("IsPaused", paused)
                    .put("CanSeek", true)
                request("POST", event.path, body)
            } catch (_: Exception) {
            }
        }
    }

    /** El fallo, dicho de forma que se sepa qué hacer. */
    fun explain(e: Exception): String =
        if (e.message == "HTTP 401") "La sesión ha caducado. Vuelve al inicio y entra otra vez en «Ajustes»."
        else "No se pudo conectar con el PC. Revisa que esté encendido${if (Tunnel.on) "" else " y " + Phone.text("en la misma red", "que Tailscale esté activado en el móvil")}. (${e.message})"
}

object Images {
    // Como mucho un octavo de la memoria de la app: el Chromecast va justo
    private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val scope = CoroutineScope(Dispatchers.Main)
    private val slots = Semaphore(6) // al pasar deprisa no se piden decenas de imágenes a la vez
    private val broken = mutableSetOf<String>() // no se pueden dibujar (los .svg): no se vuelve a probar hasta reabrir
    private val backgrounds = mutableMapOf<String, Int?>()

    /** Carga una imagen reducida a unos `maxPx` píxeles de lado; si falla, el hueco queda vacío.
     *  Con `keepOld`, la imagen anterior sigue puesta hasta que llega la nueva. */
    fun load(
        url: String?, view: ImageView, maxPx: Int = 480,
        keepOld: Boolean = false, onFail: () -> Unit = {}, onReady: (Bitmap) -> Unit = {}
    ) {
        view.tag = url
        val ready = url?.let { cache.get(it) }
        view.animate().cancel()
        view.alpha = 1f
        if (ready != null || url == null || !keepOld) view.setImageBitmap(ready)
        ready?.let(onReady)
        if (url == null || url in broken) onFail()
        if (url == null || ready != null || url in broken) return
        scope.launch {
            val bmp = slots.withPermit {
                if (view.tag != url) return@launch // la tarjeta ya enseña otra cosa
                cache.get(url) ?: withContext(Dispatchers.IO) { fetch(url, maxPx) }
            }
            if (bmp == null) {
                if (view.tag == url) {
                    view.setImageBitmap(null)
                    onFail()
                }
                return@launch
            }
            cache.put(url, bmp)
            if (view.tag == url) {
                view.setImageBitmap(bmp)
                onReady(bmp)
                view.alpha = 0f
                view.animate().alpha(1f).setDuration(200).start()
            }
        }
    }

    /** `backgroundFor`, calculado una sola vez por logo. */
    fun background(url: String?, logo: Bitmap): Int? =
        if (url == null) backgroundFor(logo) else backgrounds.getOrPut(url) { backgroundFor(logo) }

    /** Fondo que necesita un logo para verse bien sobre la tarjeta oscura; null, si ya se ve. */
    fun backgroundFor(logo: Bitmap): Int? {
        val n = 48
        val small = IntArray(n * n)
        Bitmap.createScaledBitmap(logo, n, n, true).getPixels(small, 0, n, 0, 0, n, n)
        // Trae su propio fondo: se extiende a toda la tarjeta para que no parezca un recuadro
        val corners = listOf(1 to 1, n - 2 to 1, 1 to n - 2, n - 2 to n - 2).map { (x, y) -> small[y * n + x] }
        if (corners.all { Color.alpha(it) > 250 && abs(brightness(it) - brightness(corners[0])) < 12 }) {
            return corners[0]
        }
        var dark = 0
        var light = 0
        var all = 0
        var sum = 0.0
        for (c in small) {
            if (Color.alpha(c) < 128) continue
            all++
            val b = brightness(c)
            sum += b
            if (b < 60) dark++ else if (b > 200) light++
        }
        // Oscuro del todo, o con letras oscuras que se perderían
        return if (sum < all * 80 || (dark > all * 0.07 && dark > light * 0.7)) LIGHT else null
    }

    private fun brightness(c: Int) = 0.3 * Color.red(c) + 0.59 * Color.green(c) + 0.11 * Color.blue(c)

    private const val LIGHT = 0xFFE6EAF0.toInt()

    private fun fetch(url: String, maxPx: Int): Bitmap? = if (url.startsWith("content://")) try {
        Disk.frame(url, maxPx)
    } catch (_: Exception) {
        null
    } else try {
        val bytes = bytes(url)
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
        var sample = 1
        while (maxOf(size.outWidth, size.outHeight) / (sample * 2) >= maxPx) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        if (bmp == null) scope.launch { broken.add(url) }
        bmp
    } catch (_: Exception) {
        null
    }

    /** Logos y carátulas se guardan una semana, para no bajarlos cada vez que se abre la app. */
    private fun bytes(url: String): ByteArray {
        val dir = File(App.ctx.cacheDir, "imagenes").apply { mkdirs() }
        val key = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        val file = File(dir, key.hex())
        if (file.exists() && System.currentTimeMillis() - file.lastModified() < WEEK_MS) return file.readBytes()
        val fresh = try {
            download(url)
        } catch (e: IOException) {
            // Con el PC apagado o sin internet, mejor la de hace más de una semana que un hueco
            if (file.exists()) return file.readBytes()
            throw e
        }
        // Se escribe aparte y se renombra: un corte no deja una imagen a medias
        val part = File.createTempFile("img", null, dir)
        part.writeBytes(fresh)
        part.renameTo(file)
        return fresh
    }

    private fun download(url: String): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 12000
        conn.setRequestProperty("User-Agent", "AliosaTV/1.0")
        if (url.startsWith(Prefs.server + "/")) conn.setRequestProperty("Authorization", Jellyfin.authHeader())
        if (conn.responseCode !in 200..299) {
            conn.errorStream?.close()
            throw IOException("HTTP ${conn.responseCode}")
        }
        return conn.inputStream.use { it.readBytes() }
    }

    /** Suelta imágenes de la memoria; las que hagan falta se vuelven a leer del almacenamiento. */
    fun trimMemory(all: Boolean) = cache.trimToSize(if (all) 0 else cache.maxSize() / 4)

    /** Borra lo más antiguo si lo guardado pasa de 60 MB. */
    fun trimDisk() {
        scope.launch(Dispatchers.IO) {
            File(App.ctx.filesDir, "programacion.xml.gz").delete() // la guía entera que guardaba la 2.9
            val files = File(App.ctx.cacheDir, "imagenes").listFiles()?.sortedByDescending { it.lastModified() }
            var total = 0L
            files?.forEach {
                total += it.length()
                if (total > 60L * 1024 * 1024) it.delete()
            }
        }
    }

    private const val WEEK_MS = 7L * 24 * 3600 * 1000
}
