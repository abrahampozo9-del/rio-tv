package tv.aliosa

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.TextView

/** Elegir el Chromecast y, después, el mando de lo que se ve en él. */
class CastActivity : Screen() {
    private var wanted: Item? = null // lo que se quiere mandar; null, solo el mando
    private val found = LinkedHashMap<String, Cast.Device>()
    private var search: Cast.Search? = null
    private var dragging = false
    private var touchedAt = 0L
    private var lifting = false // el toque que ha encendido la pantalla aún no ha terminado
    private val curtain get() = findViewById<View>(R.id.castDark)
    private val handler = Handler(Looper.getMainLooper())
    private val bar get() = findViewById<SeekBar>(R.id.bar)
    private val empty = Runnable {
        if (found.isEmpty()) findViewById<TextView>(R.id.castStatus).text =
            "No aparece ninguno. Mira que el Chromecast esté encendido y que el móvil esté en su mismo wifi."
    }
    private val tick = object : Runnable {
        override fun run() {
            show()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_cast)
        wanted = if (savedInstanceState == null) intent.getBundleExtra("item")?.let { Item.from(it) } else null
        findViewById<View>(R.id.castPlay).setOnClickListener { Cast.toggle() }
        findViewById<View>(R.id.castBack).setOnClickListener { Cast.seek(Cast.position - 10) }
        findViewById<View>(R.id.castForward).setOnClickListener { Cast.seek(Cast.position + 10) }
        findViewById<View>(R.id.castLighten).setOnClickListener { Cast.lighten() }
        findViewById<View>(R.id.castStop).setOnClickListener {
            Cast.stop()
            finish()
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, user: Boolean) {
                if (user) findViewById<TextView>(R.id.castNow).text = clock(value.toDouble())
            }
            override fun onStartTrackingTouch(bar: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(bar: SeekBar) {
                dragging = false
                Cast.seek(bar.progress.toDouble())
            }
        })
        // Con uno ya elegido no se vuelve a preguntar
        val device = Cast.device
        wanted?.let { if (Cast.active && device != null) send(device) }
        if (wanted == null && !Cast.active) finish()
    }

    override fun onStart() {
        super.onStart()
        touchedAt = SystemClock.elapsedRealtime()
        Cast.onChange = ::show
        handler.post(tick)
        if (wanted != null) look()
    }

    override fun onStop() {
        Cast.onChange = null
        handler.removeCallbacksAndMessages(null)
        search?.stop()
        search = null
        super.onStop()
    }

    private fun look() {
        search = Cast.Search { device ->
            if (found.put(device.id, device) == null) showDevices()
        }.also { it.start() }
        handler.postDelayed(empty, 10_000)
    }

    private fun showDevices() {
        val list = findViewById<ViewGroup>(R.id.castDevices)
        list.removeAllViews()
        findViewById<TextView>(R.id.castStatus).text = "Elige dónde verla."
        for (device in found.values) {
            val button = layoutInflater.inflate(R.layout.button_cast, list, false) as Button
            button.text = device.name
            button.setOnClickListener { send(device) }
            list.addView(button)
        }
    }

    private fun send(device: Cast.Device) {
        val movie = wanted ?: return
        wanted = null
        search?.stop()
        search = null
        handler.removeCallbacks(empty)
        // Para volver al mando desde el aviso de Android. Si dice que no, se ve igual
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        Cast.start(movie, device)
        show()
    }

    private fun show() {
        val choosing = wanted != null
        val movie = wanted ?: Cast.item
        findViewById<TextView>(R.id.castTitle).text = movie?.title
        findViewById<View>(R.id.castDevices).visibility = if (choosing) View.VISIBLE else View.GONE
        findViewById<View>(R.id.castControls).visibility = if (!choosing && Cast.phase == Cast.Phase.ON) View.VISIBLE else View.GONE
        findViewById<View>(R.id.castStop).visibility = if (!choosing && Cast.active) View.VISIBLE else View.GONE
        findViewById<View>(R.id.castLighten).visibility = if (!choosing && Cast.canLighten) View.VISIBLE else View.GONE
        awake(!choosing && Cast.active)
        findViewById<View>(R.id.castLoading).visibility =
            if ((choosing && found.isEmpty()) || Cast.phase == Cast.Phase.CONNECTING || (Cast.active && Cast.waiting)) View.VISIBLE else View.INVISIBLE
        if (choosing) return
        findViewById<TextView>(R.id.castPicture).run {
            text = "Calidad ahora: ${Cast.picture}"
            visibility = if (Cast.phase == Cast.Phase.ON && Cast.picture.isNotEmpty()) View.VISIBLE else View.GONE
        }
        findViewById<TextView>(R.id.castStatus).text = Cast.problem ?: when (Cast.phase) {
            Cast.Phase.OFF -> "Ha terminado."
            Cast.Phase.CONNECTING -> "Abriéndola en «${Cast.device?.name}»… Puede tardar un poco."
            Cast.Phase.ON -> Cast.note ?: "En «${Cast.device?.name}». La pantalla se pondrá en negro sola; deja el móvil en este wifi."
        }
        findViewById<ImageButton>(R.id.castPlay).run {
            setImageResource(if (Cast.playing) R.drawable.ic_pausa else R.drawable.ic_play)
            contentDescription = if (Cast.playing) "Pausa" else "Seguir"
        }
        findViewById<TextView>(R.id.castTotal).text = clock(Cast.duration)
        if (!dragging) {
            bar.max = Cast.duration.toInt()
            bar.progress = Cast.position.toInt()
            findViewById<TextView>(R.id.castNow).text = clock(Cast.position)
        }
    }

    /**
     * Los Android nuevos dejan el wifi a medio gas con la pantalla apagada, y la película pasa por él: no se apaga sola, pero a los
     * 20 segundos sin tocarla se queda en negro para no gastar.
     */
    private fun awake(on: Boolean) {
        bar.keepScreenOn = on
        val dark = on && Cast.phase == Cast.Phase.ON && SystemClock.elapsedRealtime() - touchedAt > 20_000
        if (dark == (curtain.visibility == View.VISIBLE)) return
        curtain.visibility = if (dark) View.VISIBLE else View.GONE
        window.attributes = window.attributes.apply { screenBrightness = if (dark) 0f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
    }

    /** Tocar la pantalla en negro solo la enciende. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        touchedAt = SystemClock.elapsedRealtime()
        if (curtain.visibility != View.VISIBLE && !lifting) return super.dispatchTouchEvent(event)
        lifting = event.actionMasked != MotionEvent.ACTION_UP && event.actionMasked != MotionEvent.ACTION_CANCEL
        show()
        return true
    }

    private fun clock(seconds: Double): String {
        val s = seconds.toInt()
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }
}
