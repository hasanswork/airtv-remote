package app.airtv.remote

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.Base64
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

class MainActivity : Activity(), Link.Ui {
    private lateinit var link: Link
    private lateinit var status: TextView
    private lateinit var dpad: DpadView
    private lateinit var pad: TouchpadView
    private lateinit var padBox: LinearLayout
    private lateinit var modeBtn: TextView
    private lateinit var typeBox: LinearLayout
    private lateinit var typeField: EditText
    private lateinit var extraRows: List<View>
    private var codeDialog: AlertDialog? = null
    private var typed = ""
    private var suppress = false
    private val dp by lazy { resources.displayMetrics.density }
    private val prefs by lazy { getSharedPreferences("airtv", Context.MODE_PRIVATE) }

    private fun d(v: Int) = (v * dp).toInt()
    private fun key(code: Int) = link.send("K $code")

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        // Usable straight from the lock screen: no unlock needed to press a button.
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true)
        link = Link(this, this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0B0F14.toInt())
            setPadding(d(16), d(10), d(16), d(14))
            fitsSystemWindows = true
        }

        status = TextView(this).apply {
            textSize = 15f; setTextColor(0xFFE6EDF3.toInt()); gravity = Gravity.CENTER_VERTICAL
            setPadding(d(14), 0, d(14), 0); background = box(0xFF111922.toInt(), 0xFF1B2733.toInt())
            maxLines = 2
            setOnClickListener { pickTv() }
        }
        root.addView(status, LinearLayout.LayoutParams(MATCH_PARENT, d(46)))

        modeBtn = button("TOUCHPAD") { setMode(!prefs.getBoolean("touchpad", false)) }
        root.addView(row(button("POWER", hold = true) { key(26) }, button("KEYBOARD") { toggleTyping() }, modeBtn))

        // typing row: the phone's own keyboard, every letter goes to the TV as you type
        typeField = EditText(this).apply {
            hint = "Type here. It appears on the TV"
            setHintTextColor(0xFF5B6876.toInt()); setTextColor(0xFFE6EDF3.toInt()); textSize = 16f
            setSingleLine(); inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            background = box(0xFF16202B.toInt(), 0xFF16202B.toInt()); setPadding(d(12), 0, d(12), 0)
            setOnEditorActionListener { _, _, _ -> enter(); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable) {
                    val now = s.toString()
                    if (!suppress) {
                        var i = 0
                        while (i < typed.length && i < now.length && typed[i] == now[i]) i++
                        repeat(typed.length - i) { key(67) }
                        if (now.length > i) link.send("T " + Base64.encodeToString(now.substring(i).toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP))
                    }
                    typed = now
                }
            })
        }
        typeBox = LinearLayout(this).apply { visibility = View.GONE; gravity = Gravity.CENTER_VERTICAL }
        typeBox.addView(typeField, LinearLayout.LayoutParams(0, d(48), 1f))
        typeBox.addView(button("DEL", repeat = true) { if (typeField.length() > 0) typeField.text.delete(typeField.length() - 1, typeField.length()) else key(67) },
            LinearLayout.LayoutParams(d(60), d(48)).apply { leftMargin = d(8) })
        typeBox.addView(button("ENTER") { enter() }, LinearLayout.LayoutParams(d(72), d(48)).apply { leftMargin = d(8) })
        root.addView(typeBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = d(10) })

        // middle: direction pad or touchpad
        dpad = DpadView(this).apply { onKey = { code, long -> link.send(if (long) "H $code" else "K $code") } }
        pad = TouchpadView(this).apply {
            onMove = { dx, dy -> link.send("M %.2f %.2f".format(java.util.Locale.US, dx, dy)) }
            onClick = { link.send("C") }
            onLongClick = { link.send("L") }
            onScroll = { dx, dy -> link.send("S %.0f %.0f".format(java.util.Locale.US, dx, dy)) }
            onDrag = { down -> link.send(if (down) "TD" else "TU") }
        }
        val speedLabel = TextView(this).apply { textSize = 12f; setTextColor(0xFF8B98A5.toInt()) }
        val speedBar = SeekBar(this).apply {
            max = 21 // 0.4x .. 2.5x in steps of 0.1
            progress = Math.round((prefs.getFloat("speed", 1f) - 0.4f) * 10)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, v: Int, user: Boolean) {
                    val s = 0.4f + v / 10f
                    pad.speed = s; speedLabel.text = "Arrow speed %.1f×".format(s)
                    if (user) prefs.edit().putFloat("speed", s).apply()
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        pad.speed = prefs.getFloat("speed", 1f); speedLabel.text = "Arrow speed %.1f×".format(pad.speed)
        val speedRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        speedRow.addView(speedLabel, LinearLayout.LayoutParams(d(110), WRAP_CONTENT))
        speedRow.addView(speedBar, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        padBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        padBox.addView(pad, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        padBox.addView(speedRow, LinearLayout.LayoutParams(MATCH_PARENT, d(36)))
        val middle = FrameLayout(this)
        middle.addView(dpad, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER))
        middle.addView(padBox, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(middle, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = d(14); bottomMargin = d(4) })

        root.addView(row(button("BACK") { key(4) }, button("HOME") { key(3) }, button("MENU") { key(82) }))
        val vol = row(button("VOL −", repeat = true) { key(25) }, button("MUTE") { key(164) }, button("VOL +", repeat = true) { key(24) })
        val media = row(button("REW", repeat = true) { key(89) }, button("PLAY / PAUSE") { key(85) }, button("FWD", repeat = true) { key(90) })
        root.addView(vol); root.addView(media)
        extraRows = listOf(vol, media)

        setContentView(root)
        setMode(prefs.getBoolean("touchpad", false))
        onState(link.state, link.tvName, false)
    }

    private fun box(normal: Int, pressed: Int) = StateListDrawable().apply {
        fun g(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = 14 * dp }
        addState(intArrayOf(android.R.attr.state_pressed), g(pressed)); addState(intArrayOf(), g(normal))
    }

    /** A key that fires the moment the finger lands (no wait for release). [repeat] keys repeat while held; [hold] keys need a short hold. */
    private fun button(label: String, repeat: Boolean = false, hold: Boolean = false, action: () -> Unit): TextView {
        val t = TextView(this).apply {
            text = label; textSize = 13f; typeface = Typeface.DEFAULT_BOLD; letterSpacing = 0.06f
            setTextColor(if (hold) 0xFFF87171.toInt() else 0xFFE6EDF3.toInt()); gravity = Gravity.CENTER
            background = box(0xFF16202B.toInt(), 0xFF2B4560.toInt())
        }
        val again = object : Runnable { override fun run() { action(); t.postDelayed(this, 110) } }
        val fire = Runnable { t.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); action() }
        t.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    if (hold) t.postDelayed(fire, 450) else action()
                    if (repeat) t.postDelayed(again, 400)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { v.isPressed = false; t.removeCallbacks(again); t.removeCallbacks(fire) }
            }
            true
        }
        return t
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, d(54)).apply { topMargin = d(10) }
        views.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { if (i > 0) leftMargin = d(10) }) }
    }

    private fun setMode(touchpad: Boolean) {
        prefs.edit().putBoolean("touchpad", touchpad).apply()
        padBox.visibility = if (touchpad) View.VISIBLE else View.GONE
        dpad.visibility = if (touchpad) View.GONE else View.VISIBLE
        modeBtn.text = if (touchpad) "ARROW KEYS" else "TOUCHPAD"
    }

    private fun toggleTyping() {
        val show = typeBox.visibility != View.VISIBLE
        typeBox.visibility = if (show) View.VISIBLE else View.GONE
        extraRows.forEach { it.visibility = if (show) View.GONE else View.VISIBLE }
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        if (show) { typeField.requestFocus(); typeField.post { imm.showSoftInput(typeField, 0) } }
        else { imm.hideSoftInputFromWindow(typeField.windowToken, 0); clearTyped() }
    }

    private fun clearTyped() { suppress = true; typeField.setText(""); suppress = false }
    private fun enter() { key(66); clearTyped() }

    // phone volume buttons = TV volume
    override fun onKeyDown(code: Int, e: KeyEvent): Boolean = when (code) {
        KeyEvent.KEYCODE_VOLUME_UP -> { key(24); true }
        KeyEvent.KEYCODE_VOLUME_DOWN -> { key(25); true }
        else -> super.onKeyDown(code, e)
    }
    override fun onKeyUp(code: Int, e: KeyEvent): Boolean =
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) true else super.onKeyUp(code, e)

    override fun onBackPressed() {
        if (typeBox.visibility == View.VISIBLE) toggleTyping() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onStart() { super.onStart(); link.start() }
    override fun onStop() { link.stop(); super.onStop() }

    override fun onState(state: Link.State, tvName: String?, ready: Boolean) {
        val name = tvName ?: "TV"
        val (dot, text) = when (state) {
            Link.State.CONNECTED -> if (ready) 0xFF4ADE80.toInt() to name
                else 0xFFFBBF24.toInt() to "$name: open Air TV Receiver on the TV to finish setup"
            Link.State.PAIRING -> 0xFFFBBF24.toInt() to "$name: enter the code shown on the TV"
            Link.State.CONNECTING -> 0xFFFBBF24.toInt() to "Connecting to $name…  (tap to change)"
            Link.State.NO_TV -> 0xFFF87171.toInt() to "Looking for the TV on this Wi-Fi…  (tap to enter its address)"
        }
        status.text = "●  $text"
        status.setTextColor(0xFFE6EDF3.toInt())
        (status.text as? CharSequence)?.let {
            val s = android.text.SpannableString(it)
            s.setSpan(android.text.style.ForegroundColorSpan(dot), 0, 1, 0)
            status.text = s
        }
        if (state != Link.State.PAIRING) { codeDialog?.dismiss(); codeDialog = null }
    }

    override fun onNeedCode(wrong: Boolean) {
        codeDialog?.dismiss()
        val field = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; textSize = 24f; gravity = Gravity.CENTER; hint = "0000" }
        val box = FrameLayout(this).apply { setPadding(d(24), d(8), d(24), 0); addView(field) }
        codeDialog = AlertDialog.Builder(this)
            .setTitle(if (wrong) "Wrong code, try again" else "Pair with the TV")
            .setMessage("Type the 4-digit code shown on the TV screen.")
            .setView(box)
            .setPositiveButton("Pair") { _, _ -> link.sendCode(field.text.toString().trim()) }
            .setNegativeButton("Cancel", null)
            .create().also {
                it.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
                it.show(); field.requestFocus()
            }
    }

    private fun pickTv() {
        val dialog = AlertDialog.Builder(this).setTitle("Choose TV").setMessage("Searching this Wi-Fi…")
            .setNeutralButton("Enter address") { _, _ -> askAddress() }.setNegativeButton("Close", null).show()
        Thread {
            val found = Link.discover(1300)
            runOnUiThread {
                if (!dialog.isShowing || isFinishing) return@runOnUiThread
                dialog.dismiss()
                val names = found.map { "${it.name}   ${it.host}" }.toTypedArray()
                val b = AlertDialog.Builder(this).setTitle(if (found.isEmpty()) "No TV found" else "Choose TV")
                    .setNeutralButton("Enter address") { _, _ -> askAddress() }.setNegativeButton("Close", null)
                if (found.isEmpty()) b.setMessage("Make sure Air TV Receiver is installed and opened once on the TV, and the phone is on the same Wi-Fi.")
                else b.setItems(names) { _, i -> link.use(found[i]) }
                b.show()
            }
        }.start()
    }

    private fun askAddress() {
        val field = EditText(this).apply { inputType = InputType.TYPE_CLASS_PHONE; hint = "192.168.0.50"; setText(link.host ?: "") }
        val box = FrameLayout(this).apply { setPadding(d(24), d(8), d(24), 0); addView(field) }
        AlertDialog.Builder(this).setTitle("TV address").setMessage("Shown on the TV in Air TV Receiver.").setView(box)
            .setPositiveButton("Connect") { _, _ ->
                val h = field.text.toString().trim()
                if (h.isNotEmpty()) link.use(Tv("", h, h, Link.PORT))
            }.setNegativeButton("Cancel", null).show()
    }
}
