package br.com.contadorderepeticoes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.TextButton
import br.com.contadorderepeticoes.core.Exercise
import br.com.contadorderepeticoes.core.Method
import br.com.contadorderepeticoes.core.Timing
import br.com.contadorderepeticoes.core.Vec3
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val Background = Color(0xFF101516)
private val Mint = Color(0xFFA0F3D0)
private val Muted = Color(0xFFB2C5BF)
private val Light = Color(0xFFF0F8F5)
private val Track = Color(0xFF31433E)

@Composable
fun WatchApp(session: Session) {
    BackHandler(session.screen != Screen.HOME) {
        if (session.screen == Screen.TRAINING && session.showDiagnostics) {
            session.toggleTrainingDiagnostics()
        } else if (session.screen == Screen.EXERCISES) {
            session.closeExercises()
        } else session.home()
    }
    MaterialTheme(colorScheme = ColorScheme(primary = Mint, onPrimary = Background, background = Background, onBackground = Light)) {
        BoxWithConstraints(Modifier.fillMaxSize().background(Background), contentAlignment = Alignment.TopCenter) {
            val viewport = maxHeight
            key(session.screen, session.showDiagnostics) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth(0.79f)
                        .widthIn(max = 220.dp)
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = viewport)
                        .padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
                ) {
                    val error = session.error
                    if (error != null && session.screen != Screen.TRAINING && session.screen != Screen.DIAGNOSTIC) {
                        Heading("Sensores")
                        Note(error)
                        Action("Voltar", session::home)
                    } else when (session.screen) {
                        Screen.HOME -> Home(session)
                        Screen.EXERCISES -> ExerciseCatalog(session)
                        Screen.STRAIGHT, Screen.BENT, Screen.MOTION, Screen.SIGNAL -> CalibrationScreen(session)
                        Screen.TRAINING -> Training(session)
                        Screen.DONE -> {
                            Heading("Série concluída")
                            CountRing(TARGET)
                            if (session.recording) {
                                Note("Marcadas ${session.groundTruth}")
                                Action("Marcar repetição real", session::markGroundTruth)
                                TextLink("Encerrar gravação", session::stopRecording)
                            } else {
                                session.exportStatus?.let { Note(it) }
                                Action("Nova série", { session.beginSet(session.manual) })
                            }
                        }
                        Screen.DIAGNOSTIC -> Diagnostics(session, "Modo desenvolvedor")
                        Screen.SETTINGS -> Settings(session)
                    }
                }
            }
        }
    }
}

@Composable
private fun Home(session: Session) {
    val exercise = session.exercise
    Heading(exercise.title)
    Note(session.message ?: if (exercise.experimental) "Automático experimental · $TARGET reps" else "1 série · $TARGET repetições")
    if (session.calibrated) {
        Action("Iniciar série", { session.beginSet() })
        if (exercise.method != Method.MANUAL) TextLink("Recalibrar", session::beginCalibration)
    } else {
        Action("Calibrar", session::beginCalibration)
        TextLink("Iniciar manual", { session.beginSet(forceManual = true) })
    }
    TextLink("Trocar exercício", session::openExercises)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextLink("Diagnóstico", session::openDiagnostics)
        TextLink("Ajustes", session::openSettings)
    }
}

@Composable
private fun ExerciseCatalog(session: Session) {
    Heading("Exercícios")
    for (exercise in Exercise.entries) {
        val mode = when {
            exercise.method == Method.MANUAL -> "Manual"
            exercise.experimental -> "Experimental"
            else -> "Angular"
        }
        Button(
            onClick = { session.selectExercise(exercise) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(exercise.title, fontSize = 12.sp) },
            secondaryLabel = { Text(mode, fontSize = 10.sp) },
        )
    }
    TextLink("Voltar", session::closeExercises)
}

