package app.airtv.receiver

import android.os.Handler
import android.os.Looper

/** Live state shared between the service and the screen. */
object Hub {
    @Volatile var ready = false
    @Volatile var status = "Starting…"
    @Volatile var pairCode: String? = null
    @Volatile var clients = 0
    var listener: (() -> Unit)? = null
    private val main = Handler(Looper.getMainLooper())
    fun changed() { main.post { listener?.invoke() } }
}
