package tv.aliosa

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * La página oficial de un canal, a pantalla completa y sin salir de la app. Se usa tal cual, como en un
 * navegador: con sus anuncios, sus avisos, su registro y su límite por país. Si alguien inicia sesión, lo hace
 * en la propia página y la sesión se queda en las cookies de este aparato: la app no lee ni apunta nada.
 *
 * Cuando el vídeo arranca, se pide la pantalla completa del navegador para el reproductor entero, con sus
 * anuncios y sus controles. Si esa web ya dio el vídeo aquí otra vez, mientras carga no se ve la página; si
 * no arranca, se enseña, porque pedirá algo: la sesión o un aviso. Eso lo contesta siempre la persona, también las
 * cookies: con el mando cuesta llegar a su botón, así que la app lo pone en grande, pero no lo pulsa por ella.
 */
class OfficialPage(
    private val box: ViewGroup,
    private val url: String,
    private val onReady: () -> Unit,
    private val onShown: () -> Unit, // la página queda a la vista: hay que manejarla
    private val onCookies: () -> Unit, // la web pide las cookies: hay que preguntar a la persona
    private val onPlaying: () -> Unit, // el vídeo, a pantalla completa
    private val onFailed: () -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val tooSlow = Runnable { failed("no responde") }
    private var web: WebView? = null
    private var full: View? = null // el vídeo, cuando la página lo pone a pantalla completa
    private var fullCallback: WebChromeClient.CustomViewCallback? = null
    private var retried = false
    private var ready = false
    private var broken = false // la carga en curso ha dado error
    private val host = Uri.parse(url).host.orEmpty()
    private var covered = false
    private var fullAsked = 0
    private var askLimit = Int.MAX_VALUE // mientras carga se insiste; después, solo unas veces más
    private var autoFull = false // la pantalla completa la ha puesto la app, no la persona
    private var cookiesAsked = false
    private val uncover = Runnable { show() }

    /** Mira cada segundo si el vídeo ya va, para ponerlo a pantalla completa. */
    private val look = object : Runnable {
        override fun run() {
            val view = web ?: return
            if (isFullScreen) return
            main.postDelayed(this, 1000)
            if (Uri.parse(view.url.orEmpty()).host != host) return // está iniciando sesión en otra dirección
            view.evaluateJavascript(LOOK) {
                if (it == "\"playing\"") goFull()
                if (it == "\"cookies\"" && ready && !cookiesAsked && web != null) {
                    cookiesAsked = true
                    main.removeCallbacks(uncover)
                    onCookies()
                }
            }
        }
    }

    /** Con el vídeo a pantalla completa ya no hay nada que recorrer: arriba y abajo pueden cambiar de canal. */
    val isFullScreen get() = full != null

    /** La página está a la vista y hay que recorrerla. Mientras carga tapada, las flechas cambian de canal. */
    val needsArrows get() = ready && !covered && !isFullScreen

    @SuppressLint("SetJavaScriptEnabled")
    fun open() {
        try {
            val view = WebView(box.context)
            web = view
            view.setBackgroundColor(Color.BLACK)
            view.isFocusable = true
            view.isFocusableInTouchMode = true
            view.settings.run {
                javaScriptEnabled = true
                domStorageEnabled = true // ahí guardan estas webs parte de la sesión
                mediaPlaybackRequiresUserGesture = false
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportMultipleWindows(false)
                allowFileAccess = false
                allowContentAccess = false
            }
            // La cuenta de Mediaset está en otra dirección que el directo: sin esto no se quedaría iniciada
            CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
            view.webViewClient = Client()
            view.webChromeClient = Chrome()
            box.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            box.visibility = View.VISIBLE
            box.keepScreenOn = true
            covered = Prefs.officialSeen(host)
            if (covered) view.alpha = 0f
            view.requestFocus()
            load()
        } catch (e: Exception) { // un aparato sin WebView
            Log.w(TAG, "Sin página oficial: ${e.javaClass.simpleName}")
            main.post { failed("no se puede abrir") }
        }
    }

    /** Atrás: primero sale del vídeo a pantalla completa y luego retrocede en la página. false si ya no queda nada. */
    fun back(): Boolean {
        val view = web ?: return false
        if (isFullScreen) {
            if (autoFull) return false // no hay página que enseñar: directo a los canales
            fullCallback?.onCustomViewHidden()
            hideFull()
            return true
        }
        if (!view.canGoBack()) return false
        view.goBack()
        return true
    }

    fun pause() {
        web?.onPause()
        CookieManager.getInstance().flush() // para que la sesión siga aunque Android cierre la app
    }

    fun resume() {
        web?.onResume()
    }

    /** La quita y libera su memoria. */
    fun close() {
        main.removeCallbacksAndMessages(null)
        CookieManager.getInstance().flush()
        hideFull()
        box.keepScreenOn = false
        box.visibility = View.GONE
        box.removeAllViews()
        web?.destroy()
        web = null
    }

    /** Con la página tapada, cualquier tecla la enseña: así nadie se queda delante de una pantalla negra. */
    fun touched() {
        if (covered) show()
    }

    /** La persona ha aceptado las cookies: se pulsa el botón de la web, que lo recuerda, y se espera al vídeo. */
    fun acceptCookies() {
        val view = web ?: return
        covered = true
        view.alpha = 0f
        view.requestFocus()
        main.postDelayed(uncover, COVER_MS)
        view.evaluateJavascript(ACCEPT, null)
    }

    /** Prefiere contestar en la propia página, donde también puede configurarlas o rechazarlas. */
    fun showOptions() {
        show()
        web?.requestFocus()
    }

    private fun show() {
        main.removeCallbacks(uncover)
        covered = false
        web?.alpha = 1f
        if (ready && !isFullScreen) onShown()
    }

    /** El navegador solo da la pantalla completa tras una tecla: se le manda una que las páginas no usan. */
    private fun goFull() {
        val view = web ?: return
        if (isFullScreen || view.url == null) return
        if (fullAsked++ >= askLimit) {
            main.removeCallbacks(look)
            if (covered) show()
            return
        }
        view.evaluateJavascript(ARM) {
            if (view !== web) return@evaluateJavascript
            view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_F9))
            view.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_F9))
        }
    }

    private fun startLooking() {
        main.removeCallbacks(look)
        main.postDelayed(look, 1000)
    }

    private fun load() {
        broken = false
        main.removeCallbacks(tooSlow)
        main.postDelayed(tooSlow, TIMEOUT_MS)
        web?.loadUrl(url)
    }

    /** Si no llega a abrirse, se prueba otra vez antes de darla por perdida. Los motivos van sin direcciones. */
    private fun failed(why: String) {
        main.removeCallbacks(tooSlow)
        Log.w(TAG, "Página oficial: $why")
        if (!retried && !ready && web != null) {
            retried = true
            main.postDelayed({ load() }, 1500)
        } else onFailed()
    }

    private fun hideFull() {
        full?.let { box.removeView(it) }
        full = null
        fullCallback = null
        web?.visibility = View.VISIBLE
        web?.requestFocus()
    }

    private inner class Client : WebViewClient() {
        /** Nada abre otra app: solo se siguen direcciones web, y siempre aquí dentro. */
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = !isWeb(request.url)

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            Log.i(TAG, "Página oficial: abriendo ${Uri.parse(url).host}")
            // Pluto TV emite bastante antes de terminar de cargar: se mira desde el principio
            if (view === web && isPluto(url)) startLooking()
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (view !== web || broken || ready) return
            ready = true
            askLimit = fullAsked + MAX_ASKED
            main.removeCallbacks(tooSlow)
            onReady()
            if (covered) main.postDelayed(uncover, COVER_MS) else show()
            startLooking()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (view !== web || !request.isForMainFrame || ready || broken) return
            broken = true
            failed("error ${error.errorCode}")
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (view !== web || !request.isForMainFrame || ready || broken) return
            broken = true
            failed("respuesta ${response.statusCode}")
        }

        /** Sin esto, si Android cierra el proceso de la página por memoria se cierra también RIO TV. */
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            if (view === web) {
                close()
                Log.w(TAG, "Página oficial: Android ha cerrado el navegador")
                onFailed()
            } else view.destroy()
            return true
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            if (full != null) {
                callback.onCustomViewHidden()
                return
            }
            full = view
            fullCallback = callback
            autoFull = fullAsked > 0
            main.removeCallbacks(look)
            main.removeCallbacks(uncover)
            covered = false
            web?.alpha = 1f
            Prefs.saveOfficialSeen(host)
            if (!ready) { // el vídeo ha salido antes de que la página termine de cargar
                ready = true
                main.removeCallbacks(tooSlow)
                onReady()
            }
            view.setBackgroundColor(Color.BLACK)
            box.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            web?.visibility = View.INVISIBLE
            view.requestFocus()
            onPlaying()
        }

        override fun onHideCustomView() = hideFull()

        /** Solo se concede ver vídeo protegido (Widevine), como en cualquier navegador; ni cámara ni micrófono. */
        override fun onPermissionRequest(request: PermissionRequest) {
            val video = PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID
            if (request.origin.scheme == "https" && video in request.resources) request.grant(arrayOf(video)) else request.deny()
        }
    }

    companion object {
        private const val TAG = "RioTV"
        private const val TIMEOUT_MS = 30_000L
        private const val COVER_MS = 15_000L
        private const val MAX_ASKED = 3

        /**
         * El reproductor: el vídeo grande que está en marcha y lo que tenga encima (anuncios, controles), que va en
         * los elementos que lo envuelven con su mismo tamaño. Si otra cosa lo tapa, como el aviso de cookies, no cuenta.
         */
        private const val FIND = """
            function rioFind() {
              var v = [].slice.call(document.querySelectorAll('video')).filter(function (x) {
                return !x.paused && !x.ended && x.readyState > 2 && x.getBoundingClientRect().width > innerWidth * 0.4; })[0];
              if (!v) return null;
              var r = v.getBoundingClientRect(), box = v;
              for (var p = v.parentElement; p && p !== document.body; p = p.parentElement) {
                var q = p.getBoundingClientRect();
                if (q.width > r.width * 1.03 || q.height > r.height * 1.03) break;
                // Entre medias puede haber alguno sin alto (el de los anuncios de Mediaset): se pasa por él
                if (q.width > r.width * 0.97 && q.height > r.height * 0.97) box = p;
              }
              var x = (Math.max(r.left, 0) + Math.min(r.right, innerWidth)) / 2, y = (Math.max(r.top, 0) + Math.min(r.bottom, innerHeight)) / 2;
              var top = document.elementFromPoint(x, y);
              return top && box.contains(top) ? box : null;
            }"""

        /**
         * El botón del aviso de cookies que se pulsa por la persona: aceptar en Mediaset y atresplayer, que no dan
         * otra salida para ver el canal, y «Solo esenciales» en Pluto TV, que sí la da.
         */
        private const val AGREE = "#didomi-notice-agree-button, #ketch-banner-button-secondary"

        /** ¿Basta en esta web con las cookies necesarias? */
        fun onlyNeeded(url: String) = isPluto(url)

        private fun isPluto(url: String) = Uri.parse(url).host == "pluto.tv"
        private const val ACCEPT = "(function () { var ok = document.querySelector('$AGREE'); if (ok) ok.click(); })()"

        /** En atresplayer el directo espera a que se pulse «Directo»: se pulsa si está a la vista y nada lo tapa. */
        private const val LOOK = """(function () { $FIND
            if (document.fullscreenElement) return 'full';
            if (rioFind()) return 'playing';
            var ok = document.querySelector('$AGREE');
            if (ok && ok.getBoundingClientRect().width > 0) return 'cookies';
            if (!window.rioPressed) [].slice.call(document.querySelectorAll('button')).some(function (b) {
              if (b.innerText.trim() !== 'Directo') return false;
              var r = b.getBoundingClientRect(), top = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
              if (!top || !b.contains(top)) return false;
              window.rioPressed = true; b.click(); return true;
            });
            return 'waiting';
          })()"""

        private const val ARM = """(function () { $FIND
            document.addEventListener('keydown', function (e) {
              if (e.key !== 'F9') return;
              e.preventDefault(); e.stopImmediatePropagation();
              var box = rioFind(); if (!box) return;
              box.requestFullscreen().catch(function () {});
              if (location.host !== 'pluto.tv') return;
              // Puede arrancar sin sonido
              [].slice.call(box.querySelectorAll('video')).forEach(function (v) { v.muted = false; });
              // Su X para salir de la pantalla completa se queda siempre encima; aquí se sale con Atrás
              var css = document.createElement('style');
              css.textContent = '[class*="_exitFullscreen"] { visibility: hidden !important; }';
              document.head.appendChild(css);
            }, { capture: true, once: true });
          })()"""

        /** Se descartan market:, intent: y demás, con los que una página intenta abrir otra app. */
        fun isWeb(uri: Uri) = uri.scheme == "https" || uri.scheme == "http"
    }
}
