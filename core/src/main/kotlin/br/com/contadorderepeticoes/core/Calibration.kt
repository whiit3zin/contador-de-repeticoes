package br.com.contadorderepeticoes.core

import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.max

data class MotionReading(val progress: Double, val offPlaneDegrees: Double, val onPath: Boolean)

class Calibration private constructor(
    val straight: Vec3,
    val bent: Vec3,
    val toleranceDegrees: Double,
    private val normal: Vec3,
    private val tangent: Vec3,
    private val span: Double,
) {
    fun read(gravity: Vec3): MotionReading {
        val angle = atan2(gravity.dot(tangent), gravity.dot(straight))
        val progress = angle / span
        val deviation = degrees(asin(abs(gravity.dot(normal)).coerceAtMost(1.0)))
        return MotionReading(
            progress,
            deviation,
            deviation <= toleranceDegrees && progress in -0.30..1.30,
        )
    }

    companion object {
        fun create(straight: Vec3, bent: Vec3, toleranceDegrees: Double = 45.0): Calibration? {
            val start = straight.unit() ?: return null
            val end = bent.unit() ?: return null
            val angle = acos(start.dot(end).coerceIn(-1.0, 1.0))
            if (degrees(angle) !in 30.0..155.0 || toleranceDegrees !in 15.0..45.0) return null
            val normal = start.cross(end).unit() ?: return null
            return Calibration(start, end, toleranceDegrees, normal, normal.cross(start), angle)
        }
    }
}

class PoseCapture {
    private var startMs: Long? = null
    private var first: Vec3? = null
    private var sum = Vec3(0.0, 0.0, 0.0)
    private var previousMs: Long? = null

    fun update(sample: ImuSample, gravity: Vec3): Vec3? {
        val previous = previousMs
        previousMs = sample.timeMs
        val pose = first
        val stationary = sample.nearGravity && sample.angularVelocity.norm < 0.35
        if (!stationary || (pose != null && pose.dot(gravity) < 0.993) ||
            (previous != null && sample.timeMs - previous > RepetitionCounter.MAX_SAMPLE_GAP_MS)
        ) {
            startMs = null
            first = null
            sum = Vec3(0.0, 0.0, 0.0)
            return null
        }
        val since = startMs ?: sample.timeMs.also {
            startMs = it
            first = gravity
        }
        sum += gravity
        return if (sample.timeMs - since >= 450) sum.unit() else null
    }
}

class MotionCalibration(private val draft: Calibration, timing: Timing) {
    private val counter = RepetitionCounter(timing, target = 1)
    private var worstDeviation = 0.0
    private var upMidpoint = false
    private var downMidpoint = false

    data class Update(val reading: MotionReading, val stage: Stage, val result: Calibration?, val retry: Boolean)

    fun update(timeMs: Long, gravity: Vec3): Update {
        val before = counter.stage
        val reading = draft.read(gravity)
        if (before == Stage.WAIT_BEND || before == Stage.WAIT_RETURN) {
            worstDeviation = max(worstDeviation, reading.offPlaneDegrees)
            if (reading.progress in 0.35..0.65) {
                if (before == Stage.WAIT_BEND) upMidpoint = true else downMidpoint = true
            }
        }
        val event = counter.update(timeMs, reading.progress, reading.onPath)
        val finished = event is CountEvent.Accepted
        val result = if (finished && upMidpoint && downMidpoint) {
            Calibration.create(draft.straight, draft.bent, (worstDeviation + 10).coerceIn(15.0, 45.0))
        } else null
        val retry = event is CountEvent.Rejected || (finished && result == null)
        return Update(reading, counter.stage, result, retry)
    }
}
