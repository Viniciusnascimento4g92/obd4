package com.astraobd

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Registro global dos bytes TX/RX, lido pela tela "RX / TX". */
object TrafficLog {
    private val lines = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Volatile
    var version = 0
        private set

    @Synchronized
    fun add(s: String) {
        lines.addLast(fmt.format(Date()) + "  " + s)
        while (lines.size > 3000) lines.removeFirst()
        version++
    }

    @Synchronized
    fun snapshot(): List<String> = lines.toList()

    @Synchronized
    fun text(): String = lines.joinToString("\n")

    @Synchronized
    fun clear() {
        lines.clear()
        version++
    }
}
