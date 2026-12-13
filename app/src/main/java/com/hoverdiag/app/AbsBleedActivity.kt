package com.hoverdiag.app

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread

class AbsBleedActivity : AppCompatActivity() {
    private lateinit var tvLog: TextView
    private lateinit var scrollViewLog: ScrollView
    private lateinit var tvBlockType: TextView
    private val logText = StringBuilder()
    private val controller = DiagController(BluetoothService(), false)

    private var blockType = "НЕИЗВЕСТЕН"
    private var isPumpRunning = false
    private val handler = Handler(Looper.getMainLooper())
    private val pumpTimeoutRunnable = Runnable {
        if (isPumpRunning) {
            appendLog("⚠️ ВНИМАНИЕ! Насос работает уже 15 секунд. Остановите его!")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_abs_bleed)

        tvLog = findViewById(R.id.tvAbsLog)
        scrollViewLog = findViewById(R.id.scrollViewAbsLog)
        tvBlockType = findViewById(R.id.tvBlockType)
        
        val btnDetect = findViewById<Button>(R.id.btnDetectAbs)
        val btnClearDtc = findViewById<Button>(R.id.btnClearAbsDtc)
        val btnStartPump = findViewById<Button>(R.id.btnStartAbsPump)
        val btnStopAll = findViewById<Button>(R.id.btnStopAbsAll)
        val btnFl = findViewById<Button>(R.id.btnFl)
        val btnFr = findViewById<Button>(R.id.btnFr)
        val btnRl = findViewById<Button>(R.id.btnRl)
        val btnRr = findViewById<Button>(R.id.btnRr)
        val btnBack = findViewById<Button>(R.id.btnBackAbs)

        btnDetect.setOnClickListener {
            appendLog("=== ОПРЕДЕЛЕНИЕ БЛОКА ABS ===")
            thread {
                val res = controller.identifyAbsBlock()
                runOnUiThread { 
                    appendLog(res)
                    if (res.contains("DELPHI")) {
                        blockType = "DELPHI"
                        tvBlockType.text = "Тип блока: DELPHI"
                    } else if (res.contains("BOSCH")) {
                        blockType = "BOSCH"
                        tvBlockType.text = "Тип блока: BOSCH"
                    } else {
                        tvBlockType.text = "Тип блока: НЕИЗВЕСТЕН"
                    }
                }
            }
        }

        btnClearDtc.setOnClickListener {
            appendLog("=== СБРОС ОШИБОК ABS ===")
            thread {
                controller.sendRawCommand("ATSH8128F1")
                controller.sendRawCommand("10 89")
                val resp = controller.sendRawCommand("14 FF 00")
                runOnUiThread {
                    appendLog("Сброс DTC: $resp")
                    if (resp.contains("54")) appendLog("✅ Ошибки сброшены.")
                    else appendLog("⚠️ Не удалось сбросить ошибки.")
                }
            }
        }

        btnStartPump.setOnClickListener {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("⚠️ Запуск насоса ABS")
                .setMessage("Внимание! Насос будет работать 10-15 секунд. Убедитесь, что уровень жидкости в норме, штуцеры прокачки открыты. Продолжить?")
                .setPositiveButton("Запустить") { _, _ ->
                    appendLog("=== ЗАПУСК НАСОСА ABS ===")
                    thread {
                        controller.sendRawCommand("ATSH8128F1")
                        controller.sendRawCommand("10 89")
                        
                        val cmd = if (blockType == "BOSCH") "31 01 01" else "30 01 07 01"
                        val resp = controller.sendRawCommand(cmd)
                        runOnUiThread {
                            appendLog("Отправка: $cmd -> $resp")
                            if (resp.contains("70") || resp.contains("71")) {
                                isPumpRunning = true
                                appendLog("✅ Насос запущен. У вас 15 секунд!")
                                handler.postDelayed(pumpTimeoutRunnable, 15000)
                            } else {
                                appendLog("❌ Не удалось запустить насос.")
                            }
                        }
                    }
                }
                .setNegativeButton("Отмена", null)
                .show()
        }

        btnStopAll.setOnClickListener {
            appendLog("=== ОСТАНОВКА ВСЕХ ТЕСТОВ ABS ===")
            thread {
                handler.removeCallbacks(pumpTimeoutRunnable)
                isPumpRunning = false
                
                controller.sendRawCommand("ATSH8128F1")
                val cmd = if (blockType == "BOSCH") "31 00" else "30 01 00"
                val resp = controller.sendRawCommand(cmd)
                runOnUiThread { appendLog("Остановка: $cmd -> $resp") }
                
                for (id in listOf("03", "04", "05", "06")) {
                    controller.sendRawCommand("30 $id 00")
                }
                runOnUiThread { appendLog("✅ Все тесты остановлены.") }
            }
        }

        btnFl.setOnClickListener { runBgTask { controller.sendRawCommand("30 03 07 01") } }
        btnFr.setOnClickListener { runBgTask { controller.sendRawCommand("30 04 07 01") } }
        btnRl.setOnClickListener { runBgTask { controller.sendRawCommand("30 05 07 01") } }
        btnRr.setOnClickListener { runBgTask { controller.sendRawCommand("30 06 07 01") } }

        btnBack.setOnClickListener { finish() }
    }

    private fun runBgTask(block: () -> String) {
        thread {
            val out = block()
            runOnUiThread { appendLog("> $out") }
        }
    }

    private fun appendLog(msg: String) {
        logText.append("$msg\n")
        runOnUiThread {
            tvLog.text = logText.toString()
            scrollViewLog.post { scrollViewLog.fullScroll(View.FOCUS_DOWN) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(pumpTimeoutRunnable)
    }
}
