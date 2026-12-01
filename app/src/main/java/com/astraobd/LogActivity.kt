package com.astraobd

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/** Tela com o tráfego RX/TX e, no modo Terminal, o painel para enviar o que você quiser. */
class LogActivity : AppCompatActivity() {

    private val bg = Color.parseColor("#17181d")
    private val fg = Color.parseColor("#e6e6ea")
    private val dim = Color.parseColor("#9aa0a6")
    private val cyan = Color.parseColor("#22d3ee")
    private val green = Color.parseColor("#4ade80")
    private val amber = Color.parseColor("#fbbf24")

    private lateinit var view: TextView
    private lateinit var scroll: ScrollView
    private lateinit var btnPause: Button
    private lateinit var panel: ScrollView
    private lateinit var hint: TextView
    private lateinit var hexEdit: EditText
    private lateinit var chk: CheckBox
    private lateinit var gapEdit: EditText
    private lateinit var breakEdit: EditText
    private lateinit var addrEdit: EditText
    private lateinit var baudEdit: EditText
    private lateinit var repeatChk: CheckBox
    private lateinit var periodEdit: EditText
    private var paused = false
    private var shownVersion = -1
    private val handler = Handler(Looper.getMainLooper())

    // nome, bytes em hex, acrescentar checksum
    private val presets = listOf(
        Triple("Predefinidos", "", false),
        Triple("StartCommunication (fast init, ECU 33)", "C1 33 F1 81", true),
        Triple("OBD 01 00 (ISO 9141)", "68 6A F1 01 00", true),
        Triple("OBD 01 00 (KWP2000)", "C2 33 F1 01 00", true),
        Triple("OBD 01 0C rotação (ISO 9141)", "68 6A F1 01 0C", true),
        Triple("OBD 03 falhas (ISO 9141)", "68 6A F1 03", true),
        Triple("Byte 55 (teste de eco)", "55", false)
    )

