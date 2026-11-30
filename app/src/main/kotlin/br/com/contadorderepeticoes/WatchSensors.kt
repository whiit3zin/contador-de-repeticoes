package br.com.contadorderepeticoes

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import br.com.contadorderepeticoes.core.MotionSample
import br.com.contadorderepeticoes.core.Quaternion
import br.com.contadorderepeticoes.core.Vec3

interface MotionSensorSource {
    fun start(frequencyHz: Int, onSample: (MotionSample) -> Unit): Set<Int>
    fun stop()
}

// Reserved transport. A future implementation must align the external clock to elapsedRealtimeNanos.
class ExternalBleSensorSource : MotionSensorSource {
    override fun start(frequencyHz: Int, onSample: (MotionSample) -> Unit) = emptySet<Int>()
    override fun stop() = Unit
}

class WatchSensorSource(context: Context) : MotionSensorSource, SensorEventListener {
    private data class Reading<T>(val time: Long, val value: T)
    private val manager = context.getSystemService(SensorManager::class.java)
    private val active = mutableSetOf<Int>()
    private val vectors = mutableMapOf<Int, Reading<Vec3>>()
    private var rotation: Reading<Quaternion>? = null
    private var callback: ((MotionSample) -> Unit)? = null
    private var clockSensor: Int? = null
    private var lastTime = Long.MIN_VALUE
    private var startedAt = 0L
    private var stepNs = 20_000_000L

    override fun start(frequencyHz: Int, onSample: (MotionSample) -> Unit): Set<Int> {
        stop()
        val service = manager ?: return emptySet()
        val delayUs = 1_000_000 / frequencyHz.coerceIn(50, 100)
        stepNs = delayUs * 1_000L
        val requested = listOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_LINEAR_ACCELERATION,
            Sensor.TYPE_GYROSCOPE, Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GRAVITY)
        for (type in requested) {
            val sensor = service.getDefaultSensor(type) ?: continue
            if (service.registerListener(this, sensor, delayUs)) active.add(type)
        }
        clockSensor = requested.firstOrNull { it in active }
        startedAt = SystemClock.elapsedRealtimeNanos()
        callback = onSample
        return active.toSet()
    }

    override fun stop() {
        manager?.unregisterListener(this)
        active.clear()
        vectors.clear()
        rotation = null
        callback = null
        clockSensor = null
        lastTime = Long.MIN_VALUE
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        val type = event.sensor.type
        val time = event.timestamp
        if (type !in active || time < startedAt || event.values.size < 3) return
        if (type == Sensor.TYPE_ROTATION_VECTOR) {
            val q = FloatArray(4)
            SensorManager.getQuaternionFromVector(q, event.values)
            if (q.all { it.isFinite() }) {
                rotation = Reading(time, Quaternion(q[0].toDouble(), q[1].toDouble(), q[2].toDouble(), q[3].toDouble()))
            }
        } else {
            val v = Vec3(event.values[0].toDouble(), event.values[1].toDouble(), event.values[2].toDouble())
            if (v.norm.isFinite()) vectors[type] = Reading(time, v)
        }
        if (type != clockSensor || time <= lastTime || (lastTime != Long.MIN_VALUE && time - lastTime < stepNs * 8 / 10)) return
        lastTime = time
        fun <T> fresh(reading: Reading<T>?) = reading?.takeIf { it.time <= time && time - it.time <= 80_000_000L }?.value
        callback?.invoke(MotionSample(time,
            fresh(vectors[Sensor.TYPE_ACCELEROMETER]), fresh(vectors[Sensor.TYPE_GYROSCOPE]),
            fresh(vectors[Sensor.TYPE_LINEAR_ACCELERATION]), fresh(vectors[Sensor.TYPE_GRAVITY]), fresh(rotation)))
    }
}
