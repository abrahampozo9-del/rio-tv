package tv.aliosa

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * «Voces claras»: el sonido de cine, juntado para los dos altavoces de la tele con las voces por delante y sin
 * tanta diferencia entre lo flojo y lo fuerte. Al cambiarlo hay que volver a preparar la película.
 */
class Voices {
    @Volatile var on = false

    val processor: AudioProcessor = object : BaseAudioProcessor() {
        private var mix: VoiceMix? = null

        override fun onConfigure(format: AudioFormat): AudioFormat =
            if (!on || format.encoding != C.ENCODING_PCM_16BIT || format.channelCount !in 1..8) AudioFormat.NOT_SET
            else AudioFormat(format.sampleRate, 2, C.ENCODING_PCM_16BIT)

        override fun queueInput(input: ByteBuffer) {
            val mix = mix ?: return
            val out = replaceOutputBuffer(input.remaining() / inputAudioFormat.bytesPerFrame * 4)
            while (input.hasRemaining()) {
                mix.next { input.short.toInt() }
                out.putShort(mix.left).putShort(mix.right)
            }
            out.flip()
        }

        override fun onFlush() {
            mix = if (isActive) VoiceMix(inputAudioFormat.channelCount, inputAudioFormat.sampleRate) else null
        }

        override fun onReset() {
            mix = null
        }
    }

    /** Mientras están puestas, el Dolby y el DTS no pueden ir tal cual a la tele: ahí ya no se puede tocar nada. */
    fun wrap(sink: AudioSink): AudioSink = object : ForwardingAudioSink(sink) {
        private fun blocked(format: Format) = on && format.sampleMimeType != MimeTypes.AUDIO_RAW
        override fun supportsFormat(format: Format) = !blocked(format) && super.supportsFormat(format)
        override fun getFormatSupport(format: Format) =
            if (blocked(format)) AudioSink.SINK_FORMAT_UNSUPPORTED else super.getFormatSupport(format)
    }

    companion object {
        /** Si este aparato sabe abrir ese sonido por sí mismo; si no, lo tiene que convertir el PC. */
        fun canOpen(format: Format): Boolean = try {
            MediaCodecUtil.getDecoderInfosSoftMatch(MediaCodecSelector.DEFAULT, format, false, false)
                .any { it.isFormatSupported(format) }
        } catch (_: MediaCodecUtil.DecoderQueryException) {
            false
        }
    }
}

/** La mezcla, muestra a muestra. Los números están ajustados midiendo una película real de 5.1. */
class VoiceMix(private val channels: Int, rate: Int) {
    var left: Short = 0
        private set
    var right: Short = 0
        private set

    // Orden de Android: izquierda, derecha, centro, graves y los de detrás
    private val hasCentre = channels == 3 || channels >= 5
    private val firstBack = when (channels) { 4 -> 2; 5 -> 3; else -> 4 }
    private val backs = if (channels >= 7) BACK * 0.7f else BACK
    private val frame = FloatArray(channels)

    private val block = max(1, rate / 200) // 5 ms
    private val attack = 1 - exp(-0.005 / 0.010)
    private val release = 1 - exp(-0.005 / 0.250)
    private val recover = 1f / (rate * 0.1f)
    private var count = 0
    private var sum = 0.0
    private var energy = 1e-5 // de partida, el nivel de una voz: así no empieza de golpe
    private var gain = gainFor(energy)
    private var step = 0f
    private var limit = 1f

    fun next(read: () -> Int) {
        for (i in 0 until channels) frame[i] = read() / 32768f
        gain += step
        val rest = min(gain, 1f) // el ambiente se puede bajar con los golpes, pero nunca se sube
        var l: Float
        var r: Float
        val loud: Float
        when {
            channels == 1 -> { l = frame[0] * gain; r = l; loud = frame[0] * frame[0] }
            channels == 2 -> {
                // En estéreo las voces son lo que suena igual a los dos lados
                val mid = (frame[0] + frame[1]) / 2
                val side = (frame[0] - frame[1]) / 2 * SIDE
                l = (mid + side) * gain
                r = (mid - side) * gain
                loud = mid * mid + side * side
            }
            else -> {
                val centre = if (hasCentre) frame[2] else 0f
                // Sin canal de voces, van con lo de delante
                val front = if (hasCentre) FRONT else 1f
                l = front * frame[0]
                r = front * frame[1]
                var i = firstBack
                while (i + 1 < channels) {
                    l += backs * frame[i]
                    r += backs * frame[i + 1]
                    i += 2
                }
                loud = ((l + centre) * (l + centre) + (r + centre) * (r + centre)) / 2
                val sides = if (hasCentre) rest else gain
                l = centre * gain + l * sides
                r = centre * gain + r * sides
            }
        }
        sum += loud
        // Tope para que un golpe repentino no rompa el sonido
        limit += (1 - limit) * recover
        val peak = max(abs(l), abs(r))
        if (peak * limit > CEILING) limit = CEILING / peak
        left = (l * limit * 32767f).toInt().toShort()
        right = (r * limit * 32767f).toInt().toShort()
        if (++count == block) {
            val now = sum / block
            energy += (now - energy) * if (now > energy) attack else release
            step = (gainFor(energy) - gain) / block
            count = 0
            sum = 0.0
        }
    }

    private fun gainFor(energy: Double): Float {
        val level = 10 * log10(energy + 1e-10)
        val db = MAKE_UP - max(0.0, level - THRESHOLD) * (1 - 1 / RATIO) - max(0.0, NOISE - level) * 0.5
        return 10.0.pow(db / 20).toFloat()
    }

    private companion object {
        const val FRONT = 0.2f
        const val BACK = 0.12f
        const val SIDE = 0.35f
        const val THRESHOLD = -36.0
        const val RATIO = 3.0
        const val MAKE_UP = 10.0
        const val NOISE = -55.0 // más flojo que esto es ruido de fondo: no se sube
        const val CEILING = 0.89f
    }
}
