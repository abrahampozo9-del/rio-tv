package tv.aliosa

import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.abs

/** Lo que cambia en la versión de móvil, que se maneja con el dedo y no tiene foco. Sus pantallas están en src/movil. */
object Phone {
    val on: Boolean by lazy { App.ctx.resources.getBoolean(R.bool.movil) }

    fun text(tv: String, phone: String) = if (on) phone else tv

    /** El vídeo ocupa toda la pantalla; las barras de Android salen al deslizar desde el borde. */
    fun hideBars(screen: Activity) {
        if (!on) return
        if (Build.VERSION.SDK_INT >= 28) screen.window.attributes = screen.window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        WindowCompat.getInsetsController(screen.window, screen.window.decorView).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    /** Avisa al tocar y al deslizar el dedo: 1 hacia arriba y -1 hacia abajo. Los bordes son de Android. */
    class Touch(
        private val context: Context, private val onTap: () -> Unit = {}, private val onSwipe: (Int) -> Unit
    ) : GestureDetector.SimpleOnGestureListener() {
        val detector = GestureDetector(context, this)

        override fun onFling(from: MotionEvent?, to: MotionEvent, vx: Float, vy: Float): Boolean {
            val metrics = context.resources.displayMetrics
            val start = from ?: return false
            val dy = to.y - start.y
            val edge = 40 * metrics.density
            if (start.y < edge || start.y > metrics.heightPixels - edge) return false
            if (abs(dy) < 70 * metrics.density || abs(dy) < 1.5f * abs(to.x - start.x)) return false
            onSwipe(if (dy < 0) 1 else -1)
            return true
        }

        override fun onSingleTapUp(event: MotionEvent): Boolean {
            onTap()
            return false
        }
    }
}
