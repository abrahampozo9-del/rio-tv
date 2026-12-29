package tv.aliosa

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast

/** En el móvil, al abrir RIO TV: que hay versión nueva o qué trae la que se acaba de instalar. */
object News {
    private var offered = false // una vez por apertura de la app
    private var installing = false // ha ido a dar el permiso para instalar

    /** Devuelve lo que enseña, para poder cerrarlo si se cierra la pantalla. */
    fun show(screen: Activity): AlertDialog? {
        if (!Phone.on || Cast.active) return null
        if (installing) {
            installing = false
            if (Updater.allowed) install(screen)
            return null
        }
        Updater.justInstalled()?.let { (name, news) ->
            return dialog(screen, "RIO TV se ha actualizado", "Ya tienes la versión $name.${line(news)}", "Vale")
        }
        if (offered) return null
        Updater.waiting()?.let { (name, news) ->
            offered = true
            return dialog(screen, "Hay una versión nueva", "Es la $name.${line(news)}\n\nTarda unos segundos y no se pierde nada.", "Actualizar", "Luego") {
                if (Updater.allowed) install(screen) else {
                    installing = true
                    permission(screen)
                }
            }
        }
        if (!Updater.allowed && !Updater.askedPermission && (Prefs.loggedIn || Prefs.onlyTv)) {
            Updater.askedPermission = true
            return dialog(screen, "Que RIO TV se actualice sola", "Android pide un permiso, solo esta vez. Activa el interruptor de RIO TV en la " +
                "pantalla que se abre y vuelve atrás.", "Dar permiso", "Ahora no") { permission(screen) }
        }
        return null
    }

    private fun line(news: String) = if (news.isEmpty()) "" else "\n\n$news"

    private fun install(screen: Activity) {
        Toast.makeText(screen, "Instalando la versión nueva. RIO TV se cerrará; ábrela otra vez.", Toast.LENGTH_LONG).show()
        Updater.background { Updater.installReady(asked = true) }
    }

    private fun permission(screen: Activity) {
        try {
            screen.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${screen.packageName}")))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(screen, "Está en los Ajustes del móvil → Aplicaciones → Instalar aplicaciones desconocidas", Toast.LENGTH_LONG).show()
        }
    }

    private fun dialog(screen: Activity, title: String, text: String, yes: String, no: String? = null, onYes: () -> Unit = {}) =
        AlertDialog.Builder(screen).setTitle(title).setMessage(text).setPositiveButton(yes) { _, _ -> onYes() }
            .apply { if (no != null) setNegativeButton(no, null) }.show()
}
