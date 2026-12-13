package com.hoverdiag.app

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject
import kotlin.concurrent.thread

class BlockSelectionActivity : AppCompatActivity() {
    private lateinit var tvLog: TextView
    private lateinit var scrollViewLog: ScrollView
    private lateinit var tvBlockTitle: TextView
    private lateinit var spinnerBlocks: Spinner
    private val logText = StringBuilder()
    private val btService = BluetoothService()
    private var isEmulatorMode = false
    private var macAddress: String? = null
    private var ecuId = ""
    private var targetAddress = ""
    private var blockName = ""

    private val blockNames = mutableListOf<String>()
    private val blockCommands = mutableListOf<String>()
    private val blockDescriptions = mutableListOf<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_block_selection)

        tvLog = findViewById(R.id.tvBlockSelectionLog)
        scrollViewLog = findViewById(R.id.scrollViewLog)
        tvBlockTitle = findViewById(R.id.tvBlockSelectionTitle)
        spinnerBlocks = findViewById(R.id.spinnerBlocks)
        val btnReadBlock = findViewById<Button>(R.id.btnReadBlock)
        val btnBack = findViewById<Button>(R.id.btnBack)

        ecuId = intent.getStringExtra("ECU_ID") ?: ""
        isEmulatorMode = intent.getBooleanExtra("IS_EMULATOR", false)
        macAddress = intent.getStringExtra("DEVICE_MAC")
        blockName = intent.getStringExtra("BLOCK_NAME") ?: "Найденный блок"

        if (!isEmulatorMode && macAddress != null) btService.connect(macAddress!!)

        if (ecuId.startsWith("found_")) {
            targetAddress = ecuId.replace("found_", "")
            // Выводим название блока в заголовок
            runOnUiThread { tvBlockTitle.text = "Работа с блоком: $blockName (0x$targetAddress)" }
            
            log("=== Найденный блок 0x$targetAddress ===")
            blockNames.add("📖 Читать ошибки (DTC)")
            blockCommands.add("18 00 FF 00")
            blockDescriptions.add("Запрос ошибок для адреса 0x$targetAddress")
            
            blockNames.add("🗑️ Сбросить ошибки")
            blockCommands.add("14 FF 00")
            blockDescriptions.add("⚠️ Сброс ошибок для адреса 0x$targetAddress")
            
            blockNames.add("📊 Чтение параметров (21 01)")
            blockCommands.add("21 01")
            blockDescriptions.add("Запрос текущих данных")
            
            runOnUiThread {
                val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, blockNames)
                adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                spinnerBlocks.adapter = adapter
            }
        } else {
            // Для профилей из JSON
            val pos = spinnerBlocks.selectedItemPosition
            if (pos >= 0) {
                runOnUiThread { tvBlockTitle.text = "Команды для профиля" }
            }
            loadBlocksFromAssets()
        }

        btnReadBlock.setOnClickListener {
            val pos = spinnerBlocks.selectedItemPosition
            if (pos < 0 || pos >= blockCommands.size) { log("❌ Блок не выбран"); return@setOnClickListener }
            val cmd = blockCommands[pos]
            val desc = blockDescriptions[pos]
            
            if (desc.contains("⚠️") || cmd.startsWith("14") || cmd.startsWith("31") || cmd.startsWith("30")) {
                AlertDialog.Builder(this)
                    .setTitle("⚠️ Внимание")
                    .setMessage(desc)
                    .setPositiveButton("Выполнить") { _, _ -> thread { executeCommand(cmd) } }
                    .setNegativeButton("Отмена", null)
                    .show()
            } else {
                thread { executeCommand(cmd) }
            }
        }

        btnBack.setOnClickListener { finish() }
    }

    private fun loadBlocksFromAssets() {
        thread {
            try {
                val jsonString = assets.open("profiles_v5.json").bufferedReader().use { it.readText() }
                val root = JSONObject(jsonString)
                
                blockNames.clear(); blockCommands.clear(); blockDescriptions.clear()
                
                val kline = root.optJSONArray("ecu_profiles_kline")
                if (kline != null) {
                    for (i in 0 until kline.length()) {
                        val p = kline.getJSONObject(i)
                        if (p.optString("id") == ecuId) {
                            runOnUiThread { tvBlockTitle.text = "Профиль: ${p.optString("ecu_name")}" }
                            
                            val dtc = p.optJSONObject("dtc")
                            if (dtc != null) {
                                blockNames.add("📖 Читать ошибки (DTC)")
                                blockCommands.add(dtc.optString("read", "18 00 FF 00"))
                                blockDescriptions.add("Запрос ошибок")
                                blockNames.add("🗑️ Сбросить ошибки")
                                blockCommands.add(dtc.optString("clear", "14 FF 00"))
                                blockDescriptions.add("⚠️ Удалит все ошибки!")
                            }
                            val liveData = p.optJSONArray("live_data_pids")
                            if (liveData != null) {
                                for (j in 0 until liveData.length()) {
                                    val ld = liveData.getJSONObject(j)
                                    blockNames.add("📊 Параметры (${ld.optString("request")})")
                                    blockCommands.add(ld.optString("request"))
                                    blockDescriptions.add("Запрос данных")
                                }
                            }
                            break
                        }
                    }
                }
                
                runOnUiThread {
                    val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, blockNames)
                    adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
                    spinnerBlocks.adapter = adapter
                    if (blockNames.isEmpty()) log("ℹ️ Для этого ЭБУ нет описанных команд.")
                    else log("✅ Загружено команд: ${blockNames.size}")
                }
            } catch (e: Exception) { log("❌ Ошибка: ${e.message}") }
        }
    }

    private fun executeCommand(cmd: String) {
        if (targetAddress.isNotEmpty()) {
            log("Переключение на адрес 0x$targetAddress...")
            val switchResp = if (isEmulatorMode) {
                Emulator.outputStream.write("ATSH81${targetAddress}F1\r".toByteArray()); Emulator.outputStream.flush(); Thread.sleep(50)
                val sb = StringBuilder(); while (Emulator.inputStream.available() > 0) sb.append(Emulator.inputStream.read().toChar())
                sb.toString().replace(">", "").trim()
            } else {
                btService.executeCommand("ATSH81${targetAddress}F1")
            }
            log("< $switchResp")
            
            if (isEmulatorMode) {
                Emulator.outputStream.write("81\r".toByteArray()); Emulator.outputStream.flush(); Thread.sleep(50)
            } else {
                btService.executeCommand("81")
            }
        }
        
        log("> $cmd")
        val resp = if (isEmulatorMode) {
            Emulator.outputStream.write("$cmd\r".toByteArray()); Emulator.outputStream.flush(); Thread.sleep(50)
            val sb = StringBuilder(); while (Emulator.inputStream.available() > 0) sb.append(Emulator.inputStream.read().toChar())
            sb.toString().replace(">", "").trim()
        } else {
            btService.executeCommand(cmd)
        }
        log("< $resp")
        log(DiagParser.parse(cmd, resp))
    }

    private fun log(msg: String) {
        logText.append("$msg\n")
        runOnUiThread {
            tvLog.text = logText.toString()
            scrollViewLog.post { scrollViewLog.fullScroll(View.FOCUS_DOWN) }
        }
    }
}
