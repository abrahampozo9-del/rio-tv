package tv.aliosa

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Util
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.hls.playlist.DefaultHlsPlaylistParserFactory
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParserFactory
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.ParsingLoadable
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import java.io.InputStream

/**
 * Telecinco emite como la TDT: sin las marcas (IDR) que Media3 espera para empezar a pintar, y con una
 * lista que no menciona el sonido. Con lo de fábrica se queda en negro y mudo.
 */
class LiveSources(
    dataSource: DataSource.Factory,
    private val others: DefaultMediaSourceFactory = DefaultMediaSourceFactory(dataSource)
) : MediaSource.Factory by others {

    private val hls = HlsMediaSource.Factory(dataSource)
        .setExtractorFactory(DefaultHlsExtractorFactory(DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES, true))
        .setPlaylistParserFactory(HonestPlaylists)

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val c = mediaItem.localConfiguration ?: return others.createMediaSource(mediaItem)
        val type = Util.inferContentTypeForUriAndMimeType(c.uri, c.mimeType)
        return (if (type == C.CONTENT_TYPE_HLS) hls else others).createMediaSource(mediaItem)
    }

    /** Si la lista solo nombra el vídeo, se borra ese dato: así Media3 mira qué pistas trae de verdad. */
    object HonestPlaylists : HlsPlaylistParserFactory {
        private val default = DefaultHlsPlaylistParserFactory()
        private val codecs = Regex(",?CODECS=\"([^\"]*)\"")
        private val video = Regex("(avc|hvc|hev)[^,]*")

        override fun createPlaylistParser() = honest(default.createPlaylistParser())

        override fun createPlaylistParser(main: HlsMultivariantPlaylist, previous: HlsMediaPlaylist?) =
            honest(default.createPlaylistParser(main, previous))

        private fun honest(parser: ParsingLoadable.Parser<HlsPlaylist>) =
            ParsingLoadable.Parser<HlsPlaylist> { uri: Uri, input: InputStream ->
                parser.parse(uri, fix(input.readBytes().decodeToString()).byteInputStream())
            }

        fun fix(playlist: String): String {
            if (!playlist.contains("#EXT-X-STREAM-INF")) return playlist
            return playlist.lineSequence().joinToString("\n") { line ->
                val listed = codecs.find(line)
                if (listed != null && line.startsWith("#EXT-X-STREAM-INF") && !line.contains("AUDIO=") &&
                    video.matches(listed.groupValues[1])
                ) line.removeRange(listed.range).replace("INF:,", "INF:") else line
            }
        }
    }
}
