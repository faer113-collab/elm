package com.hoverdiag.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import kotlin.concurrent.thread
import org.json.JSONObject

class MainActivity : AppCompatActivity() {
    private lateinit var tvStatus: TextView
    private lateinit var tvLog: TextView
    private lateinit var scrollViewLog: ScrollView
    private lateinit var etCustomCmd: EditText
    private lateinit var spinnerDevices: Spinner
    private lateinit var spinnerSystems: Spinner
    private lateinit var spinnerProfiles: Spinner
    private lateinit var spinnerFoundBlocks: Spinner
    private lateinit var layoutFunctions: LinearLayout

    private val logText = StringBuilder()
    private val btService = BluetoothService()
    private var macAddress: String? = null
    private var isEmulatorMode = false
    private var isConnected = false
    private var currentProfileId = ""
    private lateinit var keepAlive: KeepAliveService
    private lateinit var controller: DiagController

    private data class EcuProfile(val name: String, val id: String, val system: String, val initCmds: List<String>)
    private val allProfiles = mutableListOf<EcuProfile>()
    private val filteredProfiles = mutableListOf<EcuProfile>()
    private val systemNames = mutableListOf<String>()
    private val foundBlocks = mutableListOf<String>()
    private val foundAddresses = mutableListOf<String>()

    private val REQUEST_BT_PERMISSIONS = 101

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvStatus = findViewById(R.id.tvStatus)
        tvLog = findViewById(R.id.tvLog)
        scrollViewLog = findViewById(R.id.scrollViewLog)
        etCustomCmd = findViewById(R.id.etCustomCmd)
        spinnerDevices = findViewById(R.id.spinnerDevices)
        spinnerSystems = findViewById(R.id.spinnerSystems)
        spinnerProfiles = findViewById(R.id.spinnerProfiles)
        spinnerFoundBlocks = findViewById(R.id.spinnerFoundBlocks)
        layoutFunctions = findViewById(R.id.layoutFunctions)

        keepAlive = KeepAliveService(btService, isEmulatorMode, btService.busLock)
        controller = DiagController(btService, isEmulatorMode)

        loadProfilesFromAssets()

        findViewById<Button>(R.id.btnConnect).setOnClickListener { checkPermissionsAndConnect() }

        spinnerSystems.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                filterProfilesBySystem(systemNames[position])
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        spinnerProfiles.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                if (position >= filteredProfiles.size) return
                val profile = filteredProfiles[position]
                currentProfileId = profile.id

                if (!isConnected) {
                    appendLog("ℹ️ Выбран профиль: ${profile.name}. Нажмите 'Подключить'.")
                    return
                }
                initProfile(profile)
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        findViewById<Button>(R.id.btnSelectBlock).setOnClickListener {
            val pos = spinnerProfiles.selectedItemPosition
            if (pos < 0 || pos >= filteredProfiles.size) { appendLog("❌ Сначала выберите профиль ЭБУ"); return@setOnClickListener }
            val intent = Intent(this, BlockSelectionActivity::class.java)
            intent.putExtra("ECU_ID", filteredProfiles[pos].id)
            intent.putExtra("IS_EMULATOR", isEmulatorMode)
            intent.putExtra("DEVICE_MAC", macAddress)
            startActivity(intent)
        }
        
        findViewById<Button>(R.id.btnAdaptations).setOnClickListener {
            val pos = spinnerProfiles.selectedItemPosition
            if (pos < 0 || pos >= filteredProfiles.size) { appendLog("❌ Сначала выберите профиль ЭБУ"); return@setOnClickListener }
            val intent = Intent(this, AdaptationActivity::class.java)
            intent.putExtra("ECU_ID", filteredProfiles[pos].id)
            intent.putExtra("IS_EMULATOR", isEmulatorMode)
            intent.putExtra("INIT_STRING", filteredProfiles[pos].initCmds.joinToString("\n"))
            intent.putExtra("DEVICE_MAC", macAddress)
            startActivity(intent)
        }

        // Обычное чтение (безопасно)
        findViewById<Button>(R.id.btnReadStd).setOnClickListener {
            runBgTask { controller.readLiveDataWithTrip() }
        }

