package tv.aliosa

import android.app.ActivityManager
import android.content.Context
import androidx.media3.common.C
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy

/**
 * El colchón de las películas: se guarda por adelantado todo lo que quepa en memoria, para que un corte del
 * wifi no se note. No va al almacenamiento porque una película 4K escribe decenas de gigas y lo desgasta.
 */
class Cushion private constructor(private val memory: DefaultAllocator, private val bytes: Int) : DefaultLoadControl(
    memory,
    // Mínimo y máximo iguales: así se va rellenando siempre, en vez de esperar a que casi se vacíe
    LONGEST_MS, LONGEST_MS, DEFAULT_BUFFER_FOR_PLAYBACK_MS, DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
    bytes, false, 0, false
) {
    constructor(bytes: Int = size()) : this(DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE), bytes)

    /** Mientras solo se está mirando la carátula, se guarda menos. */
    @Volatile var limit = Int.MAX_VALUE

    override fun shouldContinueLoading(parameters: LoadControl.Parameters) =
        memory.totalBytesAllocated < limit && super.shouldContinueLoading(parameters)

    private var stalls = 0
    private var waiting = false

    /** Si el wifi va justo, cada parón espera más que el anterior: mejor uno largo que muchos seguidos. */
    override fun shouldStartPlayback(parameters: LoadControl.Parameters): Boolean {
        if (parameters.rebuffering && !waiting) {
            waiting = true
            stalls++
        }
        if (!super.shouldStartPlayback(parameters)) return false
        val enough = !parameters.rebuffering || memory.totalBytesAllocated >= bytes ||
            parameters.bufferedDurationUs >= resumeAfterMs(stalls) * 1000
        if (enough) waiting = false
        return enough
    }

    companion object {
        private const val LONGEST_MS = 10 * 60_000
        private const val MB = 1024L * 1024

        fun resumeAfterMs(stalls: Int): Long = (5000L shl (stalls - 1).coerceIn(0, 3)).coerceAtMost(30_000)

        private fun size(): Int {
            val now = ActivityManager.MemoryInfo()
            App.ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(now)
            return size(Runtime.getRuntime().maxMemory(), now.availMem - now.threshold)
        }

        /** La mitad de lo que Android deja a la app, sin quitarle al aparato más de la mitad de lo que tiene libre. */
        fun size(heap: Long, free: Long): Int =
            minOf(heap / 2, maxOf(free / 2, 48 * MB), 320 * MB).toInt()
    }
}

/** Con la película ya empezada, un corte se reintenta un par de minutos mientras se tira del colchón. */
class Patient(private val started: () -> Boolean) : DefaultLoadErrorHandlingPolicy() {
    override fun getMinimumLoadableRetryCount(dataType: Int) =
        if (started()) RETRIES else super.getMinimumLoadableRetryCount(dataType)

    override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val refused = (info.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode in 400..499
        if (refused) return C.TIME_UNSET // el PC contesta que no: insistir no sirve
        return super.getRetryDelayMsFor(info).let { if (it == C.TIME_UNSET) it else it.coerceAtMost(3000) }
    }

    private companion object {
        const val RETRIES = 40
    }
}
