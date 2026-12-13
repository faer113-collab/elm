package com.hoverdiag.app

class DiagController(
    private val btService: BluetoothService,
    private val isEmulator: Boolean
) {
    private var currentHeader = "8111F1"
    private var isSessionOpen = false

    fun sendRawCommand(cmd: String): String {
        return sendRaw(cmd)
    }

    private fun sendRaw(cmd: String, timeout: Long = 2500L): String {
        return if (isEmulator) {
            Emulator.outputStream.write("$cmd\r".toByteArray())
            Emulator.outputStream.flush()
            Thread.sleep(50)
            val sb = StringBuilder()
            while (Emulator.inputStream.available() > 0) sb.append(Emulator.inputStream.read().toChar())
            sb.toString().replace(">", "").trim()
        } else {
            btService.executeCommand(cmd, timeout)
        }
    }

    fun autoDetectProtocol(): String {
        val protocols = listOf("ATSP5", "ATSP6", "ATSP0")
        val log = StringBuilder("🔍 Автоопределение протокола:\n")
        for (proto in protocols) {
            log.append("Пробую $proto... ")
            sendRaw(proto)
            val resp = sendRaw("0100")
            if (resp.contains("41 00")) {
                log.append("✅ Успех! Адаптер ответил на $proto.\n")
                return log.toString()
            } else {
                log.append("❌ Нет ответа.\n")
            }
        }
        return log.append("❌ Не удалось определить протокол.").toString()
    }

    fun initEngine(): String {
        val log = StringBuilder("⏳ Инициализация Delphi MT20U2...\n")
        val initSeq = listOf("ATZ", "ATE0", "ATL0", "ATS1", "ATH0", "ATSP5", "ATAL", "ATIB10", "ATSH8111F1", "ATST32", "ATSW00")
        for (cmd in initSeq) log.append("  $cmd -> ${sendRaw(cmd)}\n")
        val startResp = sendRaw("81")
        log.append(DiagParser.parse("81", startResp))
        currentHeader = "8111F1"
        isSessionOpen = startResp.contains("C1")
        return log.toString()
    }

    fun readEcuInfo(): String {
        switchToModule("11", false)
        val sb = StringBuilder("=== ПАСПОРТ ЭБУ DELPHI MT20U2 ===\n")
        for (sub in listOf("80", "87", "91")) {
            val resp = sendRaw("1A $sub")
            sb.append(DiagParser.parse("1A $sub", resp)).append("\n")
        }
        return sb.toString()
    }

    fun readLiveData(): String {
        switchToModule("11", false)
        return DiagParser.parse("21 01", sendRaw("21 01"))
    }

    fun readExtendedPids(): String {
        switchToModule("11", false)
        val pids = mapOf("220004" to "Нагрузка", "22000B" to "MAP", "22000F" to "Темп. впуска")
        val sb = StringBuilder("📊 Расширенные параметры:\n")
        for ((pid, desc) in pids) {
            sb.append("$desc: ${DiagParser.parse(pid, sendRaw(pid))}\n")
        }
        return sb.toString()
    }

    fun scanAllBlocks(): String {
        val addresses = listOf("10" to "Двигатель (ECM)", "11" to "Двигатель (ECM, альт)", "18" to "АКПП (TCM)", "28" to "ABS", "40" to "BCM", "58" to "SRS", "C0" to "Иммобилайзер")
        val found = StringBuilder("🔍 Сканирование K-Line блоков:\n")
        if (isSessionOpen) { sendRaw("82"); isSessionOpen = false }
        for ((addr, name) in addresses) {
            sendRaw("ATSH81${addr}F1")
            sendRaw("ATFI")
            val resp = sendRaw("81")
            if (resp.contains("C1")) {
                found.append("✅ Найден: $name (0x$addr)\n")
                sendRaw("82")
            }
        }
        sendRaw("ATSH8111F1")
        sendRaw("81")
        currentHeader = "8111F1"
        isSessionOpen = true
        return found.toString()
    }

    fun readDtc(): String {
        switchToModule("11", false)
        ensureExtendedSession()
        return DiagParser.parse("18 00 FF 00", sendRaw("18 00 FF 00"))
    }

    fun clearDtc(): String {
        switchToModule("11", false)
        ensureExtendedSession()
        return DiagParser.parse("14 FF 00", sendRaw("14 FF 00"))
    }

    fun runActuatorTest(id: String, title: String): String {
        switchToModule("11", false)
        ensureExtendedSession()
        val cmd = "30 $id 07 01"
        return "[$title] ($cmd)\n${DiagParser.parse(cmd, sendRaw(cmd))}\n👉 Для остановки нажми 'СТОП ТЕСТ'."
    }

    fun stopAllTests(): String {
        switchToModule("11", false)
        val res = StringBuilder("Остановка активных тестов:\n")
        for (idInt in 0x01..0x30) {
            val id = String.format("%02X", idInt)
            val resp = sendRaw("30 $id 00", 600L)
            if (resp.startsWith("70")) {
                res.append("  30 $id 00 -> $resp\n")
            }
        }
        return res.toString()
    }

    fun adaptCkp(): String {
        switchToModule("11", false)
        ensureExtendedSession()
        return "[Адаптация ДПКВ]\n${DiagParser.parse("30 03 07 01", sendRaw("30 03 07 01"))}\n👉 Прогреть >75°C, раскрутить до 4500 и отпустить (3 раза)."
    }

    fun resetRxx(): String {
        switchToModule("11", false)
        ensureExtendedSession()
        val clr = sendRaw("14 FF 00")
        val rxx = sendRaw("30 01 07 00")
        return "[Сброс РХХ]\n1) ${DiagParser.parse("14 FF 00", clr)}\n2) ${DiagParser.parse("30 01 07 00", rxx)}\n👉 Выключите зажигание на 30 сек!"
    }

    // Расширенный сканер тестов
    fun scanSupportedTests(onProgress: ((String) -> Unit)? = null): String {
        switchToModule("11", false)
        ensureExtendedSession()

        val knownNames = mapOf(
            "01" to "Калибровка / управление РХХ", "02" to "Реле бензонасоса", "03" to "Адаптация ДПКВ",
            "04" to "Вентилятор охлаждения 1", "05" to "Вентилятор охлаждения 2", "06" to "Управление шагами РХХ",
            "07" to "Лампа Check Engine (MIL)", "08" to "Отключение форсунки 1", "09" to "Отключение форсунки 2",
            "0A" to "Отключение форсунки 3", "0B" to "Отключение форсунки 4", "0C" to "Муфта компрессора кондиционера",
            "0D" to "Клапан продувки адсорбера (EVAP)", "0E" to "Нагреватель ДК1", "0F" to "Нагреватель ДК2",
            "10" to "Катушка зажигания 1/4", "11" to "Катушка зажигания 2/3", "12" to "Главное реле",
            "13" to "Клапан EGR", "14" to "Сброс адаптаций топлива", "15" to "Сброс самообучения ЭБУ"
        )

        val supported = mutableListOf<String>()
        val report = StringBuilder("🔍 ИТОГ СКАНИРОВАНИЯ ТЕСТОВ (0x01..0x30):\n")

        for (idInt in 0x01..0x30) {
            val idHex = String.format("%02X", idInt)
            val resp = sendRaw("30 $idHex 01", 700L).trim().uppercase()

            val finalResp = if (resp.contains("7F 30 12")) {
                sendRaw("30 $idHex 00", 700L).trim().uppercase()
            } else {
                resp
            }

            val name = knownNames[idHex] ?: "Сервисная рутина (ID 0x$idHex)"
            when {
                finalResp.startsWith("70") -> {
                    val line = "✅ [0x$idHex] $name -> ДОСТУПЕН"
                    supported.add(line)
                    onProgress?.invoke(line)
                }
                finalResp.contains("7F 30 22") -> {
                    val line = "⚠️ [0x$idHex] $name -> ДОСТУПЕН (нужны условия)"
                    supported.add(line)
                    onProgress?.invoke(line)
                }
            }
            Thread.sleep(35)
        }

        if (supported.isEmpty()) {
            report.append("❌ Поддерживаемые ID не найдены.")
        } else {
            report.append("Найдено поддерживаемых функций: ${supported.size}")
        }
        return report.toString()
    }

    fun scanAuxModule(addr: String, name: String): String {
        val sb = StringBuilder("=== $name (0x$addr) ===\n")
        if (isSessionOpen) { sendRaw("82"); isSessionOpen = false }
        sendRaw("ATSH81${addr}F1")
        sendRaw("ATFI")
        val start = sendRaw("81")
        sb.append(DiagParser.parse("81", start)).append("\n")
        if (start.contains("C1")) {
            sb.append(DiagParser.parse("18 00 FF 00", sendRaw("18 00 FF 00"))).append("\n")
            sendRaw("82")
        }
        sendRaw("ATSH8111F1")
        sendRaw("81")
        currentHeader = "8111F1"
        isSessionOpen = true
        return sb.toString()
    }

    private fun switchToModule(addr: String, openSession: Boolean = true) {
        if (currentHeader != "81${addr}F1") {
            if (isSessionOpen) { sendRaw("82"); isSessionOpen = false }
            sendRaw("ATSH81${addr}F1")
            sendRaw("ATFI")
            val resp = sendRaw("81")
            isSessionOpen = resp.contains("C1")
            currentHeader = "81${addr}F1"
        }
    }

    private fun ensureExtendedSession() {
        if (!isSessionOpen) switchToModule("11", true)
        val ext = sendRaw("10 89")
        if (!ext.contains("50 89")) {
            sendRaw("81")
            sendRaw("10 89")
        }
    }

    // --- Определение блока ABS (Bosch или Delphi) ---
    fun identifyAbsBlock(): String {
        val log = StringBuilder("=== ОПРЕДЕЛЕНИЕ БЛОКА ABS ===\n")
        
        // Переключаемся на ABS
        if (isSessionOpen) { sendRaw("82"); isSessionOpen = false }
        sendRaw("ATSH8128F1")
        sendRaw("ATFI")
        val startResp = sendRaw("81")
        log.append("StartCommunication: $startResp\n")
        
        if (!startResp.contains("C1")) {
            log.append("❌ Блок ABS не отвечает. Проверьте подключение.\n")
            return log.toString()
        }
        
        // Читаем паспорт
        val info = sendRaw("1A 80")
        log.append("Паспорт (1A 80): $info\n")
        
        val ascii = info.split(" ").drop(2).map { 
            val v = it.toIntOrNull(16) ?: 0
            if (v in 32..126) v.toChar() else '.'
        }.joinToString("")
        log.append("ASCII: $ascii\n")
        
        // Пробуем Bosch (31 01 01)
        sendRaw("10 89")
        val boschTest = sendRaw("31 01 01")
        log.append("Тест Bosch (31 01 01): $boschTest\n")
        
        val blockType = when {
            boschTest.contains("7F 31 11") -> "DELPHI DBC 7.4/7.8"
            boschTest.contains("71") -> "BOSCH ABS 8.0/8.1"
            else -> "НЕИЗВЕСТЕН"
        }
        
        log.append("✅ ОПРЕДЕЛЕН БЛОК: $blockType\n")
        
        // Возвращаемся на двигатель
        sendRaw("82")
        sendRaw("ATSH8111F1")
        sendRaw("81")
        currentHeader = "8111F1"
        isSessionOpen = true
        
        return log.toString()
    }

    // --- Сканирование кадров данных (21 01..21 30) ---
    fun scanDataFrames(onProgress: ((String) -> Unit)? = null): String {
        switchToModule("11")
        var found = 0
        for (idInt in 0x01..0x30) {
            val idHex = String.format("%02X", idInt)
            val resp = sendRaw("21 $idHex", timeout = 700L).trim().uppercase()
            if (resp.startsWith("61")) {
                found++
                onProgress?.invoke("📊 Кадр [21 $idHex] -> $resp")
            }
            Thread.sleep(35)
        }
        return "🔍 Сканирование кадров данных завершено. Найдено таблиц: $found"
    }

    // --- Дилерская прокачка тормозов ABS ---
    fun bleedAbsModule(): String {
        val sb = StringBuilder("=== ПРОКАЧКА ГИДРОБЛОКА ABS (0x28) ===\n")
        if (isSessionOpen) { sendRaw("82"); isSessionOpen = false }
        sendRaw("ATSH8128F1")
        sendRaw("ATFI")
        val start = sendRaw("81")
        if (!start.contains("C1")) {
            sendRaw("ATSH8111F1")
            sendRaw("81")
            currentHeader = "8111F1"
            isSessionOpen = true
            return "❌ Блок ABS не ответил на инициализацию."
        }

        sendRaw("10 89")
        val boschResp = sendRaw("31 01 01")
        if (boschResp.startsWith("71")) {
            sb.append("✅ Запущена авто-прокачка Bosch ABS (31 01 01). Ждём 10 сек...\n")
            Thread.sleep(10000L)
            sendRaw("32 01 00")
            sb.append("🛑 Цикл прокачки завершён.\n")
        } else {
            val delphiResp = sendRaw("30 01 07 01")
            if (delphiResp.startsWith("70")) {
                sb.append("✅ Запущен насос Delphi ABS (30 01 07 01) на 10 сек...\n")
                Thread.sleep(10000L)
                sendRaw("30 01 00")
                sb.append("🛑 Насос остановлен (защита от перегрева).\n")
            } else {
                sb.append("❌ Отказ ABS: Bosch=[$boschResp], Delphi=[$delphiResp]\n")
            }
        }

        sendRaw("82")
        sendRaw("ATSH8111F1")
        sendRaw("81")
        currentHeader = "8111F1"
        isSessionOpen = true
        return sb.toString()
    }

    // --- Метод для TripComputer (используется в MainActivity) ---
    fun readLiveDataWithTrip(): String {
        switchToModule("11")
        val r1 = sendRaw("21 01")
        val r2 = sendRaw("21 02")
        val frame = DiagParser.parseTelemetryStruct(r1, r2)
        val lph = TripComputer().calcFuelLph(frame.rpm, frame.injMs)
        val l100 = TripComputer().calcFuelL100km(lph, frame.speedKmh)
        val alarms = TripComputer().checkAlarms(frame)
        val tripInfo = String.format("⛽ Расход: %.2f л/ч | %.1f л/100км", lph, l100)
        val alarmStr = if (alarms.isNotEmpty()) "\n" + alarms.joinToString("\n") else ""
        return "${DiagParser.parse("21 01", r1)}\n\n${DiagParser.parse("21 02", r2)}\n\n$tripInfo$alarmStr"
    }

    // --- Безопасный сброс ошибок (без адаптаций) для любого блока ---
    fun safeClearDtc(moduleAddr: String = "11", groupMask: String = "FF 00"): String {
        if (isSessionOpen) {
            sendRaw("82")
            isSessionOpen = false
        }

        sendRaw("ATSH81${moduleAddr}F1")
        if (moduleAddr != "11") {
            sendRaw("ATFI")
        }

        val startResp = sendRaw("81")
        if (!startResp.contains("C1")) {
            sendRaw("ATSH8111F1")
            sendRaw("81")
            currentHeader = "8111F1"
            isSessionOpen = true
            return "❌ Блок 0x$moduleAddr не ответил на инициализацию ($startResp)"
        }

        // Открываем ОБЫЧНУЮ диагностическую сессию (10 81), а не расширенную (10 89)
        sendRaw("10 81")

        // Отправляем только команду очистки DTC без сервисов 30/31/11
        val clearCmd = "14 $groupMask"
        val clearResp = sendRaw(clearCmd)
        val parsedResult = DiagParser.parse(clearCmd, clearResp)

        // Закрываем сессию и возвращаем шину на ЭБУ двигателя
        sendRaw("82")
        sendRaw("ATSH8111F1")
        sendRaw("81")
        currentHeader = "8111F1"
        isSessionOpen = true

        return "[Безопасный сброс DTC блока 0x$moduleAddr]\n$parsedResult"
    }
}
