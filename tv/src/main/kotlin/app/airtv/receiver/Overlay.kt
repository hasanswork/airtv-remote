package app.airtv.receiver

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/** The on-screen arrow and the pairing-code banner, drawn above every app. */
class Overlay(private val ctx: Context) {
    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val size = Point().also { @Suppress("DEPRECATION") wm.defaultDisplay.getRealSize(it) }
    private val dp = ctx.resources.displayMetrics.density
    private var fx = size.x / 2f
    private var fy = size.y / 2f
    private var arrow: View? = null
    private var arrowLp: WindowManager.LayoutParams? = null
    private var banner: TextView? = null
    private var pending = false
    private val hide = Runnable { arrow?.visibility = View.GONE }

    private fun flags() = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN

    /** Moves the arrow by a fraction of a pixel or more; the position is kept as a float so slow moves add up. */
    @Synchronized fun move(dx: Float, dy: Float): Pair<Int, Int> {
        fx = (fx + dx).coerceIn(0f, size.x - 1f)
        fy = (fy + dy).coerceIn(0f, size.y - 1f)
        if (!pending) { pending = true; main.post { draw() } }
        return point()
    }

    @Synchronized fun point() = Pair(Math.round(fx), Math.round(fy))

    private fun draw() {
        val (x, y) = synchronized(this) { pending = false; point() }
        if (!Settings.canDrawOverlays(ctx)) return
        try {
            var v = arrow
            if (v == null) {
                v = ArrowView(ctx)
                val s = (26 * dp).toInt()
                arrowLp = WindowManager.LayoutParams(s, s, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags(), PixelFormat.TRANSLUCENT)
                    .apply { gravity = Gravity.TOP or Gravity.START }
                // One pixel off the tip, so the tap itself never lands on this window.
                arrowLp!!.x = x + 1; arrowLp!!.y = y + 1
                wm.addView(v, arrowLp)
                arrow = v
            } else {
                arrowLp!!.x = x + 1; arrowLp!!.y = y + 1
                v.visibility = View.VISIBLE
                wm.updateViewLayout(v, arrowLp)
            }
            main.removeCallbacks(hide)
            main.postDelayed(hide, 10_000)
        } catch (_: Exception) {}
    }

    /** Shows (or with null, removes) the pairing code. Returns false when it cannot draw over apps. */
    fun banner(text: String?) {
        main.post {
            try {
                banner?.let { wm.removeView(it) }
                banner = null
                if (text == null || !Settings.canDrawOverlays(ctx)) return@post
                val t = TextView(ctx).apply {
                    this.text = text
                    textSize = 26f
                    setTextColor(Color.WHITE)
                    val p = (18 * dp).toInt()
                    setPadding(p * 2, p, p * 2, p)
                    background = GradientDrawable().apply { setColor(0xF016202B.toInt()); cornerRadius = 16 * dp; setStroke((2 * dp).toInt(), 0xFF3DA9FC.toInt()) }
                }
                val lp = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, flags(), PixelFormat.TRANSLUCENT)
                    .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = (36 * dp).toInt() }
                wm.addView(t, lp)
                banner = t
            } catch (_: Exception) {}
        }
    }

    fun remove() {
        main.post {
            try { arrow?.let { wm.removeView(it) } } catch (_: Exception) {}
            try { banner?.let { wm.removeView(it) } } catch (_: Exception) {}
            arrow = null; banner = null
        }
    }

    private class ArrowView(c: Context) : View(c) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND }
        private val path = Path()
        override fun onDraw(c: Canvas) {
            val s = width.toFloat()
            edge.strokeWidth = s * 0.07f
            path.reset()
            path.moveTo(0f, 0f); path.lineTo(0f, s * 0.82f); path.lineTo(s * 0.22f, s * 0.62f)
            path.lineTo(s * 0.38f, s * 0.96f); path.lineTo(s * 0.52f, s * 0.89f); path.lineTo(s * 0.36f, s * 0.57f)
            path.lineTo(s * 0.64f, s * 0.57f); path.close()
            c.drawPath(path, fill); c.drawPath(path, edge)
        }
    }
}
