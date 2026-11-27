package com.bedirai.neuroatlas

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Shared reactive store synchronising the planar workbench, detached Subwindows,
 * the volumetric WindowContainer and the Mixed-Reality 3D Stage.
 */
object NeuroStore {
    var selectedLobe by mutableStateOf(LobeId.FRONTAL)
    var visualMode by mutableStateOf(VisualMode.ANATOMICAL)
    var boldTask by mutableStateOf(BoldTask.LANGUAGE)
    var autoSpin by mutableStateOf(true)

    var isMixedStageOpen by mutableStateOf(false)
    var isVolumeOpen by mutableStateOf(false)
    var showPortSubwindow by mutableStateOf(false)
    var showTractsSubwindow by mutableStateOf(false)
    var showCopilotSubwindow by mutableStateOf(false)

    val region: BrainRegion get() = NeuroEngine.region(selectedLobe)
    val telemetry: LobeTelemetry get() = NeuroEngine.lobeTelemetry(selectedLobe, visualMode, boldTask)
    val activeTracts: List<TractDef> get() = NeuroEngine.activeTracts(visualMode, selectedLobe, boldTask)

    fun select(lobe: LobeId) {
        selectedLobe = lobe
    }

    fun cycleLobe() {
        val all = LobeId.values()
        selectedLobe = all[(selectedLobe.ordinal + 1) % all.size]
    }

    fun cycleMode() {
        val all = VisualMode.values()
        visualMode = all[(visualMode.ordinal + 1) % all.size]
    }

    /** Selecting fMRI while already in fMRI advances to the next BOLD task, so all four are reachable. */
    fun setMode(mode: VisualMode) {
        if (mode == VisualMode.FMRI_BOLD && visualMode == VisualMode.FMRI_BOLD) {
            cycleBoldTask()
        } else {
            visualMode = mode
        }
    }

    fun cycleBoldTask() {
        val all = BoldTask.values()
        boldTask = all[(boldTask.ordinal + 1) % all.size]
    }
}
