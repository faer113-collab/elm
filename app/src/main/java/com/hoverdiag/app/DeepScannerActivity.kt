package com.hoverdiag.app

import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread

class DeepScannerActivity : AppCompatActivity() {
    private lateinit var tvLog: TextView
    private lateinit var spinnerModes: Spinner
    private val logText = StringBuilder()
    private val btService = BluetoothService()
    private var isEmulatorMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_deep_scanner)

        tvLog = findViewById(R.id.tvDeepLog)
        spinnerModes = findViewById(R.id.spinnerScanModes)
        val btnStart = findViewById<Button>(R.id.btnStartDeepScan)
        val btnBack = findViewById<Button>(R.id.btnBack)

        isEmulatorMode = intent.getBooleanExtra("IS_EMULATOR", false)

        val modes = arrayOf(
            "K-Line Fast (ATSP5) — старые китайцы",
            "K-Line Slow (ATSP4) — Geely ABS/SRS",
            "CAN 11-bit (ATSP6) — современные",
            "CAN 29-bit (ATSP7) — расширенный",
            "ПОЛНЫЙ СКАН (все протоколы)"
        )
        spinnerModes.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, modes)

        btnStart.setOnClickListener {
            val mode = spinnerModes.selectedItemPosition
            log("=== СТАРТ ГЛУБОКОГО СКАНА ===")
            thread { runScan(mode) }
        }
        btnBack.setOnClickListener { finish() }
    }

    private fun sendRaw(cmd: String): String {
        return if (isEmulatorMode) {
            Emulator.outputStream.write("$cmd\r".toByteArray())
            Emulator.outputStream.flush()
            Thread.sleep(50)
            val sb = StringBuilder()
            while (Emulator.inputStream.available() > 0) sb.append(Emulator.inputStream.read().toChar())
            sb.toString().replace(">", "").trim()
        } else {
            btService.executeCommand(cmd)
        }
    }

    private fun runScan(mode: Int) {
        when (mode) {
            0 -> scanKLineFast()
            1 -> scanKLineSlow()
            2 -> scanCan11()
            3 -> scanCan29()
            4 -> { scanKLineFast(); scanKLineSlow(); scanCan11(); scanCan29() }
        }
        log("=== СКАНИРОВАНИЕ ЗАВЕРШЕНО ===")
    }

    private fun scanKLineFast() {
        log("--- K-Line Fast Init (ATSP5) ---")
        sendRaw("ATSP5"); sendRaw("ATAL"); sendRaw("ATIB10")
        val addresses = listOf("10", "11", "18", "28", "40", "58", "C0")
        for (addr in addresses) {
            sendRaw("ATSH81${addr}F1")
            sendRaw("ATFI")
            val resp = sendRaw("81")
            if (resp.contains("C1")) log("✅ Найден блок: 0x$addr")
        }
    }

    private fun scanKLineSlow() {
        log("--- K-Line Slow Init 5-baud (ATSP4) ---")
        sendRaw("ATSP4")
        val targets = listOf("83" to "28", "83" to "58")
        for ((iia, addr) in targets) {
            sendRaw("ATIIA$iia")
            sendRaw("ATSH81${addr}F1")
            val resp = sendRaw("81")
            if (resp.contains("C1")) log("✅ Найден блок: 0x$addr (Slow Init)")
        }
    }

    private fun scanCan11() {
        log("--- CAN 11-bit (ATSP6) ---")
        sendRaw("ATSP6")
        val pairs = listOf("7E0" to "7E8", "760" to "768", "770" to "778")
        for ((req, res) in pairs) {
            sendRaw("ATSH$req")
            sendRaw("ATCRA$res")
            val resp = sendRaw("10 03")
            if (resp.isNotEmpty() && !resp.contains("NO DATA")) log("✅ Найден CAN: $req -> $res")
        }
    }

    private fun scanCan29() {
        log("--- CAN 29-bit (ATSP7) ---")
        sendRaw("ATSP7")
        val targets = listOf("10", "28", "58")
        for (target in targets) {
            val hdr = "18DA${target}F1"
            sendRaw("ATSH$hdr")
            val resp = sendRaw("10 03")
            if (resp.isNotEmpty() && !resp.contains("NO DATA")) log("✅ Найден 29-bit: $hdr")
        }
    }

    private fun log(msg: String) { runOnUiThread { logText.append("$msg\n"); tvLog.text = logText.toString() } }
}
