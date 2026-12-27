package tv.aliosa

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.view.View

/** Base de todas las pantallas: aplica el tamaño de letra elegido en AJUSTES. */
abstract class Screen : Activity() {

    private var bigText = false // con la que se hizo esta pantalla

    /** Si se ha cambiado la letra en AJUSTES, las pantallas que quedaron detrás se rehacen. */
    override fun onRestart() {
        super.onRestart()
        if (bigText != Prefs.bigText) recreate()
    }

    override fun attachBaseContext(base: Context) {
        val config = Configuration(base.resources.configuration)
        bigText = Prefs.bigText
        if (bigText) config.fontScale = BIG
        super.attachBaseContext(base.createConfigurationContext(config))
    }

    /** Pone el foco también cuando la pantalla aún no se ve: hasta entonces Android puede no hacer caso. */
    protected fun focus(view: View) {
        view.requestFocus()
        view.post { view.requestFocus() }
    }

    /** Alto que crece con la letra, para los espacios fijos. */
    protected fun textDp(dp: Int) =
        (dp * resources.displayMetrics.density * maxOf(1f, resources.configuration.fontScale)).toInt()

    private companion object {
        const val BIG = 1.3f
    }
}
