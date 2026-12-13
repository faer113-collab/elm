package com.hoverdiag.app

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread

class SrsActivity : AppCompatActivity() {
    private lateinit var tvLog: TextView
    private lateinit var scrollViewLog: ScrollView
    private lateinit var tvBlockInfo: TextView
    private val logText = StringBuilder()
    private val controller = DiagController(BluetoothService(), false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_srs)

        tvLog = findViewById(R.id.tvSrsLog)
        scrollViewLog = findViewById(R.id.scrollViewSrsLog)
        tvBlockInfo = findViewById(R.id.tvSrsBlockInfo)
        
        val btnInit = findViewById<Button>(R.id.btnInitSrs)
        val btnReadDtc = findViewById<Button>(R.id.btnReadSrsDtc)
        val btnClearDtc = findViewById<Button>(R.id.btnClearSrsDtc)
        val btnBack = findViewById<Button>(R.id.btnBackSrs)

        btnInit.setOnClickListener {
            appendLog("=== ИНИЦИАЛИЗАЦИЯ SRS ===")
            thread {
                var headerOk = false
                controller.sendRawCommand("ATSH8158F1")
                controller.sendRawCommand("ATFI")
                var startResp = controller.sendRawCommand("81")
                
                if (startResp.contains("C1")) {
                    headerOk = true
                    appendLog("✅ Блок SRS ответил на ATSH8158F1")
                } else {
                    appendLog("⚠️ Нет ответа на 81. Пробуем ATSH8258F1...")
                    controller.sendRawCommand("ATSH8258F1")
                    controller.sendRawCommand("ATFI")
                    startResp = controller.sendRawCommand("81")
                    if (startResp.contains("C1")) {
                        headerOk = true
                        appendLog("✅ Блок SRS ответил на ATSH8258F1")
                    }
                }

                runOnUiThread {
                    appendLog("StartCommunication: $startResp")
                    if (headerOk) {
                        val info = controller.sendRawCommand("1A 80")
                        appendLog("Паспорт SRS: $info")
                        val ascii = info.split(" ").drop(2).map { 
                            val v = it.toIntOrNull(16) ?: 0
                            if (v in 32..126) v.toChar() else '.'
                        }.joinToString("")
                        tvBlockInfo.text = "SRS Паспорт: $ascii"
                    } else {
                        appendLog("❌ Блок SRS не отвечает.")
                    }
                }
            }
        }

        btnReadDtc.setOnClickListener {
            appendLog("=== ЧТЕНИЕ ОШИБОК SRS ===")
            thread {
                var resp = controller.sendRawCommand("18 00 FF 00")
                if (resp.contains("7F 18") || resp.contains("NO DATA")) {
                    appendLog("⚠️ 18 00 FF 00 не сработало, пробуем 17 FF 00...")
                    resp = controller.sendRawCommand("17 FF 00")
                }
                runOnUiThread {
                    appendLog("Ответ: $resp")
                    appendLog(DiagParser.parse("18 00 FF 00", resp))
                }
            }
        }

        btnClearDtc.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("⚠️ Сброс ошибок SRS")
                .setMessage("Это действие удалит коды ошибок из памяти блока SRS. Продолжить?")
                .setPositiveButton("Сбросить") { _, _ ->
                    appendLog("=== СБРОС ОШИБОК SRS ===")
                    thread {
                        var resp = controller.sendRawCommand("14 FF 00")
                        if (resp.contains("7F 14")) {
                            appendLog("⚠️ 14 FF 00 не сработало, пробуем 14 00 00...")
                            resp = controller.sendRawCommand("14 00 00")
                        }
                        runOnUiThread {
                            appendLog("Сброс: $resp")
                            if (resp.contains("54")) appendLog("✅ Ошибки сброшены.")
                            else appendLog("❌ Не удалось сбросить.")
                        }
                    }
                }
                .setNegativeButton("Отмена", null)
                .show()
        }

        btnBack.setOnClickListener {
            thread { controller.sendRawCommand("82") }
            finish()
        }
    }

    private fun appendLog(msg: String) {
        logText.append("$msg\n")
        runOnUiThread {
            tvLog.text = logText.toString()
            scrollViewLog.post { scrollViewLog.fullScroll(View.FOCUS_DOWN) }
        }
    }
}
