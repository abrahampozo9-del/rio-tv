package tv.aliosa

import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.Util
import androidx.media3.decoder.CryptoConfig
import androidx.media3.decoder.DecoderException
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.SimpleDecoder
import androidx.media3.decoder.SimpleDecoderOutputBuffer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DecoderAudioRenderer
import java.io.InputStream
import java.nio.ByteOrder
import javazoom.jl.decoder.Bitstream
import javazoom.jl.decoder.Decoder
import javazoom.jl.decoder.SampleBuffer

/** El sonido de la TDT (MPEG capa 2), que usa Telecinco: el Chromecast no trae con qué leerlo. */
class Mp2Renderer(handler: Handler, listener: AudioRendererEventListener, sink: AudioSink) :
    DecoderAudioRenderer<Mp2Decoder>(handler, listener, sink) {

    override fun getName() = "Mp2Renderer"

    override fun supportsFormatInternal(format: Format): Int = when {
        !MimeTypes.isAudio(format.sampleMimeType) -> C.FORMAT_UNSUPPORTED_TYPE
        format.sampleMimeType != MimeTypes.AUDIO_MPEG_L2 -> C.FORMAT_UNSUPPORTED_SUBTYPE
        !sinkSupportsFormat(pcm(format.channelCount, format.sampleRate)) -> C.FORMAT_UNSUPPORTED_SUBTYPE
        else -> C.FORMAT_HANDLED
    }

    override fun createDecoder(format: Format, cryptoConfig: CryptoConfig?) = Mp2Decoder()

    override fun getOutputFormat(decoder: Mp2Decoder) = pcm(decoder.channels, decoder.sampleRate)

    private fun pcm(channels: Int, rate: Int) = Util.getPcmFormat(C.ENCODING_PCM_16BIT, channels, rate)
}

class Mp2Exception(message: String, cause: Throwable?) : DecoderException(message, cause)

@Suppress("UNCHECKED_CAST") // SimpleDecoder rellena él las dos listas
class Mp2Decoder : SimpleDecoder<DecoderInputBuffer, SimpleDecoderOutputBuffer, Mp2Exception>(
    arrayOfNulls<DecoderInputBuffer>(8) as Array<DecoderInputBuffer>,
    arrayOfNulls<SimpleDecoderOutputBuffer>(8) as Array<SimpleDecoderOutputBuffer>
) {
    @Volatile var channels = 2
        private set
    @Volatile var sampleRate = 48_000
        private set

    private val frame = Frame()
    private var bitstream = Bitstream(frame)
    private var decoder = Decoder()

    init {
        setInitialInputBufferSize(MAX_FRAME_BYTES)
    }

    override fun getName() = "Mp2Decoder"

    override fun createInputBuffer() = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)

    override fun createOutputBuffer() = SimpleDecoderOutputBuffer(::releaseOutputBuffer)

    override fun createUnexpectedDecodeException(error: Throwable) = Mp2Exception("Sonido MP2 ilegible", error)

    override fun decode(input: DecoderInputBuffer, output: SimpleDecoderOutputBuffer, reset: Boolean): Mp2Exception? {
        if (reset) restart()
        val data = input.data!!
        frame.set(ByteArray(data.remaining()).also { data.get(it) })
        val pcm = try {
            bitstream.readFrame()?.let { header ->
                sampleRate = header.frequency()
                decoder.decodeFrame(header, bitstream) as SampleBuffer
            }
        } catch (_: Exception) {
            null
        }
        if (pcm == null) {
            // Un trozo estropeado de la emisión no debe cortar el canal: se salta
            restart()
            output.shouldBeSkipped = true
            return null
        }
        channels = pcm.channelCount
        val out = output.init(input.timeUs, pcm.bufferLength * 2).order(ByteOrder.nativeOrder())
        out.asShortBuffer().put(pcm.buffer, 0, pcm.bufferLength)
        out.position(0).limit(pcm.bufferLength * 2)
        bitstream.closeFrame()
        return null
    }

    private fun restart() {
        frame.set(ByteArray(0))
        bitstream = Bitstream(frame)
        decoder = Decoder()
    }

    /** JLayer lee de un flujo continuo; aquí el sonido llega trama a trama. */
    private class Frame : InputStream() {
        private var data = ByteArray(0)
        private var at = 0

        fun set(bytes: ByteArray) {
            data = bytes
            at = 0
        }

        override fun read(): Int = if (at < data.size) data[at++].toInt() and 0xff else -1

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (at >= data.size) return -1
            val n = minOf(len, data.size - at)
            data.copyInto(b, off, at, at + n)
            at += n
            return n
        }
    }

    private companion object {
        const val MAX_FRAME_BYTES = 4096
    }
}
