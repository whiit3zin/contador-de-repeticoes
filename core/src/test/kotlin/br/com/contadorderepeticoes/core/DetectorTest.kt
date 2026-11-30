package br.com.contadorderepeticoes.core

import kotlin.math.PI
import kotlin.math.absoluteValue
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectorTest {
    @Test
    fun linearAcceptsCompleteCyclesAtDifferentSpeeds() {
        val source = SyntheticSignal()
        val profile = source.calibrate(false)
        val detector = LinearDetector(profile, Timing())
        val detected = mutableListOf<Long>()
        val truth = mutableListOf<Long>()
        val onFrame: (MotionFrame) -> Unit = { if (detector.update(it).accepted) detected.add(it.timeMs) }
        for (duration in listOf(1_100, 1_400, 1_800)) {
            source.rest(350, onFrame)
            source.cycle(duration, onFrame)
            truth.add(source.timeMs)
            source.rest(350, onFrame)
        }
        val score = score(truth, detected, 400)
        assertEquals(0, score.absoluteError)
        assertEquals(0, score.missed)
        assertEquals(0, score.falsePositives)
        assertEquals(0, score.duplicates)
        assertTrue(score.latencyMs.all { it.absoluteValue <= 400 })
    }

    @Test
    fun linearRejectsPartialRepeatQuietAndSensorLoss() {
        val source = SyntheticSignal()
        val detector = LinearDetector(source.calibrate(false), Timing())
        val check: (MotionFrame) -> Unit = { assertFalse(detector.update(it).accepted) }
        source.rest(1_200, check)
        source.cycle(1_400, check, partial = true)
        source.rest(2_600, check)
        source.cycle(1_400, { check(it.copy(filteredVertical = null)) })
        source.rest(1_200, check)
    }

    @Test
    fun patternCountsRepeatableGyroMicroMovementsAcrossTwoCycles() {
        val source = SyntheticSignal(gyroOnly = true)
        val profile = source.calibrate(true)
        assertEquals(Channel.GYRO, profile.channel)
        val detector = PatternDetector(profile, Timing())
        var count = 0
        val collect: (MotionFrame) -> Unit = { if (detector.update(it).accepted) count++ }
        repeat(2) {
            source.rest(400, collect)
            source.cycle(1_400, collect)
            source.rest(350, collect)
        }
        assertEquals(2, count)
    }

    @Test
    fun calibrationRejectsIndistinguishableRestAndRepetitions() {
        val source = SyntheticSignal()
        val learner = SignalCalibration(false)
        source.rest(2_800, learner::update)
        repeat(3) {
            source.rest(1_500, learner::update)
            assertTrue(learner.mark())
        }
        assertNull(learner.result())
    }

    @Test
    fun hybridRequiresBothDetectorsAndDoesNotReuseEvidence() {
        fun detector(vararg events: Long) = object : RepDetector {
            override fun update(frame: MotionFrame) = Detection("TEST", 0.9, frame.timeMs in events)
            override fun resetMotion() = Unit
        }
        val hybrid = CombinedDetector(detector(100, 300, 680), detector(180, 220, 400), 120)
        val events = (0L..800L step 20L).filter { time ->
            hybrid.update(MotionFrame(MotionSample(time * 1_000_000, null, null), null, null, null, null)).accepted
        }
        assertEquals(listOf(180L, 300L), events)
    }

    @Test
    fun angularWrapperPreservesCurlCycleAndTiming() {
        val detector = AngularDetector(checkNotNull(Calibration.create(Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0))), Timing())
        var time = 0L
        var count = 0
        fun hold(x: Double, y: Double, duration: Int) {
            repeat(duration / 20) {
                val result = detector.update(MotionFrame(MotionSample(time * 1_000_000, null, null),
                    Vec3(x, y, 0.0), null, null, null))
                if (result.accepted) count++
                time += 20
            }
        }
        repeat(12) {
            hold(1.0, 0.0, 300)
            hold(0.0, 1.0, 500)
            hold(1.0, 0.0, 300)
        }
        assertEquals(12, count)
    }

    @Test
    fun gravityReferencedProjectionIsInvariantToWristPitch() {
        val processor = MotionProcessor()
        val diagonal = 0.7071067811865476
        val first = processor.update(MotionSample(1L, null, null, Vec3(0.0, 0.0, 2.0),
            rotation = Quaternion(1.0, 0.0, 0.0, 0.0)))
        val rotated = processor.update(MotionSample(20_000_001L, null, null, Vec3(-2.0, 0.0, 0.0),
            rotation = Quaternion(diagonal, 0.0, diagonal, 0.0)))
        assertEquals(2.0, checkNotNull(first.vertical), 1e-9)
        assertEquals(2.0, checkNotNull(rotated.vertical), 1e-9)
    }

    @Test
    fun manualDetectorOnlyAcceptsPresses() {
        val detector = ManualDetector()
        assertFalse(detector.update(MotionFrame(MotionSample(1, null, null), null, 2.0, 2.0, 2.0)).accepted)
        assertTrue(detector.press().accepted)
    }

    private class SyntheticSignal(private val gyroOnly: Boolean = false) {
        var timeMs = 0L
            private set

        fun calibrate(pattern: Boolean): SignalProfile {
            val learner = SignalCalibration(pattern)
            rest(2_800, learner::update)
            repeat(3) {
                rest(300, learner::update)
                cycle(1_400, learner::update)
                rest(330, learner::update)
                repeat(4) { emit(6.0, learner::update) } // Touching the watch must not define the template.
                check(learner.mark())
            }
            return checkNotNull(learner.result())
        }

        fun rest(duration: Int, use: (MotionFrame) -> Unit) {
            repeat(duration / 20) { emit(0.0, use) }
        }

        fun cycle(duration: Int, use: (MotionFrame) -> Unit, partial: Boolean = false) {
            val n = duration / 20
            repeat(n) { index ->
                val phase = index.toDouble() / n
                val wave = if (gyroOnly) sin(PI * phase) * 0.18 else sin(2 * PI * phase) * 1.3
                emit(if (partial && phase >= 0.5) 0.0 else wave, use)
            }
        }

        private fun emit(value: Double, use: (MotionFrame) -> Unit) {
            val sample = MotionSample(timeMs * 1_000_000L, null, null)
            use(MotionFrame(sample, null, if (gyroOnly) null else value, if (gyroOnly) value else 0.0, null))
            timeMs += 20
        }
    }
}

internal data class Score(val absoluteError: Int, val missed: Int, val falsePositives: Int,
    val duplicates: Int, val latencyMs: List<Long>)

internal fun score(truth: List<Long>, detected: List<Long>, windowMs: Long): Score {
    val remaining = detected.toMutableList()
    val latencies = mutableListOf<Long>()
    val matchedTruth = mutableListOf<Long>()
    for (rep in truth) {
        val index = remaining.indices.minByOrNull { (remaining[it] - rep).absoluteValue } ?: break
        if ((remaining[index] - rep).absoluteValue > windowMs) continue
        matchedTruth.add(rep)
        latencies.add(remaining.removeAt(index) - rep)
    }
    val duplicates = remaining.count { detection -> matchedTruth.any { (detection - it).absoluteValue <= windowMs } }
    return Score((truth.size - detected.size).absoluteValue, truth.size - latencies.size,
        remaining.size, duplicates, latencies)
}
