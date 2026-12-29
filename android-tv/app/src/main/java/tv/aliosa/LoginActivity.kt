package tv.aliosa

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Los datos del servidor de casa. */
class LoginActivity : Screen() {
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_login)
        findViewById<EditText>(R.id.server).setText(Prefs.server.ifEmpty { getString(R.string.servidor_inicial) })
        findViewById<EditText>(R.id.user).setText(Prefs.user.ifEmpty { getString(R.string.usuario_inicial) })
        findViewById<Button>(R.id.connect).setOnClickListener { connect() }
        focus(findViewById(if (findViewById<EditText>(R.id.server).text.isEmpty()) R.id.server else R.id.pass))
    }

    private fun connect() {
        val address = findViewById<EditText>(R.id.server).text.toString().trim()
        val user = findViewById<EditText>(R.id.user).text.toString().trim()
        val pass = findViewById<EditText>(R.id.pass).text.toString()
        val status = findViewById<TextView>(R.id.error)
        if (address.isEmpty() || user.isEmpty()) {
            status.text = "Escribe la dirección del servidor y el usuario."
            return
        }
        if (job?.isActive == true) return
        status.text = "Conectando…"
        job = CoroutineScope(Dispatchers.Main).launch {
            try {
                Jellyfin.login(address, user, pass)
                Reports.connect()
                startActivity(Intent(this@LoginActivity, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status.text = if (e.message?.contains("401") == true) "Usuario o contraseña incorrectos."
                else "No se pudo conectar con ${Jellyfin.normalize(address)}. Revisa que el PC esté encendido, " +
                    "${Phone.text("en la misma red", "que estés en su wifi o con Tailscale activado")}, y que la dirección sea correcta. (${e.message})"
            }
        }
    }

    override fun onDestroy() {
        job?.cancel()
        super.onDestroy()
    }
}
