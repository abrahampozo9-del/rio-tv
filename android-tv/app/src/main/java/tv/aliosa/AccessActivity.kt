package tv.aliosa

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Con la conexión privada: la primera vez se le pide permiso al dueño del PC, y luego se entra sin escribir nada. */
class AccessActivity : Screen() {
    private var job: Job? = null
    private var link = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_access)
        findViewById<Button>(R.id.send).setOnClickListener {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(
                Intent.EXTRA_TEXT, "Hola, ¿me das acceso a tus películas en RIO TV? Solo tienes que abrir este enlace y aceptar: $link"
            ), "Mandar el enlace"))
        }
        findViewById<Button>(R.id.later).setOnClickListener {
            Prefs.onlyTv = true
            home()
        }
    }

    override fun onStart() {
        super.onStart()
        job = CoroutineScope(Dispatchers.Main).launch {
            var tries = 0
            while (true) {
                val state = withContext(Dispatchers.IO) { Tunnel.state() }
                when {
                    state.ready -> {
                        show("Entrando…", "Ya hay conexión con el PC de las películas.")
                        try {
                            Jellyfin.login(Tunnel.address, Prefs.privateUser, "")
                            Prefs.onlyTv = false
                            return@launch home()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            show("El PC no contesta", "Puede que esté apagado o suspendido. RIO TV lo sigue intentando sola. (${e.message})")
                        }
                        delay(4000)
                    }
                    state.needsOk && state.link.isNotEmpty() -> {
                        link = state.link
                        show("Solo falta un paso", "Manda este enlace a quien te ha pasado RIO TV. En cuanto lo acepte, " +
                            "las películas aparecen aquí solas. Es solo esta vez.", send = true)
                    }
                    ++tries > 20 -> show("Sin conexión", "Revisa que el móvil tenga internet. RIO TV lo sigue intentando sola.")
                }
                delay(1000)
            }
        }
    }

    override fun onStop() {
        job?.cancel()
        super.onStop()
    }

    private fun show(title: String, text: String, send: Boolean = false) {
        findViewById<TextView>(R.id.title).text = title
        findViewById<TextView>(R.id.help).text = text
        findViewById<View>(R.id.send).visibility = if (send) View.VISIBLE else View.GONE
        findViewById<View>(R.id.loading).visibility = if (send) View.GONE else View.VISIBLE
    }

    private fun home() {
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }
}
