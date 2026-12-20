package app.airtv.receiver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.Base64
import android.widget.Toast
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/** Listens for phones on the Wi-Fi network and turns their commands into key, pointer and text input. */
class LinkService : Service() {
    companion object {
        const val PORT = 47830
        const val DISCOVERY_PORT = 47831
        const val ACTION_RETRY = "retry"
        const val ACTION_FORGET = "forget"

        fun tvName(c: Context): String =
            Settings.Global.getString(c.contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: Build.MODEL
        fun b64(s: String): String = Base64.encodeToString(s.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        fun unb64(s: String): String = try { String(Base64.decode(s, Base64.URL_SAFE)) } catch (_: Exception) { "Phone" }
    }

    private lateinit var prefs: SharedPreferences
    private lateinit var inject: InjectLink
    private lateinit var overlay: Overlay
    private lateinit var id: String
    private val clients = CopyOnWriteArrayList<Client>()
    private val main = Handler(Looper.getMainLooper())
    private val random = SecureRandom()
    @Volatile private var running = true
    @Volatile private var dragging = false
    private var server: ServerSocket? = null
    private var udp: DatagramSocket? = null
    private var mlock: WifiManager.MulticastLock? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = getSharedPreferences("airtv", Context.MODE_PRIVATE)
        id = prefs.getString("id", null) ?: UUID.randomUUID().toString().also { prefs.edit().putString("id", it).apply() }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("link", "Receiver", NotificationManager.IMPORTANCE_MIN))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        startForeground(1, Notification.Builder(this, "link").setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Air TV Receiver").setContentText("Waiting for the phone remote").setContentIntent(open).build())
        overlay = Overlay(this)
        inject = InjectLink(this) { ready -> clients.forEach { if (it.authed) it.send("ST ${if (ready) 1 else 0}") } }
        inject.start()
        try {
            mlock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createMulticastLock("airtv").apply { setReferenceCounted(false); acquire() }
        } catch (_: Exception) {}
        Thread({ acceptLoop() }, "accept").start()
        Thread({ discoveryLoop() }, "discovery").start()
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            ACTION_RETRY -> inject.kick()
            ACTION_FORGET -> { prefs.edit().remove("tokens").apply(); clients.forEach { it.close() }; Hub.changed() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        try { server?.close() } catch (_: Exception) {}
        try { udp?.close() } catch (_: Exception) {}
        clients.forEach { it.close() }
        inject.stop(); overlay.remove()
        try { mlock?.release() } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun acceptLoop() {
        while (running) {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(PORT))
                server = ss
                while (running) {
                    val s = ss.accept()
                    if (clients.size >= 8) { s.close(); continue }
                    Client(s).also { c -> clients.add(c); Thread({ c.run() }, "client").start() }
                }
            } catch (_: Exception) {
                if (running) Thread.sleep(2000)
            }
        }
    }

    /** Answers "AIRTV?" broadcasts so the phone finds the TV without typing an address. */
    private fun discoveryLoop() {
        while (running) {
            try {
                val ds = DatagramSocket(null)
                ds.reuseAddress = true
                ds.bind(InetSocketAddress(DISCOVERY_PORT))
                udp = ds
                val buf = ByteArray(64)
                while (running) {
                    val p = DatagramPacket(buf, buf.size)
                    ds.receive(p)
                    if (String(p.data, 0, p.length).trim() != "AIRTV?") continue
                    val reply = "AIRTV! $id ${b64(tvName(this))} $PORT".toByteArray()
                    ds.send(DatagramPacket(reply, reply.size, p.address, p.port))
                }
            } catch (_: Exception) {
                if (running) Thread.sleep(2000)
            }
        }
    }

    private fun tokens(): Set<String> = prefs.getStringSet("tokens", emptySet())!!

    private fun showCode(code: String?) {
        Hub.pairCode = code; Hub.changed()
        overlay.banner(code?.let { "Air TV Remote pairing code:  $it" })
        if (code != null && !Settings.canDrawOverlays(this)) main.post {
            Toast.makeText(this, "Air TV Remote pairing code: $code", Toast.LENGTH_LONG).show()
            try { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
    }

    private inner class Client(private val s: Socket) {
        @Volatile var authed = false
        private var name = "Phone"
        private var code: String? = null
        private var tries = 0

        fun send(l: String) {
            try { synchronized(this) { s.getOutputStream().write((l + "\n").toByteArray()); s.getOutputStream().flush() } } catch (_: Exception) {}
        }
        fun close() { try { s.close() } catch (_: Exception) {} }

        fun run() {
            try {
                s.tcpNoDelay = true
                s.keepAlive = true
                s.soTimeout = 20_000
                val r = BufferedReader(InputStreamReader(s.getInputStream()))
                while (true) {
                    val l = r.readLine() ?: break
                    if (l.length > 4096) break
                    if (authed) try { command(l) } catch (_: NumberFormatException) {} catch (_: IndexOutOfBoundsException) {}
                    else if (!handshake(l)) break
                }
            } catch (_: Exception) {
            } finally {
                close()
                clients.remove(this)
                if (code != null && Hub.pairCode == code) showCode(null)
                if (authed) { if (dragging) { dragging = false; overlay.point().let { (x, y) -> inject.send("TU $x $y") } }; Hub.clients = clients.count { it.authed }; Hub.changed() }
            }
        }

        private fun welcome() {
            authed = true
            s.soTimeout = 15_000
            send("OK $id ${b64(tvName(this@LinkService))} ${if (Hub.ready) 1 else 0}")
            Hub.clients = clients.count { it.authed }; Hub.changed()
        }

        private fun handshake(l: String): Boolean {
            val p = l.split(' ')
            when (p[0]) {
                "HELLO" -> {
                    if (p.size < 3) return false
                    name = unb64(p[1]).take(40).replace('|', ' ')
                    if (p[2].length >= 16 && tokens().any { it.substringBefore('|') == p[2] }) { welcome(); return true }
                    code = "%04d".format(random.nextInt(10000)); tries = 0
                    s.soTimeout = 120_000
                    showCode(code)
                    send("PAIR")
                }
                "CODE" -> {
                    val c = code ?: return false
                    if (p.size >= 2 && p[1] == c) {
                        val token = ByteArray(16).also { random.nextBytes(it) }.joinToString("") { "%02x".format(it) }
                        prefs.edit().putStringSet("tokens", tokens() + "$token|$name").apply()
                        code = null; showCode(null)
                        send("TOKEN $token")
                        welcome()
                    } else {
                        if (++tries >= 5) return false
                        send("NO")
                    }
                }
                "P" -> send("P")
                else -> return false
            }
            return true
        }

        private fun command(l: String) {
            val p = l.split(' ')
            when (p[0]) {
                "P" -> send("P")
                "K", "H" -> inject.send("${p[0]} ${p[1].toInt()}")
                "M" -> {
                    val dx = p[1].toFloat().coerceIn(-2000f, 2000f); val dy = p[2].toFloat().coerceIn(-2000f, 2000f)
                    val (x, y) = overlay.move(dx, dy)
                    if (dragging) inject.send("TM $x $y")
                }
                "C" -> overlay.move(0f, 0f).let { (x, y) -> inject.send("TAP $x $y") }
                "L" -> overlay.move(0f, 0f).let { (x, y) -> inject.send("LONG $x $y") }
                "TD" -> overlay.move(0f, 0f).let { (x, y) -> dragging = true; inject.send("TD $x $y") }
                "TU" -> if (dragging) overlay.point().let { (x, y) -> dragging = false; inject.send("TU $x $y") }
                "S" -> overlay.move(0f, 0f).let { (x, y) -> inject.send("S $x $y ${p[1].toFloat()} ${p[2].toFloat()}") }
                "T" -> if (p[1].all { it.isLetterOrDigit() || it == '-' || it == '_' || it == '=' }) inject.send("T ${p[1]}")
            }
        }
    }
}
