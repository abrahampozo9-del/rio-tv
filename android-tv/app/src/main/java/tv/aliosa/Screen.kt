package tv.aliosa

import android.app.Activity
import android.content.Context
import android.content.res.Configuration

/** Base de todas las pantallas: aplica el tamaño de letra elegido en el inicio. */
abstract class Screen : Activity() {

    override fun attachBaseContext(base: Context) {
        val config = Configuration(base.resources.configuration)
        if (Prefs.bigText) config.fontScale = BIG
        super.attachBaseContext(base.createConfigurationContext(config))
    }

    /** Alto que crece con la letra, para los espacios fijos. */
    protected fun textDp(dp: Int) =
        (dp * resources.displayMetrics.density * maxOf(1f, resources.configuration.fontScale)).toInt()

    private companion object {
        const val BIG = 1.3f
    }
}
