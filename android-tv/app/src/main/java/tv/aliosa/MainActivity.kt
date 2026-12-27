package tv.aliosa

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Inicio: TV y CINE SERIES en grande y, debajo, CÁMARA. */
class MainActivity : Screen() {

    private var imageJob: Job? = null
    private var warmJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Prefs.loggedIn && !Prefs.disk) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }
        setContentView(R.layout.activity_main)
        option(R.id.tv, LiveActivity::class.java)
        option(R.id.cine, CatalogActivity::class.java)
        option(R.id.camera, CameraActivity::class.java)
        findViewById<View>(R.id.settings).setOnClickListener {
            startActivity(Intent(this, LoginActivity::class.java))
        }
        findViewById<TextView>(R.id.textSize).apply {
            text = if (Prefs.bigText) "Letra: grande" else "Letra: normal"
            setOnClickListener {
                Prefs.bigText = !Prefs.bigText
                sizeChanged = true
                recreate()
            }
        }
        // Al cambiar la letra, el foco se queda en el botón para poder volver atrás
        findViewById<View>(if (sizeChanged) R.id.textSize else R.id.tv).requestFocus()
        sizeChanged = false
        if (savedInstanceState == null) Images.trimDisk()

        // CINE SERIES se decora con lo último añadido; si el PC está apagado, se queda el color
        imageJob = CoroutineScope(Dispatchers.Main).launch {
            try {
                if (!Prefs.loggedIn) return@launch
                val latest = Jellyfin.latest() ?: return@launch
                Images.load(Jellyfin.backdropUrl(latest.id), findViewById<ImageView>(R.id.cineImage), 960)
            } catch (_: Exception) {
            }
        }
        // Mientras se elige, se van preparando los canales y la programación: así TV se abre al momento
        warmJob = CoroutineScope(Dispatchers.Main).launch {
            delay(500)
            try {
                Live.load()
                Guide.load()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    override fun onDestroy() {
        imageJob?.cancel()
        warmJob?.cancel()
        super.onDestroy()
    }

    private companion object {
        var sizeChanged = false
    }

    private fun option(id: Int, screen: Class<*>) {
        val v = findViewById<View>(id)
        zoomOnFocus(v, 1.05f)
        v.setOnClickListener { startActivity(Intent(this, screen)) }
    }
}
