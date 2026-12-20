package app.airtv.receiver

import android.content.Context
import dadb.AdbKeyPair
import dadb.Dadb
import java.io.File
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom

/** Keeps the injector process running (starting it through local ADB) and passes events to it. */
class InjectLink(private val ctx: Context, private val onReady: (Boolean) -> Unit) {
    @Volatile private var out: OutputStream? = null
    @Volatile private var running = true
    private val lock = Object()
    private val secret: String by lazy {
        val p = ctx.getSharedPreferences("airtv", Context.MODE_PRIVATE)
        p.getString("secret", null) ?: ByteArray(16).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }.also { p.edit().putString("secret", it).apply() }
    }

    fun start() { Thread({ loop() }, "inject-link").start() }
    fun stop() { running = false; kick() }
    fun kick() { synchronized(lock) { lock.notifyAll() } }

    fun send(line: String) {
        val o = out ?: return
        try { synchronized(this) { o.write((line + "\n").toByteArray()); o.flush() } } catch (_: Exception) {}
    }

    private fun setState(ready: Boolean, status: String) {
        val was = Hub.ready
        Hub.ready = ready; Hub.status = status; Hub.changed()
        if (was != ready) onReady(ready)
    }

    private fun connect(): Socket? = try {
        val s = Socket()
        s.connect(InetSocketAddress("127.0.0.1", Injector.PORT), 800)
        s.tcpNoDelay = true
        s.soTimeout = 3000
        s.getOutputStream().apply { write("$secret\n".toByteArray()); flush() }
        val ok = ByteArray(3)
        var n = 0
        while (n < 3) { val r = s.getInputStream().read(ok, n, 3 - n); if (r < 0) break; n += r }
        if (n == 3 && String(ok) == "OK\n") { s.soTimeout = 0; s } else { s.close(); null }
    } catch (_: Exception) { null }

    private fun loop() {
        var delay = 1500L
        while (running) {
            var s = connect()
            if (s == null && launch()) {
                val until = System.currentTimeMillis() + 8000
                while (s == null && System.currentTimeMillis() < until) { Thread.sleep(250); s = connect() }
                if (s == null) setState(false, "Key control did not start. Retrying…")
            }
            if (s != null) {
                delay = 1500
                out = s.getOutputStream()
                setState(true, "Ready")
                try { val i = s.getInputStream(); while (i.read() >= 0) { /* wait for the injector to go away */ } } catch (_: Exception) {}
                out = null
                try { s.close() } catch (_: Exception) {}
                if (running) setState(false, "Restarting key control…")
            } else {
                synchronized(lock) { lock.wait(delay) }
                delay = (delay * 2).coerceAtMost(20_000)
            }
        }
    }

    /** Starts the injector through the TV's own ADB service on 127.0.0.1:5555. */
    private fun launch(): Boolean {
        return try {
            val dir = File(ctx.filesDir, "adb").apply { mkdirs() }
            val priv = File(dir, "adbkey"); val pub = File(dir, "adbkey.pub")
            if (!priv.exists() || !pub.exists()) AdbKeyPair.generate(priv, pub)
            setState(false, "Connecting to the TV's ADB service. If a box asks to allow debugging, tick \"Always allow\" and choose Allow.")
            // Fail fast when nothing listens, before the (blocking) ADB handshake.
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", 5555), 1500) }
            val apk = ctx.applicationInfo.sourceDir
            val pkg = ctx.packageName
            val cmd = "appops set $pkg SYSTEM_ALERT_WINDOW allow; " +
                "(CLASSPATH=$apk nohup app_process /system/bin --nice-name=airtv_inject " +
                "${Injector::class.java.name} $secret </dev/null >/dev/null 2>&1 &)"
            // The read timeout also bounds the wait for the "Allow debugging" box.
            Dadb.create("127.0.0.1", 5555, AdbKeyPair.read(priv, pub), 2000, 40_000).use { it.shell(cmd) }
            true
        } catch (e: java.net.ConnectException) {
            setState(false, "ADB debugging over network is off on this TV. Turn on Developer options → ADB / Network debugging, then choose Retry.")
            false
        } catch (e: java.net.SocketTimeoutException) {
            setState(false, "Debugging was not allowed yet. When the box appears, tick \"Always allow\" and choose Allow. Asking again…")
            false
        } catch (e: Exception) {
            setState(false, "Could not reach the TV's ADB service (${e.javaClass.simpleName}). Retrying…")
            false
        }
    }
}
