package app.airtv.receiver

import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import java.io.BufferedReader
import java.io.InputStreamReader
import java.lang.reflect.Method
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.system.exitProcess

/**
 * Runs outside the app, as the "shell" user, started through the TV's own ADB service:
 *   CLASSPATH=<apk> app_process /system/bin app.airtv.receiver.Injector <secret>
 * Only the shell user may inject key and touch events into other apps, so the receiver
 * hands every event to this process over a loopback socket. It serves one client (the
 * receiver, which must send the secret first) and exits when that client goes away.
 */
object Injector {
    const val PORT = 47832
    private lateinit var manager: Any
    private lateinit var inject: Method
    private var touchDown = 0L

    @JvmStatic
    fun main(args: Array<String>) {
        val secret = args[0]
        try { Looper.prepareMainLooper() } catch (_: Throwable) {}
        val cls = try { Class.forName("android.hardware.input.InputManagerGlobal") }
        catch (_: ClassNotFoundException) { Class.forName("android.hardware.input.InputManager") }
        manager = cls.getDeclaredMethod("getInstance").invoke(null)!!
        inject = manager.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)

        val server = ServerSocket(PORT, 4, InetAddress.getByName("127.0.0.1"))
        var served = false
        Thread { Thread.sleep(30_000); if (!served) exitProcess(0) }.start()
        while (true) {
            val s = server.accept()
            try {
                s.tcpNoDelay = true
                s.soTimeout = 3000
                val r = BufferedReader(InputStreamReader(s.getInputStream()))
                if (r.readLine() != secret) { s.close(); continue }
                s.soTimeout = 0
                served = true
                s.getOutputStream().apply { write("OK\n".toByteArray()); flush() }
                while (true) {
                    val l = r.readLine() ?: break
                    try { handle(l) } catch (t: Throwable) { System.err.println("airtv: $l: $t") }
                }
            } catch (_: Throwable) {}
            if (served) exitProcess(0)
        }
    }

    private fun send(e: InputEvent) { inject.invoke(manager, e, 0) }

    private fun key(code: Int, action: Int, down: Long, repeat: Int = 0, flags: Int = 0) =
        send(KeyEvent(down, SystemClock.uptimeMillis(), action, code, repeat, 0,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags, InputDevice.SOURCE_KEYBOARD))

    private fun touch(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) touchDown = now
        val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER })
        val coords = arrayOf(MotionEvent.PointerCoords().apply { this.x = x; this.y = y; pressure = 1f; size = 1f })
        val e = MotionEvent.obtain(touchDown, now, action, 1, props, coords, 0, 0, 1f, 1f, 0, 0,
            InputDevice.SOURCE_TOUCHSCREEN, 0)
        send(e); e.recycle()
    }

    private fun handle(l: String) {
        val p = l.split(' ')
        when (p[0]) {
            "K" -> { val t = SystemClock.uptimeMillis(); key(p[1].toInt(), KeyEvent.ACTION_DOWN, t); key(p[1].toInt(), KeyEvent.ACTION_UP, t) }
            "H" -> { // long press
                val code = p[1].toInt(); val t = SystemClock.uptimeMillis()
                key(code, KeyEvent.ACTION_DOWN, t)
                Thread {
                    Thread.sleep(550)
                    key(code, KeyEvent.ACTION_DOWN, t, 1, KeyEvent.FLAG_LONG_PRESS)
                    Thread.sleep(60)
                    key(code, KeyEvent.ACTION_UP, t)
                }.start()
            }
            "TAP" -> { val x = p[1].toFloat(); val y = p[2].toFloat(); touch(MotionEvent.ACTION_DOWN, x, y); touch(MotionEvent.ACTION_UP, x, y) }
            "LONG" -> {
                val x = p[1].toFloat(); val y = p[2].toFloat()
                touch(MotionEvent.ACTION_DOWN, x, y)
                Thread { Thread.sleep(750); touch(MotionEvent.ACTION_UP, x, y) }.start()
            }
            "TD" -> touch(MotionEvent.ACTION_DOWN, p[1].toFloat(), p[2].toFloat())
            "TM" -> touch(MotionEvent.ACTION_MOVE, p[1].toFloat(), p[2].toFloat())
            "TU" -> touch(MotionEvent.ACTION_UP, p[1].toFloat(), p[2].toFloat())
            "S" -> {
                val now = SystemClock.uptimeMillis()
                val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
                val coords = arrayOf(MotionEvent.PointerCoords().apply {
                    x = p[1].toFloat(); y = p[2].toFloat()
                    setAxisValue(MotionEvent.AXIS_HSCROLL, p[3].toFloat())
                    setAxisValue(MotionEvent.AXIS_VSCROLL, p[4].toFloat())
                })
                val e = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, props, coords, 0, 0, 1f, 1f, 0, 0,
                    InputDevice.SOURCE_MOUSE, 0)
                send(e); e.recycle()
            }
            "T" -> {
                val text = String(Base64.decode(p[1], Base64.URL_SAFE), Charsets.UTF_8)
                val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
                for (ch in text) {
                    val events = map.getEvents(charArrayOf(ch)) ?: continue
                    for (e in events) send(KeyEvent.changeTimeRepeat(e, SystemClock.uptimeMillis(), 0))
                }
            }
        }
    }
}
