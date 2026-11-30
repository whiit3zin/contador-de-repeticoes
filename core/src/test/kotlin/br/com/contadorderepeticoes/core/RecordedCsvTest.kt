package br.com.contadorderepeticoes.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class RecordedCsvTest {
    @Test
    fun syntheticCsvExercisesMetricExtractionAndDuplicateClassification() {
        val input = """
            timestamp_ns,event,detected,ground_truth
            0,sample,0,0
            980000000,sample,1,0
            1000000000,ground_truth,1,1
            1070000000,sample,2,1
            1500000000,sample,3,1
            3000000000,ground_truth,3,2
        """.trimIndent()
        val result = evaluateCsv(input.lineSequence(), 300)
        assertEquals(1, result.absoluteError)
        assertEquals(1, result.missed)
        assertEquals(2, result.falsePositives)
        assertEquals(1, result.duplicates)
        assertEquals(listOf(-20L), result.latencyMs)
    }

    @Test
    fun evaluatesCsvExportedByTheWatchWhenSupplied() {
        val path = System.getProperty("watchCsv")
        assumeTrue("Passe -PwatchCsv=C:/caminho/sessao.csv para avaliar uma gravação física.", !path.isNullOrBlank())
        val file = File(checkNotNull(path))
        assertTrue("CSV não encontrado: $path", file.isFile)
        val actual = file.useLines { evaluateCsv(it, 450) }
        println("Sessão ${file.name}: $actual")
    }

    private fun evaluateCsv(lines: Sequence<String>, windowMs: Long): Score {
        val rows = lines.iterator()
        require(rows.hasNext()) { "CSV vazio" }
        val headings = rows.next().trimStart('\uFEFF').split(',')
        val keys = listOf("timestamp_ns", "event", "detected", "ground_truth")
        val indexes = keys.associateWith { headings.indexOf(it).also { index -> require(index >= 0) { "Coluna ausente: $it" } } }
        val truth = mutableListOf<Long>()
        val detected = mutableListOf<Long>()
        var lastDetected: Int? = null
        var lastTruth = 0
        while (rows.hasNext()) {
            val row = rows.next()
            if (row.isBlank()) continue
            val values = row.split(',')
            fun read(field: String) = values[indexes.getValue(field)]
            val time = read("timestamp_ns").toLong() / 1_000_000
            val count = read("detected").toInt()
            val mark = read("ground_truth").toInt()
            when (read("event")) {
                "ground_truth" -> {
                    require(mark == lastTruth + 1) { "Marcadores ausentes ou desordenados" }
                    truth.add(time)
                    lastTruth = mark
                }
                "sample" -> {
                    val previous = lastDetected
                    if (previous != null) {
                        require(count - previous in 0..1) { "Amostras de contagem ausentes ou desordenadas" }
                        if (count > previous) detected.add(time)
                    }
                    lastDetected = count
                }
            }
        }
        require(truth.isNotEmpty() && lastDetected != null) { "Sessão sem marcações reais ou amostras suficientes" }
        return score(truth, detected, windowMs)
    }
}
