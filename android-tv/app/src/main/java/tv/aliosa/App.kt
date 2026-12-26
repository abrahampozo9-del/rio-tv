package tv.aliosa

import android.app.Application
import android.content.Context

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        ctx = applicationContext
        Updater.start(this)
    }
    companion object {
        lateinit var ctx: Context
    }
}
