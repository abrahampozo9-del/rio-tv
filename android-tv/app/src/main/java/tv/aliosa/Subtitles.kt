package tv.aliosa

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import java.util.Locale

/** Los subtítulos de una película. Muchos archivos los traen marcados para salir solos: aquí, solo si se piden. */
object Subtitles {
    class Option(val name: String, val group: Tracks.Group, val track: Int) {
        val isOn get() = group.isTrackSelected(track)
    }

    /** Español e inglés; si no hay ninguno de los dos, los primeros que traiga. */
    fun options(tracks: Tracks): List<Option> {
        val all = tracks.groups.filter { it.type == C.TRACK_TYPE_TEXT }.flatMap { group ->
            (0 until group.length).filter { group.isTrackSupported(it) }.map { Option(name(group, it), group, it) }
        }
        val known = listOf(SPANISH, ENGLISH).flatMap { lang ->
            // Los forzados solo traducen algún cartel: van después de los completos
            all.filter { it.name.startsWith(lang) }.sortedBy { it.name.endsWith(FORCED) }
        }
        return known.ifEmpty { all }.distinctBy { it.name }.take(4)
    }

    fun turnOff(player: Player) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
    }

    fun turnOn(player: Player, option: Option) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(option.group.mediaTrackGroup, option.track)).build()
    }

    private fun name(group: Tracks.Group, track: Int): String {
        val format = group.getTrackFormat(track)
        val spanish = Locale("es")
        val language = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }
            ?.let { Locale.forLanguageTag(it).getDisplayLanguage(spanish) }?.takeIf { it.isNotEmpty() }
            ?: format.label ?: "sí"
        val forced = format.selectionFlags and C.SELECTION_FLAG_FORCED != 0
        return language.lowercase(spanish) + if (forced) FORCED else ""
    }

    private const val SPANISH = "español"
    private const val ENGLISH = "inglés"
    private const val FORCED = " (solo carteles)"
}
