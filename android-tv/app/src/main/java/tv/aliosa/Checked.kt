package tv.aliosa

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * La última revisión de las señales. Solo cambia el orden en que se prueban: primero las que iban y al final
 * las caídas. No quita ninguna, porque las hay que solo se abren desde casa.
 */
class Checked(private val good: Set<String> = emptySet(), private val bad: Set<String> = emptySet()) {

    fun sort(streams: List<Stream>) = streams.sortedBy {
        when (it.url) {
            in good -> 0
            in bad -> 2
            else -> 1
        }
    }

    companion object {
        /** Sin revisión, o si llega mal, las señales se quedan como estaban. */
        fun read(file: File?): Checked = try {
            if (file == null) Checked() else JSONObject(file.readText()).let {
                Checked(urls(it.optJSONArray("bien")), urls(it.optJSONArray("mal")))
            }
        } catch (_: JSONException) {
            Checked()
        }

        private fun urls(list: JSONArray?) = list?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty()
    }
}
