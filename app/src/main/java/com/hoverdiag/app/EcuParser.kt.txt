package com.hoverdiag.app

object EcuParser {
    private val nrcCodes = mapOf(
        "10" to "General Reject (Общий отказ ЭБУ)",
        "11" to "Service Not Supported (Сервис не поддерживается блоком)",
        "12" to "SubFunction Not Supported (Подфункция не поддерживается)",
        "13" to "Incorrect Message Length (Неверная длина сообщения)",
        "21" to "Busy - Repeat Request (ЭБУ занят, повторите запрос)",
        "22" to "Conditions Not Correct (Не выполнены условия: проверьте зажигание/температуру/ручник)",
        "31" to "Request Out Of Range (Запрос вне диапазона / неверный ID)",
        "33" to "Security Access Denied (Требуется разблокировка Seed-Key по сервису 27)",
        "35" to "Invalid Key (Неверный ключ доступа)",
        "78" to "Response Pending (ЭБУ выполняет операцию, ожидайте...)"
    )

    fun parse(cmd: String, rawResp: String, profileId: String = ""): String {
        if (rawResp.isEmpty() || rawResp.contains("NO DATA") || rawResp.contains("ERROR") || rawResp.contains("UNABLE")) {
            return "[!] Ошибка связи / Нет ответа: $rawResp"
        }

        // Берем первую строку и разбиваем на байты
        val firstFrame = rawResp.split("|")[0].trim()
        val tokens = firstFrame.split(" ").filter { it.isNotEmpty() }

        // Проверяем, что это HEX
        if (!tokens.all { it.length == 2 && it.all { c -> c.isDigit() || c.uppercaseChar() in 'A'..'F' } }) {
            return "[INFO] Ответ адаптера: $rawResp"
        }

        val upperTokens = tokens.map { it.uppercase() }

        // 1. Отрицательный ответ 7F
        if (upperTokens[0] == "7F" && upperTokens.size >= 3) {
            val nrc = upperTokens[2]
            val desc = nrcCodes[nrc] ?: "Неизвестный код отказа"
            return "[ОШИБКА ЭБУ 7F] Сервис 0x${upperTokens[1]} отклонён -> Код 0x$nrc: $desc"
        }

        // 2. StartCommunication
        if (upperTokens[0] == "C1") {
            return "[OK] Сессия KWP2000 открыта! Ключевые байты ЭБУ: ${upperTokens.drop(1).joinToString(" ")}"
        }

        // 3. ExtendedSession
        if (upperTokens[0] == "50") {
            return "[OK] Диагностическая сессия 0x${upperTokens.getOrElse(1) { "" }} активирована."
        }

        // 4. TesterPresent
        if (upperTokens[0] == "7E") {
            return "[OK] Поддержание связи (TesterPresent) подтверждено."
        }

        // 5. Сброс ошибок
        if (upperTokens[0] == "54") {
            return "[OK] Ошибки (DTC) и таблицы адаптаций успешно сброшены!"
        }

        // 6. Чтение ошибок KWP2000
        if (upperTokens[0] == "58" && upperTokens.size >= 2) {
            val count = upperTokens[1].toIntOrNull(16) ?: 0
            if (count == 0) return "[OK] Ошибок в памяти ЭБУ не обнаружено (0 DTC)."
            val dtcs = decodeDtcBytes(upperTokens.drop(2), false)
            return "[DTC] Найдено ошибок: $count -> ${dtcs.joinToString(", ")}"
        }

        // 7. Чтение ошибок UDS
        if (upperTokens[0] == "59" && upperTokens.size >= 3 && upperTokens[1] == "02") {
            val dtcs = decodeDtcBytes(upperTokens.drop(3), true)
            if (dtcs.isEmpty()) return "[OK] Ошибок в памяти блока UDS не обнаружено."
            return "[DTC UDS] Обнаружены коды: ${dtcs.joinToString(", ")}"
        }

        // 8. Идентификация
        if (upperTokens[0] == "5A" || upperTokens[0] == "62") {
            val ascii = upperTokens.drop(2).map { 
                val code = it.toIntOrNull(16) ?: 0
                if (code in 32..126) code.toChar() else '.'
            }.joinToString("")
            return "[ID ДАННЫЕ] HEX: ${upperTokens.drop(2).joinToString(" ")} | ASCII: $ascii"
        }

        // 9. Параметры (21 XX)
        if (upperTokens[0] == "61" && upperTokens.size > 2) {
            val sub = upperTokens[1]
            val dataBytes = upperTokens.drop(2).map { it.toIntOrNull(16) ?: 0 }
            val decoded = mutableListOf<String>()

            if (profileId.contains("delphi_mt20") && sub == "01" && dataBytes.size >= 12) {
                val rpm = (dataBytes[0] * 256 + dataBytes[1]) / 4.0
                val ect = dataBytes[2] - 40
                val iat = dataBytes[3] - 40
                val volt = dataBytes[4] * 0.1
                val tps = dataBytes[5] * 100.0 / 255.0
                val mapKpa = dataBytes[6]
                decoded.add("Обороты: ${"%.0f".format(rpm)} об/мин | ОЖ: $ect°C | Впуск: $iat°C | АКБ: ${"%.1f".format(volt)} В | Дроссель: ${"%.1f".format(tps)}% | MAP: $mapKpa кПа")
            } else if (profileId.contains("bosch_m797") && sub == "01" && dataBytes.size >= 8) {
                val ect = dataBytes[0] - 40
                val iat = dataBytes[1] - 40
                val volt = dataBytes[2] * 0.0704
                val tps = dataBytes[3] * 0.392
                val rpm = dataBytes[4] * 40
                decoded.add("Обороты: ~$rpm об/мин | ОЖ: $ect°C | Впуск: $iat°C | АКБ: ${"%.1f".format(volt)} В | Дроссель: ${"%.1f".format(tps)}%")
            }

            val rawStr = upperTokens.drop(2).joinToString(" ")
            return if (decoded.isNotEmpty()) "[ПАРАМЕТРЫ 21 $sub] ${decoded.joinToString(" ; ")}\n(Сырые байты: $rawStr)"
            else "[ПАРАМЕТРЫ 21 $sub] Байты (${dataBytes.size} шт.): $rawStr"
        }

        // 10. Адаптации (30 / 31)
        if (upperTokens[0] == "70" || upperTokens[0] == "71") {
            return "[OK] Исполнительная команда / адаптация принята блоком: ${upperTokens.joinToString(" ")}"
        }

        return "[RAW HEX] ${upperTokens.joinToString(" ")}"
    }

    private fun decodeDtcBytes(bytes: List<String>, isUds: Boolean): List<String> {
        val prefixes = listOf("P", "C", "B", "U")
        val dtcs = mutableListOf<String>()
        val step = if (isUds) 4 else 3
        var i = 0
        while (i + step <= bytes.size) {
            val b1 = bytes[i].toIntOrNull(16) ?: 0
            val b2 = bytes[i + 1].toIntOrNull(16) ?: 0
            if (b1 == 0 && b2 == 0) { i += step; continue }
            
            val firstChar = prefixes[(b1 shr 6) and 0x03]
            val secondChar = (b1 shr 4) and 0x03
            val rest = String.format("%X%02X", b1 and 0x0F, b2)
            val status = bytes.getOrElse(i + if (isUds) 3 else 2) { "00" }
            dtcs.add("$firstChar$secondChar$rest (статус: 0x$status)")
            i += step
        }
        return dtcs
    }
}
