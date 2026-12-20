package app.airtv.receiver

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var code: TextView
    private lateinit var info: TextView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val dp = resources.displayMetrics.density
        fun text(size: Float, color: Int) = TextView(this).apply { textSize = size; setTextColor(color); setPadding(0, (6 * dp).toInt(), 0, (6 * dp).toInt()) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF0B0F14.toInt())
            val p = (48 * dp).toInt(); setPadding(p, p / 2, p, p / 2)
        }
        root.addView(text(30f, Color.WHITE).apply { text = "Air TV Receiver"; typeface = Typeface.DEFAULT_BOLD })
        info = text(16f, 0xFF8B98A5.toInt()); root.addView(info)
        status = text(18f, Color.WHITE); root.addView(status)
        code = text(34f, 0xFF3DA9FC.toInt()).apply { typeface = Typeface.DEFAULT_BOLD }; root.addView(code)
        root.addView(text(15f, 0xFF8B98A5.toInt()).apply {
            text = "Open Air TV Remote on the phone (same Wi-Fi). It finds this TV by itself. The first time, type the 4-digit code shown here.\n" +
                "This receiver starts with the TV and keeps running, so you do not need to open it again."
        })
        val row = LinearLayout(this).apply { setPadding(0, (14 * dp).toInt(), 0, 0) }
        row.addView(Button(this).apply { text = "Retry key control"; setOnClickListener { service(LinkService.ACTION_RETRY) } })
        row.addView(Button(this).apply { text = "Forget paired phones"; setOnClickListener { service(LinkService.ACTION_FORGET) } })
        root.addView(row)
        setContentView(root)
        service(null)
    }

    private fun service(action: String?) { startForegroundService(Intent(this, LinkService::class.java).setAction(action)) }

    private fun address(): String {
        val out = ArrayList<String>()
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp || ni.isLoopback || ni.name.startsWith("tun") || ni.name.startsWith("dummy")) continue
                for (a in ni.inetAddresses) if (a is Inet4Address && a.isSiteLocalAddress) out.add(a.hostAddress ?: continue)
            }
        } catch (_: Exception) {}
        return if (out.isEmpty()) "not connected to a network" else out.joinToString(", ")
    }

    private fun refresh() {
        val phones = getSharedPreferences("airtv", Context.MODE_PRIVATE).getStringSet("tokens", emptySet())!!.size
        info.text = "TV name: ${LinkService.tvName(this)}   ·   Address: ${address()}   ·   Paired phones: $phones   ·   Connected now: ${Hub.clients}"
        status.text = if (Hub.ready) "● Ready. Keys, pointer and typing all work." else "○ ${Hub.status}"
        status.setTextColor(if (Hub.ready) 0xFF4ADE80.toInt() else 0xFFFBBF24.toInt())
        code.text = Hub.pairCode?.let { "Pairing code:  $it" } ?: ""
    }

    override fun onResume() { super.onResume(); Hub.listener = { refresh() }; refresh() }
    override fun onPause() { Hub.listener = null; super.onPause() }
}
