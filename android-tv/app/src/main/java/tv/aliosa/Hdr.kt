package tv.aliosa

import android.content.Context
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.container.NalUnitUtil
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.FormatHolder
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.VideoRendererEventListener

/**
 * Muchos .mkv solo dicen que son HDR dentro del propio vídeo, y Media3 1.4 no lo mira ahí: la tele los
 * recibiría como vídeo normal, con los colores apagados.
 */
class HdrRenderersFactory(context: Context, private val voices: Voices? = null) : DefaultRenderersFactory(context) {

    /** Lo que se carga antes de verse no debe ocupar el vídeo de la tele. */
    @Volatile var hidden = false

    override fun buildVideoRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean, eventHandler: Handler, eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>
    ) {
        out.add(object : MediaCodecVideoRenderer(
            context, codecAdapterFactory, mediaCodecSelector, allowedVideoJoiningTimeMs, enableDecoderFallback,
            eventHandler, eventListener, MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY
        ) {
            override fun shouldInitCodec(codecInfo: MediaCodecInfo) = !hidden && super.shouldInitCodec(codecInfo)

            override fun onInputFormatChanged(formatHolder: FormatHolder): DecoderReuseEvaluation? {
                formatHolder.format = formatHolder.format?.let { withColor(it) }
                return super.onInputFormatChanged(formatHolder)
            }
        })
    }

    override fun buildAudioSink(
        context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean
    ): AudioSink? = if (voices == null) super.buildAudioSink(context, enableFloatOutput, enableAudioTrackPlaybackParams)
    else voices.wrap(
        DefaultAudioSink.Builder(context).setEnableFloatOutput(enableFloatOutput)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessors(arrayOf(voices.processor)).build()
    )

    override fun buildAudioRenderers(
        context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean, audioSink: AudioSink, eventHandler: Handler,
        eventListener: AudioRendererEventListener, out: ArrayList<Renderer>
    ) {
        super.buildAudioRenderers(
            context, extensionRendererMode, mediaCodecSelector, enableDecoderFallback, audioSink, eventHandler, eventListener, out
        )
        out.add(Mp2Renderer(eventHandler, eventListener, audioSink)) // solo si el aparato no sabe leerlo
    }

    companion object {
        /** El mismo formato, con el color que declara el vídeo HEVC si el archivo no lo dice. */
        fun withColor(format: Format): Format {
            if (format.colorInfo != null || format.sampleMimeType != MimeTypes.VIDEO_H265) return format
            val color = format.initializationData.firstNotNullOfOrNull { hdrColor(it) } ?: return format
            return format.buildUpon().setColorInfo(color).build()
        }

        private fun hdrColor(data: ByteArray): ColorInfo? {
            val flags = BooleanArray(3)
            var start = NalUnitUtil.findNalUnit(data, 0, data.size, flags)
            while (start < data.size) {
                val nal = start + 3
                val next = NalUnitUtil.findNalUnit(data, nal, data.size, flags)
                if (nal < data.size && NalUnitUtil.getH265NalUnitType(data, start) == SPS) {
                    val sps = try {
                        NalUnitUtil.parseH265SpsNalUnit(data, nal, next)
                    } catch (_: RuntimeException) {
                        return null
                    }
                    if (sps.colorTransfer != C.COLOR_TRANSFER_ST2084 && sps.colorTransfer != C.COLOR_TRANSFER_HLG) return null
                    return ColorInfo.Builder().setColorSpace(sps.colorSpace).setColorRange(sps.colorRange)
                        .setColorTransfer(sps.colorTransfer).build()
                }
                start = next
            }
            return null
        }

        private const val SPS = 33
    }
}
