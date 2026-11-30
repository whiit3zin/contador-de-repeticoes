package br.com.contadorderepeticoes.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

enum class Channel {
    VERTICAL, GYRO;
    fun read(frame: MotionFrame) = if (this == VERTICAL) frame.filteredVertical else frame.filteredGyro
    val minimumSignal get() = if (this == VERTICAL) 0.12 else 0.035
}

data class SignalProfile(
    val channel: Channel,
    val baseline: Double,
    val noise: Double,
    val amplitude: Double,
    val periodMs: Long,
    val polarity: Int,
    val template: List<Double>,
) {
    init {
        require(baseline.isFinite() && noise.isFinite() && noise > 0 && amplitude.isFinite() && amplitude > noise)
        require(periodMs in 450..10_000 && (polarity == 1 || polarity == -1))
        require(template.size == TEMPLATE_SIZE && template.all { it.isFinite() })
    }
}

internal const val TEMPLATE_SIZE = 32
private data class Point(val timeMs: Long, val value: Double)
private data class Cycle(val periodMs: Long, val peak: Double, val polarity: Int, val shape: List<Double>)

class SignalCalibration(private val pattern: Boolean) {
    private val rest = channelBuffers()
    private val current = channelBuffers()
    private val segments = mutableListOf<Map<Channel, List<Point>>>()
    private var restStart: Long? = null
    private var lastTimestamp: Long? = null
    private var lastMark: Long? = null
    var resting = true
        private set
    var failed = false
        private set
    val marked get() = segments.size

    fun update(frame: MotionFrame) {
        if (failed || marked >= 3) return
        val last = lastTimestamp
        if (last != null && frame.timeMs - last > RepetitionCounter.MAX_SAMPLE_GAP_MS) {
            failed = true
            return
        }
        lastTimestamp = frame.timeMs
        val start = restStart ?: frame.timeMs.also { restStart = it }
        if (resting && frame.timeMs - start >= 2_500) resting = false
        if (!resting && lastMark?.let { frame.timeMs - it < 200 } == true) return
        val buffer = if (resting) rest else current
        for ((channel, list) in buffer) {
            channel.read(frame)?.let { list.add(Point(frame.timeMs, it)) }
        }
        if (buffer.values.any { it.size > 1_500 }) failed = true
    }

    fun mark(): Boolean {
        val now = lastTimestamp ?: return false
        if (resting || failed || marked >= 3) return false
        val segment = current.mapValues { (_, points) -> points.filter { it.timeMs <= now - 120 } }
        if (segment.values.none { it.size >= 15 }) return false
        segments.add(segment)
        lastMark = now
        current.values.forEach { it.clear() }
        return true
    }

    fun result(): SignalProfile? {
        if (marked != 3 || failed) return null
        return rest.keys.mapNotNull(::learn).maxByOrNull { it.amplitude / it.noise }
    }

    private fun learn(channel: Channel): SignalProfile? {
        val quiet = rest.getValue(channel)
        if (quiet.size < 80) return null
        val baseline = quiet.map { it.value }.median()
        val noise = max(channel.minimumSignal / 3, quiet.map { abs(it.value - baseline) }.median() * 1.4826)
        val cycles = segments.map { segment ->
            val centered = segment[channel].orEmpty().map { it.copy(value = it.value - baseline) }
            val peak = centered.maxOfOrNull { abs(it.value) } ?: return null
            val gate = max(noise * 3.5, peak * 0.19)
            if (peak < max(channel.minimumSignal, noise * 5)) return null
            val first = centered.indexOfFirst { abs(it.value) >= gate }
            val last = centered.indexOfLast { abs(it.value) >= gate * 0.72 }
            if (first < 0 || last <= first) return null
            val stop = centered[last].timeMs + QUIET_MS
            val trimmed = centered.drop(first).takeWhile { it.timeMs <= stop }
            val period = trimmed.last().timeMs - trimmed.first().timeMs
            val polarity = if (trimmed.first().value > 0) 1 else -1
            if (period !in 450..10_000 || (!pattern && trimmed.none { it.value * polarity < -gate * 0.75 })) return null
            Cycle(period, peak, polarity, resample(trimmed).map { it / peak })
        }
        val period = cycles.map { it.periodMs.toDouble() }.median().toLong()
        if (cycles.any { it.polarity != cycles.first().polarity || it.periodMs.toDouble() !in (period * 0.60)..(period * 1.60) }) return null
        val template = List(TEMPLATE_SIZE) { index -> cycles.map { it.shape[index] }.average() }
        if (cycles.any { correlation(template, it.shape) < if (pattern) 0.72 else 0.60 }) return null
        return SignalProfile(channel, baseline, noise, cycles.map { it.peak }.median(), period, cycles.first().polarity, template)
    }

    private fun channelBuffers(): Map<Channel, MutableList<Point>> =
        (if (pattern) Channel.entries else listOf(Channel.VERTICAL)).associateWith { mutableListOf() }
}

class LinearDetector(profile: SignalProfile, timing: Timing) : RepDetector by TemplateCycleDetector(profile, timing, false)
class PatternDetector(profile: SignalProfile, timing: Timing) : RepDetector by TemplateCycleDetector(profile, timing, true)

