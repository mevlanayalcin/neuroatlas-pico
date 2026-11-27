package com.bedirai.neuroatlas

import android.os.Bundle
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.pico.spatial.ui.design.Badge
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Icon
import com.pico.spatial.ui.design.LocalContentColor
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.windows.Subwindow
import com.pico.spatial.ui.design.windows.TabBar
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.Form
import com.pico.spatial.ui.foundation.dsl.Immersion
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.pico.spatial.ui.foundation.dsl.Stage
import com.pico.spatial.ui.foundation.dsl.WindowContainer
import com.pico.spatial.ui.foundation.dsl.WindowContainerSize
import com.pico.spatial.ui.foundation.dsl.WorldScale
import com.pico.spatial.ui.platform.ViewPoint
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.resize.ContainerResizeType
import kotlin.math.PI
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val VOLUME_SIZE = 1100.dp

private val BG = Color(0xFF060B18)
private val PANEL = Color(0xFF0E1830)
private val TILE = Color(0xFF14203D)
private val INK = Color(0xFF03060E)
private val CYAN = Color(0xFF22D3EE)
private val GOLD = Color(0xFFFBBF24)
private val MINT = Color(0xFF34D399)
private val ROSE = Color(0xFFF472B6)
private val VIOLET = Color(0xFFA78BFA)
private val MUTED = Color(0xFF94A3B8)
private val BODY = Color(0xFFE2E8F0)

private const val COPILOT_HINT =
    "Pick Lesion, Pathways or fMRI to consult the Frontier AI Neuro-Clinical Copilot " +
        "(live Cloudflare Workers AI with a deterministic clinical fallback)."

fun neuroMainApp(scope: SpatialAppScope) =
    with(scope) {
        DefaultWindowContainer {
            PicoTheme {
                NeuroWorkbench(modifier = Modifier.windowConstraints(minWidth = 1280.dp, minHeight = 720.dp))
            }
        }

        WindowContainer(
            id = WINDOW_CONTAINER_3D_VOLUME,
            resizeType = ContainerResizeType.ContentSize,
            defaultSize = WindowContainerSize(width = VOLUME_SIZE, height = VOLUME_SIZE, depth = VOLUME_SIZE),
            form = Form.Volumetric,
            worldScale = WorldScale.Fixed,
            enableMaterialBackground = false
        ) {
            PicoTheme {
                NeuroVolume(
                    modifier = Modifier.windowConstraints(width = VOLUME_SIZE, height = VOLUME_SIZE, depth = VOLUME_SIZE)
                )
            }
        }

        // STAGE_ID = "neuro_3d_stage"
        Stage(
            id = STAGE_ID,
            immersion = Immersion(default = 20, min = 0, max = 100)
        ) {
            PicoTheme { NeuroMixedStage() }
        }
    }

