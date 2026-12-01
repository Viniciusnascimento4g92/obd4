package com.astraobd

import com.hoho.android.usbserial.driver.UsbSerialPort
import java.io.ByteArrayOutputStream

/** Porta serial aberta em modo manual (terminal): enviar bytes à vontade e ver o que chega. */
object Serial {
    @Volatile
    var manual = false
        private set
    private var port: UsbSerialPort? = null
    private var rx: Thread? = null
    private var repeater: Thread? = null

    val repeating: Boolean
        get() = repeater?.isAlive == true

    @Synchronized
    fun open(p: UsbSerialPort, baud: Int) {
        close()
        p.setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        port = p
        manual = true
        TrafficLog.add("=== terminal aberto a $baud baud ===")
        startRx(p)
    }

    @Synchronized
    fun close() {
        stopRepeat()
        val was = manual
        manual = false
        rx?.interrupt()
        rx = null
        try {
            port?.close()
        } catch (e: Exception) {
        }
        port = null
        if (was) TrafficLog.add("=== terminal fechado ===")
    }

    private fun need(): UsbSerialPort = port ?: throw IllegalStateException("Terminal fechado")

    fun setBaud(baud: Int) {
        need().setParameters(baud, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        TrafficLog.add("baud alterado para $baud")
    }

    /** Envia os bytes um a um, com gapMs de intervalo entre eles. */
    fun send(data: ByteArray, gapMs: Int) {
        val p = need()
        TrafficLog.add("TX " + hexOf(data))
        for (b in data) {
            p.write(byteArrayOf(b), 200)
            if (gapMs > 0) Thread.sleep(gapMs.toLong())
        }
    }

    /** Segura a linha TX em nível baixo por ms milissegundos (break). */
    fun breakFor(ms: Int) {
        val p = need()
        TrafficLog.add("TX break $ms ms")
        try {
            p.setBreak(true)
            Thread.sleep(ms.toLong())
        } finally {
            p.setBreak(false)
        }
    }

    /** Envia o endereço a 5 baud (200 ms por bit) pela linha K. */
    fun fiveBaud(addr: Int) {
        val p = need()
        TrafficLog.add("TX 5 baud, endereço %02X".format(addr))
        val bits = ArrayList<Int>()
        bits.add(0)
        for (i in 0..7) bits.add((addr shr i) and 1)
        bits.add(1)
        try {
            p.setBreak(false)
            Thread.sleep(400)
            for (b in bits) {
                p.setBreak(b == 0)
                Thread.sleep(200)
            }
        } finally {
            p.setBreak(false)
        }
    }

    fun startRepeat(data: ByteArray, gapMs: Int, periodMs: Long) {
        stopRepeat()
        repeater = Thread {
            try {
                while (manual) {
                    send(data, gapMs)
                    Thread.sleep(periodMs)
                }
            } catch (e: Exception) {
                // parado (inclui InterruptedException)
            }
        }.also {
            it.isDaemon = true
            it.start()
        }
    }

    fun stopRepeat() {
        repeater?.interrupt()
        repeater = null
    }

    /** Lê continuamente e registra o que chegar como linhas RX (agrupa por pausa de 25 ms). */
    private fun startRx(p: UsbSerialPort) {
        rx = Thread {
            val buf = ByteArray(256)
            val acc = ByteArrayOutputStream()
            var last = 0L
            while (manual && !Thread.currentThread().isInterrupted) {
                var n = 0
                try {
                    n = p.read(buf, 30)
                } catch (e: Exception) {
                    try {
                        Thread.sleep(30)
                    } catch (ie: InterruptedException) {
                        break
                    }
                }
                val now = System.currentTimeMillis()
                if (n > 0) {
                    acc.write(buf, 0, n)
                    last = now
                }
                if (acc.size() > 0 && (now - last > 25 || acc.size() >= 64)) {
                    TrafficLog.add("RX " + hexOf(acc.toByteArray()))
                    acc.reset()
                }
            }
        }.also {
            it.isDaemon = true
            it.start()
        }
    }
}
