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
import br.com.contadorderepeticoes.core.Timing
import br.com.contadorderepeticoes.core.Vec3
import java.util.Locale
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
                    if (error != null) {
                        Heading("Sensores")
                        Note(error)
                        Action("Voltar", session::home)
                    } else when (session.screen) {
                        Screen.HOME -> Home(session)
                        Screen.STRAIGHT, Screen.BENT, Screen.MOTION -> CalibrationScreen(session)
                        Screen.TRAINING -> Training(session)
                        Screen.DONE -> {
                            Heading("Série concluída")
                            CountRing(TARGET)
                            Action("Nova série", session::beginSet)
                        }
                        Screen.DIAGNOSTIC -> Diagnostics(session.telemetry, "Diagnóstico")
                        Screen.SETTINGS -> Settings(session.timing, session::setTiming)
                    }
                }
            }
        }
    }
}

@Composable
private fun Home(session: Session) {
    Heading("Rosca direta")
    Note(session.message ?: "1 série · $TARGET repetições")
    val calibrated = session.calibration != null
    if (calibrated) {
        Action("Iniciar série", session::beginSet)
        TextLink("Recalibrar", session::beginCalibration)
    } else {
        Action("Calibrar", session::beginCalibration)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextLink("Diagnóstico", session::openDiagnostics)
        TextLink("Ajustes", session::openSettings)
    }
}

@Composable
private fun CalibrationScreen(session: Session) {
    when (session.screen) {
        Screen.STRAIGHT -> {
            Heading("1 · Braço estendido")
            Note(session.message ?: "Deixe o braço ao lado do corpo. Toque e mantenha o pulso parado.")
            Action(if (session.capturingPose) "Capturando…" else "Capturar", session::capturePose, !session.capturingPose)
        }
        Screen.BENT -> {
            Heading("2 · Braço flexionado")
            Note(session.message ?: "Flexione o braço como na rosca. Toque e mantenha o pulso parado.")
            Action(if (session.capturingPose) "Capturando…" else "Capturar", session::capturePose, !session.capturingPose)
        }
        else -> {
            Heading("3 · Movimento")
            Note(session.message ?: "Comece com o braço estendido. Suba, faça uma breve pausa e desça devagar.")
            Action(if (session.learningMotion) "Observando…" else "Começar", session::learnMotion, !session.learningMotion)
        }
    }
}

@Composable
private fun Training(session: Session) {
    if (session.showDiagnostics) {
        Diagnostics(session.telemetry, "${session.count}/$TARGET · Rosca direta")
        TextLink("Ver série", session::toggleTrainingDiagnostics)
    } else {
        Heading("Rosca direta")
        CountRing(session.count)
        Note(session.message ?: stageHint(session.telemetry?.stage))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextLink("Diagnóstico", session::toggleTrainingDiagnostics)
            TextLink("Encerrar", session::home)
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
private fun Diagnostics(telemetry: Telemetry?, title: String) {
    Heading(title)
    if (telemetry == null) {
        Note("Aguardando sensores…")
        return
    }
    val progress = telemetry.motion?.let { "${(it.progress * 100).roundToInt()}%" } ?: "Calibre para medir"
    val stage = telemetry.stage?.name ?: "Sem série ativa"
    Note("$progress · $stage")
    telemetry.motion?.let { Note(if (it.onPath) "Dentro da trajetória" else "Fora da trajetória") }
    SensorRow("Aceleração · m/s²", telemetry.sample.acceleration)
    SensorRow("Giro · rad/s", telemetry.sample.angularVelocity)
}

@Composable
private fun SensorRow(label: String, value: Vec3) {
    Note(label)
    Text(
        String.format(Locale.ROOT, "%+.1f  %+.1f  %+.1f", value.x, value.y, value.z),
        color = Light,
        fontSize = 11.sp,
        fontFamily = FontFamily.Monospace,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun Settings(timing: Timing, save: (Timing) -> Unit) {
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
