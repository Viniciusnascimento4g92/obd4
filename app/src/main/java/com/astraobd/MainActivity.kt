package com.astraobd

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber

class MainActivity : AppCompatActivity() {

    private val bg = Color.parseColor("#17181d")
    private val fg = Color.parseColor("#e6e6ea")
    private val dim = Color.parseColor("#9aa0a6")
    private val green = Color.parseColor("#4ade80")
    private val presets = listOf("Predefinições", "10400", "9600", "4800", "19200", "38400", "57600", "115200")
    private val initModes = listOf(
        "Início: 5 baud (ISO 9141 / KWP lento)",
        "Início: fast init (KWP2000 rápido)",
        "Início: autodetectar (testa endereços e bauds, ~1 min)"
    )

    private lateinit var status: TextView
    private lateinit var btnMain: Button
    private lateinit var btnDemo: Button
    private lateinit var spProto: Spinner
    private lateinit var spInit: Spinner
    private lateinit var baudEdit: EditText
    private lateinit var addrEdit: EditText
    private val valueViews = HashMap<Int, TextView>()

    @Volatile private var running = false
    @Volatile private var action: String? = null
    private var worker: Thread? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildUi())
    }

    override fun onDestroy() {
        running = false
        worker?.interrupt()
        Serial.close()
        super.onDestroy()
    }

    // ---------- tela ----------
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun button(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        setOnClickListener { onClick() }
    }

    private fun fullSpinner(items: List<String>, sel: Int): Spinner = Spinner(this).apply {
        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, items)
        setSelection(sel.coerceIn(0, items.size - 1))
        setBackgroundColor(Color.WHITE)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) }
    }

    private fun label(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(fg)
        setPadding(0, 0, dp(8), 0)
    }

    private fun field(initial: String, widthDp: Int, numeric: Boolean): EditText = EditText(this).apply {
        inputType = if (numeric) InputType.TYPE_CLASS_NUMBER
        else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        setText(initial)
        setTextColor(Color.BLACK)
        setBackgroundColor(Color.WHITE)
        textSize = 16f
        setPadding(dp(8), dp(6), dp(8), dp(6))
        layoutParams = LinearLayout.LayoutParams(dp(widthDp), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun buildUi(): ScrollView {
        val prefs = getSharedPreferences("astra", Context.MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnMain = button("Conectar KKL") { onKkl() }
        btnDemo = button("Demo") { onDemo() }
        row1.addView(btnMain)
        row1.addView(btnDemo)
        row1.addView(button("RX / TX") {
            startActivity(Intent(this@MainActivity, LogActivity::class.java))
        })
        root.addView(row1)

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(button("Falhas") { requestAction("dtc") })
        row2.addView(button("Apagar falhas") { confirmClear() })
        row2.addView(button("Terminal") { onTerminal() })
        root.addView(row2)

        // baud manual + predefinições
        val baudRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        baudRow.addView(label("Baud:"))
        baudEdit = field(prefs.getInt("baud", 10400).toString(), 100, true)
        baudRow.addView(baudEdit)
        val presetSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, presets)
            setBackgroundColor(Color.WHITE)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, v: View?, position: Int, id: Long) {
                    if (position > 0) {
                        baudEdit.setText(presets[position])
                        setSelection(0)
                    }
                }

                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(10)
            }
        }
        baudRow.addView(presetSpinner)
        root.addView(baudRow)

        // endereço da ECU + tipo de início
        val initRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        initRow.addView(label("Endereço (hex):"))
        addrEdit = field(prefs.getString("addr", "33") ?: "33", 70, false)
        initRow.addView(addrEdit)
        root.addView(initRow)

        spInit = fullSpinner(initModes, prefs.getInt("init", 0))
        root.addView(spInit)
        spProto = fullSpinner(
            listOf("Protocolo: automático", "ISO 9141-2", "KWP2000 (ISO 14230)"), prefs.getInt("fmt", 0)
        )
        root.addView(spProto)

        status = TextView(this).apply {
            text = "Ligue a ignição, conecte o cabo KKL (adaptador OTG), ajuste o que precisar e toque em Conectar KKL. Ou teste no Demo."
            textSize = 14f
            setTextColor(fg)
            setPadding(0, dp(8), 0, dp(8))
        }
        root.addView(status)

        for (p in LIVE_PIDS) {
            val name = TextView(this).apply {
                text = p.name
                textSize = 13f
                setTextColor(dim)
            }
            val value = TextView(this).apply {
                text = "—"
                textSize = 32f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(green)
                setPadding(0, 0, 0, dp(8))
            }
            root.addView(name)
            root.addView(value)
            valueViews[p.id] = value
        }
        return ScrollView(this).apply {
            setBackgroundColor(bg)
            addView(root)
        }
    }

    private fun setStatus(s: String) {
        runOnUiThread { status.text = s }
    }

    private fun log(s: String) {
        TrafficLog.add(s)
    }

    private fun showDialog(title: String, msg: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(msg).setPositiveButton("OK", null).show()
    }

    private fun updateButtons() {
        btnMain.text = if (running) "Parar" else "Conectar KKL"
        btnDemo.isEnabled = !running
    }

    private fun formatValue(v: Double, unit: String): String {
        val digits = when (unit) {
            "rpm", "km/h", "kPa" -> "%.0f"
            "V" -> "%.2f"
            else -> "%.1f"
        }
        return digits.format(v) + " " + unit
    }

    // ---------- ações ----------
    private fun onAutoFound(c: KConfig) {
        getSharedPreferences("astra", Context.MODE_PRIVATE).edit()
            .putInt("baud", c.baud)
            .putString("addr", "%02X".format(c.addr))
            .putInt("init", if (c.fast) 1 else 0)
            .apply()
        runOnUiThread {
            baudEdit.setText(c.baud.toString())
            addrEdit.setText("%02X".format(c.addr))
            spInit.setSelection(if (c.fast) 1 else 0)
        }
    }

    /** Abre a porta serial do cabo USB (pede permissão se precisar). Devolve null se não der. */
    private fun openPort(): UsbSerialPort? {
        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        val drivers = UsbSerialProber.getDefaultProber().findAllDrivers(manager)
        if (drivers.isEmpty()) {
            setStatus("Nenhum cabo USB encontrado. Ligue o cabo KKL ao celular com um adaptador OTG.")
            return null
        }
        val driver = drivers[0]
        if (!manager.hasPermission(driver.device)) {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pi = PendingIntent.getBroadcast(
                this, 0, Intent("com.astraobd.USB_PERMISSION").setPackage(packageName), flags
            )
            manager.requestPermission(driver.device, pi)
            setStatus("Autorize o acesso ao cabo USB e toque no botão de novo.")
            return null
        }
        val connection = manager.openDevice(driver.device)
        if (connection == null) {
            setStatus("Não consegui abrir o cabo USB.")
            return null
        }
        val port = driver.ports[0]
        try {
            port.open(connection)
        } catch (e: Exception) {
            setStatus("Erro ao abrir a porta serial: " + (e.message ?: e.javaClass.simpleName))
            return null
        }
        return port
    }

    /** Terminal: abre a porta sem iniciar a ECU, para você enviar os bytes que quiser. */
    private fun onTerminal() {
        if (running) {
            setStatus("Pare a conexão (botão Parar) antes de abrir o terminal.")
            return
        }
        val baud = baudEdit.text.toString().trim().toIntOrNull()
        if (baud == null || baud !in 300..1000000) {
            setStatus("Baud inválido. Use um número entre 300 e 1000000 (o comum é 10400).")
            return
        }
        Serial.close()
        val port = openPort() ?: return
        try {
            Serial.open(port, baud)
        } catch (e: Exception) {
            setStatus("Erro ao abrir o terminal: " + (e.message ?: e.javaClass.simpleName))
            return
        }
        getSharedPreferences("astra", Context.MODE_PRIVATE).edit().putInt("baud", baud).apply()
        startActivity(Intent(this@MainActivity, LogActivity::class.java))
    }

    private fun onKkl() {
        if (running) {
            running = false
            worker?.interrupt()
            return
        }
        val baud = baudEdit.text.toString().trim().toIntOrNull()
        if (baud == null || baud !in 300..1000000) {
            setStatus("Baud inválido. Use um número entre 300 e 1000000 (o comum é 10400).")
            return
        }
        val addr = addrEdit.text.toString().trim().toIntOrNull(16)
        if (addr == null || addr !in 0..255) {
            setStatus("Endereço inválido. Use hexadecimal de 00 a FF (o padrão é 33).")
            return
        }
        Serial.close()
        val port = openPort() ?: return
        val fmt = spProto.selectedItemPosition
        val mode = spInit.selectedItemPosition
        getSharedPreferences("astra", Context.MODE_PRIVATE).edit()
            .putInt("baud", baud)
            .putString("addr", "%02X".format(addr))
            .putInt("init", mode)
            .putInt("fmt", fmt)
            .apply()
        val link: ObdLink = if (mode == 2) {
            val auto = AutoLink(port, baud, fmt)
            auto.progress = { s -> setStatus(s) }
            auto.onFound = { c -> onAutoFound(c) }
            auto
        } else {
            KLineLink(port, KConfig(baud, fmt, addr, mode == 1))
        }
        start(link)
    }

    private fun onDemo() {
        if (!running) {
            Serial.close()
            start(DemoLink())
        }
    }

    private fun requestAction(a: String) {
        if (!running) {
            setStatus("Conecte primeiro (KKL ou Demo).")
            return
        }
        action = a
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle("Apagar falhas")
            .setMessage("Isso apaga os códigos de falha da memória da ECU. Continuar?")
            .setPositiveButton("Apagar") { _, _ -> requestAction("clear") }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun runAction(link: ObdLink, a: String) {
        if (a == "dtc") {
            val codes = link.readDtcs()
            runOnUiThread {
                showDialog("Falhas (DTC)", if (codes.isEmpty()) "Nenhuma falha armazenada." else codes.joinToString("\n"))
            }
        } else if (a == "clear") {
            val ok = link.clearDtcs()
            runOnUiThread {
                showDialog("Apagar falhas", if (ok) "Comando enviado. Confira em Falhas." else "A ECU não confirmou.")
            }
        }
    }

    private fun show(p: Pid, v: Double?) {
        runOnUiThread { valueViews[p.id]?.text = if (v == null) "—" else formatValue(v, p.unit) }
    }

    private fun start(link: ObdLink) {
        running = true
        updateButtons()
        log("=== nova conexão ===")
        worker = Thread {
            try {
                setStatus("Conectando à ECU (inicialização lenta, cerca de 4 s)...")
                val info = link.connect { log(it) }
                setStatus("Conectado: $info")
                log("Conectado: $info")
                val sup = link.supportedPids()
                log("PIDs suportados: " + sup.sorted().joinToString(" ") { "%02X".format(it) })
                val use = LIVE_PIDS.filter { sup.contains(it.id) }.ifEmpty { LIVE_PIDS }
                var fails = 0
                while (running) {
                    val a = action
                    if (a != null) {
                        action = null
                        runAction(link, a)
                    }
                    var ok = 0
                    for (p in use) {
                        if (!running) break
                        val d = link.readPid(p.id)
                        if (d != null && d.size >= p.bytes) {
                            ok++
                            show(p, p.calc(d))
                        } else {
                            show(p, null)
                        }
                    }
                    if (ok == 0) {
                        fails++
                        if (fails >= 3) {
                            setStatus("A ECU parou de responder. Veja a tela RX / TX e tente de novo.")
                            log("Erro: a ECU parou de responder")
                            break
                        }
                    } else {
                        fails = 0
                    }
                }
            } catch (e: InterruptedException) {
                // parado pelo usuário
            } catch (e: Exception) {
                val msg = e.message ?: e.javaClass.simpleName
                setStatus("Erro: $msg")
                log("Erro: $msg")
            } finally {
                try {
                    link.close()
                } catch (e: Exception) {
                }
                running = false
                runOnUiThread { updateButtons() }
            }
        }
        worker?.start()
    }
}
