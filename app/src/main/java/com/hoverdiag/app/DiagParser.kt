package com.hoverdiag.app

object DiagParser {

    private val nrcDescriptions = mapOf(
        "10" to "Общий отказ ЭБУ (General Reject)",
        "11" to "Сервис не поддерживается блоком",
        "12" to "Тест/подфункция не поддерживается прошивкой",
        "13" to "Неверная длина команды",
        "21" to "Блок занят, повторите запрос",
        "22" to "Не выполнены условия (зажигание, мотор, Т° ОЖ)",
        "31" to "Параметр вне диапазона (Request Out Of Range)",
        "33" to "Доступ запрещён (требуется Seed-Key 27)",
        "78" to "Блок выполняет операцию, ждите..."
    )

    fun extractBytes(rawResponse: String): List<Int> {
        return rawResponse.trim().uppercase()
            .split(Regex("\\s+"))
            .filter { it.matches(Regex("[0-9A-F]{2}")) }
            .map { it.toInt(16) }
    }

    // Метод для парсинга телеметрии в структуру (для TripComputer)
    fun parseTelemetryStruct(raw2101: String, raw2102: String = ""): TelemetryFrame {
        val t1 = extractBytes(raw2101)
        val b1 = if (t1.size > 2 && t1[0] == 0x61 && t1[1] == 0x01) t1.drop(2) else emptyList()

        val t2 = extractBytes(raw2102)
        val b2 = if (t2.size > 2 && t2[0] == 0x61 && t2[1] == 0x02) t2.drop(2) else emptyList()

        val rpm = if (b1.size >= 2) (b1[0] * 256 + b1[1]) / 4 else 0
        val coolant = if (b1.size >= 3) b1[2] - 40 else 0
        val intake = if (b1.size >= 4) b1[3] - 40 else 0
        val volt = if (b1.size >= 5) b1[4] * 0.1 else 0.0
        val tps = if (b1.size >= 6) b1[5] * 100.0 / 255.0 else 0.0
        val map = if (b1.size >= 7) b1[6] else 0
        val inj = if (b1.size >= 9) (b1[7] * 256 + b1[8]) * 0.004 else 0.0
        val ign = if (b1.size >= 10) (b1[9] - 128) / 2.0 else 0.0
        val o2 = if (b1.size >= 11) b1[10] * 0.005 else 0.0
        val speed1 = if (b1.size >= 12) b1[11] else 0

        val stft = if (b2.size >= 3) (b2[2] - 128) * 100.0 / 128.0 else 0.0
        val ltft = if (b2.size >= 4) (b2[3] - 128) * 100.0 / 128.0 else 0.0
        val speed2 = if (b2.size >= 5) b2[4] else speed1

        return TelemetryFrame(rpm, coolant, intake, volt, tps, map, inj, ign, o2, speed2, stft, ltft)
    }

    fun parse(cmd: String, rawResponse: String): String {
        val clean = rawResponse.trim().uppercase()
        if (clean.isEmpty() || clean.contains("NO DATA") || clean.contains("ERROR") || clean.contains("UNABLE")) {
            return "⚠️ Нет ответа от блока ($clean)"
        }

        val tokens = clean.split(Regex("\\s+")).filter { it.matches(Regex("[0-9A-F]{2}")) }
        if (tokens.isEmpty()) return "ℹ️ Адаптер: $rawResponse"

        if (tokens[0] == "7F" && tokens.size >= 3) {
            val desc = nrcDescriptions[tokens[2]] ?: "Неизвестный код отказа"
            return "❌ Отказ блока [7F ${tokens[1]} ${tokens[2]}]: $desc"
        }

        if (tokens[0] == "C1") return "✅ Связь установлена! (${tokens.joinToString(" ")})"
        if (tokens[0] == "50") return "✅ Расширенная сессия (${tokens.getOrElse(1) { "" }}) открыта"
        if (tokens[0] == "54") return "✅ Ошибки DTC и таблицы адаптаций сброшены!"

        if (tokens[0] == "5A" && tokens.size > 2) {
            val sub = tokens[1]
            val payload = tokens.drop(2)
            val ascii = payload.map {
                val v = it.toInt(16)
                if (v in 32..126) v.toChar() else '.'
            }.joinToString("")
            return "📋 Паспорт блока [1A $sub]:\n   ASCII: $ascii\n   HEX  : ${payload.joinToString(" ")}"
        }

        if (tokens[0] == "58" && tokens.size >= 2) {
            val count = tokens[1].toIntOrNull(16) ?: 0
            if (count == 0) return "✅ Ошибок в памяти блока нет (0 DTC)"
            val dtcs = decodeDtcs(tokens.drop(2))
            return "⚠️ Найдено ошибок ($count): ${dtcs.joinToString(", ")}"
        }

        if (tokens[0] == "61" && tokens.size > 2 && tokens[1] == "01") {
            return decodeDelphi2101(tokens.drop(2))
        }

        if (tokens[0] == "61" && tokens.size > 2 && tokens[1] == "02") {
            return decodeDelphi2102(tokens.drop(2))
        }

        if (tokens[0] == "70" || tokens[0] == "71") {
            return "✅ Команда выполнена блоком: ${tokens.joinToString(" ")}"
        }

        return "RAW: ${tokens.joinToString(" ")}"
    }

