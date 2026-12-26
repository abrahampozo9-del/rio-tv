package tv.aliosa

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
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
        server.requestFocus()
    }

    override fun onResume() {
        super.onResume()
        findViewById<TextView>(R.id.update).text = "Versión ${Updater.installedName}  ·  " +
            if (Updater.allowed) "Buscar actualización" else "Permitir que se actualice sola"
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
}
