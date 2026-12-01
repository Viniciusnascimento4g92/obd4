package com.astraobd

import com.hoho.android.usbserial.driver.UsbSerialPort
import java.io.ByteArrayOutputStream
import kotlin.math.sin

/** Conexão com a ECU (cabo KKL real ou demo). Todas as chamadas bloqueiam: use fora da thread da tela. */
interface ObdLink {
    fun connect(log: (String) -> Unit): String
    fun supportedPids(): Set<Int>
    fun readPid(pid: Int): ByteArray?
    fun readDtcs(): List<String>
    fun clearDtcs(): Boolean
    fun close()
}

class Pid(
    val id: Int,
    val name: String,
    val unit: String,
    val bytes: Int,
    val calc: (ByteArray) -> Double
)

fun u(b: ByteArray, i: Int): Int = b[i].toInt() and 0xFF

fun hexOf(b: ByteArray): String = b.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

fun sum8(b: ByteArray): Byte = (b.sumOf { it.toInt() and 0xFF } and 0xFF).toByte()

/** Parâmetros do modo 01 (SAE J1979) mostrados em tempo real. */
val LIVE_PIDS = listOf(
    Pid(0x0C, "Rotação do motor", "rpm", 2) { (u(it, 0) * 256 + u(it, 1)) / 4.0 },
    Pid(0x0D, "Velocidade", "km/h", 1) { u(it, 0).toDouble() },
    Pid(0x05, "Temperatura do líquido de arrefecimento", "°C", 1) { u(it, 0) - 40.0 },
    Pid(0x0F, "Temperatura do ar de admissão", "°C", 1) { u(it, 0) - 40.0 },
    Pid(0x0B, "Pressão do coletor (MAP)", "kPa", 1) { u(it, 0).toDouble() },
    Pid(0x11, "Posição da borboleta", "%", 1) { u(it, 0) * 100.0 / 255.0 },
    Pid(0x04, "Carga calculada do motor", "%", 1) { u(it, 0) * 100.0 / 255.0 },
    Pid(0x0E, "Avanço de ignição", "°", 1) { u(it, 0) / 2.0 - 64.0 },
    Pid(0x06, "Correção de combustível curta (banco 1)", "%", 1) { (u(it, 0) - 128) * 100.0 / 128.0 },
    Pid(0x07, "Correção de combustível longa (banco 1)", "%", 1) { (u(it, 0) - 128) * 100.0 / 128.0 },
    Pid(0x14, "Sonda lambda B1S1", "V", 2) { u(it, 0) / 200.0 },
    Pid(0x42, "Tensão do módulo (bateria)", "V", 2) { (u(it, 0) * 256 + u(it, 1)) / 1000.0 }
)

/** Parâmetros de uma conexão K-Line. */
class KConfig(
    val baud: Int,
    val format: Int,            // 0 = automático, 1 = ISO 9141-2, 2 = KWP2000
    val addr: Int = 0x33,       // endereço da ECU na inicialização
    val fast: Boolean = false   // true = fast init (KWP2000); false = 5 baud
)

/**
 * K-Line direto pelo cabo KKL (USB-serial), com baud, endereço e tipo de início ajustáveis.
 * Início por 5 baud (ISO 9141-2 / KWP2000 lento) ou fast init (KWP2000).
 */
class KLineLink(private val port: UsbSerialPort, private val cfg: KConfig) : ObdLink {
    private var log: (String) -> Unit = {}
    private var kwp = false

    private fun hex(b: ByteArray): String = b.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

    private fun purge() {
        try {
            port.purgeHwBuffers(true, true)
        } catch (e: Exception) {
        }
    }

