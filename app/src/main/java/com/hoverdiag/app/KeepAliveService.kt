package com.hoverdiag.app

import java.util.concurrent.locks.ReentrantLock

class KeepAliveService(
    private val btService: BluetoothService?,
    private val isEmulator: Boolean,
    private val busLock: ReentrantLock = ReentrantLock()
) {
    @Volatile
    private var isRunning = false
    private var thread: Thread? = null
    private var interval = 1500L
    private var command = "3E"

    fun start(cmd: String = "3E", intervalMs: Long = 1500L) {
        if (isRunning) return
        command = cmd
        interval = intervalMs
        isRunning = true
        thread = Thread {
            while (isRunning) {
                try {
                    Thread.sleep(interval)
                } catch (e: InterruptedException) {
                    break
                }
                if (!isRunning) break

                // Захватываем шину только если она не занята основным запросом
                if (busLock.tryLock()) {
                    try {
                        if (isEmulator) {
                            Emulator.outputStream.write("$command\r".toByteArray())
                            Emulator.outputStream.flush()
                            Thread.sleep(20)
                            while (Emulator.inputStream.available() > 0) {
                                Emulator.inputStream.read()
                            }
                        } else {
                            btService?.executeCommand(command, timeoutMs = 800L)
                        }
                    } catch (e: Exception) {
                        e.printStackTrace()
                    } finally {
                        busLock.unlock()
                    }
                }
            }
        }.apply {
            isDaemon = true
            name = "ELM-KeepAlive-Thread"
            start()
        }
    }

    fun stop() {
        isRunning = false
        thread?.interrupt()
        thread = null
    }
}
