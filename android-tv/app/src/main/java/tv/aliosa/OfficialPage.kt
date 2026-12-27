package tv.aliosa

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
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
 */
class OfficialPage(
    private val box: ViewGroup,
    private val url: String,
    private val onReady: () -> Unit,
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

    /** Con el vídeo a pantalla completa ya no hay nada que recorrer: arriba y abajo pueden cambiar de canal. */
    val isFullScreen get() = full != null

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
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (view !== web || broken || ready) return
            ready = true
            main.removeCallbacks(tooSlow)
            onReady()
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
            view.setBackgroundColor(Color.BLACK)
            box.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            web?.visibility = View.INVISIBLE
            view.requestFocus()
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

        /** Se descartan market:, intent: y demás, con los que una página intenta abrir otra app. */
        fun isWeb(uri: Uri) = uri.scheme == "https" || uri.scheme == "http"
    }
}
