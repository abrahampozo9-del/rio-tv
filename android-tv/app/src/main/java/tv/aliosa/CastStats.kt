package tv.aliosa

import org.json.JSONObject

/** A qué velocidad van los trozos de la película: del PC al móvil y del móvil al Chromecast. Así se sabe en qué tramo se atasca. */
class CastStats {
    private val fromPc = ArrayList<Long>() // bits por segundo de cada trozo; se traen tres a la vez, así que el tramo da algo más
    private val toTv = ArrayList<Long>()
    private var late = 0

    /** Con qué calidad va, para decirla: «720p (HD) · 4 Mbps». Vacío si aún no se sabe. */
    @Volatile var picture = ""

    /** La lista que hace el PC dice a cuánto manda la película. */
    fun list(text: String) {
        val line = text.lines().firstOrNull { it.startsWith("#EXT-X-STREAM-INF") } ?: return
        val width = Regex("RESOLUTION=(\\d+)x").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: return
        picture = Playable.picture(width, Regex("[:,]BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: 0)
    }
    private var lateMs = 0L

    @Synchronized fun fromPc(bytes: Long, nanos: Long) = add(fromPc, bytes, nanos)
    @Synchronized fun toTv(bytes: Long, nanos: Long) = add(toTv, bytes, nanos)

    /** Lo que ha tardado el Chromecast en pedir la película desde que se le mandó. */
    private val began = System.nanoTime()
    private var askedMs = -1L
    @Synchronized fun asked() {
        if (askedMs < 0) askedMs = (System.nanoTime() - began) / 1_000_000
    }

    /** El Chromecast ha pedido un trozo que aún no había llegado del PC. */
    @Synchronized fun late(ms: Long) {
        if (ms < 50) return
        late++
        lateMs += ms
    }

    private fun add(to: ArrayList<Long>, bytes: Long, nanos: Long) {
        if (bytes >= SMALL && to.size < 5000) to += bytes * 8_000_000_000L / nanos.coerceAtLeast(1)
    }

    /** Lo normal entre el móvil y el Chromecast; null si aún no se han dado bastantes trozos para saberlo. */
    @Synchronized fun wifi(): Long? = if (toTv.size < ENOUGH) null else middle(toTv)

    @Synchronized fun toJson(): JSONObject = JSONObject().put("pieces", toTv.size).put("asked_ms", askedMs).put("late", late).put("late_s", lateMs / 1000).apply {
        for ((name, all) in listOf("pc" to fromPc, "tv" to toTv)) if (all.isNotEmpty())
            put("${name}_mbps", middle(all) / 1_000_000).put("${name}_worst_mbps", all.min() / 1_000_000)
    }

    private fun middle(all: List<Long>) = all.sorted()[all.size / 2]

    companion object {
        private const val SMALL = 300_000 // lo que cabe de golpe en la memoria del móvil no mide nada
        private const val ENOUGH = 8
    }
}
