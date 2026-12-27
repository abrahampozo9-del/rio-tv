package tv.aliosa

import org.json.JSONObject

/** Mide cómo va lo que se está viendo: lo que tarda en empezar, los parones y las señales que fallan. */
class Watch {
    private var waitingSince = -1L // esperando a que empiece
    private var stalledSince = -1L
    private var playingSince = -1L
    private var starts = 0
    private var startMs = 0L
    private var slowestMs = 0L
    var stalls = 0
        private set
    var stalledMs = 0L
        private set
    private var playedMs = 0L
    var failures = 0
    var dropped = 0 // fotogramas que no dio tiempo a enseñar

    /** Lo que tardó en empezar lo último que se puso. */
    var lastStartMs = 0L
        private set

    fun open(now: Long) {
        pause(now)
        waitingSince = now
    }

    /** Ya hay algo en pantalla: es lo que nota quien mira, y no cuándo está cargado. */
    fun shown(now: Long) {
        if (waitingSince < 0) return
        lastStartMs = now - waitingSince
        starts++
        startMs += lastStartMs
        slowestMs = maxOf(slowestMs, lastStartMs)
        waitingSince = -1
    }

    /** Ha acabado de cargar tras un corte. */
    fun ready(now: Long) {
        if (stalledSince >= 0) stalledMs += now - stalledSince
        stalledSince = -1
    }

    /** Se para a cargar. `asked`: porque se ha avanzado, que no es un corte. */
    fun buffering(now: Long, asked: Boolean = false) {
        if (waitingSince >= 0 || stalledSince >= 0 || asked) return
        stalls++
        stalledSince = now
    }

    fun play(now: Long) {
        if (playingSince < 0) playingSince = now
    }

    fun pause(now: Long) {
        if (playingSince >= 0) playedMs += now - playingSince
        if (stalledSince >= 0) stalledMs += now - stalledSince
        playingSince = -1
        stalledSince = -1
    }

    val any get() = starts > 0 || failures > 0

    fun toJson(): JSONObject = JSONObject().put("minutes", playedMs / 60_000).put("starts", starts)
        .put("start_ms", if (starts == 0) 0 else startMs / starts).put("slowest_ms", slowestMs)
        .put("stalls", stalls).put("stalled_s", stalledMs / 1000).put("failures", failures).put("dropped", dropped)
}