@Composable
private fun CalibrationScreen(session: Session) {
    val isCurl = session.exercise == Exercise.CURL || session.exercise == Exercise.HAMMER
    when (session.screen) {
        Screen.STRAIGHT -> {
            Heading(if (isCurl) "1 · Braço estendido" else "1 · Posição inicial")
            Note(session.message ?: if (isCurl) "Deixe o braço ao lado do corpo. Toque e mantenha o pulso parado."
                else "Assuma a posição inicial, toque e mantenha o pulso parado.")
            Action(if (session.capturingPose) "Capturando…" else "Capturar", session::capturePose, !session.capturingPose)
        }
        Screen.BENT -> {
            Heading(if (isCurl) "2 · Braço flexionado" else "2 · Fim do movimento")
            Note(session.message ?: if (isCurl) "Flexione o braço como na rosca. Toque e mantenha o pulso parado."
                else "Assuma o outro extremo do movimento, toque e mantenha o pulso parado.")
            Action(if (session.capturingPose) "Capturando…" else "Capturar", session::capturePose, !session.capturingPose)
        }
        Screen.SIGNAL -> {
            Heading("Calibrar sinal")
            Note(session.message ?: when {
                !session.signalRunning -> "Fique parado por alguns segundos. Depois faça três repetições."
                session.signalResting -> "Permaneça em repouso…"
                else -> "${session.signalMarked}/3 · pause no início e marque cada rep"
            })
            if (!session.signalRunning) Action("Iniciar coleta", session::startSignalCalibration)
            else if (!session.signalResting) Action("Marcar repetição", session::markCalibrationRep)
        }
        else -> {
            Heading("3 · Movimento")
            Note(session.message ?: if (isCurl) "Comece com o braço estendido. Suba, faça uma breve pausa e desça devagar."
                else "Parta da posição inicial, faça uma breve pausa no fim e retorne devagar.")
            Action(if (session.learningMotion) "Observando…" else "Começar", session::learnMotion, !session.learningMotion)
        }
    }
}

@Composable
private fun Training(session: Session) {
    if (session.showDiagnostics) {
        Diagnostics(session, "${session.count}/$TARGET · ${session.exercise.title}")
        TextLink("Ver série", session::toggleTrainingDiagnostics)
    } else {
        Heading(session.exercise.title)
        CountRing(session.count)
        val stage = session.telemetry?.detection?.stage
        Note(session.error ?: session.message ?: when {
            session.manual -> "Contagem manual"
            session.exercise.signal -> "Automático experimental"
            else -> stageHint(stage, session.exercise)
        })
        if (session.manual) Action("Marcar repetição", { session.adjust(1) })
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextLink("Diagnóstico", session::toggleTrainingDiagnostics)
            TextLink("Encerrar", session::home)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = { session.adjust(-1) }, enabled = session.count > 0,
                modifier = Modifier.semantics { contentDescription = "Remover repetição" }) { Text("−1") }
            if (!session.manual) {
                TextButton(onClick = { session.adjust(1) },
                    modifier = Modifier.semantics { contentDescription = "Adicionar repetição" }) { Text("+1") }
            }
        }
        if (session.exercise.method != Method.MANUAL) {
            TextLink(if (session.manual) "Modo automático" else "Modo manual", session::toggleManual)
        }
    }
}

