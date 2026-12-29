package tv.aliosa

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Qué Chromecast es, qué versión lleva y cómo le llega el wifi. Lo cuenta él mismo a quien está en su wifi; los más nuevos, no. */
object CastModel {
    fun read(host: String): JSONObject = try {
        val at = if (':' in host) "[${host.substringBefore('%')}]" else host
        val conn = URL("http://$at:8008/setup/eureka_info?params=version,build_info,detail,wifi,net").openConnection() as HttpURLConnection
        conn.connectTimeout = 3_000
        conn.readTimeout = 3_000
        try { pick(JSONObject(conn.inputStream.use { it.readBytes().decodeToString() })) } finally { conn.disconnect() }
    } catch (_: Exception) {
        JSONObject()
    }

    /** Solo esto: la respuesta trae también el nombre del wifi y otras cosas de la casa. */
    fun pick(all: JSONObject): JSONObject {
        val places = listOf(all) + listOf("build_info", "detail", "wifi", "net").mapNotNull { all.optJSONObject(it) }
        return JSONObject().apply {
            for (key in listOf("model_name", "manufacturer", "cast_build_revision", "signal_level", "noise_level", "ethernet_connected")) {
                val value = places.firstNotNullOfOrNull { it.opt(key) } ?: continue
                if (value is Number || value is Boolean) put(key, value) else if (value is String) put(key, value.take(40))
            }
        }
    }
}
