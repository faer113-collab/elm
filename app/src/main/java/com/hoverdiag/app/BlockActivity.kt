package com.hoverdiag.app

import android.app.AlertDialog
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread

class BlockActivity : AppCompatActivity() {
    private lateinit var tvLog: TextView
    private lateinit var tvTitle: TextView
    private val logText = StringBuilder()
    
    private var blockAddress = ""
    private var isCan = false
    private var isEmulator = false
    private var btService: BluetoothService? = null

    private val dangerousPrefixes = listOf("14", "11", "2E", "3D", "31", "2F", "34", "36", "28", "10 85", "10 03")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_block)

        tvLog = findViewById(R.id.tvBlockLog)
        tvTitle = findViewById(R.id.tvBlockTitle)
        val btnReadDtc = findViewById<Button>(R.id.btnReadDtc)
        val btnClearDtc = findViewById<Button>(R.id.btnClearDtc)
        val btnAdaptDpkv = findViewById<Button>(R.id.btnAdaptDpkv)
        val btnAdaptThrottle = findViewById<Button>(R.id.btnAdaptThrottle)
        val btnResetEcu = findViewById<Button>(R.id.btnResetEcu)
        val btnBack = findViewById<Button>(R.id.btnBack)

        blockAddress = intent.getStringExtra("BLOCK_ADDRESS") ?: "10"
        isCan = intent.getBooleanExtra("IS_CAN", false)
        isEmulator = intent.getBooleanExtra("IS_EMULATOR", false)
        val deviceMac = intent.getStringExtra("DEVICE_MAC")

        tvTitle.text = "Блок 0x$blockAddress (${if (isCan) "CAN" else "K-Line"})"
        if (!isEmulator && deviceMac != null) btService = BluetoothService()

        btnReadDtc.setOnClickListener { executeSafeCommand("Чтение DTC", "Запрос ошибок", if (isCan) "19 02 FF" else "18 02 FF 00") }
        btnClearDtc.setOnClickListener { executeSafeCommand("СБРОС ОШИБОК", "Удалит все ошибки!", if (isCan) "14 FF FF FF" else "14 FF 00") }
        
        btnAdaptDpkv.setOnClickListener { executeSafeCommand("АДАПТАЦИЯ ДПКВ", "⚠️ Требуется прогрев и ровная поверхность.", "31 01 02 0A") }
        btnAdaptThrottle.setOnClickListener { executeSafeCommand("АДАПТАЦИЯ ДРОССЕЛЯ", "⚠️ Двигатель должен быть заглушен.", "31 01 02 0B") }
        btnResetEcu.setOnClickListener { executeSafeCommand("СБРОС ЭБУ (Reset)", "⚠️ Перезагрузка блока.", "11 01") }

        btnBack.setOnClickListener { finish() }
    }

    private fun executeSafeCommand(title: String, description: String, command: String) {
        val isDangerous = dangerousPrefixes.any { command.startsWith(it, ignoreCase = true) }
        if (isDangerous) {
            AlertDialog.Builder(this).setTitle("⚠️ $title").setMessage(description)
                .setPositiveButton("Выполнить") { _, _ -> thread { sendCommand(command) } }
                .setNegativeButton("Отмена") { _, _ -> log("❌ Отменено") }.show()
        } else { thread { sendCommand(command) } }
    }

    private fun sendCommand(cmd: String) {
        log("> $cmd")
        val response = if (isEmulator) {
            Emulator.outputStream.write("$cmd\r".toByteArray()); Emulator.outputStream.flush(); Thread.sleep(100)
            val sb = StringBuilder(); while (Emulator.inputStream.available() > 0) sb.append(Emulator.inputStream.read().toChar())
            sb.toString().trim()
        } else {
            btService?.executeCommand(cmd) ?: ""
        }
        log("< $response")
        log(DiagParser.parse(cmd, response))
    }

    private fun log(msg: String) { runOnUiThread { logText.append("$msg\n"); tvLog.text = logText.toString() } }
}
