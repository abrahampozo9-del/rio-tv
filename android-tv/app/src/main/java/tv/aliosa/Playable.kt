package tv.aliosa

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioCapabilities
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Qué parte de una película se le pide al PC que convierta. */
enum class Convert { NOTHING, AUDIO, ALL }

/** Lo que este aparato y la tele a la que está conectado saben reproducir, para que el PC no convierta de más. */
object Playable {
    // Con margen sobre el Blu-ray 4K más pesado: convertir quita el 4K, el HDR y el Dolby Vision
    private const val MAX_BITRATE = 120_000_000
    private const val CONVERTED_BITRATE = 20_000_000
    // Fuera de casa manda la subida del internet donde está el PC. De sobra para 1080p en un móvil
    private const val AWAY_BITRATE = 8_000_000

    /** El móvil llega al PC por Tailscale, que da direcciones 100.64.x.x a 100.127.x.x y nombres .ts.net. */
    fun isAway(server: String): Boolean {
        val host = server.substringAfter("://").substringBefore("/").substringBefore(":").lowercase()
        val parts = host.split(".").map { it.toIntOrNull() ?: -1 }
        return host.endsWith(".ts.net") || (parts.size == 4 && parts[0] == 100 && parts[1] in 64..127)
    }

    /** Códecs de sonido con los nombres de Jellyfin. Los de Dolby y DTS dependen de la tele o de la barra de sonido. */
    fun audioCodecs(): List<String> {
        val hdmi = AudioCapabilities.getCapabilities(App.ctx, AudioAttributes.DEFAULT, null)
        fun plays(mime: String, encoding: Int) = hdmi.supportsEncoding(encoding) ||
            MediaCodecUtil.getDecoderInfos(mime, false, false).isNotEmpty()
        return listOf("aac", "mp3", "opus", "flac", "vorbis") + listOfNotNull(
            "ac3".takeIf { plays(MimeTypes.AUDIO_AC3, C.ENCODING_AC3) },
            "eac3".takeIf { plays(MimeTypes.AUDIO_E_AC3, C.ENCODING_E_AC3) },
            "dts".takeIf { plays(MimeTypes.AUDIO_DTS, C.ENCODING_DTS) },
            "truehd".takeIf { plays(MimeTypes.AUDIO_TRUEHD, C.ENCODING_DOLBY_TRUEHD) }
        )
    }

    /** El AV1 por software no llega ni a 1080p: solo vale si lo lleva el chip. */
    private fun videoCodecs(): List<String> {
        val av1 = MediaCodecUtil.getDecoderInfos(MimeTypes.VIDEO_AV1, false, false).any { it.hardwareAccelerated }
        return listOf("h264", "hevc", "vp9", "mpeg4") + listOfNotNull("av1".takeIf { av1 })
    }

    /** El perfil que se le manda a Jellyfin. */
    fun profile(
        convert: Convert, audio: List<String>, surround51: Boolean = false, away: Boolean = Phone.on && (Tunnel.on || isAway(Prefs.server))
    ): JSONObject {
        // Si solo falla el sonido, el vídeo va tal cual (hevc); el primer códec es al que se convierte
        val surround = if (convert == Convert.NOTHING && "ac3" in audio) "ac3,aac" else "aac"
        val profile = JSONObject()
            .put("MaxStreamingBitrate", when {
                away -> AWAY_BITRATE
                convert == Convert.ALL -> CONVERTED_BITRATE
                else -> MAX_BITRATE
            })
            .put("DirectPlayProfiles", JSONArray().put(
                JSONObject().put("Type", "Video")
                    .put("Container", "mp4,mkv,m4v,mov,webm,ts")
                    .put("VideoCodec", videoCodecs().joinToString(","))
                    .put("AudioCodec", audio.joinToString(","))
            ).put(
                JSONObject().put("Type", "Audio")
                    .put("Container", "mp3,aac,flac,ogg,m4a")
                    .put("AudioCodec", "aac,mp3,flac,opus")
            ))
            .put("TranscodingProfiles", JSONArray().put(
                JSONObject().put("Type", "Video").put("Container", "ts")
                    .put("Protocol", "hls").put("VideoCodec", "h264,hevc")
                    .put("AudioCodec", surround).put("Context", "Streaming")
                    .also { if (surround51) it.put("MaxAudioChannels", "6") }
            ).put(
                JSONObject().put("Type", "Audio").put("Container", "mp3")
                    .put("Protocol", "http").put("AudioCodec", "mp3").put("Context", "Streaming")
            ))
        // Un PC normal no convierte 4K a la velocidad a la que se ve
        if (convert == Convert.ALL || away) profile.put("CodecProfiles", JSONArray().put(
            JSONObject().put("Type", "Video").put("Codec", "h264").put("Conditions", JSONArray().put(
                JSONObject().put("Condition", "LessThanEqual").put("Property", "Width")
                    .put("Value", "1920").put("IsRequired", false)
            ))
        ))
        return profile
    }

