package br.com.contadorderepeticoes

import android.content.Context
import android.os.Handler
import android.os.Looper
import br.com.contadorderepeticoes.core.Detection
import br.com.contadorderepeticoes.core.Exercise
import br.com.contadorderepeticoes.core.MotionFrame
import br.com.contadorderepeticoes.core.Vec3
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

class CsvRecorder(
    context: Context,
    private val exercise: Exercise,
    private val frequency: Int,
    private val onFinished: (fileName: String, error: Boolean) -> Unit,
) {
    private val file = File(File(context.filesDir, "sessions"), "sessao-${UUID.randomUUID()}.csv")
    private val queue = ArrayBlockingQueue<String>(2_048)
    @Volatile private var stopped = false
    @Volatile private var overflow = false
    private val main = Handler(Looper.getMainLooper())

    init { Thread(::write, "rep-session-csv").start() }

    fun sample(frame: MotionFrame, detected: Int, marked: Int, result: Detection) {
        val raw = frame.raw
        val cells = mutableListOf<Any?>(raw.timestampNs, exercise.name, frequency, "sample")
        fun addVector(value: Vec3?) {
            cells.addAll(listOf(value?.x, value?.y, value?.z))
        }
        addVector(raw.acceleration)
        addVector(raw.gyro)
        addVector(raw.linear)
        addVector(raw.gravity)
        val q = raw.rotation
        cells.addAll(listOf(q?.w, q?.x, q?.y, q?.z, frame.vertical, frame.filteredVertical, frame.filteredGyro,
            detected, marked, result.state, result.confidence, result.progress))
        enqueue(cells.joinToString(",") { it?.toString().orEmpty() })
    }

    fun mark(timestampNs: Long, detected: Int, marked: Int) {
        enqueue((listOf(timestampNs, exercise.name, frequency, "ground_truth") + List(19) { "" } +
            listOf(detected, marked, "", "", "")).joinToString(","))
    }

    fun stop() { stopped = true }

    private fun enqueue(row: String) {
        if (!stopped && !queue.offer(row)) {
            overflow = true
            stop()
        }
    }

    private fun write() {
        var problem = false
        try {
            file.parentFile?.mkdirs()
            file.bufferedWriter().use { output ->
                output.appendLine(HEADER)
                while (!stopped || queue.isNotEmpty()) {
                    val row = queue.poll(125, TimeUnit.MILLISECONDS)
                    if (row != null) output.appendLine(row)
                }
            }
        } catch (_: IOException) {
            problem = true
        }
        val failed = problem || overflow
        main.post { onFinished(file.name, failed) }
    }

    companion object {
        private const val HEADER = "timestamp_ns,exercise,requested_hz,event,acc_x,acc_y,acc_z,gyro_x,gyro_y,gyro_z," +
            "linear_x,linear_y,linear_z,gravity_x,gravity_y,gravity_z,qw,qx,qy,qz,vertical,vertical_filtered,gyro_filtered," +
            "detected,ground_truth,detector_state,confidence,progress"
    }
}
