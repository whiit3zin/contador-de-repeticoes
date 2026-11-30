package br.com.contadorderepeticoes

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import br.com.contadorderepeticoes.core.Calibration
import br.com.contadorderepeticoes.core.CountEvent
import br.com.contadorderepeticoes.core.GravityFilter
import br.com.contadorderepeticoes.core.ImuSample
import br.com.contadorderepeticoes.core.MotionCalibration
import br.com.contadorderepeticoes.core.MotionReading
import br.com.contadorderepeticoes.core.PoseCapture
import br.com.contadorderepeticoes.core.Rejection
import br.com.contadorderepeticoes.core.RepetitionCounter
import br.com.contadorderepeticoes.core.Stage
import br.com.contadorderepeticoes.core.Timing
import br.com.contadorderepeticoes.core.Vec3
import java.util.Locale

const val TARGET = 12
const val LOG_TAG = "RepCounter"

enum class Screen(val usesSensors: Boolean = false) {
    HOME, STRAIGHT(true), BENT(true), MOTION(true), TRAINING(true), DONE, DIAGNOSTIC(true), SETTINGS
}

data class Telemetry(val sample: ImuSample, val motion: MotionReading?, val stage: Stage?)

class Session(
    private val settings: LocalSettings,
    private val onCaptureChanged: () -> Unit,
    private val onCompletion: () -> Unit,
) {
    var screen by mutableStateOf(Screen.HOME)
        private set
    var timing by mutableStateOf(settings.loadTiming())
        private set
    var calibration by mutableStateOf(settings.loadCalibration())
        private set
    var count by mutableStateOf(0)
        private set
    var telemetry by mutableStateOf<Telemetry?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var capturingPose by mutableStateOf(false)
        private set
    var learningMotion by mutableStateOf(false)
        private set
    var showDiagnostics by mutableStateOf(false)
        private set

    private val filter = GravityFilter()
    private var straightPose: Vec3? = null
    private var draft: Calibration? = null
    private var poseCapture: PoseCapture? = null
    private var poseStartMs: Long? = null
    private var motionCalibration: MotionCalibration? = null
    private var motionStartMs: Long? = null
    private var counter: RepetitionCounter? = null
    private var lastUiMs = -1L
    private var lastDiagnosticMs = -1L

    fun home() = move(Screen.HOME)
    fun openSettings() = move(Screen.SETTINGS)
    fun beginCalibration() {
        straightPose = null
        draft = null
        move(Screen.STRAIGHT)
    }

    fun beginSet() {
        if (calibration == null) return
        count = 0
        counter = RepetitionCounter(timing, TARGET)
        move(Screen.TRAINING)
        Log.i(LOG_TAG, "Serie iniciada: meta=$TARGET")
    }

    fun openDiagnostics() = move(Screen.DIAGNOSTIC)
    fun toggleTrainingDiagnostics() { showDiagnostics = !showDiagnostics }

    fun setTiming(value: Timing) {
        timing = value
        settings.saveTiming(value)
    }

    fun capturePose() {
        if (capturingPose || error != null) return
        message = null
        poseCapture = PoseCapture()
        poseStartMs = null
        capturingPose = true
    }

    fun learnMotion() {
        if (learningMotion || error != null) return
        val geometry = draft ?: return
        motionCalibration = MotionCalibration(geometry, timing)
        motionStartMs = null
        learningMotion = true
        message = null
    }

    fun sensorStatus(available: Boolean) {
        error = if (available) null else "Acelerômetro ou giroscópio indisponível."
        if (!available) Log.e(LOG_TAG, "Falha ao iniciar SensorManager")
    }

    fun pauseSensors() {
        filter.reset()
        poseCapture = null
        motionCalibration = null
        capturingPose = false
        learningMotion = false
        counter?.resetMotion()
        telemetry = null
        lastUiMs = -1
        lastDiagnosticMs = -1
        if (screen == Screen.TRAINING) message = "Estenda o braço para retomar."
    }

    fun receive(sample: ImuSample) {
        if (!screen.usesSensors) return
        val gravity = filter.update(sample)
        val geometry = if (screen == Screen.MOTION) draft else calibration
        val reading = gravity?.let { geometry?.read(it) }
        when (screen) {
            Screen.STRAIGHT, Screen.BENT -> updatePose(sample, gravity)
            Screen.MOTION -> if (gravity != null) updateCalibration(sample.timeMs, gravity)
            Screen.TRAINING -> if (reading != null) updateCount(sample.timeMs, reading)
            else -> Unit
        }
        if (!screen.usesSensors) return
        val stage = if (screen == Screen.TRAINING) counter?.stage else null
        if (sample.timeMs - lastUiMs >= 100 || lastUiMs < 0) {
            telemetry = Telemetry(sample, reading, stage)
            lastUiMs = sample.timeMs
        }
        if ((screen == Screen.DIAGNOSTIC || showDiagnostics) &&
            (sample.timeMs - lastDiagnosticMs >= 500 || lastDiagnosticMs < 0)
        ) {
            lastDiagnosticMs = sample.timeMs
            Log.d(LOG_TAG, "acc_m_s2=${sample.acceleration.csv()} gyro_rad_s=${sample.angularVelocity.csv()} " +
                "progress=${reading?.progress} stage=${stage ?: "IDLE"}")
        }
    }

    private fun updatePose(sample: ImuSample, gravity: Vec3?) {
        val capture = poseCapture ?: return
        val start = poseStartMs ?: sample.timeMs.also { poseStartMs = it }
        if (sample.timeMs - start > 6_000) {
            capturingPose = false
            poseCapture = null
            message = "Mantenha o pulso parado e tente de novo."
            return
        }
        val pose = gravity?.let { capture.update(sample, it) } ?: return
        if (screen == Screen.STRAIGHT) {
            straightPose = pose
            move(Screen.BENT)
        } else {
            draft = straightPose?.let { Calibration.create(it, pose) }
            if (draft == null) {
                capturingPose = false
                poseCapture = null
                message = "Diferença de ângulo insuficiente ou excessiva. Ajuste a posição."
                return
            }
            move(Screen.MOTION)
        }
    }

    private fun updateCalibration(nowMs: Long, gravity: Vec3) {
        val learner = motionCalibration ?: return
        val start = motionStartMs ?: nowMs.also { motionStartMs = it }
        val update = learner.update(nowMs, gravity)
        val result = update.result
        if (result != null) {
            calibration = result
            settings.saveCalibration(result)
            Log.i(LOG_TAG, "Calibracao salva; tolerancia angular=${result.toleranceDegrees}")
            home()
            message = "Calibração concluída."
        } else if (update.retry || nowMs - start > timing.maxDurationMs + 12_000) {
            learningMotion = false
            motionCalibration = null
            message = "Volte ao início e refaça a subida e a descida."
        } else {
            message = stageHint(update.stage)
        }
    }

    private fun updateCount(nowMs: Long, reading: MotionReading) {
        val running = counter ?: return
        val before = running.stage
        when (val event = running.update(nowMs, reading.progress, reading.onPath)) {
            is CountEvent.Accepted -> {
                count = event.count
                message = null
                Log.i(LOG_TAG, "Repeticao valida: $count/$TARGET")
                if (event.completed) {
                    Log.i(LOG_TAG, "Serie concluida")
                    move(Screen.DONE)
                    onCompletion()
                }
            }
            is CountEvent.Rejected -> {
                message = when (event.reason) {
                    Rejection.INCOMPLETE -> "Flexão incompleta"
                    Rejection.TOO_FAST -> "Movimento rápido demais"
                    Rejection.TOO_SLOW -> "Movimento demorado"
                    Rejection.TOO_CLOSE -> "Aguarde entre repetições"
                    Rejection.OFF_PATH -> "Fora da trajetória calibrada"
                }
                Log.i(LOG_TAG, "Repeticao rejeitada: ${event.reason}")
            }
            null -> if (before != running.stage && running.stage != Stage.WAIT_RESET) message = null
        }
    }

    private fun move(next: Screen) {
        screen = next
        message = null
        error = null
        poseCapture = null
        motionCalibration = null
        capturingPose = false
        learningMotion = false
        showDiagnostics = false
        telemetry = null
        onCaptureChanged()
    }

    private fun Vec3.csv(): String = String.format(Locale.ROOT, "%.2f,%.2f,%.2f", x, y, z)
}

fun stageHint(stage: Stage?) = when (stage) {
    Stage.WAIT_BEND -> "Flexione o braço"
    Stage.WAIT_RETURN -> "Retorne devagar"
    else -> "Estenda e faça uma pausa"
}
