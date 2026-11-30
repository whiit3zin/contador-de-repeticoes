package br.com.contadorderepeticoes

import android.content.Context
import android.hardware.Sensor
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import br.com.contadorderepeticoes.core.AngularDetector
import br.com.contadorderepeticoes.core.Calibration
import br.com.contadorderepeticoes.core.CombinedDetector
import br.com.contadorderepeticoes.core.Detection
import br.com.contadorderepeticoes.core.Exercise
import br.com.contadorderepeticoes.core.ImuSample
import br.com.contadorderepeticoes.core.LinearDetector
import br.com.contadorderepeticoes.core.ManualDetector
import br.com.contadorderepeticoes.core.Method
import br.com.contadorderepeticoes.core.MotionCalibration
import br.com.contadorderepeticoes.core.MotionFrame
import br.com.contadorderepeticoes.core.MotionProcessor
import br.com.contadorderepeticoes.core.MotionSample
import br.com.contadorderepeticoes.core.PatternDetector
import br.com.contadorderepeticoes.core.PoseCapture
import br.com.contadorderepeticoes.core.Rejection
import br.com.contadorderepeticoes.core.RepDetector
import br.com.contadorderepeticoes.core.SignalCalibration
import br.com.contadorderepeticoes.core.Stage
import br.com.contadorderepeticoes.core.Timing
import br.com.contadorderepeticoes.core.Vec3

const val TARGET = 12
const val LOG_TAG = "RepCounter"

enum class Screen(val usesSensors: Boolean = false) {
    HOME, EXERCISES, STRAIGHT(true), BENT(true), MOTION(true), SIGNAL(true),
    TRAINING(true), DONE, DIAGNOSTIC(true), SETTINGS
}

data class Telemetry(val frame: MotionFrame, val detection: Detection, val plot: List<PlotPoint>)
data class PlotPoint(val timeMs: Long, val vertical: Double?, val filtered: Double?, val gyro: Double?)

