package tv.aliosa

import android.app.Activity
import android.app.Application
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.NetworkInterface

/**
 * La conexión privada con el PC, dentro de la propia RIO TV: sin otra app y sin abrir el PC a internet. El móvil
 * habla con un puerto suyo y de ahí va cifrado hasta el PC. Solo la lleva el instalable hecho con -PpcPrivado (README).
 */
object Tunnel {
    interface Link {
        fun prepare(folder: String, name: String, pc: String, interfaces: () -> String): String
        fun connect()
        fun disconnect()
        fun networkChanged(name: String)
        fun state(): String
    }

    /** Cómo está. `path`: si llega al PC «directo» o por un «repetidor». Con NEEDS_OK, [link] es la página donde el dueño del PC acepta este móvil. */
    data class State(val name: String, val link: String, val error: String, val path: String = "") {
        val ready get() = name == "Running"
        val needsOk get() = name == "NeedsLogin" || name == "NeedsMachineAuth"
    }

    private const val IDLE = 60_000L // para no gastar batería cuando ya no se usa
    private val handler by lazy { Handler(HandlerThread("tunel").apply { start() }.looper) }
    private var link: Link? = null
    private var visible = 0

    val on get() = link != null

    /** La dirección del PC, vista desde aquí. */
    @Volatile var address = ""
        private set

    fun start(app: Application, with: Link? = find()) {
        // Las actualizaciones se publican sin la dirección: vale la del primer instalable
        app.getString(R.string.pc_privado).let { if (it.isNotEmpty()) Prefs.privatePc = it }
        app.getString(R.string.usuario_inicial).let { if (it.isNotEmpty()) Prefs.privateUser = it }
        val pc = Prefs.privatePc
        if (with == null || pc.isEmpty()) return
        try {
            // El puerto puede cambiar de una vez a otra si lo tenía cogido otra app
            address = "http://" + with.prepare(app.noBackupFilesDir.path, "rio-tv-movil", pc, ::interfaces)
        } catch (e: Exception) {
            Log.w("RIO", "Sin conexión privada", e)
            return
        }
        link = with
        if (Prefs.loggedIn) Prefs.server = address
        app.registerActivityLifecycleCallbacks(Watch)
        app.getSystemService(ConnectivityManager::class.java).let {
            if (Build.VERSION.SDK_INT >= 24) it.registerDefaultNetworkCallback(Changes)
        }
    }

    private fun find(): Link? = try {
        Class.forName("tv.aliosa.TunnelGo").getDeclaredConstructor().newInstance() as Link
    } catch (_: ClassNotFoundException) {
        null
    }

    /** Pregunta por dentro: no se puede llamar desde el hilo de la pantalla. */
    fun state(): State {
        val o = try { JSONObject(link?.state() ?: "{}") } catch (_: Exception) { JSONObject() }
        return State(o.optString("estado"), o.optString("enlace"), o.optString("error"), o.optString("camino"))
    }

    private val connect = Runnable {
        try { link?.connect() } catch (e: Exception) { Log.w("RIO", "No arranca la conexión privada", e) }
    }

    private val disconnect = Runnable {
        // Mientras falta el permiso sigue: se ha ido a mandar el enlace y ese enlace es de esta conexión
        when {
            Cast.active -> again() // la película del Chromecast va por aquí
            state().ready -> link?.disconnect()
        }
    }

    private fun again() { handler.postDelayed(disconnect, IDLE) }

    private object Watch : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) {
            if (visible++ > 0) return
            handler.removeCallbacks(disconnect)
            handler.post(connect)
        }
        override fun onActivityStopped(activity: Activity) {
            if (--visible == 0) handler.postDelayed(disconnect, IDLE)
        }
        override fun onActivityCreated(activity: Activity, state: Bundle?) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    private object Changes : ConnectivityManager.NetworkCallback() {
        override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = tell(properties.interfaceName ?: "")
        override fun onLost(network: Network) = tell("")
        private fun tell(name: String) { handler.post { link?.networkChanged(name) } }
    }

    /** Las conexiones del móvil. A Go no se las da Android desde la versión 11. */
    private fun interfaces(): String {
        val list = JSONArray()
        for (i in NetworkInterface.getNetworkInterfaces() ?: return "[]") try {
            list.put(JSONObject().put("name", i.name).put("index", i.index).put("mtu", i.mtu).put("up", i.isUp)
                .put("loopback", i.isLoopback).put("p2p", i.isPointToPoint).put("multicast", i.supportsMulticast())
                .put("addrs", JSONArray(i.interfaceAddresses.mapNotNull { a ->
                    a.address?.hostAddress?.let { "${it.substringBefore('%')}/${a.networkPrefixLength}" }
                })))
        } catch (_: Exception) { // se ha ido mientras se miraba
        }
        return list.toString()
    }
}