    /** Lê bytes até o silêncio (idleMs) ou o limite de tempo. */
    private fun readAvail(timeoutMs: Int, maxBytes: Int, idleMs: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64)
        val start = System.currentTimeMillis()
        var lastData = start
        while (true) {
            val n = try {
                port.read(buf, 20)
            } catch (e: Exception) {
                0
            }
            val now = System.currentTimeMillis()
            if (n > 0) {
                out.write(buf, 0, n)
                lastData = now
            }
            if (out.size() > 0 && now - lastData > idleMs) break
            if (out.size() >= maxBytes) break
            if (now - start > timeoutMs) break
        }
        return out.toByteArray()
    }

    /** Espera o byte de sincronismo 0x55 seguido de KW1 e KW2 (ignora lixo causado pelo break). */
    private fun waitSync(timeoutMs: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64)
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            val n = try {
                port.read(buf, 20)
            } catch (e: Exception) {
                0
            }
            if (n > 0) {
                out.write(buf, 0, n)
                val arr = out.toByteArray()
                val i = arr.indexOfFirst { (it.toInt() and 0xFF) == 0x55 }
                if (i >= 0 && arr.size >= i + 3) return arr
            }
        }
        return out.toByteArray()
    }

    /** Envia o endereço a 5 baud segurando/soltando a linha TX (break) a cada 200 ms. */
    private fun fiveBaud(addr: Int) {
        val bits = ArrayList<Int>()
        bits.add(0)                                   // bit de start
        for (i in 0..7) bits.add((addr shr i) and 1)  // dados, LSB primeiro
        bits.add(1)                                   // bit de stop
        try {
            port.setBreak(false)
            Thread.sleep(400)                         // linha em repouso (alta)
            for (b in bits) {
                port.setBreak(b == 0)                 // break = linha K baixa
                Thread.sleep(200)
            }
            port.setBreak(false)
        } catch (e: UnsupportedOperationException) {
            throw IllegalStateException("Este cabo USB não permite a inicialização de 5 baud (setBreak).")
        }
    }

    /** Fast init do KWP2000: 25 ms baixo, 25 ms alto e StartCommunication. */
    private fun fastInit(addr: Int): String {
        try {
            port.setBreak(false)
            Thread.sleep(300)
            port.setBreak(true)
            Thread.sleep(25)
            port.setBreak(false)
            Thread.sleep(25)
        } catch (e: UnsupportedOperationException) {
            throw IllegalStateException("Este cabo USB não permite o fast init (setBreak).")
        }
        purge()
        val body = byteArrayOf(0xC1.toByte(), addr.toByte(), 0xF1.toByte(), 0x81.toByte())
        val req = body + checksum(body)
        port.write(req, 200)
        log("TX " + hex(req))
        val rx = readAvail(700, 32, 80)
        log("RX " + hex(rx))
        var buf = rx
        if (buf.size >= req.size && req.indices.all { buf[it] == req[it] }) {
            buf = buf.copyOfRange(req.size, buf.size)
        }
        if (buf.none { (it.toInt() and 0xFF) == 0xC1 }) {
            throw IllegalStateException("A ECU não respondeu ao fast init (StartCommunication).")
        }
        kwp = true
        return "KWP2000 fast init (ECU %02X)".format(addr)
    }

    override fun connect(log: (String) -> Unit): String {
        this.log = log
        port.setParameters(cfg.baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        log(
            "Baud %d | início: %s | endereço %02X".format(
                cfg.baud, if (cfg.fast) "fast init" else "5 baud", cfg.addr
            )
        )
        purge()
        if (cfg.fast) return fastInit(cfg.addr) + "  @ ${cfg.baud} baud"
        val addr = cfg.addr
        fiveBaud(addr)
        val init = waitSync(2500)
        log("RX init: " + hex(init))
        val i0 = init.indexOfFirst { (it.toInt() and 0xFF) == 0x55 }
        if (i0 < 0 || init.size < i0 + 3) {
            throw IllegalStateException(
                "A ECU não respondeu à inicialização (sem 0x55). Confira: ignição ligada, " +
                    "cabo no pino 7 do OBD2, endereço da ECU e adaptador OTG."
            )
        }
        val kw1 = u(init, i0 + 1)
        val kw2 = u(init, i0 + 2)
        Thread.sleep(30)
        val inv = byteArrayOf((kw2.inv() and 0xFF).toByte())
        port.write(inv, 200)
        val ack = readAvail(600, 4, 60)
        log("TX ~KW2 " + hex(inv) + "  RX " + hex(ack))
        val expected = addr.inv() and 0xFF
        if (ack.none { (it.toInt() and 0xFF) == expected }) {
            throw IllegalStateException("A ECU não confirmou a inicialização (esperado %02X).".format(expected))
        }
        kwp = when (cfg.format) {
            1 -> false
            2 -> true
            else -> kw1 != kw2
        }
        return "KW=%02X %02X  protocolo %s  @ %d baud".format(
            kw1, kw2, if (kwp) "KWP2000 (ISO 14230)" else "ISO 9141-2", cfg.baud
        )
    }

    private fun checksum(b: ByteArray): Byte = (b.sumOf { it.toInt() and 0xFF } and 0xFF).toByte()

    private fun frame(payload: ByteArray): ByteArray {
        val header = if (kwp) {
            byteArrayOf((0xC0 or payload.size).toByte(), 0x33, 0xF1.toByte())
        } else {
            byteArrayOf(0x68, 0x6A, 0xF1.toByte())
        }
        val body = header + payload
        return body + checksum(body)
    }

    /** Envia a requisição, descarta o eco do cabo e devolve os dados da resposta (sem cabeçalho/checksum). */
    private fun transact(req: ByteArray, mode: Int, pid: Int?, timeoutMs: Int = 800): ByteArray? {
        purge()
        for (b in req) {
            port.write(byteArrayOf(b), 200)
            Thread.sleep(5)
        }
        log("TX " + hex(req))
        val rx = readAvail(timeoutMs, 96, 80)
        log("RX " + hex(rx))
        var buf = rx
        if (buf.size >= req.size && req.indices.all { buf[it] == req[it] }) {
            buf = buf.copyOfRange(req.size, buf.size)          // remove o eco
        }
        val m = (mode + 0x40) and 0xFF
        for (i in 0 until buf.size - 1) {
            if (u(buf, i) != m) continue
            if (pid != null && u(buf, i + 1) != pid) continue
            val start = if (pid == null) i + 1 else i + 2
            val end = buf.size - 1                              // o último byte é o checksum
            return if (end >= start) buf.copyOfRange(start, end) else ByteArray(0)
        }
        return null
    }

    override fun readPid(pid: Int): ByteArray? =
        transact(frame(byteArrayOf(0x01, pid.toByte())), 0x01, pid)

    override fun supportedPids(): Set<Int> {
        val out = HashSet<Int>()
        var base = 0x00
        while (base <= 0x40) {
            val d = readPid(base) ?: break
            if (d.size < 4) break
            for (i in 0 until 32) {
                val bit = 7 - (i % 8)
                if (((u(d, i / 8) shr bit) and 1) == 1) out.add(base + i + 1)
            }
            if (out.contains(base + 0x20)) base += 0x20 else break
        }
        return out
    }

    override fun readDtcs(): List<String> {
        val d = transact(frame(byteArrayOf(0x03)), 0x03, null, 1500) ?: return emptyList()
        val out = ArrayList<String>()
        var i = 0
        while (i + 1 < d.size) {
            val a = u(d, i)
            val b = u(d, i + 1)
            if (a != 0 || b != 0) {
                val letter = "PCBU"[(a shr 6) and 3]
                out.add("%c%d%X%02X".format(letter, (a shr 4) and 3, a and 0x0F, b))
            }
            i += 2
        }
        return out
    }

    override fun clearDtcs(): Boolean = transact(frame(byteArrayOf(0x04)), 0x04, null, 1500) != null

    override fun close() {
        try {
            port.close()
        } catch (e: Exception) {
        }
    }
}

