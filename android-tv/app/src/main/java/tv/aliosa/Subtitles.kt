package tv.aliosa

import androidx.media3.common.C
import androidx.media3.common.Format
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
            (0 until group.length).filter { group.isTrackSupported(it) }.map { group to it }
        }
        val names = names(all.map { (group, track) ->
            val format = group.getTrackFormat(track)
            Kind(language(format), format.label, format.selectionFlags and C.SELECTION_FLAG_FORCED != 0,
                format.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0)
        })
        return order(names).take(MAX).map { Option(names[it], all[it].first, all[it].second) }
    }

    /** Lo que dice el archivo de una pista. */
    class Kind(val language: String, val label: String?, val forced: Boolean, val default: Boolean)

    /** Un nombre distinto para cada pista: si hay dos en español, tienen que poder elegirse las dos. */
    fun names(all: List<Kind>): List<String> {
        val seen = mutableMapOf<String, Int>()
        return all.map { kind ->
            val same = all.filter { it.language == kind.language }
            val marked = same.any { it.signsOnly() }
            // Sin marcar ninguna, la que saldría sola habiendo otra igual suele ser la de los carteles
            val signs = if (marked) kind.signsOnly() else same.size > 1 && kind.default && same.count { it.default } == 1
            val name = kind.language + if (signs) FORCED else ""
            val times = (seen[name] ?: 0) + 1
            seen[name] = times
            if (times == 1) name else "$name $times"
        }
    }

    /** En qué orden se ofrecen. Los forzados solo traducen algún cartel: van después de los completos. */
    fun order(names: List<String>): List<Int> {
        val known = listOf(SPANISH, ENGLISH).flatMap { lang ->
            names.indices.filter { names[it].startsWith(lang) }.sortedBy { FORCED in names[it] }
        }
        return known.ifEmpty { names.indices.toList() }
    }

    private fun Kind.signsOnly() = forced || label?.contains(SIGNS) == true

    fun turnOff(player: Player) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
    }

    fun turnOn(player: Player, option: Option) {
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(option.group.mediaTrackGroup, option.track)).build()
    }

    private fun language(format: Format): String {
        val spanish = Locale("es")
        val language = format.language?.takeIf { it != C.LANGUAGE_UNDETERMINED }
            ?.let { Locale.forLanguageTag(it).getDisplayLanguage(spanish) }?.takeIf { it.isNotEmpty() }
            ?: format.label ?: "sí"
        return language.lowercase(spanish)
    }

    private val SIGNS = Regex("forzad|forced|cartel", RegexOption.IGNORE_CASE)
    private const val MAX = 6
    private const val SPANISH = "español"
    private const val ENGLISH = "inglés"
    private const val FORCED = " (solo carteles)"
}
