package br.com.contadorderepeticoes.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(v: Vec3) = Vec3(x + v.x, y + v.y, z + v.z)
    operator fun minus(v: Vec3) = Vec3(x - v.x, y - v.y, z - v.z)
    operator fun times(k: Double) = Vec3(x * k, y * k, z * k)
    operator fun div(k: Double) = this * (1.0 / k)
    fun dot(v: Vec3) = x * v.x + y * v.y + z * v.z
    fun cross(v: Vec3) = Vec3(y * v.z - z * v.y, z * v.x - x * v.z, x * v.y - y * v.x)
    val norm get() = sqrt(dot(this))
    fun unit(): Vec3? = norm.takeIf { it.isFinite() && it > 1e-6 }?.let { this / it }
}

data class ImuSample(val timestampNs: Long, val acceleration: Vec3, val angularVelocity: Vec3) {
    val timeMs get() = timestampNs / 1_000_000
    val nearGravity get() = abs(acceleration.norm - 9.80665) < 1.4
}

class GravityFilter {
    private var gravity: Vec3? = null
    private var lastTimestampNs: Long? = null

    fun reset() {
        gravity = null
        lastTimestampNs = null
    }

    fun update(sample: ImuSample): Vec3? {
        val measured = sample.acceleration.unit()
        val previous = gravity
        val elapsed = lastTimestampNs?.let { sample.timestampNs - it }
        if (elapsed != null && elapsed <= 0) return null
        lastTimestampNs = sample.timestampNs
        if (elapsed == null || elapsed > 250_000_000 || previous == null) {
            gravity = measured.takeIf { sample.nearGravity }
            return gravity
        }

        val dt = elapsed / 1e9
        // The gravity direction in watch coordinates rotates opposite to the watch.
        val omega = sample.angularVelocity
        val derivative = previous.cross(omega)
        val midpoint = previous + derivative * (dt / 2)
        val predicted = (previous + midpoint.cross(omega) * dt).unit() ?: return null
        val weight = if (measured != null && sample.nearGravity) 1 - exp(-dt / 0.55) else 0.0
        gravity = (predicted * (1 - weight) + (measured ?: predicted) * weight).unit()
        return gravity
    }
}

internal fun degrees(value: Double) = value * 180 / PI
