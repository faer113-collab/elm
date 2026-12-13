package com.hoverdiag.app

import android.app.AlertDialog
import android.os.Bundle
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread

class AdaptationActivity : AppCompatActivity() {
    private lateinit var tvLog: TextView
    private lateinit var tvInstructions: TextView
    private lateinit var controller: DiagController
    private val logText = StringBuilder()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_adaptation)

        tvLog = findViewById(R.id.tvAdaptationLog)
        tvInstructions = findViewById(R.id.tvInstructions)
        val btnStep1 = findViewById<Button>(R.id.btnStep1)
        val btnStep2 = findViewById<Button>(R.id.btnStep2)
        val btnStep3 = findViewById<Button>(R.id.btnStep3)
        val btnStep4 = findViewById<Button>(R.id.btnStep4)
        val btnBack = findViewById<Button>(R.id.btnBack)

        val isEmulator = intent.getBooleanExtra("IS_EMULATOR", false)
        controller = DiagController(BluetoothService(), isEmulator)

        // Шаг 1: StartCommunication (81)
        btnStep1.setOnClickListener {
            appendLog("=== ШАГ 1: Открытие сессии ===")
            thread {
                val resp = controller.sendRawCommand("81")
                runOnUiThread {
                    appendLog("> 81")
                    appendLog("< $resp")
                    appendInstructions("\n[Сессия открыта. Ждем ответа C1...]")
                }
            }
        }

        // Шаг 2: Запуск обучения ДПКВ (302C07FF)
        btnStep2.setOnClickListener {
            appendLog("=== ШАГ 2: Запуск обучения ДПКВ ===")
            thread {
                val resp = controller.sendRawCommand("302C07FF")
                runOnUiThread {
                    appendLog("> 302C07FF")
                    appendLog("< $resp")
                    appendInstructions("\n[Команда обучения отправлена. Ждем 70 2C...]\n\n" +
                            "ВНИМАНИЕ! После ответа:\n" +
                            "1. Резко нажмите газ в пол (4000-4500).\n" +
                            "2. Отпустите.\n" +
                            "3. Повторите 3 раза.\n" +
                            "4. Нажмите ШАГ 3.")
                }
            }
        }

        // Шаг 3: Остановка обучения (302C00)
        btnStep3.setOnClickListener {
            appendLog("=== ШАГ 3: Остановка обучения ===")
            thread {
                val resp = controller.sendRawCommand("302C00")
                runOnUiThread {
                    appendLog("> 302C00")
                    appendLog("< $resp")
                    appendInstructions("\n[Команда остановки отправлена.]\n\nТеперь нажмите ШАГ 4.")
                }
            }
        }

        // Шаг 4: StopCommunication (82)
        btnStep4.setOnClickListener {
            appendLog("=== ШАГ 4: Закрытие сессии ===")
            thread {
                val resp = controller.sendRawCommand("82")
                runOnUiThread {
                    appendLog("> 82")
                    appendLog("< $resp")
                    appendInstructions("\n[Сессия закрыта. Выключите зажигание на 10-15 секунд.]")
                }
            }
        }

        btnBack.setOnClickListener { finish() }
    }

    private fun appendLog(msg: String) {
        logText.append("$msg\n")
        runOnUiThread { tvLog.text = logText.toString() }
    }

    private fun appendInstructions(msg: String) {
        runOnUiThread { tvInstructions.append(msg) }
    }
}
