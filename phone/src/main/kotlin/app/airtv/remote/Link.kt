package app.airtv.remote

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Base64
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

data class Tv(val id: String, val name: String, val host: String, val port: Int)

/**
 * The connection to the TV receiver. It connects the moment the app is on screen, drops when the app
 * leaves, and keeps retrying in between. Buttons pressed while it is (re)connecting are kept for a
 * moment and sent as soon as the link is up, so the first press after unlocking is not lost.
 */
class Link(private val ctx: Context, private val ui: Ui) {
    interface Ui {
        fun onState(state: State, tvName: String?, ready: Boolean)
        fun onNeedCode(wrong: Boolean)
    }
    enum class State { NO_TV, CONNECTING, PAIRING, CONNECTED }

    companion object {
        const val PORT = 47830
        const val DISCOVERY_PORT = 47831
        private fun b64(s: String) = Base64.encodeToString(s.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        private fun unb64(s: String) = try { String(Base64.decode(s, Base64.URL_SAFE)) } catch (_: Exception) { "TV" }

        /** Asks the network who is an Air TV Receiver. Blocks for about [ms]. */
        fun discover(ms: Int): List<Tv> {
            val found = LinkedHashMap<String, Tv>()
            try {
                DatagramSocket().use { ds ->
                    ds.broadcast = true
                    ds.soTimeout = 150
                    val probe = "AIRTV?".toByteArray()
                    val targets = LinkedHashSet<InetAddress>()
                    targets.add(InetAddress.getByName("255.255.255.255"))
                    try {
                        for (ni in NetworkInterface.getNetworkInterfaces()) {
                            if (!ni.isUp || ni.isLoopback) continue
                            for (ia in ni.interfaceAddresses) ia.broadcast?.let { targets.add(it) }
                        }
                    } catch (_: Exception) {}
                    val end = SystemClock.elapsedRealtime() + ms
                    var nextProbe = 0L
                    val buf = ByteArray(512)
                    while (SystemClock.elapsedRealtime() < end) {
                        if (SystemClock.elapsedRealtime() >= nextProbe) {
                            for (t in targets) try { ds.send(DatagramPacket(probe, probe.size, t, DISCOVERY_PORT)) } catch (_: Exception) {}
                            nextProbe = SystemClock.elapsedRealtime() + 300
                        }
                        try {
                            val p = DatagramPacket(buf, buf.size)
                            ds.receive(p)
                            val f = String(p.data, 0, p.length).trim().split(' ')
                            if (f.size >= 4 && f[0] == "AIRTV!") found[f[1]] = Tv(f[1], unb64(f[2]), p.address.hostAddress ?: continue, f[3].toIntOrNull() ?: PORT)
                        } catch (_: SocketTimeoutException) {}
                    }
                }
            } catch (_: Exception) {}
            return found.values.toList()
        }
    }

    private val prefs = ctx.getSharedPreferences("airtv", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val queue = LinkedBlockingQueue<Pair<Long, String>>()
    @Volatile private var active = false
    @Volatile private var socket: Socket? = null
    @Volatile private var thread: Thread? = null
    @Volatile var state = State.NO_TV; private set
    @Volatile var ready = false; private set

    val tvName: String? get() = prefs.getString("name", null)
    val host: String? get() = prefs.getString("host", null)

    fun start() {
        if (active) return
        active = true
        thread = Thread({ loop() }, "link").also { it.start() }
    }

    fun stop() {
        active = false
        try { socket?.close() } catch (_: Exception) {}
        thread?.interrupt()
        thread = null
    }

    /** Picks another TV (or the same one at a new address) and reconnects. */
    fun use(tv: Tv) {
        val same = tv.id.isNotEmpty() && tv.id == prefs.getString("id", null)
        prefs.edit().putString("host", tv.host).putInt("port", tv.port).putString("name", tv.name).putString("id", tv.id)
            .apply { if (!same) remove("token") }.apply()
        try { socket?.close() } catch (_: Exception) {}
        thread?.interrupt()
    }

    fun send(cmd: String) {
        if (queue.size < 200) queue.offer(Pair(SystemClock.elapsedRealtime(), cmd))
    }

    /** For the handshake only: goes out at once. */
    fun sendCode(code: String) = send("CODE $code")

    private fun set(s: State, r: Boolean = false) {
        state = s; ready = r
        val n = tvName
        main.post { ui.onState(s, n, r) }
    }

    private fun loop() {
        var failures = 0
        while (active) {
            try {
                var h = prefs.getString("host", null)
                if (h == null) {
                    set(State.NO_TV)
                    val tv = discover(900).firstOrNull()
                    if (tv == null) { Thread.sleep(600); continue }
                    prefs.edit().putString("host", tv.host).putInt("port", tv.port).putString("name", tv.name).putString("id", tv.id).apply()
                    h = tv.host
                }
                set(State.CONNECTING)
                val s = Socket()
                try {
                    s.connect(InetSocketAddress(h, prefs.getInt("port", PORT)), 1500)
                } catch (e: Exception) {
                    try { s.close() } catch (_: Exception) {}
                    if (e is InterruptedException) throw e
                    // The TV may have a new address: look for it by its id.
                    if (++failures >= 2) {
                        val id = prefs.getString("id", null)
                        discover(700).firstOrNull { it.id == id }?.let {
                            prefs.edit().putString("host", it.host).putInt("port", it.port).putString("name", it.name).apply()
                        }
                    }
                    Thread.sleep(if (failures < 4) 300 else 1000)
                    continue
                }
                failures = 0
                socket = s
                session(s)
            } catch (_: InterruptedException) {
            } catch (_: Exception) {
            } finally {
                try { socket?.close() } catch (_: Exception) {}
                socket = null
            }
            if (active) try { Thread.sleep(150) } catch (_: InterruptedException) {}
        }
        set(if (prefs.getString("host", null) == null) State.NO_TV else State.CONNECTING)
    }

    private fun session(s: Socket) {
        s.tcpNoDelay = true
        s.soTimeout = 9000
        val out = s.getOutputStream()
        fun write(l: String) { synchronized(out) { out.write((l + "\n").toByteArray()); out.flush() } }
        val phone = (Build.MODEL ?: "Phone")
        write("HELLO ${b64(phone)} ${prefs.getString("token", null) ?: "-"}")
        var authed = false
        val writer = Thread({
            try {
                while (!s.isClosed) {
                    val item = queue.poll(3, TimeUnit.SECONDS)
                    if (item == null) { write("P"); continue }
                    val isCode = item.second.startsWith("CODE ")
                    if (!authed && !isCode) { // wait for the handshake; keep only fresh presses
                        if (SystemClock.elapsedRealtime() - item.first < 2500) { Thread.sleep(20); queue.offer(item) }
                        continue
                    }
                    if (authed && isCode) continue
                    if (SystemClock.elapsedRealtime() - item.first > 2500) continue
                    write(item.second)
                }
            } catch (_: Exception) {
                try { s.close() } catch (_: Exception) {}
            }
        }, "link-writer")
        writer.start()
        try {
            val r = BufferedReader(InputStreamReader(s.getInputStream()))
            while (true) {
                val l = r.readLine() ?: break
                val p = l.split(' ')
                when (p[0]) {
                    "OK" -> {
                        if (p.size >= 3) prefs.edit().putString("id", p[1]).putString("name", unb64(p[2])).apply()
                        authed = true
                        s.soTimeout = 9000
                        set(State.CONNECTED, p.getOrNull(3) == "1")
                    }
                    "ST" -> set(State.CONNECTED, p.getOrNull(1) == "1")
                    "PAIR" -> { s.soTimeout = 120_000; set(State.PAIRING); main.post { ui.onNeedCode(false) } }
                    "NO" -> main.post { ui.onNeedCode(true) }
                    "TOKEN" -> prefs.edit().putString("token", p[1]).apply()
                }
            }
        } finally {
            try { s.close() } catch (_: Exception) {}
            writer.interrupt()
            // A token the TV no longer knows gets a fresh pairing next time; nothing to do here.
            if (active) set(State.CONNECTING)
        }
    }
}
