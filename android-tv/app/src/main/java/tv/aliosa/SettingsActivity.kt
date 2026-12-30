package tv.aliosa

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * AJUSTES. La primera vez, cuando aún no se sabe de dónde salen las películas, es la bienvenida
 * y solo enseña lo que hace falta para empezar.
 */
class SettingsActivity : Screen() {

    /** Una fila: qué es, cómo está y, a la izquierda, para qué sirve. */
    private class Option(val view: View) {
        val value: TextView = view.findViewById(R.id.value)
    }

    private val welcome by lazy { !Prefs.loggedIn && !Prefs.disk && !Prefs.onlyTv }
    private val list: ViewGroup get() = findViewById(R.id.options)
    private lateinit var server: Option
    private lateinit var disk: Option
    private var share: Option? = null
    private var update: Option? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<TextView>(R.id.title).text = if (welcome) "Te damos la bienvenida" else "Ajustes"
        server = option(
            if (welcome) "Un PC con Jellyfin" else "Servidor de casa", R.drawable.ic_servidor,
            "El PC donde tienes tus películas y series, con el programa Jellyfin. RIO TV recuerda por dónde ibas en cada una."
        ) { startActivity(Intent(this, if (Tunnel.on) AccessActivity::class.java else LoginActivity::class.java)) }
        disk = option(
            Phone.text("Disco USB", "Películas de este móvil"), R.drawable.ic_usb,
            Phone.text("Las películas de un disco enchufado a este aparato, sin PC ni servidor. Tiene que estar en formato exFAT.",
                "Las que tengas descargadas salen en CINE SERIES y se ven sin internet. Los vídeos de la cámara y de WhatsApp, no.")
        ) { changeDisk() }
        if (welcome) {
            option("Ahora no", R.drawable.ic_tv, "Puedes ver la tele y añadir las películas más tarde, en «Ajustes».") {
                Prefs.onlyTv = true
                home()
            }.value.text = "Solo quiero ver la tele"
        } else {
            option("Tamaño de letra", R.drawable.ic_letra, "Agranda los textos de todas las pantallas.") {
                Prefs.bigText = !Prefs.bigText
                focusOn = TEXT
                recreate()
            }.value.text = if (Prefs.bigText) "Grande" else "Normal"
            update = option(
                "Versión ${Updater.installedName}", R.drawable.ic_version,
                "RIO TV busca sola las versiones nuevas y las instala cuando nadie la está usando."
            ) { update() }
            share = option(
                "Compartir datos técnicos", R.drawable.ic_datos,
                "Ayuda a mejorar RIO TV. Se manda cifrado al PC de casa, y nunca qué ves ni tus cuentas."
            ) { Reports.ask(this) { showShare() } }
        }
        // A quien ya usaba la app no se le pregunta si quiere compartir datos: lo tiene aquí abajo
        if (welcome) Prefs.askShare = true
        // Al cambiar la letra, el foco se queda en su sitio para poder volver atrás
        if (Phone.on) findViewById<TextView>(R.id.help).run {
            text = "Elige de dónde salen tus películas."
            visibility = if (welcome) View.VISIBLE else View.GONE
        }
        focus(list.getChildAt(focusOn))
        focusOn = 0
    }

    override fun onResume() {
        super.onResume()
        server.value.text = when {
            Prefs.loggedIn -> "Conectado como ${Prefs.user}"
            welcome -> "Tus películas, por el wifi de casa"
            else -> "Sin conectar"
        }
        update?.value?.text = if (Updater.allowed) "Buscar actualización" else "Permitir que se actualice sola"
        showDisk()
        showShare()
    }

    private fun option(name: String, icon: Int, help: String, onClick: () -> Unit): Option {
        val view = layoutInflater.inflate(R.layout.item_setting, list, false)
        view.findViewById<TextView>(R.id.name).text = name
        view.findViewById<ImageView>(R.id.icon).setImageResource(icon)
        view.findViewById<TextView>(R.id.about)?.text = help // en el móvil no hay foco: se lee en la propia fila
        view.setOnClickListener { onClick() }
        view.setOnFocusChangeListener { _, focused ->
            if (focused) findViewById<TextView>(R.id.help).text =
                if (welcome) "Elige de dónde salen tus películas.\n\n$help" else help
        }
        list.addView(view)
        return Option(view)
    }

    private fun showShare() {
        val row = share ?: return
        row.view.visibility = if (Reports.available) View.VISIBLE else View.GONE
        row.value.text = if (Prefs.share) "Sí" else "No"
    }

    private fun showDisk(problem: String? = if (Prefs.disk && !Disk.allowed) Disk.explain() else null) {
        disk.value.text = problem ?: when {
            Prefs.disk -> "Activado"
            welcome -> Phone.text("Enchufado a este aparato", "Las que tengas descargadas")
            else -> "No"
        }
    }

    private fun changeDisk() {
        when {
            !Disk.allowed -> requestPermissions(arrayOf(Disk.permission), DISK)
            Prefs.disk -> {
                Prefs.disk = false
                showDisk()
            }
            else -> useDisk()
        }
    }

    private fun useDisk() {
        Prefs.disk = true
        showDisk()
        if (welcome) home() // ya hay algo que ver
    }

    private fun home() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != DISK || grantResults.isEmpty()) return
        if (Disk.allowed) useDisk()
        else showDisk("Sin permiso no se ${Phone.text("puede leer el disco", "pueden ver esos vídeos")}. Si no vuelve a preguntar: Ajustes ${Phone.text("de la tele", "del móvil")} → Aplicaciones → RIO TV → Permisos.")
    }

    private fun update() {
        val status = update?.value ?: return
        if (!Updater.allowed) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
            } catch (_: ActivityNotFoundException) {
                status.text = Phone.text(
                    "Actívalo en Ajustes de la tele → Privacidad → Seguridad y restricciones → Fuentes desconocidas",
                    "Actívalo en los Ajustes del móvil → Aplicaciones → Instalar aplicaciones desconocidas"
                )
            }
            return
        }
        status.text = "Buscando…"
        CoroutineScope(Dispatchers.Main).launch {
            status.text = try {
                val release = withContext(Dispatchers.IO) { Updater.download() }
                if (release == null) {
                    "Ya tienes la última"
                } else {
                    status.text = "Instalando la ${release.name}. RIO TV se cerrará; ábrela otra vez."
                    if (withContext(Dispatchers.IO) { Updater.installReady(asked = true) }) status.text
                    else "No se pudo instalar. Prueba más tarde."
                }
            } catch (e: Exception) {
                if (Phone.on && e.message == "HTTP 404") "Ya tienes la última" // aún no se ha publicado ninguna de móvil
                else "No se pudo buscar. Prueba más tarde."
            }
        }
    }

    private companion object {
        const val DISK = 1
        const val TEXT = 2 // la fila de la letra
        var focusOn = 0
    }
}
