package tv.aliosa

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * RIO TV se actualiza sola: baja la última versión publicada en GitHub y la instala cuando nadie la está
 * usando. Android solo admite la que lleve la misma firma, y conserva la cuenta, las cámaras y lo visto.
 */
object Updater {
    var feed = "https://raw.githubusercontent.com/abrahampozo9-del/rio-tv/descargas"
    private val published get() = App.ctx.getString(R.string.publicada) // la del móvil se publica aparte
    private const val TAG = "RioTV"
    private const val CHECK_EVERY_MS = 6 * 3600_000L
    private const val RETRY_FAILED_MS = 24 * 3600_000L
    private const val LEFT_MS = 3000L // Android congela las apps que llevan unos segundos fuera de pantalla
    private const val MAX_BYTES = 100L * 1024 * 1024
    private const val JOB = 1

    class Release(val code: Long, val name: String, val sha256: String, val news: String)

    private val sp get() = App.ctx.getSharedPreferences("update", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val left = Runnable { background { installReady() } }
    private var screens = 0
    val inUse get() = screens > 0 || Cast.active // al Chromecast la película le llega por aquí

    val installed: Long
        get() = App.ctx.packageManager.getPackageInfo(App.ctx.packageName, 0).let {
            if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong()
        }
    val installedName: String
        get() = App.ctx.packageManager.getPackageInfo(App.ctx.packageName, 0).versionName ?: ""

    /** El permiso de «instalar apps desconocidas», que se da una sola vez. */
    val allowed get() = Build.VERSION.SDK_INT < 26 || App.ctx.packageManager.canRequestPackageInstalls()

    fun start(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) {
                screens++
                main.removeCallbacks(left)
            }

            override fun onActivityStopped(a: Activity) {
                screens--
                if (screens == 0 && !a.isChangingConfigurations) main.postDelayed(left, LEFT_MS)
            }

            override fun onActivityCreated(a: Activity, state: Bundle?) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, state: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
        val jobs = app.getSystemService(JobScheduler::class.java)
        if (jobs.allPendingJobs.none { it.id == JOB }) {
            // También sin abrir la app: así una versión que saliera mal se puede sustituir por otra
            jobs.schedule(
                JobInfo.Builder(JOB, ComponentName(app, UpdateJob::class.java))
                    .setPeriodic(12 * 3600_000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()
            )
        }
        background {
            files().filter { it.code() <= installed }.forEach { it.delete() }
            if (System.currentTimeMillis() - sp.getLong("checked", 0) !in 0 until CHECK_EVERY_MS) download()
        }
    }

    fun background(work: () -> Unit): Job = CoroutineScope(Dispatchers.IO).launch {
        try {
            work()
        } catch (e: Exception) {
            Log.i(TAG, "Actualización: $e") // sin internet, por ejemplo: ya se mirará otra vez
        }
    }

    /** Baja la versión nueva, si la hay, y la deja lista. Devuelve la que hay que instalar. */
    @Synchronized
    fun download(): Release? {
        val r = JSONObject(open("$feed/$published.json") { it.readBytes().decodeToString() }).let {
            Release(it.getLong("versionCode"), it.getString("versionName"), it.getString("sha256").lowercase(), it.optString("news"))
        }
        if (r.code <= installed) {
            checked()
            return null
        }
        // Para contarlo antes de instalarla y al abrirla ya instalada
        sp.edit().putLong("newCode", r.code).putString("newName", r.name).putString("news", r.news).apply()
        val apk = File(App.ctx.filesDir, "rio-tv-${r.code}.apk")
        if (apk.exists() && sha256(apk) == r.sha256) return r
        val part = File(apk.path + ".part")
        try {
            open("$feed/$published.apk") { input ->
                part.outputStream().use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) throw IOException("demasiado grande")
                        out.write(buffer, 0, n)
                    }
                }
            }
            if (sha256(part) != r.sha256) throw IOException("la descarga no coincide")
            files().forEach { it.delete() }
            if (!part.renameTo(apk)) throw IOException("no se pudo guardar")
        } finally {
            part.delete()
        }
        checked()
        return r
    }

    /** Solo si ha ido bien: si la descarga falla, se vuelve a intentar al abrir la app. */
    private fun checked() = sp.edit().putLong("checked", System.currentTimeMillis()).apply()

    /** Instala lo que haya bajado. Sin que nadie lo pida (`asked`), solo si la app no se está usando. */
    @Synchronized
    fun installReady(asked: Boolean = false): Boolean {
        val apk = files().filter { it.code() > installed }.maxByOrNull { it.code() } ?: return false
        if (!allowed) return false
        if (!asked) {
            // Antes de Android 12 siempre sale una pregunta en pantalla: solo desde el botón
            if (inUse || Build.VERSION.SDK_INT < 31) return false
            val lately = System.currentTimeMillis() - sp.getLong("failedAt", 0) in 0 until RETRY_FAILED_MS
            if (lately && sp.getLong("failed", 0) == apk.code()) return false
        }
        val installer = App.ctx.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(App.ctx.packageName)
        params.setSize(apk.length())
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("rio-tv", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            if (!asked && inUse) { // alguien la ha abierto mientras tanto: otra vez será
                session.abandon()
                return false
            }
            val result = Intent(App.ctx, UpdateResult::class.java).putExtra("asked", asked).putExtra("code", apk.code())
            val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
            session.commit(
                PendingIntent.getBroadcast(App.ctx, id, result, PendingIntent.FLAG_UPDATE_CURRENT or mutable).intentSender
            )
        }
        Log.i(TAG, "Actualización: instalando la ${apk.code()}")
        return true
    }

    /** En el móvil: la versión que espera a instalarse, con sus novedades. */
    fun waiting(): Pair<String, String>? {
        val code = sp.getLong("newCode", 0)
        if (code <= installed || files().none { it.code() == code }) return null
        return sp.getString("newName", "")!! to sp.getString("news", "")!!
    }

    /** Lo nuevo de la versión que se acaba de instalar; solo se dice una vez. */
    fun justInstalled(): Pair<String, String>? {
        val before = sp.getLong("told", 0)
        if (before == installed) return null
        sp.edit().putLong("told", installed).apply()
        if (before == 0L) return null // recién instalada
        return installedName to (if (sp.getLong("newCode", 0) == installed) sp.getString("news", "")!! else "")
    }

    /** Si ya se pidió el permiso para actualizarse sola. */
    var askedPermission: Boolean
        get() = sp.getBoolean("askedPermission", false)
        set(v) = sp.edit().putBoolean("askedPermission", v).apply()

    fun failed(code: Long) = sp.edit().putLong("failed", code).putLong("failedAt", System.currentTimeMillis()).apply()

    private fun files() = App.ctx.filesDir.listFiles { f -> f.name.startsWith("rio-tv-") && f.name.endsWith(".apk") }
        ?.toList() ?: emptyList()

    private fun File.code() = name.removePrefix("rio-tv-").removeSuffix(".apk").toLongOrNull() ?: 0

    private fun <T> open(url: String, read: (java.io.InputStream) -> T): T {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "RioTV")
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            return conn.inputStream.use(read)
        } finally {
            conn.disconnect()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/** Mira si hay versión nueva dos veces al día, aunque nadie abra la app. */
class UpdateJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        work = Updater.background {
            try {
                Updater.download()
                Updater.installReady()
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return true
    }
}

/** Lo que contesta Android al instalar. Si va bien, cierra la app y esto ya no llega. */
class UpdateResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Log.i("RioTV", "Actualización: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        if (status == PackageInstaller.STATUS_SUCCESS) return
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && intent.getBooleanExtra("asked", false)) {
            @Suppress("DEPRECATION")
            val question = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            context.startActivity(question.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        Updater.failed(intent.getLongExtra("code", 0))
    }
}
