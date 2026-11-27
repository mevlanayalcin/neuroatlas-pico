package com.bedirai.neuroatlas

import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

enum class CopilotTask(val label: String, val key: String, val question: String) {
    LESION(
        "Lesion",
        "lesion",
        "Localise a focal lesion in this region: which deficits follow and which white-matter tracts are disconnected?"
    ),
    PATHWAYS(
        "Pathways",
        "pathways",
        "Which white-matter pathways serve this region, and what do their length, conduction velocity and delay imply?"
    ),
    FMRI(
        "fMRI",
        "fmri",
        "Interpret the BOLD activation for this task: z-score, lateralisation and the network that drives it."
    )
}

object NeuroCopilotClient {
    const val ENDPOINT = "https://neuroatlas-ai.bedir-ai.workers.dev/api/neuro-copilot"

    private fun num(value: Float, decimals: Int): Double = NeuroEngine.formatFixed(value, decimals).toDouble()

    /**
     * Lobe telemetry sent to the copilot, as ordered JSON fields. The BOLD block carries both
     * hemispheres, the laterality index with its classification and the neural latency, so the fMRI
     * question can be answered from data. Pure Kotlin (no org.json), so unit tests can check the payload.
     */
    fun lobeFields(lobe: LobeId, mode: VisualMode, boldTask: BoldTask): Map<String, Any> {
        val region = NeuroEngine.region(lobe)
        val tele = NeuroEngine.lobeTelemetry(lobe, mode, boldTask)
        return linkedMapOf(
            "lobe" to lobe.label,
            "lobeFullName" to region.fullName,
            "functions" to region.functions,
            "lesionDeficit" to region.lesionDeficit,
            "lobeVolumeCm3" to num(tele.lobeVolumeCm3, 0),
            "visualMode" to mode.label,
            "boldTask" to boldTask.label,
            "boldZScore" to num(tele.boldZScore, 2),
            "boldZScoreLeft" to num(NeuroEngine.boldZScore(boldTask, lobe, Hemisphere.LEFT), 2),
            "boldZScoreRight" to num(NeuroEngine.boldZScore(boldTask, lobe, Hemisphere.RIGHT), 2),
            "boldLateralityIndex" to num(NeuroEngine.boldLateralityIndex(boldTask, lobe), 2),
            "boldLateralisation" to NeuroEngine.lateralityLabel(NeuroEngine.boldLateralityIndex(boldTask, lobe)),
            "boldLatencyMs" to num(tele.boldLatencyMs, 2),
            "boldTimeToPeakS" to num(NeuroEngine.boldTimeToPeakS(), 1),
            "meanConductionVelocityMs" to num(tele.meanConductionVelocityMs, 1),
            "activeTractCount" to tele.activeTractCount
        )
    }

    /** Telemetry of every active tract, one ordered field map per tract. Pure Kotlin. */
    fun tractFields(lobe: LobeId, mode: VisualMode, boldTask: BoldTask): List<Map<String, Any>> =
        NeuroEngine.activeTracts(mode, lobe, boldTask).map { tract ->
            val t = NeuroEngine.tractTelemetry(tract)
            linkedMapOf(
                "name" to t.name,
                "function" to t.function,
                "lengthMm" to num(t.lengthMm, 1),
                "conductionVelocityMs" to num(t.conductionVelocityMs, 1),
                "conductionDelayMs" to num(t.conductionDelayMs, 2),
                "myelinationIndex" to num(t.myelinationIndex, 2),
                "lesionDeficit" to t.lesionDeficit
            )
        }

    /** Names the request an answer belongs to, so the panel never shows an answer under another lobe's name. */
    fun answerContext(task: CopilotTask, lobe: LobeId, mode: VisualMode, boldTask: BoldTask): String =
        "Answer: ${task.label} for ${NeuroEngine.region(lobe).fullName} (${mode.label}, ${boldTask.label})"

    private fun jsonOf(fields: Map<String, Any>): JSONObject =
        JSONObject().apply { fields.forEach { (key, value) -> put(key, value) } }

