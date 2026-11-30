package br.com.contadorderepeticoes.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic normalized phases for unit tests only. No watch recordings. */
class SyntheticRepetitionCounterTest {
    private class Sequence(timing: Timing = Timing()) {
        val counter = RepetitionCounter(timing)
        val events = mutableListOf<CountEvent>()
        private var now = 0L

        fun hold(progress: Double, ms: Int, onPath: Boolean = true) {
            repeat(ms / 20) {
                counter.update(now, progress, onPath)?.let { events.add(it) }
                now += 20
            }
        }

        fun cycle(topMs: Int = 420) {
            hold(0.0, 240)
            hold(0.5, 120)
            hold(1.0, topMs)
            hold(0.5, 120)
            hold(0.0, 240)
        }

        fun gap(ms: Long) { now += ms }
    }

    @Test
    fun acceptsCompleteCycleAndRequiresReturn() {
        val s = Sequence()
        s.hold(0.0, 240)
        assertEquals(Stage.WAIT_BEND, s.counter.stage)
        s.hold(0.5, 120)
        s.hold(1.0, 420)
        assertEquals(Stage.WAIT_RETURN, s.counter.stage)
        assertEquals(0, s.counter.count)
        s.hold(0.5, 120)
        s.hold(0.0, 120)
        assertEquals(Stage.WAIT_RESET, s.counter.stage)
        assertEquals(listOf(CountEvent.Accepted(1, false)), s.events)
    }

    @Test
    fun rejectsPartialFlexionAndUnstablePeak() {
        val s = Sequence()
        s.hold(0.0, 240)
        s.hold(0.70, 400)
        s.hold(0.81, 60)
        s.hold(0.65, 200)
        s.hold(0.0, 240)
        assertEquals(listOf(CountEvent.Rejected(Rejection.INCOMPLETE)), s.events)
        assertEquals(0, s.counter.count)
    }

    @Test
    fun rejectsRepeatedTopSamplesAndDoesNotCountFromBentAtStartup() {
        val s = Sequence()
        s.hold(1.0, 500)
        s.hold(0.45, 100)
        s.hold(1.0, 500)
        s.hold(0.0, 240)
        assertTrue(s.events.isEmpty())
        s.cycle()
        s.hold(0.0, 3_000)
        assertEquals(listOf(CountEvent.Accepted(1, false)), s.events)
    }

    @Test
    fun rejectsRapidlyRepeatedCompleteCycles() {
        val s = Sequence(Timing(minIntervalMs = 1_500))
        s.cycle()
        s.cycle()
        assertEquals(listOf(CountEvent.Accepted(1, false), CountEvent.Rejected(Rejection.TOO_CLOSE)), s.events)
    }

    @Test
    fun rejectsFastAndSlowReturns() {
        val fast = Sequence()
        fast.cycle(topMs = 140)
        assertEquals(listOf(CountEvent.Rejected(Rejection.TOO_FAST)), fast.events)

        val slow = Sequence()
        slow.cycle(topMs = 8_100)
        assertEquals(listOf(CountEvent.Rejected(Rejection.TOO_SLOW)), slow.events)
        assertEquals(0, slow.counter.count)
    }

    @Test
    fun rejectsOffPathAndDiscardsInterruptedCycles() {
        val s = Sequence()
        s.hold(0.0, 240)
        s.hold(0.5, 120)
        s.hold(1.0, 420)
        s.hold(0.5, 100, onPath = false)
        s.hold(0.0, 240)
        s.hold(1.0, 420)
        s.gap(300)
        s.hold(0.0, 240)
        assertEquals(listOf(CountEvent.Rejected(Rejection.OFF_PATH)), s.events)
        assertEquals(0, s.counter.count)
    }

    @Test
    fun duplicateTimestampsDoNotAdvanceStability() {
        val counter = RepetitionCounter()
        repeat(20) { counter.update(0, 0.0) }
        assertEquals(Stage.WAIT_STRAIGHT, counter.stage)
        counter.update(100, 0.0)
        assertEquals(Stage.WAIT_BEND, counter.stage)
    }

    @Test
    fun pausesKeepCountAndRequireNewStraightPose() {
        val s = Sequence()
        s.cycle()
        s.hold(1.0, 420)
        s.counter.resetMotion()
        s.hold(0.0, 240)
        assertEquals(1, s.counter.count)
        assertEquals(Stage.WAIT_BEND, s.counter.stage)
    }

    @Test
    fun emitsCompletionOnceAtTwelve() {
        val s = Sequence()
        repeat(14) { s.cycle() }
        assertEquals(12, s.counter.count)
        assertEquals((1..12).map { CountEvent.Accepted(it, it == 12) }, s.events)
    }
}