        // ИНСТРУМЕНТЫ (опасные и не очень)
        findViewById<Button>(R.id.btnTools).setOnClickListener {
            val tools = arrayOf(
                "🔍 Автоопределение протокола",
                "📡 Сканировать все блоки",
                "📊 Расширенные PID (MT20U2)",
                "📋 Паспорт ЭБУ (1A 80/87/91)",
                "🛠 Сканировать поддерживаемые тесты",
                "🛑 Прокачка ABS",
                "🛡 Диагностика SRS"
            )
            AlertDialog.Builder(this).setTitle("Инструменты").setItems(tools) { _, which ->
                when (which) {
                    0 -> runBgTask { controller.autoDetectProtocol() }
                    1 -> runBgTask {
                        keepAlive.stop()
                        val res = controller.scanAllBlocks()
                        fillFoundBlocks()
                        keepAlive.start("3E", 1500L)
                        res
                    }
                    2 -> runBgTask { controller.readExtendedPids() }
                    3 -> runBgTask { controller.readEcuInfo() }
                    4 -> runBgTask { controller.scanSupportedTests { line -> runOnUiThread { appendLog(line) } } }
                    5 -> {
                        // ОПАСНО: Прокачка ABS
                        showConfirmDialog(
                            "⚠️ Прокачка ABS",
                            "Будет запущен насос ABS на 10 секунд.\n\n" +
                            "Условия:\n" +
                            "• Зажигание ВКЛ\n" +
                            "• Двигатель ВЫКЛ (или ХХ)\n" +
                            "• Уровень тормозной жидкости MAX\n" +
                            "• Штуцеры прокачки подготовлены\n\n" +
                            "Продолжить?",
                            "Запустить"
                        ) {
                            runBgTask {
                                keepAlive.stop()
                                val res = controller.bleedAbsModule()
                                keepAlive.start("3E", 1500L)
                                res
                            }
                        }
                    }
                    6 -> {
                        val intent = Intent(this, SrsActivity::class.java)
                        startActivity(intent)
                    }
                }
            }.show()
        }

        findViewById<Button>(R.id.btnOpenActuators).setOnClickListener {
            val intent = Intent(this, ActuatorTestActivity::class.java)
            intent.putExtra("IS_EMULATOR", isEmulatorMode)
            startActivity(intent)
        }

        // ОПАСНО: Сброс DTC на главном экране
        findViewById<Button?>(R.id.btnClearDtc)?.setOnClickListener {
            showConfirmDialog(
                "⚠️ Сброс ошибок (DTC)",
                "Это действие удалит все коды ошибок и базовые таблицы адаптаций.\n\n" +
                "Продолжить?",
                "Сбросить"
            ) {
                runBgTask { controller.clearDtc() }
            }
        }

