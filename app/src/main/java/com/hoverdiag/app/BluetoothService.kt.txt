package com.hoverdiag.app

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothSocket
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@SuppressLint("MissingPermission")
class BluetoothService {
    private var socket: BluetoothSocket? = null
    private var inputStream: InputStream? = null
    private var outputStream: OutputStream? = null
    private val SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")
    val busLock = ReentrantLock()

    fun connect(macAddress: String): Boolean {
        return try {
            val adapter = BluetoothAdapter.getDefaultAdapter() ?: return false
            val device = adapter.getRemoteDevice(macAddress)
            socket = device.createRfcommSocketToServiceRecord(SPP_UUID)
            socket?.connect()
            inputStream = socket?.inputStream
            outputStream = socket?.outputStream
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun executeCommand(cmd: String, timeoutMs: Long = 3000L): String {
        val outStream = outputStream ?: return ""
        val inStream = inputStream ?: return ""

        return busLock.withLock {
            try {
                while (inStream.available() > 0) inStream.read()
                outStream.write("$cmd\r".toByteArray())
                outStream.flush()

                val buffer = ByteArray(1024)
                val sb = StringBuilder()
                val startTime = System.currentTimeMillis()

                while (System.currentTimeMillis() - startTime < timeoutMs) {
                    if (inStream.available() > 0) {
                        val bytesRead = inStream.read(buffer)
                        if (bytesRead > 0) {
                            // ЯВНО УКАЗЫВАЕМ ASCII, ЧТОБЫ НЕ БЫЛО КРАКОЗЯБР
                            sb.append(String(buffer, 0, bytesRead, Charsets.US_ASCII))
                            if (sb.contains(">")) break
                        }
                    } else Thread.sleep(15)
                }
                sb.toString().replace(">", "").trim()
            } catch (e: Exception) { e.printStackTrace(); "" }
        }
    }

    fun disconnect() {
        try {
            executeCommand("ATPC", timeoutMs = 500L)
            socket?.close()
        } catch (e: Exception) { e.printStackTrace() }
        socket = null; inputStream = null; outputStream = null
    }

    fun isConnected() = socket?.isConnected == true
}
