package app.airtv.remote

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/** Round direction pad with OK in the middle. Holding a direction repeats it; holding OK is a long press. */
class DpadView(c: Context) : View(c) {
    var onKey: ((code: Int, long: Boolean) -> Unit)? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var pressed = 0 // key code, 0 = none
    private var okLong = false
    private val repeat = object : Runnable {
        override fun run() { if (pressed != 0 && pressed != 23) { onKey?.invoke(pressed, false); postDelayed(this, 95) } }
    }
    private val longOk = Runnable { if (pressed == 23) { okLong = true; onKey?.invoke(23, true); performHapticFeedback(0) } }

    override fun onMeasure(w: Int, h: Int) {
        val s = min(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
        setMeasuredDimension(s, s)
    }

    private fun zone(x: Float, y: Float): Int {
        val cx = width / 2f; val cy = height / 2f; val r = width / 2f
        val d = hypot(x - cx, y - cy)
        if (d < r * 0.36f) return 23
        val a = Math.toDegrees(atan2((y - cy).toDouble(), (x - cx).toDouble()))
        return when {
            a >= -45 && a < 45 -> 22
            a >= 45 && a < 135 -> 20
            a >= -135 && a < -45 -> 19
            else -> 21
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = zone(e.x, e.y); okLong = false
                performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                if (pressed == 23) postDelayed(longOk, 480)
                else { onKey?.invoke(pressed, false); postDelayed(repeat, 380) }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(repeat); removeCallbacks(longOk)
                if (pressed == 23 && !okLong && e.actionMasked == MotionEvent.ACTION_UP) onKey?.invoke(23, false)
                pressed = 0
                invalidate()
            }
        }
        return true
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = width / 2f
        p.style = Paint.Style.FILL
        p.color = 0xFF16202B.toInt(); c.drawCircle(cx, cy, r, p)
        if (pressed != 0 && pressed != 23) {
            p.color = 0xFF24394D.toInt()
            val start = when (pressed) { 22 -> -45f; 20 -> 45f; 21 -> 135f; else -> 225f }
            c.drawArc(cx - r, cy - r, cx + r, cy + r, start, 90f, true, p)
        }
        p.color = if (pressed == 23) 0xFF3DA9FC.toInt() else 0xFF22303F.toInt()
        c.drawCircle(cx, cy, r * 0.34f, p)
        p.color = if (pressed == 23) 0xFF0B0F14.toInt() else 0xFFE6EDF3.toInt()
        p.textAlign = Paint.Align.CENTER; p.textSize = r * 0.17f; p.isFakeBoldText = true
        c.drawText("OK", cx, cy - (p.descent() + p.ascent()) / 2, p)
        // chevrons
        p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.045f; p.strokeCap = Paint.Cap.ROUND; p.strokeJoin = Paint.Join.ROUND
        p.color = 0xFFE6EDF3.toInt()
        val d = r * 0.68f; val s = r * 0.09f
        for (i in 0 until 4) {
            c.save(); c.rotate(i * 90f, cx, cy)
            path.reset(); path.moveTo(cx - s, cy - d + s * 0.6f); path.lineTo(cx, cy - d - s * 0.4f); path.lineTo(cx + s, cy - d + s * 0.6f)
            c.drawPath(path, p); c.restore()
        }
    }
}