@Composable
fun NeuroWorkbench(modifier: Modifier = Modifier) {
    val spatialNavigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    val f = NeuroEngine::formatFixed
    var activeTab by remember { mutableIntStateOf(0) }

    val lobe = NeuroStore.selectedLobe
    val region = NeuroStore.region
    val mode = NeuroStore.visualMode
    val boldTask = NeuroStore.boldTask
    val telemetry = NeuroStore.telemetry
    val activeTracts = NeuroStore.activeTracts
    val isMixed = NeuroStore.isMixedStageOpen
    val isVolume = NeuroStore.isVolumeOpen
    val showPort = NeuroStore.showPortSubwindow
    val showTracts = NeuroStore.showTractsSubwindow
    val showCopilot = NeuroStore.showCopilotSubwindow

    var copilotAnswer by remember { mutableStateOf(COPILOT_HINT) }
    // Names the lobe, mode and task the shown answer was requested for; empty until the first answer.
    var copilotAnswerContext by remember { mutableStateOf("") }
    var copilotLoading by remember { mutableStateOf(false) }
    var copilotRequest by remember { mutableIntStateOf(0) }

    fun toggleStage() {
        scope.launch { toggleMixedStage(spatialNavigator) }
    }

    fun toggleVolume() {
        if (NeuroStore.isVolumeOpen) {
            spatialNavigator.closeWindowContainer(WINDOW_CONTAINER_3D_VOLUME, VOLUME_INSTANCE_ID)
            NeuroStore.isVolumeOpen = false
        } else {
            spatialNavigator.openWindowContainer(WINDOW_CONTAINER_3D_VOLUME, VOLUME_INSTANCE_ID, Bundle())
            NeuroStore.isVolumeOpen = true
        }
    }

    fun askCopilot(task: CopilotTask) {
        val request = copilotRequest + 1
        copilotRequest = request
        copilotLoading = true
        // Captured at the press, so the request and the label above the answer describe the same state.
        val askedLobe = NeuroStore.selectedLobe
        val askedMode = NeuroStore.visualMode
        val askedBoldTask = NeuroStore.boldTask
        scope.launch {
            val answer = NeuroCopilotClient.askCopilot(task, askedLobe, askedMode, askedBoldTask)
            // Only the latest request may publish, so a slow earlier answer never overwrites a newer one.
            if (request == copilotRequest) {
                copilotAnswer = answer
                copilotAnswerContext = NeuroCopilotClient.answerContext(task, askedLobe, askedMode, askedBoldTask)
                copilotLoading = false
            }
        }
    }

    Box(modifier = modifier.fillMaxSize().background(BG)) {
        Row(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            // Left column: launchers, lobe focus, visual mode, inspectors
            Column(
                modifier = Modifier
                    .width(436.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(22.dp))
                    .background(PANEL)
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("NEUROATLAS XR v1.0 • PICO OS 6", style = PicoTheme.typography.labelMedium, color = CYAN, maxLines = 1)
                Text("Spatial Neuro-Workbench", style = PicoTheme.typography.headlineMedium, color = Color.White, maxLines = 1)

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WorkbenchButton("launch_3d_stage_btn", if (isMixed) "Exit 3D Stage" else "Enter 3D Stage") { toggleStage() }
                    WorkbenchButton("launch_3d_volume_btn", if (isVolume) "Close Volume" else "3D Volume") { toggleVolume() }
                }

                Text("Lobe Focus: ${lobe.label}", style = PicoTheme.typography.labelMedium, color = MUTED, maxLines = 1)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WorkbenchButton("lobe_frontal", LobeId.FRONTAL.label) { NeuroStore.select(LobeId.FRONTAL) }
                    WorkbenchButton("lobe_parietal", LobeId.PARIETAL.label) { NeuroStore.select(LobeId.PARIETAL) }
                    WorkbenchButton("lobe_temporal", LobeId.TEMPORAL.label) { NeuroStore.select(LobeId.TEMPORAL) }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WorkbenchButton("lobe_occipital", LobeId.OCCIPITAL.label) { NeuroStore.select(LobeId.OCCIPITAL) }
                    WorkbenchButton("lobe_cerebellum", LobeId.CEREBELLUM.label) { NeuroStore.select(LobeId.CEREBELLUM) }
                    WorkbenchButton("lobe_brainstem", LobeId.BRAINSTEM.label) { NeuroStore.select(LobeId.BRAINSTEM) }
                }

                Text(
                    if (mode == VisualMode.FMRI_BOLD) "Visual Mode: ${mode.label} • ${boldTask.label}" else "Visual Mode: ${mode.label}",
                    style = PicoTheme.typography.labelMedium, color = MUTED, maxLines = 1
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WorkbenchButton("mode_anatomy", VisualMode.ANATOMICAL.shortLabel) { NeuroStore.setMode(VisualMode.ANATOMICAL) }
                    WorkbenchButton("mode_tracts", VisualMode.CONNECTOME.shortLabel) { NeuroStore.setMode(VisualMode.CONNECTOME) }
                    WorkbenchButton("mode_fmri", VisualMode.FMRI_BOLD.shortLabel) { NeuroStore.setMode(VisualMode.FMRI_BOLD) }
                }
                if (mode == VisualMode.FMRI_BOLD) {
                    Text("Press fMRI again for the next BOLD task.", style = PicoTheme.typography.bodySmall, color = GOLD, maxLines = 1)
                }

                Text("Inspectors", style = PicoTheme.typography.labelMedium, color = MUTED, maxLines = 1)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    WorkbenchButton("toggle_port_subwindow", "Port") { NeuroStore.showPortSubwindow = !showPort }
                    WorkbenchButton("toggle_tracts_subwindow", "Telemetry") { NeuroStore.showTractsSubwindow = !showTracts }
                    WorkbenchButton("toggle_copilot_subwindow", "Copilot") { NeuroStore.showCopilotSubwindow = !showCopilot }
                }

                Text(region.functions, style = PicoTheme.typography.bodySmall, color = Color(0xFFCBD5E1))
                Text("Lesion: ${region.lesionDeficit}", style = PicoTheme.typography.bodySmall, color = ROSE)
                Text(
                    "Educational atlas with representative values. Not a medical device.",
                    style = PicoTheme.typography.bodySmall, color = MUTED
                )
            }

            // Right column: header, live projection, clinical summary, KPI strip
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color(0xFF0A1226))
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(region.fullName, style = PicoTheme.typography.headlineMedium, color = Color.White, maxLines = 1)
                        Text(region.functions, style = PicoTheme.typography.bodyMedium, color = MUTED, maxLines = 1)
                    }
                    Badge { Text(mode.label, maxLines = 1) }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(INK)
                ) {
                    BrainCanvas(lobe = lobe, mode = mode, boldTask = boldTask, animate = !isMixed)
                    Text(
                        "SAGITTAL / ROTATING",
                        modifier = Modifier.align(Alignment.TopStart).padding(14.dp),
                        style = PicoTheme.typography.labelSmall, color = CYAN, maxLines = 1
                    )
                    Text(
                        when (mode) {
                            VisualMode.ANATOMICAL -> "Lobe colours • gold = tracts of the focused lobe"
                            VisualMode.CONNECTOME -> "Glass cortex • gold = active tracts • cyan = other tracts"
                            VisualMode.FMRI_BOLD -> "Heat = BOLD z-score • ${boldTask.label}"
                        },
                        modifier = Modifier.align(Alignment.TopEnd).padding(14.dp),
                        style = PicoTheme.typography.labelSmall, color = MUTED, maxLines = 1
                    )
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(14.dp)
                            .size(196.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xE60A1226))
                    ) {
                        AxialCanvas(lobe = lobe, mode = mode, boldTask = boldTask)
                        Text(
                            "AXIAL",
                            modifier = Modifier.align(Alignment.TopStart).padding(8.dp),
                            style = PicoTheme.typography.labelSmall, color = CYAN, maxLines = 1
                        )
                        Text(
                            "L",
                            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
                            style = PicoTheme.typography.labelSmall, color = MUTED, maxLines = 1
                        )
                        Text(
                            "R",
                            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp),
                            style = PicoTheme.typography.labelSmall, color = MUTED, maxLines = 1
                        )
                    }
                }

                Text(
                    region.clinicalSummary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(TILE)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    style = PicoTheme.typography.bodySmall, color = BODY, maxLines = 3
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    KpiTile(
                        Modifier.weight(1f), "LOBE VOLUME cm³", f(telemetry.lobeVolumeCm3, 0),
                        "${lobe.label}, bilateral", CYAN
                    )
                    KpiTile(
                        Modifier.weight(1f), "BOLD Z-SCORE", f(telemetry.boldZScore, 2),
                        "${boldTask.label} • ${f(telemetry.boldLatencyMs, 2)} ms", GOLD
                    )
                    KpiTile(
                        Modifier.weight(1f), "CONDUCTION m/s", f(telemetry.meanConductionVelocityMs, 1),
                        "mean of active tracts", MINT
                    )
                    KpiTile(
                        Modifier.weight(1f), "ACTIVE TRACTS", "${telemetry.activeTractCount}",
                        "of ${NeuroEngine.TRACTS.size} modelled", VIOLET
                    )
                }
            }
        }

        TabBar(followViewpoints = setOf(ViewPoint.Front, ViewPoint.Left)) {
            item(
                selected = activeTab == 0,
                onClick = { activeTab = 0 },
                mainContent = { Icon(painter = painterResource(R.drawable.feeds), contentDescription = "Workbench", tint = LocalContentColor.current) },
                supportContent = { Text("Workbench") }
            )
            item(
                selected = isMixed,
                onClick = {
                    activeTab = 1
                    toggleStage()
                },
                mainContent = { Icon(painter = painterResource(R.drawable.ic_immersive), contentDescription = "3D Stage", tint = LocalContentColor.current) },
                supportContent = { Text("3D Stage") }
            )
            item(
                selected = showPort,
                onClick = {
                    activeTab = 2
                    NeuroStore.showPortSubwindow = !showPort
                },
                mainContent = { Icon(painter = painterResource(R.drawable.search), contentDescription = "Port", tint = LocalContentColor.current) },
                supportContent = { Text("Port") }
            )
            item(
                selected = showTracts,
                onClick = {
                    activeTab = 3
                    NeuroStore.showTractsSubwindow = !showTracts
                },
                mainContent = { Icon(painter = painterResource(R.drawable.cube), contentDescription = "Tracts", tint = LocalContentColor.current) },
                supportContent = { Text("Tracts") }
            )
            item(
                selected = showCopilot,
                onClick = {
                    activeTab = 4
                    NeuroStore.showCopilotSubwindow = !showCopilot
                },
                mainContent = { Icon(painter = painterResource(R.drawable.star), contentDescription = "AI", tint = LocalContentColor.current) },
                supportContent = { Text("AI") }
            )
        }

        // Subwindow 1: XR Port Architecture & Migration Audit
        if (showPort) {
            Subwindow {
                val metrics = remember { NeuroEngine.portMetrics() }
                val loads = remember { VisualMode.values().map { NeuroEngine.sceneLoad(it) } }
                Column(
                    modifier = Modifier.fillMaxSize().background(PANEL).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("XR Port Architecture & Migration Audit", style = PicoTheme.typography.headlineMedium, color = Color.White)
                    Text(
                        "Each construct of a WebXR / OpenXR scene graph and its native PICO OS 6 replacement in this build.",
                        style = PicoTheme.typography.bodySmall, color = MUTED
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(BG)
                            .padding(14.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("", modifier = Modifier.weight(0.5f))
                            Text(
                                "Legacy WebXR / OpenXR scene graph",
                                modifier = Modifier.weight(1f), style = PicoTheme.typography.labelMedium, color = ROSE
                            )
                            Text(
                                "Native PICO Spatial SDK 6.2.8",
                                modifier = Modifier.weight(1f), style = PicoTheme.typography.labelMedium, color = MINT
                            )
                        }
                        NeuroEngine.PORT_AUDIT_ROWS.forEach { row ->
                            CompareRow(row.topic, row.legacyWebXr, row.nativePico)
                        }

                        Text(
                            "MODELED ESTIMATES, NOT DEVICE MEASUREMENTS",
                            modifier = Modifier.padding(top = 8.dp),
                            style = PicoTheme.typography.labelMedium, color = GOLD
                        )
                        CompareRow(
                            "Draw calls (${NeuroEngine.PORT_AUDIT_MODE.label})",
                            "${metrics.legacyDrawCalls}",
                            "${metrics.nativeDrawCalls}  (${f(metrics.drawCallReduction, 1)}x fewer)"
                        )
                        CompareRow(
                            "Frame time",
                            "${f(metrics.legacyFrameTimeMs, 2)} ms  (${f(metrics.legacyFps, 0)} fps)",
                            "${f(metrics.nativeFrameTimeMs, 2)} ms  (${f(metrics.nativeFps, 0)} fps, ${f(metrics.frameTimeSpeedup, 2)}x faster)"
                        )
                        CompareRow(
                            "Mesh allocations per mode toggle",
                            "${metrics.legacyMeshAllocationsPerModeToggle}",
                            "${metrics.nativeMeshAllocationsPerModeToggle}"
                        )
                        CompareRow(
                            "Unique meshes",
                            "${metrics.legacyUniqueMeshCount}",
                            "${metrics.nativeUniqueMeshCount}"
                        )
                        Text(
                            "Pooled ECS entities built once: ${metrics.pooledEntityCount}. Peak enabled per mode: " +
                                loads.joinToString(", ") {
                                    "${it.mode.label} ${it.visibleEntities} in ${it.meshMaterialBatches} batches"
                                } +
                                ". The modeled native frame time " +
                                (if (metrics.nativeWithinFrameBudget) "fits" else "exceeds") +
                                " the ${f(metrics.frameBudgetMs, 1)} ms budget of 90 Hz.",
                            style = PicoTheme.typography.bodySmall, color = BODY
                        )
                        Text("Basis: ${metrics.basis}", style = PicoTheme.typography.bodySmall, color = GOLD)
                    }
                    Button(modifier = Modifier.fillMaxWidth(), onClick = { NeuroStore.showPortSubwindow = false }) {
                        Text("Close Port Subwindow", maxLines = 1)
                    }
                }
            }
        }

        // Subwindow 2: White-Matter Connectome & Tract Telemetry
        if (showTracts) {
            Subwindow {
                val tracts = remember { NeuroEngine.TRACTS.map { it to NeuroEngine.tractTelemetry(it) } }
                Column(
                    modifier = Modifier.fillMaxSize().background(Color(0xFF0D1730)).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("White-Matter Connectome & Tract Telemetry", style = PicoTheme.typography.headlineMedium, color = Color.White)
                    Text(
                        "Focus: ${region.fullName} • ${mode.label}. Delay = length / velocity. Representative teaching values.",
                        style = PicoTheme.typography.bodySmall, color = MUTED
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(BG)
                            .padding(12.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        tracts.forEach { (tract, t) ->
                            val isActive = activeTracts.any { it.key == tract.key }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(TILE)
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        t.name,
                                        style = PicoTheme.typography.titleSmall,
                                        color = if (isActive) GOLD else CYAN, maxLines = 1
                                    )
                                    Text(
                                        if (isActive) "ACTIVE" else "idle",
                                        style = PicoTheme.typography.labelSmall,
                                        color = if (isActive) GOLD else MUTED, maxLines = 1
                                    )
                                }
                                Text(t.function, style = PicoTheme.typography.bodySmall, color = BODY)
                                Text(
                                    "Length ${f(t.lengthMm, 1)} mm  |  Velocity ${f(t.conductionVelocityMs, 0)} m/s  |  " +
                                        "Delay ${f(t.conductionDelayMs, 2)} ms  |  Myelination ${f(t.myelinationIndex, 2)}",
                                    style = PicoTheme.typography.bodySmall, color = MINT
                                )
                                Text("Lesion: ${t.lesionDeficit}", style = PicoTheme.typography.bodySmall, color = ROSE)
                            }
                        }
                    }
                    Button(modifier = Modifier.fillMaxWidth(), onClick = { NeuroStore.showTractsSubwindow = false }) {
                        Text("Close Telemetry Subwindow", maxLines = 1)
                    }
                }
            }
        }

        // Subwindow 3: Frontier AI Neuro-Clinical Copilot
        if (showCopilot) {
            Subwindow {
                Column(
                    modifier = Modifier.fillMaxSize().background(Color(0xFF0C152C)).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Frontier AI Neuro-Clinical Copilot", style = PicoTheme.typography.headlineMedium, color = Color.White)
                    Text(
                        "The next question is grounded in ${region.fullName} telemetry (${mode.label}, ${boldTask.label}). " +
                            "Llama 3.3 70B on Cloudflare Workers AI with a deterministic clinical fallback. " +
                            "Educational use only, not medical advice.",
                        style = PicoTheme.typography.bodySmall, color = MUTED
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkbenchButton("copilot_lesion", CopilotTask.LESION.label) { askCopilot(CopilotTask.LESION) }
                        WorkbenchButton("copilot_pathways", "Tracts") { askCopilot(CopilotTask.PATHWAYS) }
                        WorkbenchButton("copilot_fmri", CopilotTask.FMRI.label) { askCopilot(CopilotTask.FMRI) }
                    }
                    if (!copilotLoading && copilotAnswerContext.isNotEmpty()) {
                        Text(copilotAnswerContext, style = PicoTheme.typography.labelMedium, color = CYAN)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(BG)
                            .padding(16.dp)
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = if (copilotLoading) "Querying the Frontier AI Neuro-Clinical Copilot…"
                            else NeuroEngine.sanitizeAiText(copilotAnswer),
                            style = PicoTheme.typography.bodyMedium,
                            color = BODY
                        )
                    }
                    Button(modifier = Modifier.fillMaxWidth(), onClick = { NeuroStore.showCopilotSubwindow = false }) {
                        Text("Close Copilot Subwindow", maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Equal-width button with a fixed single-line label and a semantic id. */
@Composable
private fun RowScope.WorkbenchButton(id: String, label: String, onClick: () -> Unit) {
    Button(
        modifier = Modifier.weight(1f).semantics { contentDescription = id },
        onClick = onClick
    ) { Text(label, maxLines = 1) }
}

@Composable
private fun CompareRow(topic: String, legacy: String, native: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(TILE)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(topic, modifier = Modifier.weight(0.5f), style = PicoTheme.typography.labelMedium, color = Color.White)
        Text(legacy, modifier = Modifier.weight(1f), style = PicoTheme.typography.bodySmall, color = Color(0xFFFBCFE8))
        Text(native, modifier = Modifier.weight(1f), style = PicoTheme.typography.bodySmall, color = Color(0xFFA7F3D0))
    }
}

@Composable
private fun KpiTile(modifier: Modifier, label: String, value: String, caption: String, accent: Color) {
    Column(
        modifier = modifier.clip(RoundedCornerShape(14.dp)).background(TILE).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(label, style = PicoTheme.typography.labelSmall, color = MUTED, maxLines = 1)
        Text(value, style = PicoTheme.typography.titleLarge, color = accent, maxLines = 1)
        Text(caption, style = PicoTheme.typography.labelSmall, color = MUTED, maxLines = 1)
    }
}

// ----------------------------------------------------------------------------------------------
// 2D projections of the atlas
// ----------------------------------------------------------------------------------------------

/** Per-sphere paint shared by both projections: r, g, b, alpha per GYRI entry plus a focused-lobe ring flag. */
private class AtlasPaint(val rgba: FloatArray, val ring: BooleanArray, val pathActive: BooleanArray)

private fun atlasPaint(lobe: LobeId, mode: VisualMode, boldTask: BoldTask): AtlasPaint {
    val gyri = NeuroEngine.GYRI
    val rgba = FloatArray(gyri.size * 4)
    val ring = BooleanArray(gyri.size)
    val heat = FloatArray(3)
    val fmri = mode == VisualMode.FMRI_BOLD
    val glass = mode == VisualMode.CONNECTOME
    for (i in gyri.indices) {
        val s = gyri[i]
        val reg = NeuroEngine.region(s.lobe)
        val selected = s.lobe == lobe
        var r = reg.r
        var g = reg.g
        var b = reg.b
        var a = 1f
        if (s.isSulcusAccent) {
            r = 0.05f
            g = 0.07f
            b = 0.12f
            if (glass) a = 0f
        } else if (fmri) {
            NeuroEngine.heatRamp(NeuroEngine.boldHeat01(NeuroEngine.boldZScore(boldTask, s.lobe, s.hemisphere)), heat)
            r = heat[0]
            g = heat[1]
            b = heat[2]
            // The ring marks the focused lobe in every mode; the heat colour alone shows activation.
            ring[i] = selected
        } else if (glass) {
            a = if (selected) 0.42f else 0.26f
            ring[i] = selected
        } else {
            val dim = if (selected) 1f else 0.70f
            r *= dim
            g *= dim
            b *= dim
            ring[i] = selected
        }
        rgba[4 * i] = r
        rgba[4 * i + 1] = g
        rgba[4 * i + 2] = b
        rgba[4 * i + 3] = a
    }
    val active = NeuroEngine.activeTracts(mode, lobe, boldTask)
    val paths = NeuroEngine.tractPaths()
    val pathActive = BooleanArray(paths.size) { p -> active.any { it.key == paths[p].tract.key } }
    return AtlasPaint(rgba, ring, pathActive)
}

private fun rgba(r: Float, g: Float, b: Float, a: Float = 1f) =
    Color(r.coerceIn(0f, 1f), g.coerceIn(0f, 1f), b.coerceIn(0f, 1f), a.coerceIn(0f, 1f))

/** Sorts [order] so that key[order[0]] <= key[order[1]] <= ...; cheap when the order barely changes. */
private fun sortByKey(order: IntArray, key: FloatArray) {
    for (n in 1 until order.size) {
        val v = order[n]
        var m = n - 1
        while (m >= 0 && key[order[m]] > key[v]) {
            order[m + 1] = order[m]
            m--
        }
        order[m + 1] = v
    }
}

/**
 * Live rotating orthographic projection of the brain: depth-sorted gyrus discs, glowing tract
 * polylines and travelling impulse dots. Yaw and the pulse clock are read only while drawing, so
 * the animation redraws the canvas without recomposing the workbench.
 */
@Composable
private fun BrainCanvas(lobe: LobeId, mode: VisualMode, boldTask: BoldTask, animate: Boolean) {
    val gyri = NeuroEngine.GYRI
    val paths = remember { NeuroEngine.tractPaths() }
    val scaled = remember { NeuroEngine.computeScaledScene() }
    val maxRadiusMm = remember { scaled.targetRadiusM / scaled.metersPerMm }
    val pathDelayMs = remember {
        FloatArray(paths.size) { NeuroEngine.conductionDelayMs(paths[it].lengthMm, paths[it].tract.conductionVelocityMs) }
    }
    val paint = remember(lobe, mode, boldTask) { atlasPaint(lobe, mode, boldTask) }

    val sx = remember { FloatArray(gyri.size) }
    val sy = remember { FloatArray(gyri.size) }
    val depth = remember { FloatArray(gyri.size) }
    val order = remember { IntArray(gyri.size) { it } }
    val out = remember { FloatArray(3) }
    val lineX = remember { FloatArray(paths.maxOf { it.polylineMm.count }) }
    val lineY = remember { FloatArray(paths.maxOf { it.polylineMm.count }) }

    // Starts as a sagittal view of the left hemisphere, then turns about the vertical axis.
    var yaw by remember { mutableFloatStateOf((PI / 2.0).toFloat()) }
    var clock by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(animate) {
        while (animate) {
            delay(40L)
            if (NeuroStore.autoSpin) yaw = (yaw + 0.022f) % (2f * PI.toFloat())
            clock += 0.040f
        }
    }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val yawNow = yaw
        val clockNow = clock
        val cx = size.width * 0.46f
        val cy = size.height * 0.52f
        val unit = minOf(size.width, size.height) * 0.45f / maxRadiusMm
        val glass = mode == VisualMode.CONNECTOME
        val hair = 1.dp.toPx()

        fun project(xMm: Float, yMm: Float, zMm: Float) {
            NeuroEngine.projectYaw(
                xMm - scaled.centerXMm, yMm - scaled.centerYMm, zMm - scaled.centerZMm, yawNow, out
            )
        }

        // Scope reticle
        val reach = maxRadiusMm * unit * 1.04f
        drawCircle(Color(0x2422D3EE), radius = reach, center = Offset(cx, cy), style = Stroke(width = hair))
        drawLine(Color(0x1622D3EE), Offset(cx - reach, cy), Offset(cx + reach, cy), strokeWidth = hair)
        drawLine(Color(0x1622D3EE), Offset(cx, cy - reach), Offset(cx, cy + reach), strokeWidth = hair)

        for (i in gyri.indices) {
            val s = gyri[i]
            project(s.xMm, s.yMm, s.zMm)
            sx[i] = cx + out[0] * unit
            sy[i] = cy - out[1] * unit
            depth[i] = out[2]
        }
        sortByKey(order, depth)

        // Far spheres first, so near ones overlap them
        for (i in order) {
            val a = paint.rgba[4 * i + 3]
            if (a <= 0f) continue
            val shade = 0.58f + 0.42f * ((depth[i] / maxRadiusMm + 1f) / 2f).coerceIn(0f, 1f)
            val r = gyri[i].radiusMm * unit
            val c = Offset(sx[i], sy[i])
            val red = paint.rgba[4 * i] * shade
            val green = paint.rgba[4 * i + 1] * shade
            val blue = paint.rgba[4 * i + 2] * shade
            if (gyri[i].isSulcusAccent) {
                drawCircle(rgba(red, green, blue), radius = r, center = c)
                continue
            }
            if (glass) {
                drawCircle(rgba(red, green, blue, a), radius = r, center = c)
                drawCircle(rgba(red, green, blue, a + 0.30f), radius = r, center = c, style = Stroke(width = hair))
            } else {
                drawCircle(rgba(red * 0.55f, green * 0.55f, blue * 0.55f), radius = r, center = c)
                drawCircle(rgba(red, green, blue), radius = r * 0.88f, center = Offset(c.x - r * 0.07f, c.y - r * 0.08f))
                drawCircle(rgba(1f, 1f, 1f, 0.16f * shade), radius = r * 0.40f, center = Offset(c.x - r * 0.30f, c.y - r * 0.32f))
            }
            if (paint.ring[i]) {
                drawCircle(rgba(1f, 1f, 1f, if (glass) 0.55f else 0.36f), radius = r, center = c, style = Stroke(width = hair * 1.5f))
            }
        }

        // Tracts: a wide translucent glow pass under a thin bright core pass.
        // Connectome mode shows every tract; the other modes overlay only the active ones.
        for (pass in 0..1) {
            for (p in paths.indices) {
                val on = paint.pathActive[p]
                if (!glass && !on) continue
                val line = paths[p].polylineMm
                for (k in 0 until line.count) {
                    project(line.x(k), line.y(k), line.z(k))
                    lineX[k] = cx + out[0] * unit
                    lineY[k] = cy - out[1] * unit
                }
                val base = if (on) GOLD else CYAN
                val width = if (pass == 0) (if (on) 9f else 6f) * hair else (if (on) 3f else 2f) * hair
                val alpha = if (pass == 0) (if (on) 0.26f else 0.14f) else (if (on) 1f else 0.75f)
                val stroke = base.copy(alpha = if (glass) alpha else alpha * 0.85f)
                for (k in 0 until line.count - 1) {
                    drawLine(
                        stroke, Offset(lineX[k], lineY[k]), Offset(lineX[k + 1], lineY[k + 1]),
                        strokeWidth = width, cap = StrokeCap.Round
                    )
                }
            }
        }

        // Action-potential dots glide along the active pathways, faster on faster tracts
        for (p in paths.indices) {
            if (!paint.pathActive[p]) continue
            for (j in 0 until NeuroEngine.PULSES_PER_PATH) {
                NeuroEngine.pointAlongPath(paths[p].polylineMm, NeuroEngine.pulsePhase(clockNow, pathDelayMs[p], j), out)
                project(out[0], out[1], out[2])
                val o = Offset(cx + out[0] * unit, cy - out[1] * unit)
                drawCircle(GOLD.copy(alpha = 0.35f), radius = 7f * hair, center = o)
                drawCircle(Color.White, radius = 2.8f * hair, center = o)
            }
        }
    }
}

/** Static axial (top-down) projection for the corner inset: left on the left, anterior up. */
@Composable
private fun AxialCanvas(lobe: LobeId, mode: VisualMode, boldTask: BoldTask) {
    val gyri = NeuroEngine.GYRI
    val paths = remember { NeuroEngine.tractPaths() }
    val scaled = remember { NeuroEngine.computeScaledScene() }
    val maxRadiusMm = remember { scaled.targetRadiusM / scaled.metersPerMm }
    val paint = remember(lobe, mode, boldTask) { atlasPaint(lobe, mode, boldTask) }
    // Inferior spheres first, so superior ones overlap them when seen from above
    val order = remember { gyri.indices.sortedBy { gyri[it].zMm }.toIntArray() }
    val out = remember { FloatArray(3) }

    Canvas(modifier = Modifier.fillMaxSize()) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val unit = minOf(size.width, size.height) * 0.46f / maxRadiusMm
        val glass = mode == VisualMode.CONNECTOME
        val hair = 1.dp.toPx()

        fun project(xMm: Float, yMm: Float, zMm: Float): Offset {
            NeuroEngine.projectAxial(xMm - scaled.centerXMm, yMm - scaled.centerYMm, zMm - scaled.centerZMm, out)
            return Offset(cx + out[0] * unit, cy - out[1] * unit)
        }

        for (i in order) {
            val a = paint.rgba[4 * i + 3]
            if (a <= 0f) continue
            val s = gyri[i]
            val c = project(s.xMm, s.yMm, s.zMm)
            val shade = 0.55f + 0.45f * ((out[2] / maxRadiusMm + 1f) / 2f).coerceIn(0f, 1f)
            val r = s.radiusMm * unit
            drawCircle(
                rgba(paint.rgba[4 * i] * shade, paint.rgba[4 * i + 1] * shade, paint.rgba[4 * i + 2] * shade, a),
                radius = r, center = c
            )
            if (paint.ring[i] && !s.isSulcusAccent) {
                drawCircle(rgba(1f, 1f, 1f, 0.40f), radius = r, center = c, style = Stroke(width = hair))
            }
        }

        for (p in paths.indices) {
            val on = paint.pathActive[p]
            if (!glass && !on) continue
            val line = paths[p].polylineMm
            val stroke = (if (on) GOLD else CYAN).copy(alpha = if (on) 0.95f else 0.60f)
            for (k in 0 until line.count - 1) {
                val from = project(line.x(k), line.y(k), line.z(k))
                val to = project(line.x(k + 1), line.y(k + 1), line.z(k + 1))
                drawLine(stroke, from, to, strokeWidth = (if (on) 2f else 1.2f) * hair, cap = StrokeCap.Round)
            }
        }
    }
}
