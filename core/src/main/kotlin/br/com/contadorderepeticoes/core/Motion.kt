package br.com.contadorderepeticoes.core

import kotlin.math.exp

data class Quaternion(val w: Double, val x: Double, val y: Double, val z: Double) {
    // Third row of the device-to-world rotation matrix.
    fun up(): Vec3 = Vec3(2 * (x * z - w * y), 2 * (y * z + w * x), 1 - 2 * (x * x + y * y))
}

data class MotionSample(
    val timestampNs: Long,
    val acceleration: Vec3?,
    val gyro: Vec3?,
    val linear: Vec3? = null,
    val gravity: Vec3? = null,
    val rotation: Quaternion? = null,
) {
    val timeMs get() = timestampNs / 1_000_000
}

data class MotionFrame(
    val raw: MotionSample,
    val angularGravity: Vec3?,
    val filteredVertical: Double?,
    val filteredGyro: Double?,
    val vertical: Double?,
) {
    val timeMs get() = raw.timeMs
}

class MotionProcessor {
    private val orientation = GravityFilter()
    private var previous: Long? = null
    private var vertical: Double? = null
    private var gyro: Double? = null

    fun reset() {
        orientation.reset()
        previous = null
        vertical = null
        gyro = null
    }

    fun update(raw: MotionSample): MotionFrame {
        val elapsed = previous?.let { raw.timestampNs - it }
        if (elapsed != null && elapsed > 250_000_000L) reset()
        previous = raw.timestampNs
        val acceleration = raw.acceleration
        val angular = if (acceleration != null && raw.gyro != null) {
            orientation.update(ImuSample(raw.timestampNs, acceleration, raw.gyro))
        } else null

        val up = (raw.rotation?.up() ?: raw.gravity ?: angular)?.unit()
        val linear = raw.linear ?: if (acceleration != null && up != null) acceleration - up * 9.80665 else null
        val rawVertical = if (linear != null && up != null) linear.dot(up) else null
        val weight = 1 - exp(-(elapsed ?: 20_000_000L).coerceIn(1, 250_000_000L) / 65_000_000.0)
        vertical = smooth(vertical, rawVertical, weight)
        gyro = smooth(gyro, raw.gyro?.norm, weight)
        return MotionFrame(raw, angular, vertical, gyro, rawVertical)
    }

    private fun smooth(previous: Double?, value: Double?, weight: Double): Double? {
        if (value == null || !value.isFinite()) return null
        return previous?.let { it + weight * (value - it) } ?: value
    }
}

enum class Method { ANGULAR, LINEAR, ANGULAR_LINEAR, LINEAR_ANGULAR, PATTERN, MANUAL }

enum class Exercise(val title: String, val method: Method) {
    CURL("Rosca direta", Method.ANGULAR),
    HAMMER("Rosca martelo", Method.ANGULAR),
    LATERAL("Elevação lateral", Method.ANGULAR),
    OVERHEAD("Desenvolvimento", Method.ANGULAR_LINEAR),
    BENCH("Supino", Method.LINEAR_ANGULAR),
    SQUAT("Agachamento", Method.LINEAR),
    DEADLIFT("Levantamento terra", Method.LINEAR),
    PULL_UP("Barra fixa", Method.PATTERN),
    CRUNCH("Abdominal", Method.LINEAR_ANGULAR),
    PUSH_UP("Flexão de braço", Method.PATTERN),
    CALF("Panturrilha em pé", Method.LINEAR),
    LEG_PRESS("Leg press", Method.MANUAL),
    LEG_EXTENSION("Cadeira extensora", Method.MANUAL),
    LEG_CURL("Mesa flexora", Method.MANUAL);

    val angular get() = method in setOf(Method.ANGULAR, Method.ANGULAR_LINEAR, Method.LINEAR_ANGULAR)
    val signal get() = method in setOf(Method.LINEAR, Method.ANGULAR_LINEAR, Method.LINEAR_ANGULAR, Method.PATTERN)
    val experimental get() = this != CURL && method != Method.MANUAL
}

data class Detection(
    val state: String,
    val confidence: Double = 0.0,
    val accepted: Boolean = false,
    val progress: Double? = null,
    val stage: Stage? = null,
    val rejection: Rejection? = null,
)

interface RepDetector {
    fun update(frame: MotionFrame): Detection
    fun resetMotion()
}

class AngularDetector(private val calibration: Calibration, timing: Timing) : RepDetector {
    private val counter = RepetitionCounter(timing, target = Int.MAX_VALUE)

    override fun update(frame: MotionFrame): Detection {
        val gravity = frame.angularGravity ?: run {
            resetMotion()
            return Detection("SEM_ORIENTACAO", stage = counter.stage)
        }
        val reading = calibration.read(gravity)
        val result = counter.update(frame.timeMs, reading.progress, reading.onPath)
        val rejection = (result as? CountEvent.Rejected)?.reason
        return Detection(counter.stage.name, if (reading.onPath && rejection == null) 1.0 else 0.0,
            result is CountEvent.Accepted, reading.progress, counter.stage, rejection)
    }

    override fun resetMotion() = counter.resetMotion()
}

class ManualDetector : RepDetector {
    override fun update(frame: MotionFrame) = Detection("MANUAL")
    override fun resetMotion() = Unit
    fun press() = Detection("MANUAL", confidence = 1.0, accepted = true)
}

class CombinedDetector(
    private val primary: RepDetector,
    private val corroboration: RepDetector,
    private val windowMs: Long,
) : RepDetector {
    private var first: Pair<Long, Double>? = null
    private var second: Pair<Long, Double>? = null
    private var previous: Long? = null

    override fun update(frame: MotionFrame): Detection {
        val now = frame.timeMs
        previous?.let { if (now - it > RepetitionCounter.MAX_SAMPLE_GAP_MS) resetMotion() }
        previous = now
        val a = primary.update(frame)
        val b = corroboration.update(frame)
        if (a.accepted) first = now to a.confidence
        if (b.accepted) second = now to b.confidence
        val p = first?.takeIf { now - it.first <= windowMs }
        val c = second?.takeIf { now - it.first <= windowMs }
        val matched = p != null && c != null
        first = if (matched) null else p
        second = if (matched) null else c
        return Detection("${a.state}/${b.state}", if (p != null && c != null) minOf(p.second, c.second)
            else minOf(a.confidence, b.confidence), matched,
            a.progress ?: b.progress, a.stage ?: b.stage, a.rejection ?: b.rejection)
    }

    override fun resetMotion() {
        primary.resetMotion()
        corroboration.resetMotion()
        previous = null
        first = null
        second = null
    }
}
