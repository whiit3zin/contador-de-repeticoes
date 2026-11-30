package br.com.contadorderepeticoes.core

data class Timing(
    val stableStraightMs: Long = 100,
    val stableBentMs: Long = 100,
    val minDurationMs: Long = 350,
    val maxDurationMs: Long = 8_000,
    val minIntervalMs: Long = 1_000,
) {
    init {
        require(stableStraightMs > 0 && stableBentMs > 0)
        require(minDurationMs > 0 && maxDurationMs >= minDurationMs && minIntervalMs >= 0)
    }
}

enum class Stage { WAIT_STRAIGHT, WAIT_BEND, WAIT_RETURN, WAIT_RESET }
enum class Rejection { INCOMPLETE, TOO_FAST, TOO_SLOW, TOO_CLOSE, OFF_PATH }

sealed interface CountEvent {
    data class Accepted(val count: Int, val completed: Boolean) : CountEvent
    data class Rejected(val reason: Rejection) : CountEvent
}

class RepetitionCounter(private val timing: Timing = Timing(), private val target: Int = 12) {
    init { require(target > 0) }

    var stage = Stage.WAIT_STRAIGHT
        private set
    var count = 0
        private set
    val completed get() = count == target
    private var lastSampleMs: Long? = null
    private var lastValidMs: Long? = null
    private var stableSince: Long? = null
    private var bendFirstMs = 0L
    private var leftStraight = false
    private var checkingStraight = false

    // A pause discards only the in-flight motion and preserves the set.
    fun resetMotion() {
        lastSampleMs = null
        enter(Stage.WAIT_STRAIGHT)
    }

    fun update(nowMs: Long, progress: Double, onPath: Boolean = true): CountEvent? {
        val previous = lastSampleMs
        if (completed || (previous != null && nowMs <= previous)) return null
        if (previous != null && nowMs - previous > MAX_SAMPLE_GAP_MS) resetMotion()
        lastSampleMs = nowMs

        if (!onPath || !progress.isFinite()) {
            val moving = stage == Stage.WAIT_RETURN || (stage == Stage.WAIT_BEND && leftStraight)
            enter(Stage.WAIT_RESET)
            return if (moving) CountEvent.Rejected(Rejection.OFF_PATH) else null
        }

        val straight = progress <= 0.20
        val bent = progress >= 0.80
        when (stage) {
            Stage.WAIT_STRAIGHT, Stage.WAIT_RESET -> {
                if (stableFor(straight, nowMs, timing.stableStraightMs)) enter(Stage.WAIT_BEND)
            }
            Stage.WAIT_BEND -> {
                if (progress >= 0.35) leftStraight = true
                val returningEarly = leftStraight && straight
                if (returningEarly != checkingStraight) {
                    stableSince = null
                    checkingStraight = returningEarly
                }
                if (returningEarly) {
                    if (stableFor(true, nowMs, timing.stableStraightMs)) {
                        enter(Stage.WAIT_RESET)
                        return CountEvent.Rejected(Rejection.INCOMPLETE)
                    }
                    return null
                }
                if (stableFor(bent, nowMs, timing.stableBentMs)) {
                    bendFirstMs = checkNotNull(stableSince)
                    enter(Stage.WAIT_RETURN)
                }
            }
            Stage.WAIT_RETURN -> {
                if (nowMs - bendFirstMs > timing.maxDurationMs) {
                    return reject(Rejection.TOO_SLOW)
                }
                if (stableFor(straight, nowMs, timing.stableStraightMs)) {
                    val duration = checkNotNull(stableSince) - bendFirstMs
                    val lastValid = lastValidMs
                    if (duration < timing.minDurationMs) return reject(Rejection.TOO_FAST)
                    if (lastValid != null && nowMs - lastValid < timing.minIntervalMs) {
                        return reject(Rejection.TOO_CLOSE)
                    }
                    count++
                    lastValidMs = nowMs
                    enter(Stage.WAIT_RESET)
                    return CountEvent.Accepted(count, completed)
                }
            }
        }
        return null
    }

    private fun stableFor(condition: Boolean, nowMs: Long, minimumMs: Long): Boolean {
        if (!condition) {
            stableSince = null
            return false
        }
        val since = stableSince ?: nowMs.also { stableSince = it }
        return nowMs - since >= minimumMs
    }

    private fun enter(next: Stage) {
        stage = next
        stableSince = null
        leftStraight = false
        checkingStraight = false
    }

    private fun reject(reason: Rejection): CountEvent {
        enter(Stage.WAIT_RESET)
        return CountEvent.Rejected(reason)
    }

    companion object {
        const val MAX_SAMPLE_GAP_MS = 250L
    }
}
