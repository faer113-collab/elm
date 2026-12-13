package com.hoverdiag.app

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Environment
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class TelemetryFrame(
    val rpm: Int = 0,
    val coolantTemp: Int = 0,
    val intakeTemp: Int = 0,
    val voltage: Double = 0.0,
    val tps: Double = 0.0,
    val mapKpa: Int = 0,
    val injMs: Double = 0.0,
    val ignDeg: Double = 0.0,
    val o2Volts: Double = 0.0,
    val speedKmh: Int = 0,
    val stft: Double = 0.0,
    val ltft: Double = 0.0
)

class TripComputer {
    private var logFile: File? = null
    private var accelStartTime: Long = 0L
    private var isMeasuringAccel = false
    var lastAccelResult: String = "Ожидание старта с 0 км/ч..."

    private val injectorCcPerMin = 240.0

    fun calcFuelLph(rpm: Int, injMs: Double): Double {
        if (rpm <= 0 || injMs <= 0.0) return 0.0
        val injectionsPerMin = (rpm / 2.0) * 4.0
        val totalMsPerMin = injectionsPerMin * injMs
        val totalMinOpen = totalMsPerMin / 60000.0
        return (totalMinOpen * injectorCcPerMin) / 1000.0 * 60.0
    }

    fun calcFuelL100km(lph: Double, speedKmh: Int): Double {
        if (speedKmh < 3) return 0.0
        return (lph / speedKmh) * 100.0
    }

    fun checkAlarms(frame: TelemetryFrame): List<String> {
        val alerts = mutableListOf<String>()
        if (frame.coolantTemp >= 98) {
            alerts.add("🔥 ПЕРЕГРЕВ ДВИГАТЕЛЯ: ${frame.coolantTemp} °C!")
            beepAlarm()
        }
        if (frame.voltage in 1.0..12.1) {
            alerts.add("🔋 НИЗКИЙ ЗАРЯД АКБ: ${String.format("%.1f", frame.voltage)} В!")
            beepAlarm()
        }
        return alerts
    }

    fun updateAcceleration(speedKmh: Int) {
        if (speedKmh == 0 && !isMeasuringAccel) {
            accelStartTime = 0L
        } else if (speedKmh > 0 && accelStartTime == 0L && !isMeasuringAccel) {
            accelStartTime = System.currentTimeMillis()
            isMeasuringAccel = true
            lastAccelResult = "⏱ Разгон пошёл..."
        } else if (isMeasuringAccel && speedKmh >= 100) {
            val sec = (System.currentTimeMillis() - accelStartTime) / 1000.0
            lastAccelResult = String.format("🏁 0–100 км/ч: %.2f сек!", sec)
            isMeasuringAccel = false
        }
    }

    fun startCsvLog(): String {
        return try {
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists()) dir.mkdirs()
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            logFile = File(dir, "hover_log_$ts.csv")
            FileWriter(logFile, true).use { fw ->
                fw.append("Time;RPM;Coolant_C;Intake_C;Batt_V;TPS_pct;MAP_kPa;Inj_ms;IGN_deg;O2_V;Speed_kmh;STFT_pct;LTFT_pct;Fuel_Lh\n")
            }
            "📝 Запись лога начата: ${logFile?.name}"
        } catch (e: Exception) {
            "❌ Ошибка создания CSV: ${e.message}"
        }
    }

    fun appendCsvRow(frame: TelemetryFrame) {
        val file = logFile ?: return
        try {
            val ts = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
            val lph = calcFuelLph(frame.rpm, frame.injMs)
            FileWriter(file, true).use { fw ->
                fw.append(String.format(Locale.US, "%s;%d;%d;%d;%.1f;%.1f;%d;%.2f;%.1f;%.3f;%d;%.1f;%.1f;%.2f\n",
                    ts, frame.rpm, frame.coolantTemp, frame.intakeTemp, frame.voltage,
                    frame.tps, frame.mapKpa, frame.injMs, frame.ignDeg, frame.o2Volts,
                    frame.speedKmh, frame.stft, frame.ltft, lph))
            }
        } catch (_: Exception) {}
    }

    fun stopCsvLog(): String {
        val name = logFile?.name ?: return "Лог не был запущен."
        logFile = null
        return "💾 Лог сохранён в Загрузки: $name"
    }

    private fun beepAlarm() {
        try {
            val tg = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            tg.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 400)
        } catch (_: Exception) {}
    }
}
