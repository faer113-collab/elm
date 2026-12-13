package com.hoverdiag.app

class ActuatorTests(private val btService: BluetoothService, private val isEmulator: Boolean) {
    private var lastActiveId: String? = null

    private fun sendRaw(cmd: String): String = if (isEmulator) {
        Emulator.outputStream.write("$cmd\r".toByteArray()); Emulator.outputStream.flush(); Thread.sleep(50)
        val sb = StringBuilder(); while (Emulator.inputStream.available() > 0) sb.append(Emulator.inputStream.read().toChar())
        sb.toString().replace(">", "").trim()
    } else btService.executeCommand(cmd, 2500L)

    fun runControl(id: String, payload: String, title: String): String {
        val ext = sendRaw("10 89")
        if (ext.contains("7F 10")) return "[$title]\n${DiagParser.parse("10 89", ext)}"
        lastActiveId = id
        val cmd = "30 $id $payload"
        return "[$title] ($cmd)\n${DiagParser.parse(cmd, sendRaw(cmd))}"
    }

    fun resetRxxAndAdaptations(): String {
        sendRaw("10 89")
        val clr = sendRaw("14 FF 00"); val rxx = sendRaw("30 01 07 00")
        return "[Сброс адаптаций и РХХ]\n1) ${DiagParser.parse("14 FF 00", clr)}\n2) ${DiagParser.parse("30 01 07 00", rxx)}\n👉 Выключите зажигание на 30 сек!"
    }

    fun adaptCkpSensor(): String = runControl("03", "07 01", "Адаптация ДПКВ") +
            "\n👉 Прогреть >75°C, раскрутить до 4500 и отпустить (3 раза)."

    fun stopAllActiveTests(): String {
        val ids = if (lastActiveId != null) listOf(lastActiveId!!) else listOf("02","04","05","08","09","0A","0B","0C","0D")
        val res = ids.mapNotNull { id -> val r = sendRaw("30 $id 00"); if (!r.contains("NO DATA") && r.isNotEmpty()) "30 $id 00 -> $r" else null }
        lastActiveId = null
        return if (res.isEmpty()) "Команды остановки отправлены." else "Остановлено:\n${res.joinToString("\n")}"
    }

    fun scanAuxModule(addr: String, name: String, clear: Boolean = false): String {
        val sb = StringBuilder("=== $name (0x$addr) ===\n")
        sendRaw("82"); sendRaw("ATSH81${addr}F1"); sendRaw("ATFI")
        val start = sendRaw("81")
        sb.append(DiagParser.parse("81", start)).append("\n")
        if (start.contains("C1")) {
            val cmd = if (clear) "14 FF 00" else "18 00 FF 00"
            sb.append(DiagParser.parse(cmd, sendRaw(cmd))).append("\n")
            sendRaw("82")
        }
        sendRaw("ATSH8111F1"); sendRaw("81")
        return sb.toString()
    }
}