    suspend fun askCopilot(task: CopilotTask, lobe: LobeId, mode: VisualMode, boldTask: BoldTask): String =
        withContext(Dispatchers.IO) {
            try {
                val conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 8000
                    readTimeout = 25000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                try {
                    val tracts = JSONArray()
                    tractFields(lobe, mode, boldTask).forEach { tracts.put(jsonOf(it)) }
                    val telemetry = jsonOf(lobeFields(lobe, mode, boldTask)).apply { put("tracts", tracts) }
                    val payload = JSONObject().apply {
                        put("task", task.key)
                        put("question", task.question)
                        put("telemetry", telemetry)
                    }
                    conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                    if (conn.responseCode !in 200..299) {
                        offlineFallback(task, lobe, mode, boldTask)
                    } else {
                        val raw = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                        val answer = NeuroEngine.sanitizeAiText(JSONObject(raw).optString("answer"))
                        answer.ifBlank { offlineFallback(task, lobe, mode, boldTask) }
                    }
                } finally {
                    conn.disconnect()
                }
            } catch (_: Exception) {
                offlineFallback(task, lobe, mode, boldTask)
            }
        }

    /**
     * Deterministic clinical brief built only from NeuroEngine telemetry (no network, no org.json),
     * used whenever the live copilot cannot be reached.
     */
    fun offlineFallback(task: CopilotTask, lobe: LobeId, mode: VisualMode, boldTask: BoldTask): String {
        val f = NeuroEngine::formatFixed
        val region = NeuroEngine.region(lobe)
        val tele = NeuroEngine.lobeTelemetry(lobe, mode, boldTask)
        val tracts = NeuroEngine.activeTracts(mode, lobe, boldTask).map { NeuroEngine.tractTelemetry(it) }
        val zLeft = NeuroEngine.boldZScore(boldTask, lobe, Hemisphere.LEFT)
        val zRight = NeuroEngine.boldZScore(boldTask, lobe, Hemisphere.RIGHT)

        val lines = ArrayList<String>()
        lines.add("Offline NeuroAtlas Brief (deterministic, no network): ${region.fullName}, ${task.label}")
        lines.add(
            "• Telemetry: volume ${f(tele.lobeVolumeCm3, 0)} cm3 | ${boldTask.label} BOLD z ${f(tele.boldZScore, 2)} | " +
                "mean conduction ${f(tele.meanConductionVelocityMs, 1)} m/s | " +
                "${tele.activeTractCount} active tract(s) in ${mode.label} mode"
        )
        when (task) {
            CopilotTask.LESION -> {
                lines.add("• Expected deficit after a focal ${lobe.label} lesion: ${region.lesionDeficit}.")
                tracts.forEach {
                    lines.add("• ${it.name} disconnection (${f(it.lengthMm, 0)} mm bundle): ${it.lesionDeficit}.")
                }
            }
            CopilotTask.PATHWAYS -> {
                tracts.forEach {
                    lines.add(
                        "• ${it.name}: ${f(it.lengthMm, 1)} mm at ${f(it.conductionVelocityMs, 0)} m/s gives a " +
                            "${f(it.conductionDelayMs, 2)} ms conduction delay (myelination index ${f(it.myelinationIndex, 2)})."
                    )
                }
                lines.add("• Region role: ${region.functions}.")
            }
            CopilotTask.FMRI -> {
                lines.add(
                    "• ${boldTask.label}: z ${f(zLeft, 2)} left vs ${f(zRight, 2)} right, laterality index " +
                        "${f(NeuroEngine.boldLateralityIndex(boldTask, lobe), 2)} (positive = left dominant)."
                )
                lines.add(
                    "• Neural latency ${f(tele.boldLatencyMs, 2)} ms precedes a haemodynamic peak at " +
                        "${f(NeuroEngine.boldTimeToPeakS(), 1)} s after onset."
                )
                tracts.forEach {
                    lines.add("• Network tract ${it.name}: ${f(it.lengthMm, 0)} mm, ${f(it.conductionDelayMs, 2)} ms delay.")
                }
            }
        }
        lines.add("Educational neuroanatomy only, not medical advice or diagnosis.")
        return lines.joinToString("\n")
    }
}
