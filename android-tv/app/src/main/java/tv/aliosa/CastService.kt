package tv.aliosa

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat

/** Mientras se ve algo en el Chromecast la película pasa por el móvil: que no se duerma aunque se apague la pantalla. */
class CastService : Service() {
    private var power: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout") // se suelta al terminar la película (onDestroy)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(ID, notice())
        if (!Cast.active) { // se ha cancelado antes de que arrancara
            stopSelf()
            return START_NOT_STICKY
        }
        if (power == null) {
            power = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RIO:cast").apply { acquire() }
            @Suppress("DEPRECATION")
            wifi = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "RIO:cast").apply { acquire() }
        }
        running = this
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (running === this) running = null
        power?.release()
        wifi?.release()
        super.onDestroy()
    }

    private fun notice(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "En el Chromecast", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, CastActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION")
        return (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this))
            .setSmallIcon(R.drawable.ic_tv).setContentTitle(Cast.item?.title ?: "RIO TV")
            .setContentText("En «${Cast.device?.name}»").setContentIntent(open).setOngoing(true).build()
    }

    companion object {
        private const val ID = 7
        private const val CHANNEL = "cast"
        private var running: CastService? = null
        private var shown: Pair<String?, String?>? = null

        /** Si aún está arrancando se para sola: pararla antes de que avise a Android cierra la app. */
        fun stop() {
            running?.stopSelf()
            running = null
        }

        /** Si ya está en marcha no se vuelve a pedir: al bajar la calidad con la app detrás, Android podría no dejar. */
        fun start() {
            if (running == null) ContextCompat.startForegroundService(App.ctx, Intent(App.ctx, CastService::class.java))
        }

        fun update() {
            val now = Cast.item?.title to Cast.device?.name
            val service = running ?: return
            if (now == shown) return
            shown = now
            service.getSystemService(NotificationManager::class.java).notify(ID, service.notice())
        }
    }
}
