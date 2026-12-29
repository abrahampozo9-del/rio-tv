package tv.aliosa

import android.app.Application
import android.content.Context

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        ctx = applicationContext
        Tunnel.start(this)
        Updater.start(this)
        Reports.start(this)
    }

    /** El Chromecast va justo de memoria: si Android la pide, las imágenes son lo primero que sobra. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN || level == TRIM_MEMORY_RUNNING_CRITICAL) Images.trimMemory(all = true)
        else if (level >= TRIM_MEMORY_RUNNING_LOW) Images.trimMemory(all = false)
    }

    companion object {
        lateinit var ctx: Context
    }
}
