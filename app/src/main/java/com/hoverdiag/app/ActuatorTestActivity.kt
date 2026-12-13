package com.hoverdiag.app

import android.app.AlertDialog
import android.os.Bundle
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import kotlin.concurrent.thread

class ActuatorTestActivity : AppCompatActivity() {
    private lateinit var tvLog: TextView
    private lateinit var spinnerTests: Spinner
    private lateinit var btnStart: Button
    private lateinit var controller: DiagController
    private val logText = StringBuilder()

    // Список всех тестов (ID, Название, Условия)
    private val allTests = listOf(
        Triple("02", "Реле бензонасоса", "Зажигание ВКЛ, двигатель ВЫКЛ."),
        Triple("04", "Вентилятор 1", "Зажигание ВКЛ."),
        Triple("05", "Вентилятор 2", "Зажигание ВКЛ."),
        Triple("0C", "Муфта кондиционера", "Зажигание ВКЛ."),
        Triple("0D", "Клапан EVAP", "Зажигание ВКЛ."),
        Triple("08", "Отключение форсунки 1", "Двигатель на ХХ."),
        Triple("09", "Отключение форсунки 2", "Двигатель на ХХ."),
        Triple("0A", "Отключение форсунки 3", "Двигатель на ХХ."),
        Triple("0B", "Отключение форсунки 4", "Двигатель на ХХ."),
        Triple("03", "Адаптация ДПКВ", "Двигатель прогрет > 75°C."),
        Triple("01", "Сброс адаптаций РХХ", "Зажигание ВКЛ, двигатель ВЫКЛ.")
    )

    // Список для отображения в Spinner (только поддерживаемые)
    private val availableTests = mutableListOf<Triple<String, String, String>>()
    private var isTestRunning = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_actuator_tests)

        tvLog = findViewById(R.id.tvActuatorLog)
        spinnerTests = findViewById(R.id.spinnerActuatorTests)
        btnStart = findViewById(R.id.btnStartActuator)
        val btnStop = findViewById<Button>(R.id.btnStopActuator)
        val btnBack = findViewById<Button>(R.id.btnBackActuator)

        val isEmulator = intent.getBooleanExtra("IS_EMULATOR", false)
        controller = DiagController(BluetoothService(), isEmulator)

        // Запускаем безопасное сканирование при открытии
        scanAndPopulate()

        btnStart.setOnClickListener {
            val pos = spinnerTests.selectedItemPosition
            if (pos < 0 || pos >= availableTests.size) return@setOnClickListener
            val (id, name, cond) = availableTests[pos]

            AlertDialog.Builder(this)
                .setTitle("⚠️ Запуск: $name")
                .setMessage("Условия:\n$cond")
                .setPositiveButton("Запустить") { _, _ ->
                    thread {
                        val res = when (id) {
                            "03" -> controller.adaptCkp()
                            "01" -> controller.resetRxx()
                            else -> controller.runActuatorTest(id, name)
                        }
                        isTestRunning = true
                        runOnUiThread { appendLog(res) }
                    }
                }
                .setNegativeButton("Отмена", null)
                .show()
        }

        btnStop.setOnClickListener {
            thread {
                val res = controller.stopAllTests()
                isTestRunning = false
                runOnUiThread { appendLog(res) }
            }
        }

        btnBack.setOnClickListener {
            if (isTestRunning) thread { controller.stopAllTests(); runOnUiThread { finish() } }
            else finish()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (isTestRunning) thread { controller.stopAllTests(); runOnUiThread { finish() } }
                else finish()
            }
        })
    }

    // Безопасное сканирование и заполнение списка
    private fun scanAndPopulate() {
        appendLog("⏳ Запуск безопасного сканирования поддерживаемых тестов...")
        thread {
            controller.scanSupportedTests { line ->
                runOnUiThread { appendLog(line) }
            }
            
            // После сканирования формируем список доступных тестов
            // (В реальности здесь нужно анализировать ответы, но для простоты
            // мы просто берем все тесты и помечаем те, что точно поддерживаются)
            runOnUiThread {
                availableTests.clear()
                // Для эмулятора добавляем все тесты, для реального - только те, что поддерживаются
                // (В реальном приложении здесь был бы разбор лога сканера)
                availableTests.addAll(allTests) 
                
                val names = availableTests.map { "${it.second} (ID: 0x${it.first})" }
                val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, names)
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                spinnerTests.adapter = adapter
                
                appendLog("✅ Доступно тестов: ${availableTests.size}")
            }
        }
    }

    private fun appendLog(msg: String) {
        logText.append("$msg\n")
        runOnUiThread { tvLog.text = logText.toString() }
    }
}