@Composable
private fun CountRing(count: Int) {
    Box(
        modifier = Modifier.size(76.dp).semantics { contentDescription = "$count de $TARGET repetições" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val width = 4.dp.toPx()
            val position = Offset(width / 2, width / 2)
            val bounds = Size(size.width - width, size.height - width)
            val stroke = Stroke(width = width, cap = StrokeCap.Round)
            drawArc(Track, -90f, 360f, false, topLeft = position, size = bounds, style = stroke)
            if (count > 0) {
                drawArc(Mint, -90f, 360f * count / TARGET, false, topLeft = position, size = bounds, style = stroke)
            }
        }
        Text("$count", color = Light, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Diagnostics(session: Session, title: String) {
    Heading(title)
    Note("${session.exercise.title} · ${session.frequency} Hz solicitados")
    Note("Detectadas ${session.detected} · Marcadas ${session.groundTruth}")
    if (session.recording) {
        Action("Marcar repetição real", session::markGroundTruth)
        TextLink("Encerrar gravação", session::stopRecording)
    } else {
        Action(if (session.flushing) "Salvando…" else "Gravar CSV", session::startRecording, !session.flushing)
        session.exportStatus?.let { Note(it) }
        if (session.screen == Screen.DIAGNOSTIC) TextLink("Trocar exercício", session::openExercises)
    }
    val telemetry = session.telemetry
    if (telemetry == null) {
        Note(session.error ?: "Aguardando sensores…")
        return
    }
    val result = telemetry.detection
    val progress = result.progress?.let { "${(it * 100).roundToInt()}% · " }.orEmpty()
    Note("$progress${result.state}")
    Note("Confiança ${(result.confidence * 100).roundToInt()}%")
    Plot("Vertical · bruto / filtrado", telemetry.plot, { it.vertical }, { it.filtered })
    Plot("Giro filtrado · rad/s", telemetry.plot, { it.gyro })
    SensorRow("Aceleração · m/s²", telemetry.frame.raw.acceleration)
    SensorRow("Giro · rad/s", telemetry.frame.raw.gyro)
    SensorRow("Aceleração linear · m/s²", telemetry.frame.raw.linear)
}

@Composable
private fun Plot(
    title: String,
    points: List<PlotPoint>,
    primary: (PlotPoint) -> Double?,
    secondary: ((PlotPoint) -> Double?)? = null,
) {
    if (points.size < 2) return
    val values = points.flatMap { listOfNotNull(primary(it), secondary?.invoke(it)) }
    if (values.isEmpty()) return
    Note(title)
    val scale = values.maxOf { abs(it) }.coerceAtLeast(0.03)
    val from = points.first().timeMs
    val span = (points.last().timeMs - from).coerceAtLeast(1)
    Canvas(Modifier.fillMaxWidth().size(height = 32.dp, width = 120.dp)) {
        drawLine(Track, Offset(0f, size.height / 2), Offset(size.width, size.height / 2))
        fun trace(read: (PlotPoint) -> Double?, color: Color) {
            var last: Offset? = null
            for (point in points) {
                val value = read(point)
                val next = value?.let {
                    Offset(size.width * (point.timeMs - from).toFloat() / span.toFloat(),
                        (size.height / 2 * (1 - it / scale)).toFloat())
                }
                if (last != null && next != null) drawLine(color, last, next, 1.dp.toPx())
                last = next
            }
        }
        trace(primary, if (secondary == null) Mint else Muted)
        if (secondary != null) trace(secondary, Mint)
    }
}

@Composable
private fun SensorRow(label: String, value: Vec3?) {
    Note(label)
    Text(
        if (value == null) "Indisponível" else String.format(Locale.ROOT, "%+.1f  %+.1f  %+.1f", value.x, value.y, value.z),
        color = Light,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Settings(session: Session) {
    val timing = session.timing
    val save = session::updateTiming
    Heading("Ajustes")
    Action("Modo desenvolvedor", session::openDiagnostics)
    Note("Aquisição · ${session.frequency} Hz")
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextLink("50 Hz", { session.updateFrequency(50) })
        TextLink("75 Hz", { session.updateFrequency(75) })
        TextLink("100 Hz", { session.updateFrequency(100) })
    }
    Heading("Tempos")
    Parameter("Estendido", timing.stableStraightMs, 50, 500, 50) { save(timing.copy(stableStraightMs = it)) }
    Parameter("Flexionado", timing.stableBentMs, 50, 500, 50) { save(timing.copy(stableBentMs = it)) }
    Parameter("Duração mínima", timing.minDurationMs, 150, minOf(2_000, timing.maxDurationMs), 50) {
        save(timing.copy(minDurationMs = it))
    }
    Parameter("Duração máxima", timing.maxDurationMs, maxOf(1_000, timing.minDurationMs), 15_000, 500) {
        save(timing.copy(maxDurationMs = it))
    }
    Parameter("Intervalo mínimo", timing.minIntervalMs, 0, 4_000, 100) { save(timing.copy(minIntervalMs = it)) }
    Action("Restaurar padrão", { save(Timing()) })
}

@Composable
private fun Parameter(label: String, value: Long, min: Long, max: Long, step: Long, change: (Long) -> Unit) {
    Note(label)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        TextButton(
            onClick = { change((value - step).coerceAtLeast(min)) },
            enabled = value > min,
            modifier = Modifier.semantics { contentDescription = "Diminuir $label" },
        ) { Text("−") }
        Text("$value ms", color = Light, fontSize = 12.sp)
        TextButton(
            onClick = { change((value + step).coerceAtMost(max)) },
            enabled = value < max,
            modifier = Modifier.semantics { contentDescription = "Aumentar $label" },
        ) { Text("+") }
    }
}

@Composable
private fun Action(label: String, click: () -> Unit, enabled: Boolean = true) {
    Button(onClick = click, enabled = enabled, modifier = Modifier.widthIn(min = 112.dp), label = {
        Text(label, fontSize = 12.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    })
}

@Composable
private fun TextLink(label: String, click: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = click)
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Mint, fontSize = 11.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Heading(text: String) {
    Text(text, color = Light, fontSize = 17.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
}

@Composable
private fun Note(text: String) {
    Text(text, color = Muted, fontSize = 11.sp, lineHeight = 14.sp, textAlign = TextAlign.Center)
}