        findViewById<Button>(R.id.btnManageFound).setOnClickListener {
            val pos = spinnerFoundBlocks.selectedItemPosition
            if (pos < 0 || pos >= foundAddresses.size) { appendLog("❌ Сначала выполните сканирование"); return@setOnClickListener }
            val intent = Intent(this, BlockSelectionActivity::class.java)
            intent.putExtra("ECU_ID", "found_${foundAddresses[pos]}")
            intent.putExtra("IS_EMULATOR", isEmulatorMode)
            intent.putExtra("DEVICE_MAC", macAddress)
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnSendCustom).setOnClickListener {
            val cmd = etCustomCmd.text.toString().trim().uppercase()
            if (cmd.isNotEmpty()) {
                // Проверка на опасные префиксы
                val dangerousPrefixes = listOf("14", "11", "2E", "3D", "31", "2F", "34", "36", "28", "10 85", "10 03", "30")
                val isDangerous = dangerousPrefixes.any { cmd.startsWith(it, ignoreCase = true) }
                
                if (isDangerous) {
                    showConfirmDialog(
                        "⚠️ Опасная команда",
                        "Команда '$cmd' может изменить память или запустить механизм.\n\nВы уверены?",
                        "Отправить"
                    ) {
                        runBgTask {
                            val raw = controller.sendRawCommand(cmd)
                            val parsed = if (cmd.startsWith("AT")) "AT: $raw" else DiagParser.parse(cmd, raw)
                            "> $cmd\n$parsed"
                        }
                    }
                } else {
                    runBgTask {
                        val raw = controller.sendRawCommand(cmd)
                        val parsed = if (cmd.startsWith("AT")) "AT: $raw" else DiagParser.parse(cmd, raw)
                        "> $cmd\n$parsed"
                    }
                }
            }
        }
    }

    private fun showConfirmDialog(title: String, message: String, positiveText: String, onConfirm: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(positiveText) { _, _ -> onConfirm() }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun initProfile(profile: EcuProfile) {
        appendLog("=== ИНИЦИАЛИЗАЦИЯ: ${profile.name} ===")
        thread {
            for (cmd in profile.initCmds) {
                if (isEmulatorMode) {
                    Emulator.outputStream.write("$cmd\r".toByteArray()); Emulator.outputStream.flush(); Thread.sleep(50)
                    val sb = StringBuilder(); while (Emulator.inputStream.available() > 0) sb.append(Emulator.inputStream.read().toChar())
                    appendLog("> $cmd\n< $sb")
                } else {
                    val resp = btService.executeCommand(cmd)
                    appendLog("> $cmd\n< $resp")
                }
            }
            keepAlive.start("3E", 1500L)
        }
    }

    private fun setConnectedState(connected: Boolean) {
        isConnected = connected
        if (connected) {
            layoutFunctions.visibility = View.VISIBLE
            tvStatus.text = "HoverDiag — Подключено (${if (isEmulatorMode) "Эмулятор" else "ELM327"})"
        } else {
            layoutFunctions.visibility = View.GONE
            tvStatus.text = "HoverDiag — Не подключено"
        }
    }

    private fun fillFoundBlocks() {
        foundBlocks.clear(); foundAddresses.clear()
        val addresses = listOf("10" to "Двигатель (ECM)", "11" to "Двигатель (ECM, альт)", "18" to "АКПП (TCM)", "28" to "ABS", "40" to "BCM", "58" to "SRS", "C0" to "Иммобилайзер")
        for ((addr, name) in addresses) {
            foundBlocks.add("$name (0x$addr)")
            foundAddresses.add(addr)
        }
        runOnUiThread {
            val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, foundBlocks)
            adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            spinnerFoundBlocks.adapter = adapter
        }
    }

    private fun checkPermissionsAndConnect() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) {
            appendLog("⚠️ Нужны разрешения Bluetooth. Запрашиваем...")
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), REQUEST_BT_PERMISSIONS)
        } else {
            showDevicePicker()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_BT_PERMISSIONS) {
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                appendLog("✅ Разрешения получены.")
                showDevicePicker()
            } else {
                appendLog("❌ В разрешениях отказано.")
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun showDevicePicker() {
        val adapter = BluetoothAdapter.getDefaultAdapter()
        if (adapter == null) { appendLog("❌ Bluetooth не поддерживается"); return }
        if (!adapter.isEnabled) {
            appendLog("🔄 Bluetooth выключен. Включаем...")
            startActivityForResult(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), 2)
            return
        }
        val paired = adapter.bondedDevices?.toList() ?: emptyList()
        val names = paired.map { "${it.name}\n${it.address}" }.toMutableList()
        names.add("🛠 Встроенный эмулятор MT20U2")
        if (names.size == 1) appendLog("⚠️ Нет сопряженных Bluetooth-устройств.")
        
        AlertDialog.Builder(this).setTitle("Выберите ELM327 v1.5").setItems(names.toTypedArray()) { _, which ->
            if (which == paired.size) {
                isEmulatorMode = true
                keepAlive.stop()
                keepAlive = KeepAliveService(null, true, btService.busLock)
                controller = DiagController(btService, true)
                appendLog("✅ Включен эмулятор.")
                setConnectedState(true)
                updateDeviceList()
            } else {
                val dev = paired[which]
                appendLog("⏳ Подключение к ${dev.name}...")
                Thread {
                    val ok = btService.connect(dev.address)
                    runOnUiThread {
                        if (ok) {
                            isEmulatorMode = false
                            keepAlive.stop()
                            keepAlive = KeepAliveService(btService, false, btService.busLock)
                            controller = DiagController(btService, false)
                            appendLog("✅ Соединение с ELM327!")
                            setConnectedState(true)
                            updateDeviceList()
                        } else appendLog("❌ Не удалось подключиться.")
                    }
                }.start()
            }
        }.show()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 2 && resultCode == RESULT_OK) {
            appendLog("✅ Bluetooth включен.")
            showDevicePicker()
        }
    }

    private fun updateDeviceList() {
        val devName = if (isEmulatorMode) "🛠 Эмулятор" else "✅ ELM327"
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, listOf(devName))
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinnerDevices.adapter = adapter
    }

    private fun loadProfilesFromAssets() {
        thread {
            try {
                val root = JSONObject(assets.open("profiles_v5.json").bufferedReader().use { it.readText() })
                allProfiles.clear(); systemNames.clear(); systemNames.add("Все системы")
                val systemMap = mutableMapOf<String, String>()
                val kline = root.optJSONArray("ecu_profiles_kline")
                if (kline != null) for (i in 0 until kline.length()) {
                    val p = kline.getJSONObject(i)
                    var system = p.optString("system", "Двигатель")
                    when {
                        system.contains("ABS", true) || system.contains("Тормоз", true) -> system = "ABS / Тормозная система"
                        system.contains("SRS", true) || system.contains("Подушк", true) -> system = "SRS / Подушки безопасности"
                        system.contains("ECM", true) || system.contains("Двигател", true) -> system = "Двигатель (ECM)"
                        system.contains("TCM", true) || system.contains("АКПП", true) -> system = "Трансмиссия (TCM)"
                        system.contains("BCM", true) || system.contains("Кузов", true) -> system = "BCM / Кузов"
                    }
                    systemMap[system] = system
                    val initList = mutableListOf<String>()
                    p.optJSONArray("elm327_init")?.let { arr -> for (j in 0 until arr.length()) initList.add(arr.getString(j)) }
                    allProfiles.add(EcuProfile(p.optString("ecu_name"), p.optString("id"), system, initList))
                }
                val can = root.optJSONArray("ecu_profiles_can_uds")
                if (can != null) for (i in 0 until can.length()) {
                    val p = can.getJSONObject(i)
                    var system = "CAN (Современные)"
                    val name = p.optString("module", "")
                    when {
                        name.contains("ABS", true) || name.contains("ESP", true) -> system = "ABS / Тормозная система"
                        name.contains("SRS", true) -> system = "SRS / Подушки безопасности"
                        name.contains("Engine", true) || name.contains("Двигатель", true) -> system = "Двигатель (ECM)"
                        name.contains("Transmission", true) || name.contains("TCM", true) -> system = "Трансмиссия (TCM)"
                        name.contains("BCM", true) -> system = "BCM / Кузов"
                    }
                    systemMap[system] = system
                    val initList = mutableListOf<String>()
                    (p.optJSONArray("elm327_init") ?: p.optJSONArray("elm327_init_11bit") ?: p.optJSONArray("elm327_init_variant_1"))?.let { arr -> for (j in 0 until arr.length()) initList.add(arr.getString(j)) }
                    allProfiles.add(EcuProfile(p.optString("module"), "can_$i", system, initList))
                }
                systemMap.keys.sorted().forEach { systemNames.add(it) }
                runOnUiThread {
                    spinnerSystems.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, systemNames).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
                    appendLog("✅ Загружено профилей: ${allProfiles.size}")
                }
            } catch (e: Exception) { appendLog("❌ Ошибка: ${e.message}") }
        }
    }

    private fun filterProfilesBySystem(systemName: String) {
        filteredProfiles.clear()
        if (systemName == "Все системы") filteredProfiles.addAll(allProfiles) else filteredProfiles.addAll(allProfiles.filter { it.system == systemName })
        val displayNames = mutableListOf("— Выберите профиль —")
        displayNames.addAll(filteredProfiles.map { it.name })
        spinnerProfiles.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, displayNames).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
    }

    private fun runBgTask(block: () -> String) {
        Thread { val out = block(); runOnUiThread { appendLog(out) } }.start()
    }

    private fun appendLog(msg: String) {
        logText.append("$msg\n")
        runOnUiThread { tvLog.text = logText.toString(); scrollViewLog.post { scrollViewLog.fullScroll(View.FOCUS_DOWN) } }
    }

    override fun onDestroy() {
        super.onDestroy()
        keepAlive.stop()
        btService.disconnect()
    }
}
