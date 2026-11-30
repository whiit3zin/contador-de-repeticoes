package br.com.contadorderepeticoes

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import br.com.contadorderepeticoes.core.ImuSample
import br.com.contadorderepeticoes.core.Vec3
import kotlin.math.abs

class WatchSensors(context: Context, private val onSample: (ImuSample) -> Unit) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val accelerometer = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = manager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private var latestAcceleration: Vec3? = null
    private var accelerationTime = 0L

    fun start(): Boolean {
        val service = manager ?: return false
        val accel = accelerometer ?: return false
        val gyro = gyroscope ?: return false
        if (service.registerListener(this, accel, 20_000) &&
            service.registerListener(this, gyro, 20_000)
        ) return true
        stop()
        return false
    }

    fun stop() {
        manager?.unregisterListener(this)
        latestAcceleration = null
        accelerationTime = 0L
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        val vector = Vec3(event.values[0].toDouble(), event.values[1].toDouble(), event.values[2].toDouble())
        if (!vector.norm.isFinite()) return
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                latestAcceleration = vector
                accelerationTime = event.timestamp
            }
            Sensor.TYPE_GYROSCOPE -> {
                val acceleration = latestAcceleration ?: return
                if (abs(event.timestamp - accelerationTime) > 60_000_000) return
                onSample(ImuSample(event.timestamp, acceleration, vector))
            }
        }
    }
}
