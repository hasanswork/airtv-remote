package app.airtv.remote

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Touchpad for the TV's arrow.
 *  - one finger: move. Slow movement is 1:1 fine control (fractions of a TV pixel are kept, not rounded away);
 *    only quick swipes are accelerated, so you can both cross the screen and hit a small link.
 *  - tap: click.  hold still: long click.  tap, then touch again and move: drag.
 *  - two fingers: scroll.
 */
class TouchpadView(c: Context) : View(c) {
    var onMove: ((dx: Float, dy: Float) -> Unit)? = null
    var onClick: (() -> Unit)? = null
    var onLongClick: (() -> Unit)? = null
    var onScroll: ((dx: Float, dy: Float) -> Unit)? = null
    var onDrag: ((down: Boolean) -> Unit)? = null
    /** 0.4 .. 2.5, set from the pointer-speed slider. */
    var speed = 1f

    private val dp = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(c).scaledTouchSlop.toFloat()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastX = 0f; private var lastY = 0f; private var lastT = 0L
    private var downX = 0f; private var downY = 0f; private var downT = 0L
    private var moved = false
    private var fingers = 0
    private var scrolling = false
    private var scrollAcc = 0f; private var hscrollAcc = 0f
    private var lastTapUp = 0L
    private var dragArmed = false; private var dragging = false
    private var longFired = false
    private val long = Runnable {
        if (!moved && fingers == 1 && !dragging) { longFired = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); onLongClick?.invoke() }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val now = SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fingers = 1; moved = false; scrolling = false; longFired = false
                downX = e.x; downY = e.y; downT = now
                lastX = e.x; lastY = e.y; lastT = e.eventTime
                dragArmed = now - lastTapUp < 300
                postDelayed(long, 600)
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                fingers = e.pointerCount; scrolling = true; removeCallbacks(long)
                lastX = avgX(e); lastY = avgY(e); scrollAcc = 0f; hscrollAcc = 0f
            }
            MotionEvent.ACTION_MOVE -> {
                if (scrolling) {
                    if (e.pointerCount < 2) return true
                    val x = avgX(e); val y = avgY(e)
                    scrollAcc += (y - lastY) / (22 * dp); hscrollAcc += (x - lastX) / (22 * dp)
                    lastX = x; lastY = y
                    val sy = scrollAcc.toInt(); val sx = hscrollAcc.toInt()
                    if (sy != 0 || sx != 0) { scrollAcc -= sy; hscrollAcc -= sx; onScroll?.invoke(-sx.toFloat(), sy.toFloat()) }
                    return true
                }
                if (!moved && hypot(e.x - downX, e.y - downY) > slop) {
                    moved = true; removeCallbacks(long)
                    // start from here, so crossing the slop does not make the arrow jump
                    lastX = e.x; lastY = e.y; lastT = e.eventTime
                    if (dragArmed) { dragging = true; onDrag?.invoke(true) }
                    return true
                }
                if (!moved) return true
                // every sample the screen recorded, not just the last one of the frame
                for (i in 0 until e.historySize) step(e.getHistoricalX(i), e.getHistoricalY(i), e.getHistoricalEventTime(i))
                step(e.x, e.y, e.eventTime)
            }
            MotionEvent.ACTION_POINTER_UP -> { /* stay in scroll mode until all fingers lift */ }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(long)
                if (dragging) { dragging = false; onDrag?.invoke(false) }
                else if (e.actionMasked == MotionEvent.ACTION_UP && !moved && !scrolling && !longFired && now - downT < 350) {
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onClick?.invoke(); lastTapUp = now
                }
                fingers = 0; scrolling = false; dragArmed = false
            }
        }
        return true
    }

    private fun step(x: Float, y: Float, t: Long) {
        val dx = (x - lastX) / dp; val dy = (y - lastY) / dp          // finger travel in dp
        val dt = (t - lastT).coerceIn(1, 50)
        lastX = x; lastY = y; lastT = t
        if (dx == 0f && dy == 0f) return
        val v = hypot(dx, dy) / dt                                   // dp per ms
        // Below 0.25 dp/ms (slow, aiming): flat gain. Above: grows with speed, up to 4x.
        val accel = if (v <= 0.25f) 1f else (1f + (v - 0.25f) * 2.6f).coerceAtMost(4f)
        val gain = 1.1f * speed * accel                               // TV pixels per dp at slow speed
        onMove?.invoke(dx * gain, dy * gain)
    }

    private fun avgX(e: MotionEvent): Float { var s = 0f; for (i in 0 until e.pointerCount) s += e.getX(i); return s / e.pointerCount }
    private fun avgY(e: MotionEvent): Float { var s = 0f; for (i in 0 until e.pointerCount) s += e.getY(i); return s / e.pointerCount }

    override fun onDraw(c: Canvas) {
        paint.color = 0xFF16202B.toInt()
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 24 * dp, 24 * dp, paint)
        paint.color = 0xFF5B6876.toInt(); paint.textAlign = Paint.Align.CENTER; paint.textSize = 13 * dp
        c.drawText("Move · tap to click · hold for long click", width / 2f, height - 38 * dp, paint)
        c.drawText("two fingers to scroll · tap then drag to drag", width / 2f, height - 18 * dp, paint)
    }
}