private class TemplateCycleDetector(
    private val profile: SignalProfile,
    private val timing: Timing,
    private val pattern: Boolean,
) : RepDetector {
    private val candidate = mutableListOf<Point>()
    private var baseline = profile.baseline
    private var noise = profile.noise
    private var peak = 0.0
    private var opposite = false
    private var quietSince: Long? = null
    private var armed = false
    private var lastSample: Long? = null
    private var lastAccepted: Long? = null
    private var previousShape: List<Double>? = null

    override fun resetMotion() {
        clearCandidate()
        armed = false
        lastSample = null
        previousShape = null
    }

    override fun update(frame: MotionFrame): Detection {
        val now = frame.timeMs
        val before = lastSample
        if (before != null && now <= before) return Detection("AMOSTRA_REPETIDA")
        if (before != null && now - before > RepetitionCounter.MAX_SAMPLE_GAP_MS) resetMotion()
        lastSample = now
        val signal = profile.channel.read(frame) ?: run {
            resetMotion()
            return Detection("SEM_SINAL")
        }
        val centered = signal - baseline
        val amplitude = abs(centered)
        val gate = max(profile.amplitude * 0.19, noise * 3.5)
        val exit = gate * 0.70
        if (candidate.isEmpty()) {
            if (amplitude < exit) {
                baseline += 0.012 * centered
                noise = (noise + 0.008 * (amplitude - noise))
                    .coerceIn(profile.noise * 0.7, profile.amplitude * 0.25)
                val start = quietSince ?: now.also { quietSince = it }
                if (now - start >= QUIET_MS) armed = true
            } else {
                quietSince = null
            }
            if (!armed || centered * profile.polarity < gate) return Detection("AGUARDA_SINAL")
            candidate.add(Point(now, centered))
            peak = amplitude
            quietSince = null
            return Detection("CICLO", progress = 0.0)
        }

        val elapsed = now - candidate.first().timeMs
        val maxDuration = minOf(timing.maxDurationMs, ceil(profile.periodMs * 1.55).toLong())
        val minDuration = maxOf(timing.minDurationMs, (profile.periodMs * 0.60).toLong())
        if (elapsed > maxDuration || candidate.size >= 1_500) {
            resetMotion()
            return Detection("CICLO_EXPIRADO")
        }
        candidate.add(Point(now, centered))
        peak = max(peak, amplitude)
        if (centered * profile.polarity < -exit) opposite = true
        if (amplitude < exit) {
            if (quietSince == null) quietSince = now
        } else quietSince = null
        val settled = quietSince?.let { now - it >= QUIET_MS } == true
        val progress = (elapsed.toDouble() / profile.periodMs).coerceIn(0.0, 1.0)
        if (!settled || elapsed < minDuration || (!pattern && !opposite)) {
            return Detection("CICLO", progress = progress)
        }

        val shape = resample(candidate).map { it / peak }
        val similarity = correlation(profile.template, shape)
        val periodicity = previousShape?.let { lagAutocorrelation(it + shape, TEMPLATE_SIZE) } ?: similarity
        val strength = (peak / profile.amplitude).coerceAtMost(1.0)
        val correlationScore = if (pattern) similarity * 0.8 + periodicity * 0.2 else similarity
        val confidence = (correlationScore * strength).coerceIn(0.0, 1.0)
        val minimumConfidence = if (pattern) 0.63 else 0.56
        if (confidence < minimumConfidence || peak > profile.amplitude * 3.5) {
            return Detection("CICLO_INCOMPATIVEL", confidence, progress = progress)
        }
        val previous = lastAccepted
        clearCandidate()
        armed = false
        if (previous != null && now - previous < timing.minIntervalMs) {
            return Detection("INTERVALO_CURTO", confidence)
        }
        previousShape = shape
        lastAccepted = now
        return Detection("REP_VALIDADA", confidence, accepted = true, progress = 1.0)
    }

    private fun clearCandidate() {
        candidate.clear()
        peak = 0.0
        quietSince = null
        opposite = false
    }
}

private const val QUIET_MS = 90L

private fun resample(points: List<Point>): List<Double> {
    var next = 1
    val start = points.first().timeMs
    val span = points.last().timeMs - start
    return List(TEMPLATE_SIZE) { i ->
        val time = start + i * span.toDouble() / (TEMPLATE_SIZE - 1)
        while (next < points.lastIndex && points[next].timeMs < time) next++
        val left = points[next - 1]
        val right = points[next]
        val amount = (time - left.timeMs) / (right.timeMs - left.timeMs).coerceAtLeast(1)
        left.value + (right.value - left.value) * amount
    }
}

private fun correlation(a: List<Double>, b: List<Double>): Double {
    val meanA = a.average()
    val meanB = b.average()
    var cross = 0.0
    var energyA = 0.0
    var energyB = 0.0
    for (i in a.indices) {
        val x = a[i] - meanA
        val y = b[i] - meanB
        cross += x * y
        energyA += x * x
        energyB += y * y
    }
    val scale = sqrt(energyA * energyB)
    return if (scale > 1e-9) (cross / scale).coerceIn(-1.0, 1.0) else 0.0
}

private fun lagAutocorrelation(values: List<Double>, lag: Int): Double =
    correlation(values.dropLast(lag), values.drop(lag))

private fun List<Double>.median(): Double {
    val ordered = sorted()
    return (ordered[(size - 1) / 2] + ordered[size / 2]) / 2
}
