package tv.aliosa

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * El tráiler de una película en un recuadro de su ficha, con el reproductor oficial de YouTube.
 * No coge el foco: el mando sigue en «Reproducir». Si no hay tráiler o falla, el recuadro no aparece.
 */
class Trailer(private val box: ViewGroup, private val behind: View) {
    private val main = Handler(Looper.getMainLooper())
    private val tooSlow = Runnable { stop() }
    private var web: WebView? = null

    /** Prueba los vídeos por orden hasta que uno se deje ver. */
    @SuppressLint("SetJavaScriptEnabled")
    fun play(ids: List<String>) {
        if (ids.isEmpty() || web != null || shortOfMemory()) return
        try {
            val view = WebView(box.context)
            web = view
            view.isFocusable = false
            view.isFocusableInTouchMode = false
            view.setBackgroundColor(Color.BLACK)
            view.settings.javaScriptEnabled = true
            view.settings.mediaPlaybackRequiresUserGesture = false
            view.settings.textZoom = 100
            view.webViewClient = Client()
            view.addJavascriptInterface(Events(view), "RioTV")
            box.alpha = 0f // hasta que el reproductor esté listo
            box.visibility = View.VISIBLE
            box.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            // YouTube exige saber qué app lo pide: sin esta dirección da el error 153
            view.loadDataWithBaseURL("$ORIGIN/", page(ids), "text/html", "utf-8", null)
            main.postDelayed(tooSlow, 20_000)
        } catch (e: Exception) { // un aparato sin WebView
            Log.w(TAG, "Sin tráiler: $e")
            stop()
        }
    }

    /** Lo quita y libera su memoria. Hay que llamarlo antes de abrir la película. */
    fun stop() {
        main.removeCallbacksAndMessages(null)
        box.visibility = View.GONE
        behind.alpha = 1f
        box.keepScreenOn = false
        box.removeAllViews()
        web?.destroy()
        web = null
    }

    private fun shortOfMemory(): Boolean {
        val now = ActivityManager.MemoryInfo()
        (box.context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(now)
        return now.lowMemory
    }

    /** Avisos de la página. Llegan por otro hilo, y quizá cuando el recuadro ya se ha quitado. */
    private inner class Events(private val from: WebView) {
        private fun onMain(what: () -> Unit) {
            main.post { if (web === from) what() }
        }

        @JavascriptInterface
        fun ready() = onMain {
            box.alpha = 1f
            behind.alpha = 0f
        }

        @JavascriptInterface
        fun playing() = onMain {
            main.removeCallbacks(tooSlow)
            box.keepScreenOn = true
            Log.i(TAG, "Tráiler en marcha")
        }

        @JavascriptInterface
        fun failed(code: Int) {
            Log.w(TAG, "Tráiler: YouTube da el error $code")
        }

        @JavascriptInterface
        fun finished() = onMain { stop() }
    }

    private inner class Client : WebViewClient() {
        /** Nada saca de la página del reproductor. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.isForMainFrame

        /** Sin esto, si Android cierra el proceso del vídeo por memoria se cierra también RIO TV. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            Log.w(TAG, "Tráiler: Android ha cerrado el navegador")
            if (web === view) stop() else view.destroy()
            return true
        }
    }

    companion object {
        private const val TAG = "RioTV"
        const val ORIGIN = "https://tv.aliosa"
        private val VIDEO = Regex("(?:v=|youtu\\.be/|/embed/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])")

        /** El vídeo de una dirección de YouTube, o null si no es de YouTube. */
        fun videoId(url: String): String? =
            if (Regex("^https?://(www\\.|m\\.)?(youtube\\.com|youtube-nocookie\\.com|youtu\\.be)/").containsMatchIn(url))
                VIDEO.find(url)?.groupValues?.get(1) else null

        /**
         * De los tráileres de Jellyfin (nombre y dirección), primero los doblados en España y al final los que
         * por su nombre no están en español. Con los demás se respeta el orden de Jellyfin.
         */
        fun choose(trailers: List<Pair<String, String>>): List<String> = trailers
            .sortedBy { (name, _) -> rank(name.lowercase()) }
            .mapNotNull { videoId(it.second) }
            .distinct()

        private fun rank(name: String) = when {
            listOf("subtitul", "vose", "v.o", "versión original").any { it in name } -> 3
            listOf("latino", "latinoam", "méxico").any { it in name } -> 2
            listOf("castellano", "español", "espanol", "doblado").any { it in name } -> 0
            else -> 1
        }

        fun page(ids: List<String>) = """
<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width">
<style>html,body{margin:0;height:100%;background:#000;overflow:hidden}iframe,#p{width:100%;height:100%;border:0;display:block}</style>
</head><body><div id="p"></div><script>
var ids = [${ids.joinToString(",") { "'$it'" }}], player;
function onYouTubeIframeAPIReady() {
  player = new YT.Player('p', {
    width: '100%', height: '100%', videoId: ids[0],
    playerVars: { controls: 0, disablekb: 1, fs: 0, rel: 0, playsinline: 1, iv_load_policy: 3, hl: 'es', origin: '$ORIGIN' },
    events: {
      onReady: function () { RioTV.ready(); player.playVideo(); },
      onStateChange: function (e) {
        if (e.data === YT.PlayerState.PLAYING) RioTV.playing();
        if (e.data === YT.PlayerState.ENDED) RioTV.finished();
      },
      onError: function (e) {
        RioTV.failed(e.data);
        ids.shift();
        if (ids.length) player.loadVideoById(ids[0]); else RioTV.finished();
      }
    }
  });
}
</script><script src="https://www.youtube.com/iframe_api"></script></body></html>"""
    }
}
