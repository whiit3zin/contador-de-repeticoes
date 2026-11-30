package br.com.contadorderepeticoes

import android.content.Context
import br.com.contadorderepeticoes.core.Calibration
import br.com.contadorderepeticoes.core.Timing
import br.com.contadorderepeticoes.core.Vec3

class LocalSettings(context: Context) {
    private val prefs = context.getSharedPreferences("watch_settings", Context.MODE_PRIVATE)

    fun loadTiming(): Timing {
        val defaults = Timing()
        return Timing(
            prefs.getLong("straight_ms", defaults.stableStraightMs),
            prefs.getLong("bent_ms", defaults.stableBentMs),
            prefs.getLong("min_ms", defaults.minDurationMs),
            prefs.getLong("max_ms", defaults.maxDurationMs),
            prefs.getLong("interval_ms", defaults.minIntervalMs),
        )
    }

    fun saveTiming(timing: Timing) {
        prefs.edit()
            .putLong("straight_ms", timing.stableStraightMs)
            .putLong("bent_ms", timing.stableBentMs)
            .putLong("min_ms", timing.minDurationMs)
            .putLong("max_ms", timing.maxDurationMs)
            .putLong("interval_ms", timing.minIntervalMs)
            .apply()
    }

    fun loadCalibration(): Calibration? {
        val values = prefs.getString("calibration_v1", null)?.split(',') ?: return null
        if (values.size != 7) return null
        val data = values.map { it.toDoubleOrNull() ?: return null }
        return Calibration.create(Vec3(data[0], data[1], data[2]), Vec3(data[3], data[4], data[5]), data[6])
    }

    fun saveCalibration(cal: Calibration) {
        val (sx, sy, sz) = cal.straight
        val (bx, by, bz) = cal.bent
        prefs.edit().putString(
            "calibration_v1",
            listOf(sx, sy, sz, bx, by, bz, cal.toleranceDegrees).joinToString(","),
        ).apply()
    }
}