    private val ticker = object : Runnable {
        override fun run() {
            if (!paused) refresh()
            handler.postDelayed(this, 300)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        setOnClickListener { onClick() }
    }

    private fun small(label: String): TextView = TextView(this).apply {
        text = label
        textSize = 13f
        setTextColor(fg)
        setPadding(dp(6), 0, dp(6), 0)
    }

    private fun field(initial: String, widthDp: Int, numeric: Boolean): EditText = EditText(this).apply {
        inputType = if (numeric) InputType.TYPE_CLASS_NUMBER
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        setText(initial)
        setTextColor(Color.BLACK)
        setBackgroundColor(Color.WHITE)
        textSize = 15f
        setPadding(dp(8), dp(5), dp(8), dp(5))
        layoutParams = if (widthDp > 0) LinearLayout.LayoutParams(dp(widthDp), ViewGroup.LayoutParams.WRAP_CONTENT)
        else LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
    }

    private fun hrow(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(4), 0, dp(4))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(button("Voltar") { finish() })
        btnPause = button("Pausar") { togglePause() }
        row.addView(btnPause)
        row.addView(button("Copiar") { copyAll() })
        row.addView(button("Enviar log") { shareAll() })
        row.addView(button("Limpar") { TrafficLog.clear(); refresh() })
        root.addView(row)

        root.addView(TextView(this).apply {
            text = "TX = enviado   RX = recebido (inclui o eco do cabo)"
            textSize = 12f
            setTextColor(dim)
            setPadding(0, dp(6), 0, dp(6))
        })

        view = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(dim)
            setTextIsSelectable(true)
        }
        scroll = ScrollView(this).apply {
            addView(view)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(scroll)

        hint = TextView(this).apply {
            text = "Para enviar bytes, volte e toque em Terminal na tela principal."
            textSize = 13f
            setTextColor(amber)
            setPadding(0, dp(6), 0, 0)
        }
        root.addView(hint)

        panel = ScrollView(this).apply {
            addView(buildPanel())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(220))
        }
        root.addView(panel)
        setContentView(root)
    }

    private fun buildPanel(): LinearLayout {
        val p = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        // linha 1: bytes + enviar
        val r1 = hrow()
        hexEdit = field("", 0, false)
        hexEdit.hint = "bytes em hex, ex: 68 6A F1 01 00"
        r1.addView(hexEdit)
        r1.addView(Button(this).apply {
            text = "Enviar"
            isAllCaps = false
            setOnClickListener { doSend() }
        })
        p.addView(r1)

        // linha 2: checksum, atraso, predefinidos
        val r2 = hrow()
        chk = CheckBox(this).apply {
            text = "+ checksum"
            setTextColor(fg)
        }
        r2.addView(chk)
        r2.addView(small("atraso entre bytes (ms)"))
        gapEdit = field("5", 60, true)
        r2.addView(gapEdit)
        p.addView(r2)

        val sp = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@LogActivity, android.R.layout.simple_spinner_dropdown_item, presets.map { it.first }
            )
            setBackgroundColor(Color.WHITE)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                    if (position > 0) {
                        hexEdit.setText(presets[position].second)
                        chk.isChecked = presets[position].third
                        setSelection(0)
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        p.addView(sp)

        // linha 3: repetir
        val r3 = hrow()
        repeatChk = CheckBox(this).apply {
            text = "repetir a cada"
            setTextColor(fg)
        }
        r3.addView(repeatChk)
        periodEdit = field("500", 70, true)
        r3.addView(periodEdit)
        r3.addView(small("ms"))
        r3.addView(Button(this).apply {
            text = "Parar repetição"
            isAllCaps = false
            setOnClickListener { Serial.stopRepeat() }
        })
        p.addView(r3)

        // linha 4: break e 5 baud
        val r4 = hrow()
        r4.addView(small("Break"))
        breakEdit = field("25", 60, true)
        r4.addView(breakEdit)
        r4.addView(small("ms"))
        r4.addView(Button(this).apply {
            text = "Enviar break"
            isAllCaps = false
            setOnClickListener { doBreak() }
        })
        p.addView(r4)

        val r5 = hrow()
        r5.addView(small("Endereço (hex)"))
        addrEdit = field("33", 60, false)
        r5.addView(addrEdit)
        r5.addView(Button(this).apply {
            text = "Enviar 5 baud"
            isAllCaps = false
            setOnClickListener { doFiveBaud() }
        })
        p.addView(r5)

        // linha 6: baud e fechar
        val r6 = hrow()
        r6.addView(small("Baud"))
        baudEdit = field("10400", 90, true)
        r6.addView(baudEdit)
        r6.addView(Button(this).apply {
            text = "Aplicar baud"
            isAllCaps = false
            setOnClickListener { doBaud() }
        })
        r6.addView(Button(this).apply {
            text = "Fechar terminal"
            isAllCaps = false
            setOnClickListener {
                Serial.close()
                updatePanel()
            }
        })
        p.addView(r6)
        return p
    }

    private fun updatePanel() {
        val on = Serial.manual
        panel.visibility = if (on) View.VISIBLE else View.GONE
        hint.visibility = if (on) View.GONE else View.VISIBLE
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show()
    }

    private fun parseHex(text: String): ByteArray? {
        val toks = ArrayList<String>()
        for (t in text.replace(",", " ").split(" ")) {
            if (t.isBlank()) continue
            val x = t.removePrefix("0x").removePrefix("0X")
            if (x.length > 2 && x.length % 2 == 0) {
                for (i in x.indices step 2) toks.add(x.substring(i, i + 2))
            } else {
                toks.add(x)
            }
        }
        val out = ByteArray(toks.size)
        for (i in toks.indices) {
            val v = toks[i].toIntOrNull(16) ?: return null
            if (v !in 0..255) return null
            out[i] = v.toByte()
        }
        return out
    }

    private fun inBackground(f: () -> Unit) {
        Thread {
            try {
                f()
            } catch (e: InterruptedException) {
                // cancelado
            } catch (e: Exception) {
                TrafficLog.add("Erro: " + (e.message ?: e.javaClass.simpleName))
            }
        }.start()
    }

    private fun doSend() {
        val d = parseHex(hexEdit.text.toString())
        if (d == null || d.isEmpty()) {
            toast("Bytes inválidos. Use hexadecimal, ex: 68 6A F1 01 00")
            return
        }
        val data = if (chk.isChecked) d + sum8(d) else d
        val gap = gapEdit.text.toString().toIntOrNull() ?: 5
        if (repeatChk.isChecked) {
            val period = (periodEdit.text.toString().toLongOrNull() ?: 500L).coerceAtLeast(20L)
            Serial.startRepeat(data, gap, period)
        } else {
            inBackground { Serial.send(data, gap) }
        }
    }

    private fun doBreak() {
        val ms = breakEdit.text.toString().toIntOrNull()
        if (ms == null || ms !in 1..5000) {
            toast("Tempo inválido (1 a 5000 ms)")
            return
        }
        inBackground { Serial.breakFor(ms) }
    }

    private fun doFiveBaud() {
        val a = addrEdit.text.toString().trim().toIntOrNull(16)
        if (a == null || a !in 0..255) {
            toast("Endereço inválido (hex de 00 a FF)")
            return
        }
        inBackground { Serial.fiveBaud(a) }
    }

    private fun doBaud() {
        val b = baudEdit.text.toString().trim().toIntOrNull()
        if (b == null || b !in 300..1000000) {
            toast("Baud inválido")
            return
        }
        inBackground { Serial.setBaud(b) }
    }

    override fun onResume() {
        super.onResume()
        shownVersion = -1
        updatePanel()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    private fun togglePause() {
        paused = !paused
        btnPause.text = if (paused) "Continuar" else "Pausar"
        if (!paused) refresh()
    }

    private fun refresh() {
        val v = TrafficLog.version
        if (v == shownVersion) return
        shownVersion = v
        val all = TrafficLog.snapshot()
        val lines = if (all.size > 500) all.subList(all.size - 500, all.size) else all
        val sb = SpannableStringBuilder()
        for (l in lines) {
            val start = sb.length
            sb.append(l).append('\n')
            val color = when {
                l.contains("  TX ") -> cyan
                l.contains("  RX ") -> green
                l.contains("===") || l.contains("Erro") -> amber
                else -> dim
            }
            sb.setSpan(ForegroundColorSpan(color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        view.text = sb
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun copyAll() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("log RX/TX", TrafficLog.text()))
        toast("Registro copiado")
    }

    private fun shareAll() {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, TrafficLog.text())
        }
        startActivity(Intent.createChooser(intent, "Enviar registro"))
    }
}