class Session(
    private val context: Context,
    private val settings: LocalSettings,
    private val onCaptureChanged: () -> Unit,
    private val onCompletion: () -> Unit,
) {
    var screen by mutableStateOf(Screen.HOME)
        private set
    var exercise by mutableStateOf(settings.loadExercise())
        private set
    var timing by mutableStateOf(settings.loadTiming())
        private set
    var frequency by mutableStateOf(settings.loadFrequency())
        private set
    var calibrated by mutableStateOf(false)
        private set
    var count by mutableStateOf(0)
        private set
    var detected by mutableStateOf(0)
        private set
    var groundTruth by mutableStateOf(0)
        private set
    var manual by mutableStateOf(false)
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
    var signalRunning by mutableStateOf(false)
        private set
    var signalResting by mutableStateOf(false)
        private set
    var signalMarked by mutableStateOf(0)
        private set
    var showDiagnostics by mutableStateOf(false)
        private set
    var recording by mutableStateOf(false)
        private set
    var flushing by mutableStateOf(false)
        private set
    var exportStatus by mutableStateOf<String?>(null)
        private set

    private val processor = MotionProcessor()
    private val plot = ArrayDeque<PlotPoint>()
    private var straightPose: Vec3? = null
    private var draft: Calibration? = null
    private var pendingAngular: Calibration? = null
    private var poseCapture: PoseCapture? = null
    private var poseStartMs: Long? = null
    private var motionCalibration: MotionCalibration? = null
    private var motionStartMs: Long? = null
    private var signalCalibration: SignalCalibration? = null
    private var detector: RepDetector? = null
    private var availableSensors = emptySet<Int>()
    private var recorder: CsvRecorder? = null
    private var catalogReturn = Screen.HOME
    private var lastUiMs = -1L
    private var lastDiagnosticMs = -1L
    private var lastState: String? = null
    private var idleSince: Long? = null

    val needsSensors get() = (screen == Screen.DONE && recording) ||
        (screen.usesSensors && (screen != Screen.TRAINING || !manual || showDiagnostics || recording))

    init { refreshCalibration() }

    fun home() = move(Screen.HOME)
    fun openSettings() = move(Screen.SETTINGS)

    fun openExercises() {
        catalogReturn = if (screen == Screen.DIAGNOSTIC) Screen.DIAGNOSTIC else Screen.HOME
        move(Screen.EXERCISES)
    }

    fun closeExercises() {
        if (catalogReturn == Screen.DIAGNOSTIC) openDiagnostics() else home()
    }

    fun selectExercise(value: Exercise) {
        exercise = value
        settings.saveExercise(value)
        refreshCalibration()
        closeExercises()
    }

    fun beginCalibration() {
        if (exercise.method == Method.MANUAL) return
        straightPose = null
        draft = null
        pendingAngular = null
        move(if (exercise.angular) Screen.STRAIGHT else Screen.SIGNAL)
    }

    fun beginSet(forceManual: Boolean = false) {
        detector = makeDetector()
        manual = forceManual || detector == null || exercise.method == Method.MANUAL
        if (manual) detector = ManualDetector()
        count = 0
        detected = 0
        groundTruth = 0
        move(Screen.TRAINING)
        Log.i(LOG_TAG, "Serie iniciada: exercicio=${exercise.name}, manual=$manual, meta=$TARGET")
    }

    fun openDiagnostics() {
        detector = makeDetector()
        detected = 0
        groundTruth = 0
        move(Screen.DIAGNOSTIC)
    }

    fun toggleTrainingDiagnostics() {
        showDiagnostics = !showDiagnostics
        onCaptureChanged()
    }

    fun toggleManual() {
        if (screen != Screen.TRAINING || exercise.method == Method.MANUAL) return
        val next = if (manual) makeDetector() else ManualDetector()
        if (next == null) {
            message = "Calibre primeiro para ativar a contagem automática."
            return
        }
        detector = next
        manual = !manual
        idleSince = null
        error = null
        message = if (manual) "Contagem manual" else "Volte à posição inicial."
        onCaptureChanged()
        if (!manual) sensorStatus(availableSensors)
    }

    fun adjust(delta: Int) {
        if (screen != Screen.TRAINING || delta !in listOf(-1, 1)) return
        val next = (count + delta).coerceIn(0, TARGET)
        if (next == count) return
        if (manual && delta > 0 && (detector as? ManualDetector)?.press()?.accepted != true) return
        detector?.resetMotion()
        count = next
        message = if (manual) "Contagem manual" else "Contagem corrigida"
        Log.i(LOG_TAG, "Correcao manual: $count/$TARGET")
        completeIfReady()
    }

    fun updateTiming(value: Timing) {
        timing = value
        settings.saveTiming(value)
    }

    fun updateFrequency(hz: Int) {
        frequency = hz.coerceIn(50, 100)
        settings.saveFrequency(frequency)
    }

    fun startRecording() {
        if (recording || flushing || (screen != Screen.DIAGNOSTIC && screen != Screen.TRAINING)) return
        groundTruth = 0
        if (screen == Screen.DIAGNOSTIC) {
            detected = 0
            detector?.resetMotion()
        }
        exportStatus = null
        recording = true
        recorder = CsvRecorder(context, exercise, frequency) { file, failed ->
            recorder = null
            recording = false
            flushing = false
            exportStatus = if (failed) "Gravação incompleta" else "CSV salvo"
            Log.i(LOG_TAG, "CSV ${if (failed) "incompleto" else "salvo"}: $file")
            onCaptureChanged()
        }
        onCaptureChanged()
    }

    fun stopRecording() {
        val current = recorder ?: return
        if (!recording) return
        recording = false
        flushing = true
        current.stop()
    }

    fun markGroundTruth() {
        if (!recording) return
        groundTruth++
        recorder?.mark(SystemClock.elapsedRealtimeNanos(), detected, groundTruth)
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

    fun startSignalCalibration() {
        if (error != null) return
        signalCalibration = SignalCalibration(exercise.method == Method.PATTERN)
        signalRunning = true
        signalResting = true
        signalMarked = 0
        message = null
    }

    fun markCalibrationRep() {
        val learner = signalCalibration ?: return
        if (!learner.mark()) {
            message = "Faça uma repetição completa antes de marcar."
            return
        }
        message = null
        signalMarked = learner.marked
        if (learner.marked != 3) return
        val profile = learner.result()
        signalRunning = false
        signalCalibration = null
        if (profile == null) {
            message = "Sinal fraco ou irregular. Tente de novo ou use o modo manual."
            return
        }
        settings.saveSignal(exercise, profile, pendingAngular)
        refreshCalibration()
        home()
        message = "Calibração concluída."
    }

    fun sensorStatus(types: Set<Int>) {
        availableSensors = types
        val angular = Sensor.TYPE_ACCELEROMETER in types && Sensor.TYPE_GYROSCOPE in types
        val oriented = angular || Sensor.TYPE_ROTATION_VECTOR in types || Sensor.TYPE_GRAVITY in types
        val linear = oriented && (Sensor.TYPE_ACCELEROMETER in types || Sensor.TYPE_LINEAR_ACCELERATION in types)
        val pattern = linear || Sensor.TYPE_GYROSCOPE in types
        val supported = when (screen) {
            Screen.STRAIGHT, Screen.BENT, Screen.MOTION -> angular
            Screen.SIGNAL -> if (exercise.method == Method.PATTERN) pattern else linear
            Screen.TRAINING -> manual || ((!exercise.angular || angular) &&
                (!exercise.signal || if (exercise.method == Method.PATTERN) pattern else linear))
            Screen.DIAGNOSTIC -> types.isNotEmpty()
            else -> true
        }
        error = if (supported) null else "Sensores insuficientes para este modo."
    }

    fun pauseSensors() {
        processor.reset()
        detector?.resetMotion()
        clearCapture()
        stopRecording()
        telemetry = null
        plot.clear()
        lastUiMs = -1
        lastDiagnosticMs = -1
        idleSince = null
        if (screen == Screen.TRAINING && !manual) message = "Volte à posição inicial."
    }

    fun receive(sample: MotionSample) {
        if (!needsSensors) return
        val frame = processor.update(sample)
        val gravity = frame.angularGravity
        when (screen) {
            Screen.STRAIGHT, Screen.BENT -> {
                val acceleration = sample.acceleration
                val gyro = sample.gyro
                if (acceleration != null && gyro != null) {
                    updatePose(ImuSample(sample.timestampNs, acceleration, gyro), gravity)
                }
            }
            Screen.MOTION -> if (gravity != null) updateCalibration(sample.timeMs, gravity)
            Screen.SIGNAL -> updateSignal(frame)
            else -> Unit
        }
        if (!needsSensors) return
        val status = if (screen == Screen.TRAINING || screen == Screen.DIAGNOSTIC) {
            detector?.update(frame) ?: Detection("SEM_CALIBRACAO")
        } else Detection(if (screen == Screen.DONE) "SERIE_CONCLUIDA" else "CALIBRACAO")
        if (status.accepted) {
            detected++
            if (screen == Screen.TRAINING && !manual) {
                count++
                message = null
                Log.i(LOG_TAG, "Repeticao valida: $count/$TARGET")
            }
        }
        if (screen == Screen.TRAINING && !manual) updateHint(frame.timeMs, status)
        if (recording) recorder?.sample(frame, detected, groundTruth, status)
        if (sample.timeMs - lastUiMs >= 100 || lastUiMs < 0) {
            val graph = screen == Screen.DIAGNOSTIC || showDiagnostics
            if (graph) {
                plot.addLast(PlotPoint(sample.timeMs, frame.vertical, frame.filteredVertical, frame.filteredGyro))
                while (plot.size > 50 || (plot.firstOrNull()?.let { sample.timeMs - it.timeMs > 5_000 } == true)) {
                    plot.removeFirst()
                }
            }
            telemetry = Telemetry(frame, status, if (graph) plot.toList() else emptyList())
            lastUiMs = sample.timeMs
        }
        if ((screen == Screen.DIAGNOSTIC || showDiagnostics) &&
            (sample.timeMs - lastDiagnosticMs >= 500 || lastDiagnosticMs < 0)
        ) {
            lastDiagnosticMs = sample.timeMs
            Log.d(LOG_TAG, "acc_m_s2=${sample.acceleration} gyro_rad_s=${sample.gyro} " +
                "progress=${status.progress} stage=${status.state} confidence=${status.confidence}")
        }
        completeIfReady()
    }

    private fun updateSignal(frame: MotionFrame) {
        val learner = signalCalibration ?: return
        learner.update(frame)
        signalResting = learner.resting
        if (learner.failed) {
            signalCalibration = null
            signalRunning = false
            message = "A coleta foi interrompida. Recomece em repouso."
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
                message = "Diferença de ângulo insuficiente ou excessiva."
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
            if (exercise.signal) {
                pendingAngular = result
                move(Screen.SIGNAL)
            } else {
                settings.saveCalibration(exercise, result)
                refreshCalibration()
                home()
                message = "Calibração concluída."
            }
        } else if (update.retry || nowMs - start > timing.maxDurationMs + 12_000) {
            learningMotion = false
            motionCalibration = null
            message = "Volte à posição inicial e refaça o ciclo."
        } else {
            message = stageHint(update.stage, exercise)
        }
    }

    private fun updateHint(now: Long, status: Detection) {
        val rejection = status.rejection
        if (rejection != null) {
            message = when (rejection) {
                Rejection.INCOMPLETE -> "Movimento incompleto"
                Rejection.TOO_FAST -> "Movimento rápido demais"
                Rejection.TOO_SLOW -> "Movimento demorado"
                Rejection.TOO_CLOSE -> "Aguarde entre repetições"
                Rejection.OFF_PATH -> "Fora da trajetória calibrada"
            }
            Log.i(LOG_TAG, "Repeticao rejeitada: $rejection")
        } else if (status.state != lastState) {
            message = null
        }
        lastState = status.state
        if (exercise.signal && status.confidence < 0.30 && !status.accepted) {
            if (idleSince == null) idleSince = now
            if (now - checkNotNull(idleSince) >= 3_000 && message == null) {
                message = "Baixa confiança · use a correção manual"
            }
        } else {
            idleSince = null
        }
    }

    private fun completeIfReady() {
        if (screen != Screen.TRAINING || count != TARGET) return
        Log.i(LOG_TAG, "Serie concluida")
        move(Screen.DONE)
        onCompletion()
    }

    private fun refreshCalibration() {
        calibrated = (!exercise.angular || settings.loadCalibration(exercise) != null) &&
            (!exercise.signal || settings.loadSignal(exercise) != null)
    }

    private fun makeDetector(): RepDetector? {
        val angular = settings.loadCalibration(exercise)?.let { AngularDetector(it, timing) }
        val profile = settings.loadSignal(exercise)
        val linear = profile?.let { LinearDetector(it, timing) }
        if (angular != null && linear != null && profile != null) {
            val window = (profile.periodMs / 3).coerceIn(200, 650)
            if (exercise.method == Method.ANGULAR_LINEAR) return CombinedDetector(angular, linear, window)
            if (exercise.method == Method.LINEAR_ANGULAR) return CombinedDetector(linear, angular, window)
        }
        return when (exercise.method) {
            Method.ANGULAR -> angular
            Method.LINEAR -> linear
            Method.PATTERN -> profile?.let { PatternDetector(it, timing) }
            Method.MANUAL -> ManualDetector()
            else -> null
        }
    }

    private fun move(next: Screen) {
        if (screen != next && next != Screen.DONE) stopRecording()
        screen = next
        message = null
        error = null
        clearCapture()
        showDiagnostics = false
        telemetry = null
        lastUiMs = -1
        lastDiagnosticMs = -1
        lastState = null
        idleSince = null
        plot.clear()
        onCaptureChanged()
        if (needsSensors) sensorStatus(availableSensors)
    }

    private fun clearCapture() {
        poseCapture = null
        motionCalibration = null
        signalCalibration = null
        capturingPose = false
        learningMotion = false
        signalRunning = false
    }
}

fun stageHint(stage: Stage?, exercise: Exercise): String {
    if (exercise == Exercise.CURL || exercise == Exercise.HAMMER) return when (stage) {
        Stage.WAIT_BEND -> "Flexione o braço"
        Stage.WAIT_RETURN -> "Retorne devagar"
        else -> "Estenda e faça uma pausa"
    }
    return when (stage) {
        Stage.WAIT_BEND -> "Faça o movimento"
        Stage.WAIT_RETURN -> "Retorne devagar"
        else -> "Volte à posição inicial"
    }
}