    private fun decodeDtcs(hexBytes: List<String>): List<String> {
        val prefixes = listOf("P", "C", "B", "U")
        val list = mutableListOf<String>()
        var i = 0
        while (i + 2 < hexBytes.size) {
            val b1 = hexBytes[i].toInt(16)
            val b2 = hexBytes[i + 1].toInt(16)
            val status = hexBytes[i + 2]
            if (b1 != 0 || b2 != 0) {
                val p = prefixes[(b1 shr 6) and 0x03]
                val d2 = (b1 shr 4) and 0x03
                val rest = String.format("%X%02X", b1 and 0x0F, b2)
                list.add("$p$d2$rest [0x$status]")
            }
            i += 3
        }
        return list
    }

    private fun decodeDelphi2101(hexBytes: List<String>): String {
        val b = hexBytes.map { it.toInt(16) }
        val sb = StringBuilder("📊 КАДР 1 DELPHI MT20U2 (21 01):\n")
        if (b.size >= 2) sb.append("• Обороты (RPM): ${(b[0] * 256 + b[1]) / 4} об/мин\n")
        if (b.size >= 3) sb.append("• Температура ОЖ: ${b[2] - 40} °C\n")
        if (b.size >= 4) sb.append("• Температура впуска: ${b[3] - 40} °C\n")
        if (b.size >= 5) sb.append(String.format("• Напряжение АКБ: %.1f В\n", b[4] * 0.1))
        if (b.size >= 6) sb.append(String.format("• Дроссель (TPS): %.1f %%\n", b[5] * 100.0 / 255.0))
        if (b.size >= 7) sb.append("• Давление ДАД (MAP): ${b[6]} кПа\n")
        if (b.size >= 9) sb.append(String.format("• Время впрыска: %.2f мс\n", (b[7] * 256 + b[8]) * 0.004))
        if (b.size >= 10) sb.append(String.format("• УОЗ: %.1f °\n", (b[9] - 128) / 2.0))
        if (b.size >= 11) sb.append(String.format("• ДК1 (O2): %.3f В\n", b[10] * 0.005))
        sb.append("HEX: ${hexBytes.joinToString(" ")}")
        return sb.toString()
    }

    private fun decodeDelphi2102(hexBytes: List<String>): String {
        val b = hexBytes.map { it.toInt(16) }
        val sb = StringBuilder("📊 КАДР 2 DELPHI MT20U2 (21 02):\n")
        if (b.size >= 1) sb.append("• Желаемые шаги РХХ: ${b[0]} шаг.\n")
        if (b.size >= 2) sb.append("• Текущие шаги РХХ: ${b[1]} шаг.\n")
        if (b.size >= 3) sb.append(String.format("• Краткоср. коррекция (STFT): %.1f %%\n", (b[2] - 128) * 100.0 / 128.0))
        if (b.size >= 4) sb.append(String.format("• Долгоср. коррекция (LTFT): %.1f %%\n", (b[3] - 128) * 100.0 / 128.0))
        if (b.size >= 5) sb.append("• Скорость авто: ${b[4]} км/ч\n")
        if (b.size >= 6) {
            val flags = b[5]
            val fan1 = if ((flags and 0x01) != 0) "ВКЛ" else "ВЫКЛ"
            val fan2 = if ((flags and 0x02) != 0) "ВКЛ" else "ВЫКЛ"
            val ac = if ((flags and 0x04) != 0) "ВКЛ" else "ВЫКЛ"
            val pump = if ((flags and 0x08) != 0) "ВКЛ" else "ВЫКЛ"
            sb.append("• Флаги: Насос=$pump | Вент1=$fan1 | Вент2=$fan2 | Конд=$ac\n")
        }
        sb.append("HEX: ${hexBytes.joinToString(" ")}")
        return sb.toString()
    }
}
