package tv.aliosa

/** Decide qué canal toca en Directo, también cuando la señal falla. */
class LiveZapper(private val streams: List<Int>, start: Int) {

    private val size = streams.size

    /** Qué hacer cuando falla el canal actual. */
    enum class Next {
        RETRY, // se estaba viendo bien: insistir en el mismo
        SPARE, // probar otra señal del mismo canal
        SKIP,  // no emite: pasar al siguiente
        WAIT   // han fallado muchos seguidos: volver al primero y esperar
    }

    var index = wrap(start)
        private set
    /** Cuál de las señales del canal se usa. Se recuerda la última que funcionó. */
    var stream = 0
        private set
    private val good = mutableMapOf<Int, Int>()
    private var tried = 1
    private var step = 1
    private var failures = 0
    private var firstFailed = 0
    private var workingSince = -1L // -1: este canal aún no se ha visto
    private var retries = 0

    /** Cambio de canal con el mando. */
    fun zap(direction: Int) {
        step = direction
        failures = 0
        move()
    }

    /** Salto automático, en el mismo sentido en que se iba. */
    fun skip() = move()

    /** `remember`: la próxima vez se empieza por esta señal. La página oficial no: antes van siempre las señales. */
    fun working(now: Long, remember: Boolean = true) {
        failures = 0
        tried = 1
        if (remember) good[index] = stream
        if (workingSince < 0) workingSince = now
    }

    fun failed(now: Long): Next {
        if (workingSince >= 0) {
            // Un corte después de un buen rato no cuenta como los de antes
            if (now - workingSince > STABLE_MS) retries = 0
            workingSince = now
            if (retries++ < MAX_RETRIES) return Next.RETRY
        }
        if (tried < streams[index]) {
            tried++
            stream = (stream + 1) % streams[index]
            workingSince = -1
            retries = 0
            return Next.SPARE
        }
        if (failures == 0) firstFailed = index
        failures++
        if (failures < minOf(MAX_FAILURES, size)) return Next.SKIP
        failures = 0
        tune(firstFailed)
        return Next.WAIT
    }

    /** ¿Queda otra señal por probar si esta no responde? */
    val hasSpare get() = tried < streams[index]

    private fun move() = tune(wrap(index + step))

    private fun tune(channel: Int) {
        index = channel
        stream = good[channel] ?: 0
        tried = 1
        workingSince = -1
        retries = 0
    }

    private fun wrap(i: Int) = ((i % size) + size) % size

    private companion object {
        const val MAX_FAILURES = 6
        const val MAX_RETRIES = 3
        const val STABLE_MS = 60_000L
    }
}