/** Testa várias combinações (endereço, baud, 5 baud e fast init) até a ECU responder. */
class AutoLink(
    private val port: UsbSerialPort,
    private val baud: Int,
    private val format: Int
) : ObdLink {
    var progress: (String) -> Unit = {}
    var onFound: (KConfig) -> Unit = {}
    private var cur: KLineLink? = null

    private fun link(): KLineLink = cur ?: throw IllegalStateException("não conectado")

    override fun connect(log: (String) -> Unit): String {
        val addrs = intArrayOf(0x33, 0x10, 0x11, 0x01)
        val other = if (baud == 10400) 9600 else 10400
        val configs = ArrayList<KConfig>()
        for (a in addrs) configs.add(KConfig(baud, format, a, false))
        for (a in addrs) configs.add(KConfig(other, format, a, false))
        for (a in intArrayOf(0x33, 0x11, 0x10)) configs.add(KConfig(baud, format, a, true))
        var n = 0
        for (c in configs) {
            n++
            val txt = "Tentativa $n/${configs.size}: ${if (c.fast) "fast init" else "5 baud"}, endereço %02X, %d baud"
                .format(c.addr, c.baud)
            progress(txt)
            log("--- $txt")
            val k = KLineLink(port, c)
            try {
                val d = k.connect(log)
                cur = k
                onFound(c)
                return d + "  [endereço %02X]".format(c.addr)
            } catch (e: IllegalStateException) {
                log("falhou: " + (e.message ?: "sem resposta"))
            }
        }
        throw IllegalStateException("Nenhuma combinação funcionou. Veja a tela RX / TX.")
    }

    override fun supportedPids(): Set<Int> = link().supportedPids()
    override fun readPid(pid: Int): ByteArray? = link().readPid(pid)
    override fun readDtcs(): List<String> = link().readDtcs()
    override fun clearDtcs(): Boolean = link().clearDtcs()

    override fun close() {
        try {
            port.close()
        } catch (e: Exception) {
        }
    }
}