    /** La calidad, dicha para quien mira: «1080p (Full HD) · 8 Mbps». Por el ancho, que las películas apaisadas tienen menos alto. */
    fun picture(width: Int, bits: Long = 0, hdr: Boolean = false): String {
        val size = when {
            width > 1920 -> "4K"
            width > 1280 -> "1080p (Full HD)"
            width > 1024 -> "720p (HD)"
            else -> "sin HD"
        }
        return size + (if (hdr) " con HDR" else "") + if (bits < 1_000_000) "" else " · ${(bits + 500_000) / 1_000_000} Mbps"
    }

    /** Las calidades para el Chromecast, de más a menos: bits por segundo, ancho y alto. Si va a tirones se baja a la siguiente. */
    // Con menos de 5,7 Mbps, Jellyfin baja a 720p aunque se le pida 1080p (ResolutionNormalizer)
    private val CAST = listOf(Triple(AWAY_BITRATE, 1920, 1080), Triple(5_700_000, 1920, 1080), Triple(4_000_000, 1280, 720), Triple(2_000_000, 1280, 720))
    val worstCast get() = CAST.lastIndex

    /** La calidad que aguanta una conexión de tantos bits por segundo, con holgura para los bajones. Si no se sabe (0), una de en medio. */
    fun castFor(speed: Long): Int = if (speed <= 0) 2 else CAST.indexOfFirst { it.first * 3L / 2 <= speed }.let { if (it < 0) CAST.lastIndex else it }

    /** Lo que entiende hasta el Chromecast más viejo: H.264 a 1080p, 30 imágenes por segundo, sin HDR y con sonido estéreo. */
    fun castProfile(quality: Int = 0): JSONObject {
        fun limit(what: String, how: String, value: String) =
            JSONObject().put("Condition", how).put("Property", what).put("Value", value).put("IsRequired", false)
        val (bitrate, width, height) = CAST[quality.coerceIn(CAST.indices)]
        return JSONObject().put("MaxStreamingBitrate", bitrate).put("DirectPlayProfiles", JSONArray())
            .put("TranscodingProfiles", JSONArray().put(
                JSONObject().put("Type", "Video").put("Container", "ts").put("Protocol", "hls").put("VideoCodec", "h264")
                    .put("AudioCodec", "aac").put("MaxAudioChannels", "2").put("Context", "Streaming")
            ))
            .put("CodecProfiles", JSONArray().put(
                JSONObject().put("Type", "Video").put("Codec", "h264").put("Conditions", JSONArray()
                    .put(limit("Width", "LessThanEqual", "$width")).put(limit("Height", "LessThanEqual", "$height"))
                    .put(limit("VideoLevel", "LessThanEqual", "41")).put(limit("VideoFramerate", "LessThanEqual", "30"))
                    .put(limit("VideoBitDepth", "LessThanEqual", "8")).put(limit("VideoRangeType", "EqualsAny", "SDR"))
                    .put(limit("VideoProfile", "EqualsAny", "high|main|baseline|constrained baseline")))
            ))
    }

    /** El número que da Jellyfin a la pista de sonido que ocupa ese puesto en el archivo. */
    fun audioIndex(source: JSONObject, position: Int): Int? {
        val streams = source.optJSONArray("MediaStreams") ?: return null
        return (0 until streams.length()).map { streams.getJSONObject(it) }
            .filter { it.optString("Type") == "Audio" && !it.optBoolean("IsExternal") }
            .getOrNull(position)?.optInt("Index", -1)?.takeIf { it >= 0 }
    }

    /**
     * La pista de sonido que hay que pedir cuando la principal no se puede reproducir (TrueHD en muchos
     * Blu-ray): otra que sí, mejor en el idioma de la tele. Null si vale la principal o no hay otra.
     */
    fun otherAudio(source: JSONObject, playable: List<String>): Int? {
        val streams = source.optJSONArray("MediaStreams") ?: return null
        val audio = (0 until streams.length()).map { streams.getJSONObject(it) }.filter { it.optString("Type") == "Audio" }
        fun plays(s: JSONObject) = s.optString("Codec").lowercase() in playable
        val main = audio.firstOrNull { it.optInt("Index", -1) == source.optInt("DefaultAudioStreamIndex", -2) }
            ?: audio.firstOrNull() ?: return null
        if (plays(main)) return null
        val language = Locale.getDefault()
        val mine = setOf(language.language, language.isO3Language)
        val good = audio.filter { plays(it) }
        return (good.firstOrNull { it.optString("Language") in mine } ?: good.firstOrNull())?.getInt("Index")
    }
}
