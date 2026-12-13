package com.hoverdiag.app

import java.io.InputStream
import java.io.OutputStream
import kotlin.random.Random

class FakeInputStream : InputStream() {
    private var buffer: ByteArray = byteArrayOf()
    private var position: Int = 0
    fun setResponse(response: String) { buffer = "$response\r".toByteArray(); position = 0 }
    override fun read(): Int {
        if (position >= buffer.size) { Thread.sleep(10); if (position >= buffer.size) return -1 }
        return buffer[position++].toInt() and 0xFF
    }
    override fun available(): Int = buffer.size - position
}

class FakeOutputStream(private val inputStream: FakeInputStream) : OutputStream() {
    private val cmdBuffer = StringBuilder()
    private var currentHeader = "8111F1"

    override fun write(b: Int) {
        val c = b.toChar()
        if (c == '\r' || c == '\n') { 
            if (cmdBuffer.isNotEmpty()) { 
                processCommand(cmdBuffer.toString().trim().uppercase()); 
                cmdBuffer.setLength(0) 
            } 
        } else cmdBuffer.append(c)
    }

    private fun processCommand(command: String) {
        var response = "NO DATA\r"
        
        if (command.startsWith("ATSH")) {
            currentHeader = command.removePrefix("ATSH").trim()
            response = "OK\r"
        }
        else if (command.startsWith("AT")) response = "OK\r"
        else if (command == "0100") response = "41 00 BE 3F A8 13\r"
        else if (command == "81") {
            if (currentHeader.startsWith("81")) {
                val addr = currentHeader.substring(2, 4)
                response = "83 F1 $addr C1 8F 3F\r"
            } else response = "83 F1 11 C1 8F 3F\r"
        }
        else if (command == "3E") response = "7E 00\r"
        else if (command == "10 89") response = "50 89\r"
        
        // Live Data
        else if (command == "21 01") {
            val rpm = Random.nextInt(800, 950); val temp = Random.nextInt(85, 95) + 40
            response = "61 01 ${String.format("%04X", rpm*4)} ${String.format("%02X", temp)} 32 64 80 00 00 00 00 00\r"
        }
        // Кадр 2
        else if (command == "21 02") {
            response = "61 02 20 1E 80 78 00 05\r" // Шаги РХХ, STFT, LTFT, скорость, флаги
        }
        // Паспорт
        else if (command == "1A 80") {
            response = "5A 80 4D 54 32 30 55 32 20 56 39 2E 30\r" // "MT20U2 V9.0" в ASCII
        }
        else if (command == "18 00 FF 00") response = "58 00\r"
        else if (command == "14 FF 00") response = "54\r"
        else if (command.startsWith("30")) response = "70 ${command.substring(3)}\r"
        
        inputStream.setResponse(response)
    }
}

object Emulator {
    val inputStream = FakeInputStream()
    val outputStream = FakeOutputStream(inputStream)
}