/** Valores simulados para testar a tela sem o carro. */
class DemoLink : ObdLink {
    private val t0 = System.currentTimeMillis()
    private var log: (String) -> Unit = {}

    private fun t(): Double = (System.currentTimeMillis() - t0) / 1000.0

    override fun connect(log: (String) -> Unit): String {
        this.log = log
        log("Modo demo: valores simulados (os bytes TX/RX abaixo são fictícios)")
        return "Demo (simulado)"
    }

    override fun supportedPids(): Set<Int> = LIVE_PIDS.map { it.id }.toSet()

    override fun readPid(pid: Int): ByteArray? {
        Thread.sleep(60)
        val t = t()
        fun b(v: Int): Byte = (v and 0xFF).toByte()
        val data: ByteArray? = when (pid) {
            0x0C -> {
                val v = ((900 + 500 * (0.5 + 0.5 * sin(t / 3))) * 4).toInt()
                byteArrayOf(b(v shr 8), b(v))
            }
            0x0D -> byteArrayOf(b((50 + 40 * sin(t / 6)).toInt()))
            0x05 -> byteArrayOf(b(40 + 85 + (5 * sin(t / 20)).toInt()))
            0x0F -> byteArrayOf(b(40 + 25))
            0x0B -> byteArrayOf(b((35 + 20 * sin(t / 2)).toInt()))
            0x11 -> byteArrayOf(b((20 + 15 * sin(t / 2)).toInt() * 255 / 100))
            0x04 -> byteArrayOf(b((30 + 20 * sin(t / 4)).toInt() * 255 / 100))
            0x0E -> byteArrayOf(b(((10 + 5 * sin(t)) + 64).toInt() * 2))
            0x06 -> byteArrayOf(b(128 + (5 * sin(t)).toInt()))
            0x07 -> byteArrayOf(b(128 + (3 * sin(t / 3)).toInt()))
            0x14 -> byteArrayOf(b(((0.45 + 0.4 * sin(t * 2)) * 200).toInt()), b(128))
            0x42 -> {
                val v = (13800 + 300 * sin(t / 5)).toInt()
                byteArrayOf(b(v shr 8), b(v))
            }
            else -> null
        }
        val req = byteArrayOf(0x68, 0x6A, 0xF1.toByte(), 0x01, pid.toByte())
        log("TX " + hexOf(req + sum8(req)))
        if (data != null) {
            val resp = byteArrayOf(0x48, 0x6B, 0x11, 0x41, pid.toByte()) + data
            log("RX " + hexOf(resp + sum8(resp)))
        }
        return data
    }

    override fun readDtcs(): List<String> = listOf("P0133", "P0301")

    override fun clearDtcs(): Boolean = true

    override fun close() {}
}
