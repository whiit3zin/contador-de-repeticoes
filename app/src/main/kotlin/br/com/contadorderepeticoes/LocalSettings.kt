package br.com.contadorderepeticoes

import android.content.Context
import br.com.contadorderepeticoes.core.Calibration
import br.com.contadorderepeticoes.core.Channel
import br.com.contadorderepeticoes.core.Exercise
import br.com.contadorderepeticoes.core.SignalProfile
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

    fun loadExercise() = Exercise.entries.find { it.name == prefs.getString("exercise", null) } ?: Exercise.CURL

    fun saveExercise(exercise: Exercise) {
        prefs.edit().putString("exercise", exercise.name).apply()
    }

    fun loadFrequency() = prefs.getInt("frequency_hz", 50).coerceIn(50, 100)

    fun saveFrequency(frequency: Int) {
        prefs.edit().putInt("frequency_hz", frequency).apply()
    }

    private fun angularKey(exercise: Exercise) =
        if (exercise == Exercise.CURL) "calibration_v1" else "angular_${exercise.name}_v1"

    fun loadCalibration(exercise: Exercise): Calibration? {
        val values = prefs.getString(angularKey(exercise), null)?.split(',') ?: return null
        if (values.size != 7) return null
        val data = values.map { it.toDoubleOrNull() ?: return null }
        return Calibration.create(Vec3(data[0], data[1], data[2]), Vec3(data[3], data[4], data[5]), data[6])
    }

    fun saveCalibration(exercise: Exercise, cal: Calibration) {
        prefs.edit().putString(angularKey(exercise), encodeCalibration(cal)).apply()
    }

    private fun encodeCalibration(cal: Calibration): String {
        val (sx, sy, sz) = cal.straight
        val (bx, by, bz) = cal.bent
        return listOf(sx, sy, sz, bx, by, bz, cal.toleranceDegrees).joinToString(",")
    }
    fun loadSignal(exercise: Exercise): SignalProfile? {
        val p = prefs.getString("signal_${exercise.name}_v1", null)?.split(',') ?: return null
        return runCatching {
            SignalProfile(Channel.valueOf(p[0]), p[1].toDouble(), p[2].toDouble(), p[3].toDouble(),
                p[4].toLong(), p[5].toInt(), p.drop(6).map(String::toDouble))
        }.getOrNull()
    }

    fun saveSignal(exercise: Exercise, profile: SignalProfile, angular: Calibration?) {
        val fields = listOf(profile.channel.name, profile.baseline, profile.noise, profile.amplitude,
            profile.periodMs, profile.polarity) + profile.template
        val editor = prefs.edit().putString("signal_${exercise.name}_v1", fields.joinToString(","))
        if (angular != null) editor.putString(angularKey(exercise), encodeCalibration(angular))
        editor.apply()
    }
}
