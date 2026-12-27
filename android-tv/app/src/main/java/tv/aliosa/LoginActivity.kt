package tv.aliosa

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LoginActivity : Screen() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)
        val server = findViewById<EditText>(R.id.server)
        val user = findViewById<EditText>(R.id.user)
        val pass = findViewById<EditText>(R.id.pass)
        val error = findViewById<TextView>(R.id.error)
        val connect = findViewById<Button>(R.id.connect)
        server.setText(Prefs.server)
        user.setText(Prefs.user)
        connect.setOnClickListener {
            val s = server.text.toString().trim()
            val u = user.text.toString().trim()
            val p = pass.text.toString()
            if (s.isEmpty() || u.isEmpty()) {
                error.text = "Escribe la dirección del servidor y el usuario."
                return@setOnClickListener
            }
            connect.isEnabled = false
            error.text = "Conectando…"
            CoroutineScope(Dispatchers.Main).launch {
                try {
                    Jellyfin.login(s, u, p)
                    startActivity(Intent(this@LoginActivity, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
                    finish()
                } catch (e: Exception) {
                    connect.isEnabled = true
                    error.text = when {
                        e.message?.contains("401") == true ->
                            "Usuario o contraseña incorrectos."
                        else ->
                            "No se pudo conectar con ${Jellyfin.normalize(s)}. Revisa que el PC esté encendido, " +
                                "en la misma red, y que la dirección sea correcta. (${e.message})"
                    }
                }
            }
        }
        findViewById<TextView>(R.id.update).setOnClickListener { update() }
        findViewById<TextView>(R.id.disk).setOnClickListener { disk() }
        // La primera vez, en el botón del disco: el servidor queda justo debajo
        findViewById<View>(if (Prefs.loggedIn) R.id.server else R.id.disk).requestFocus()
    }

    override fun onResume() {
        super.onResume()
        findViewById<TextView>(R.id.update).text = "Versión ${Updater.installedName}  ·  " +
            if (Updater.allowed) "Buscar actualización" else "Permitir que se actualice sola"
        showDisk()
    }

    private fun showDisk(problem: String = if (Prefs.disk && !Disk.allowed) Disk.explain() else "") {
        findViewById<TextView>(R.id.disk).text =
            if (Prefs.disk) "Películas de un disco USB: sí" else "Ver películas de un disco USB (sin servidor)"
        findViewById<TextView>(R.id.diskStatus).apply {
            text = problem
            visibility = if (problem.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun disk() {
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
        // Sin servidor ya hay algo que ver: al inicio
        if (!Prefs.loggedIn) {
            startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
            finish()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != DISK || grantResults.isEmpty()) return
        if (Disk.allowed) useDisk()
        else showDisk("Sin permiso no se puede leer el disco. Si no vuelve a preguntar: Ajustes → Aplicaciones → RIO TV → Permisos.")
    }

    private fun update() {
        val button = findViewById<TextView>(R.id.update)
        if (!Updater.allowed) {
            val app = Uri.parse("package:$packageName")
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, app))
            } catch (_: ActivityNotFoundException) {
                button.text = "Actívalo en Ajustes → Privacidad → Seguridad y restricciones → Fuentes desconocidas"
            }
            return
        }
        button.text = "Buscando…"
        CoroutineScope(Dispatchers.Main).launch {
            button.text = try {
                val release = withContext(Dispatchers.IO) { Updater.download() }
                if (release == null) {
                    "Versión ${Updater.installedName}  ·  Ya es la última"
                } else {
                    button.text = "Instalando la ${release.name}. RIO TV se cerrará; ábrela otra vez."
                    withContext(Dispatchers.IO) { Updater.installReady(asked = true) }
                    button.text
                }
            } catch (_: Exception) {
                "No se pudo buscar. Prueba más tarde."
            }
        }
    }

    private companion object {
        const val DISK = 1
    }
}
