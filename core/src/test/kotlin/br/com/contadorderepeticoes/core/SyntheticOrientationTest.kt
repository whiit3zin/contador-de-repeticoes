package br.com.contadorderepeticoes.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Geometric input generated in software for unit tests only. */
class SyntheticOrientationTest {
    private val start = Vec3(1.0, 0.0, 0.0)
    private val end = Vec3(0.0, 1.0, 0.0)
    private val gravity = 9.80665

    @Test
    fun projectsEndpointsAndRejectsOffPlanePose() {
        val calibration = checkNotNull(Calibration.create(start, end, 15.0))
        assertEquals(0.0, calibration.read(start).progress, 1e-9)
        assertEquals(1.0, calibration.read(end).progress, 1e-9)
        assertEquals(0.5, calibration.read(orientation(0.5)).progress, 1e-9)
        assertFalse(calibration.read(checkNotNull(Vec3(1.0, 1.0, 1.0).unit())).onPath)
        assertNull(Calibration.create(start, start))
        assertNull(Calibration.create(start, start * -1.0))
    }

    @Test
    fun fusesSensorsForQuarterTurn() {
        val filter = GravityFilter()
        val noRotation = Vec3(0.0, 0.0, 0.0)
        val rotation = Vec3(0.0, 0.0, -PI / 2)
        filter.update(ImuSample(0, start * gravity, noRotation))
        var estimate = start
        for (i in 1..50) {
            estimate = checkNotNull(filter.update(ImuSample(i * 20_000_000L, orientation(i / 50.0) * gravity, rotation)))
        }
        assertTrue(estimate.dot(end) > 0.999)
    }

    @Test
    fun ignoresLargeLinearAccelerationAndReinitializesAfterGap() {
        val filter = GravityFilter()
        val stopped = Vec3(0.0, 0.0, 0.0)
        filter.update(ImuSample(0, start * gravity, stopped))
        val jolt = filter.update(ImuSample(20_000_000, end * 20.0, stopped))
        assertEquals(1.0, checkNotNull(jolt).dot(start), 1e-9)
        val restarted = checkNotNull(filter.update(ImuSample(500_000_000, end * gravity, stopped)))
        assertEquals(1.0, restarted.dot(end), 1e-9)
    }

    @Test
    fun requiresBothMidpointsForLearnedCalibration() {
        fun learn(sampleMidpoints: Boolean): MotionCalibration.Update {
            val motion = MotionCalibration(checkNotNull(Calibration.create(start, end)), Timing())
            var now = 0L
            fun sample(progress: Double): MotionCalibration.Update {
                val result = motion.update(now, orientation(progress))
                now += 20
                return result
            }
            repeat(12) { sample(0.0) }
            if (sampleMidpoints) repeat(6) { sample(0.5) }
            repeat(22) { sample(1.0) }
            if (sampleMidpoints) repeat(6) { sample(0.5) }
            repeat(5) { sample(0.0) }
            return sample(0.0)
        }

        assertNotNull(learn(true).result)
        assertTrue(learn(false).retry)
    }

    private fun orientation(progress: Double): Vec3 {
        val angle = progress * PI / 2
        return Vec3(cos(angle), sin(angle), 0.0)
    }
}
