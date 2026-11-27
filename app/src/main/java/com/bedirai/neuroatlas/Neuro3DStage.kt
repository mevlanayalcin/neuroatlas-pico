package com.bedirai.neuroatlas

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.ecs.CollisionComponent
import com.pico.spatial.core.ecs.DirectionalLightComponent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.InteractableComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.PointLightComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.BlendingMode
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.PhysicallyBasedMaterial
import com.pico.spatial.core.ecs.resource.PhysicsMaterialResource
import com.pico.spatial.core.ecs.resource.ShapeResource
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.EulerAngles
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.ui.design.Badge
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.windows.Toolbar
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialDragGesture
import com.pico.spatial.ui.foundation.gesture.detectSpatialScaleGesture
import com.pico.spatial.ui.platform.containers.LocalSpatialNavigator
import com.pico.spatial.ui.platform.containers.SpatialNavigator
import com.pico.spatial.ui.platform.containers.StageStyle
import com.pico.spatial.ui.platform.containers.WindowContainerScope
import kotlin.math.max
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

const val WINDOW_CONTAINER_3D_VOLUME = "neuro_3d_volume"
const val STAGE_ID = "neuro_3d_stage"
const val VOLUME_INSTANCE_ID = "neuro_volume_main"
private const val STAGE_PANEL_ATTACHMENT_ID = "neuro_stage_panel"
private const val VOLUME_HUD_ATTACHMENT_ID = "neuro_volume_hud"

/** Opacity of the glass cortex in Connectome mode, the focused lobe included. */
private const val GLASS_OPACITY = 0.26f
private const val HALO_OPACITY = 0.22f

/** A halo shell is this much larger than the gyrus it wraps. */
private const val HALO_SCALE = 1.14f

/** Tube and pulse radii in atlas millimetres, so they scale with the brain. */
private const val TRACT_ACTIVE_RADIUS_MM = 1.7f
private const val TRACT_IDLE_RADIUS_MM = 1.0f
private const val PULSE_RADIUS_MM = 2.8f

/** Accent point lights of the focused lobe; an unused light of the pool is switched to zero intensity. */
private const val ACCENT_LIGHT_INTENSITY = 3.0f
private const val ACCENT_LIGHT_RANGE_M = 0.8f

private class NeuroSceneHandles(
    val sceneRoot: Entity,
    val spinGroup: Entity,
    val scaled: ScaledBrain,
    /** Opaque gyrus spheres; entity k draws GYRI[SCENE_GYRUS_INDICES[k]]. */
    val gyri: List<ModelEntity>,
    /** Transparent twins of [gyri], shown instead of them in Connectome mode. */
    val glassGyri: List<ModelEntity>,
    /** One opaque and one glass material per NeuroEngine.CORTEX_GROUPS entry. */
    val cortexMats: List<PhysicallyBasedMaterial>,
    val glassMats: List<PhysicallyBasedMaterial>,
    val sulci: List<ModelEntity>,
    val brainstem: List<ModelEntity>,
    val glassBrainstem: List<ModelEntity>,
    val tractSegments: List<ModelEntity>,
    /** Path index (into NeuroEngine.tractPaths()) and length in metres of every tube segment. */
    val segmentPath: IntArray,
    val segmentLengthM: FloatArray,
    /** Tract index (into NeuroEngine.TRACTS) of every path. */
    val tractOfPath: IntArray,
    /** One emissive material per tract, so active tracts glow gold and the others neon cyan. */
    val tractMats: List<PhysicallyBasedMaterial>,
    val pulses: List<ModelEntity>,
    val halos: List<ModelEntity>,
    val haloMat: PhysicallyBasedMaterial,
    /** NeuroEngine.ACCENT_LIGHT_POOL point lights, placed from NeuroEngine.accentLightsMm. */
    val accentLights: List<Entity>,
    val hudAttachment: Entity?,
    val meshesToClose: List<MeshResource>,
    /** Every material of the scene, closed with the meshes when the scene is disposed. */
    val materialsToClose: List<PhysicallyBasedMaterial>,
    val collisionShape: ShapeResource,
    val physicsMaterial: PhysicsMaterialResource
) {
    /** "<lobe>|<mode>|<boldTask>" of the last full pool update, so per-frame updates stay cheap. */
    var appliedKey: String = ""

    /** Paths whose pulses are travelling, and the conduction delay that sets their speed. */
    val pathPulsing = BooleanArray(tractOfPath.size)
    val pathDelayMs = FloatArray(tractOfPath.size)
    var pulsesActive = false

    val tractActive = BooleanArray(tractMats.size)
    val rgb = FloatArray(3)
    val point = FloatArray(3)
}

private fun color(r: Float, g: Float, b: Float, a: Float = 1f) = Color4(r, g, b, a)

/**
 * Height argument for a brainstem capsule. It is never below the capsule's own diameter (plus a
 * small margin), so the mesh is valid whether the SDK reads height as the full length or as the
 * cylindrical section between the two caps.
 */
private fun capsuleHeightM(axisLengthM: Float, radiusM: Float): Float = max(axisLengthM, radiusM * 2.08f)

/** Creates every mesh, material and entity of the brain once. Nothing is allocated afterwards. */
private fun buildNeuroScene(
    content: com.pico.spatial.core.container.SpatialViewContent,
    rootPos: Vector3,
    targetRadiusM: Float,
    hudEntity: Entity?
): NeuroSceneHandles {
    val meshes = mutableListOf<MeshResource>()
    fun track(m: MeshResource): MeshResource {
        meshes.add(m)
        return m
    }
    val materials = mutableListOf<PhysicallyBasedMaterial>()
    fun material(blending: BlendingMode): PhysicallyBasedMaterial =
        PhysicallyBasedMaterial.create(blending).also { materials.add(it) }

    val sb = NeuroEngine.computeScaledScene(targetRadiusM)
    val atlas = NeuroEngine.GYRI
    val groups = NeuroEngine.CORTEX_GROUPS
    val noTurn = EulerAngles(0f, 0f, 0f)

    val root = Entity().apply {
        setName("neuro_root")
        components.set(TransformComponent(rootPos, noTurn, Vector3(1f)))
    }

    // 2 directional lights (warm key + cool rim); the accent point lights follow the focused lobe
    root.addChild(Entity().apply {
        setName("neuro_key_light")
        components.set(TransformComponent(Vector3(1.0f, 0.9f, 0.8f), EulerAngles(-36f, 38f, 0f), Vector3(1f)))
        components.set(DirectionalLightComponent(color(1.0f, 0.96f, 0.90f), 3.2f))
    })
    root.addChild(Entity().apply {
        setName("neuro_rim_light")
        components.set(TransformComponent(Vector3(-0.8f, -0.3f, -0.7f), EulerAngles(18f, -145f, 0f), Vector3(1f)))
        components.set(DirectionalLightComponent(color(0.36f, 0.66f, 1.0f), 1.5f))
    })

    val spin = Entity().apply {
        setName("neuro_spin_group")
        components.set(TransformComponent(Vector3.ZERO, noTurn, Vector3(1f)))
    }
    root.addChild(spin)

    // Children of the spin group, so each light stays over its lobe while the brain turns
    val accentLights = List(NeuroEngine.ACCENT_LIGHT_POOL) { i ->
        Entity().apply {
            setName("neuro_accent_light_$i")
            components.set(TransformComponent(Vector3(0f, targetRadiusM, 0f), noTurn, Vector3(1f)))
            components.set(PointLightComponent(color(0.36f, 0.62f, 0.98f), 0f, ACCENT_LIGHT_RANGE_M))
            spin.addChild(this)
        }
    }

    // Unit meshes: per-entity scale yields any radius / length without allocating new geometry
    val sphereMesh = track(MeshResource.createSphere(1f))
    val cylMesh = track(MeshResource.createCylinder(height = 1f, radius = 1f))

    // (a) + (b) cortex: one opaque and one glass material per (lobe, hemisphere) group
    val cortexMats = groups.map { g ->
        val reg = NeuroEngine.region(g.lobe)
        material(BlendingMode.OPAQUE).apply {
            setBaseColor(color(reg.r, reg.g, reg.b))
            setEmissiveColor(color(reg.r * 0.08f, reg.g * 0.08f, reg.b * 0.08f))
            setMetallic(0.04f)
            setRoughness(0.45f)
        }
    }
    val glassMats = groups.map { g ->
        val reg = NeuroEngine.region(g.lobe)
        material(BlendingMode.TRANSPARENT).apply {
            setBaseColor(color(reg.r, reg.g, reg.b, GLASS_OPACITY))
            setEmissiveColor(color(reg.r * 0.16f, reg.g * 0.16f, reg.b * 0.16f, GLASS_OPACITY))
            setOpacity(GLASS_OPACITY)
            setDepthWrite(false)
            setMetallic(0.10f)
            setRoughness(0.18f)
        }
    }

    fun sphereTransform(atlasIndex: Int) = TransformComponent(
        Vector3(sb.sphereX(atlasIndex), sb.sphereY(atlasIndex), sb.sphereZ(atlasIndex)),
        noTurn,
        Vector3(sb.sphereRadiusM(atlasIndex))
    )

    val gyrusIndex = NeuroEngine.SCENE_GYRUS_INDICES
    fun groupOf(k: Int): Int {
        val s = atlas[gyrusIndex[k]]
        return NeuroEngine.cortexGroupIndex(s.lobe, s.hemisphere)
    }
    val gyri = List(NeuroEngine.GYRUS_POOL) { k ->
        ModelEntity(sphereMesh, cortexMats[groupOf(k)]).apply {
            setName("neuro_gyrus_$k")
            components.set(sphereTransform(gyrusIndex[k]))
            enabled = false
            spin.addChild(this)
        }
    }
    val glassGyri = List(NeuroEngine.GLASS_GYRUS_POOL) { k ->
        ModelEntity(sphereMesh, glassMats[groupOf(k)]).apply {
            setName("neuro_glass_gyrus_$k")
            components.set(sphereTransform(gyrusIndex[k]))
            enabled = false
            spin.addChild(this)
        }
    }

    // (c) sulcus accents: small dark spheres seated in the landmark grooves
    val sulcusMat = material(BlendingMode.OPAQUE).apply {
        setBaseColor(color(0.07f, 0.08f, 0.13f))
        setMetallic(0.0f)
        setRoughness(0.85f)
    }
    val sulcusIndex = NeuroEngine.SCENE_SULCUS_INDICES
    val sulci = List(NeuroEngine.SULCUS_POOL) { k ->
        ModelEntity(sphereMesh, sulcusMat).apply {
            setName("neuro_sulcus_$k")
            components.set(sphereTransform(sulcusIndex[k]))
            enabled = false
            spin.addChild(this)
        }
    }

    // (d) brainstem: midbrain stalk cylinder, pons and medulla capsules (the thalamus pair is in the gyri)
    val stemGroup = NeuroEngine.cortexGroupIndex(LobeId.BRAINSTEM, Hemisphere.MIDLINE)
    val stemGeometry = List(NeuroEngine.BRAINSTEM_SEGMENT_POOL) { i ->
        NeuroEngine.segmentGeometry(
            sb.brainstemAx(i), sb.brainstemAy(i), sb.brainstemAz(i),
            sb.brainstemBx(i), sb.brainstemBy(i), sb.brainstemBz(i)
        )
    }
    val stemMeshes = List(NeuroEngine.BRAINSTEM_SEGMENT_POOL) { i ->
        val r = sb.brainstemRadiusM(i)
        if (NeuroEngine.brainstemSegments[i].name == "Midbrain") {
            track(MeshResource.createCylinder(height = stemGeometry[i].length, radius = r))
        } else {
            track(MeshResource.createCapsule(height = capsuleHeightM(stemGeometry[i].length, r), radius = r))
        }
    }
    fun stemTransform(i: Int): TransformComponent {
        val g = stemGeometry[i]
        return TransformComponent(Vector3(g.mx, g.my, g.mz), Quat(g.qx, g.qy, g.qz, g.qw), Vector3(1f))
    }
    val brainstem = List(NeuroEngine.BRAINSTEM_SEGMENT_POOL) { i ->
        ModelEntity(stemMeshes[i], cortexMats[stemGroup]).apply {
            setName("neuro_brainstem_$i")
            components.set(stemTransform(i))
            enabled = false
            spin.addChild(this)
        }
    }
    val glassBrainstem = List(NeuroEngine.GLASS_BRAINSTEM_SEGMENT_POOL) { i ->
        ModelEntity(stemMeshes[i], glassMats[stemGroup]).apply {
            setName("neuro_glass_brainstem_$i")
            components.set(stemTransform(i))
            enabled = false
            spin.addChild(this)
        }
    }

    // (e) white-matter tracts: unit cylinders placed along every polyline segment
    val paths = NeuroEngine.tractPaths()
    val tractOfPath = IntArray(paths.size) { p -> NeuroEngine.TRACTS.indexOfFirst { it.key == paths[p].tract.key } }
    val tractMats = NeuroEngine.TRACTS.map {
        material(BlendingMode.OPAQUE).apply {
            setBaseColor(color(0.18f, 0.90f, 1.0f))
            setEmissiveColor(color(0.10f, 0.52f, 0.60f))
            setMetallic(0.10f)
            setRoughness(0.30f)
        }
    }
    val segmentPath = IntArray(NeuroEngine.TRACT_SEGMENT_POOL)
    val segmentLengthM = FloatArray(NeuroEngine.TRACT_SEGMENT_POOL)
    val idleRadius = sb.metersPerMm * TRACT_IDLE_RADIUS_MM
    val tractSegments = ArrayList<ModelEntity>(NeuroEngine.TRACT_SEGMENT_POOL)
    for (p in paths.indices) {
        val line = sb.pathsM[p]
        for (i in 0 until line.segmentCount) {
            val s = tractSegments.size
            if (s >= NeuroEngine.TRACT_SEGMENT_POOL) break
            val g = NeuroEngine.segmentGeometry(
                line.x(i), line.y(i), line.z(i), line.x(i + 1), line.y(i + 1), line.z(i + 1)
            )
            segmentPath[s] = p
            segmentLengthM[s] = g.length
            tractSegments.add(
                ModelEntity(cylMesh, tractMats[tractOfPath[p]]).apply {
                    setName("neuro_tract_${paths[p].tract.key}_$s")
                    components.set(
                        TransformComponent(
                            Vector3(g.mx, g.my, g.mz),
                            Quat(g.qx, g.qy, g.qz, g.qw),
                            Vector3(idleRadius, g.length, idleRadius)
                        )
                    )
                    enabled = false
                    spin.addChild(this)
                }
            )
        }
    }

    // (f) synaptic impulse spheres, PULSES_PER_PATH per path
    val pulseMat = material(BlendingMode.OPAQUE).apply {
        setBaseColor(color(1.0f, 0.98f, 0.86f))
        setEmissiveColor(color(1.0f, 0.92f, 0.62f))
        setMetallic(0.0f)
        setRoughness(0.25f)
    }
    val pulseRadius = sb.metersPerMm * PULSE_RADIUS_MM
    val pulses = List(NeuroEngine.PULSE_POOL) { k ->
        ModelEntity(sphereMesh, pulseMat).apply {
            setName("neuro_pulse_$k")
            components.set(TransformComponent(Vector3.ZERO, noTurn, Vector3(pulseRadius)))
            enabled = false
            spin.addChild(this)
        }
    }

    // (g) halo shells that wrap the focused lobe in every visual mode
    val haloMat = material(BlendingMode.TRANSPARENT).apply {
        setBaseColor(color(0.36f, 0.62f, 0.98f, HALO_OPACITY))
        setEmissiveColor(color(0.22f, 0.37f, 0.59f, HALO_OPACITY))
        setOpacity(HALO_OPACITY)
        setDepthWrite(false)
        setRoughness(0.2f)
    }
    val halos = List(NeuroEngine.HALO_POOL) { k ->
        ModelEntity(sphereMesh, haloMat).apply {
            setName("neuro_halo_$k")
            enabled = false
            spin.addChild(this)
        }
    }

    val collisionSize = targetRadiusM * 2.4f
    val collisionShape = ShapeResource.createBox(Vector3(collisionSize, collisionSize, collisionSize))
    val physicsMaterial = PhysicsMaterialResource()
    root.components.set(InteractableComponent())
    root.components.set(CollisionComponent(listOf(collisionShape), physicsMaterial))

    content.addEntity(root)

    val handles = NeuroSceneHandles(
        sceneRoot = root, spinGroup = spin, scaled = sb,
        gyri = gyri, glassGyri = glassGyri, cortexMats = cortexMats, glassMats = glassMats,
        sulci = sulci, brainstem = brainstem, glassBrainstem = glassBrainstem,
        tractSegments = tractSegments, segmentPath = segmentPath, segmentLengthM = segmentLengthM,
        tractOfPath = tractOfPath, tractMats = tractMats, pulses = pulses,
        halos = halos, haloMat = haloMat, accentLights = accentLights, hudAttachment = hudEntity,
        meshesToClose = meshes, materialsToClose = materials,
        collisionShape = collisionShape, physicsMaterial = physicsMaterial
    )
    for (p in paths.indices) {
        handles.pathDelayMs[p] = NeuroEngine.conductionDelayMs(paths[p].lengthMm, paths[p].tract.conductionVelocityMs)
    }
    return handles
}

private fun Entity.place(pos: Vector3, scale: Vector3) {
    components[TransformComponent::class.java]?.apply {
        setPosition(pos)
        setScaleVector(scale)
    }
}

/**
 * Re-targets the pooled entities for lobe + mode + BOLD task. Only enabled flags, material colours
 * and a few transforms change; no mesh, material or entity is created here.
 * NeuroEngine.enabledPoolEntities repeats the enabled counts of this function for the port audit
 * and its unit test, so the two change together.
 */
private fun applyNeuroPools(h: NeuroSceneHandles, lobe: LobeId, mode: VisualMode, boldTask: BoldTask) {
    val sb = h.scaled
    val groups = NeuroEngine.CORTEX_GROUPS
    val connectome = mode == VisualMode.CONNECTOME
    val fmri = mode == VisualMode.FMRI_BOLD
    val rgb = h.rgb

    // Cortex colours: lobe palette (Anatomical), glass (Connectome) or the BOLD heat ramp (fMRI)
    groups.forEachIndexed { g, group ->
        val reg = NeuroEngine.region(group.lobe)
        val isSelected = group.lobe == lobe
        if (connectome) {
            // The focused lobe glows more; its density stays at GLASS_OPACITY so the tracts inside
            // it remain visible through the glass and the halo shells.
            val e = if (isSelected) 0.60f else 0.16f
            h.glassMats[g].setEmissiveColor(color(reg.r * e, reg.g * e, reg.b * e, GLASS_OPACITY))
        } else if (fmri) {
            val t = NeuroEngine.boldHeat01(NeuroEngine.boldZScore(boldTask, group.lobe, group.hemisphere))
            NeuroEngine.heatRamp(t, rgb)
            val e = 0.12f + 0.55f * t
            h.cortexMats[g].apply {
                setBaseColor(color(rgb[0], rgb[1], rgb[2]))
                setEmissiveColor(color(rgb[0] * e, rgb[1] * e, rgb[2] * e))
            }
        } else {
            val b = if (isSelected) 1f else 0.80f
            val e = if (isSelected) 0.45f else 0.08f
            h.cortexMats[g].apply {
                setBaseColor(color(reg.r * b, reg.g * b, reg.b * b))
                setEmissiveColor(color(reg.r * e, reg.g * e, reg.b * e))
            }
        }
    }

    h.gyri.forEach { it.enabled = !connectome }
    h.sulci.forEach { it.enabled = !connectome }
    h.brainstem.forEach { it.enabled = !connectome }
    h.glassGyri.forEach { it.enabled = connectome }
    h.glassBrainstem.forEach { it.enabled = connectome }

    // Tracts: active bundles glow gold and thicken, the others stay thin neon cyan
    val active = NeuroEngine.activeTracts(mode, lobe, boldTask)
    NeuroEngine.TRACTS.forEachIndexed { t, tract ->
        val on = active.any { it.key == tract.key }
        h.tractActive[t] = on
        if (connectome) {
            h.tractMats[t].apply {
                if (on) {
                    setBaseColor(color(1.0f, 0.80f, 0.22f))
                    setEmissiveColor(color(1.0f, 0.70f, 0.16f))
                } else {
                    setBaseColor(color(0.18f, 0.90f, 1.0f))
                    setEmissiveColor(color(0.10f, 0.52f, 0.60f))
                }
            }
        }
    }
    h.tractSegments.forEachIndexed { s, e ->
        if (connectome) {
            val on = h.tractActive[h.tractOfPath[h.segmentPath[s]]]
            val r = sb.metersPerMm * (if (on) TRACT_ACTIVE_RADIUS_MM else TRACT_IDLE_RADIUS_MM)
            e.components[TransformComponent::class.java]?.setScaleVector(Vector3(r, h.segmentLengthM[s], r))
        }
        e.enabled = connectome
    }

    // Impulse spheres travel only along active pathways
    h.pulsesActive = false
    for (p in h.tractOfPath.indices) {
        val on = connectome && h.tractActive[h.tractOfPath[p]]
        h.pathPulsing[p] = on
        if (on) h.pulsesActive = true
        for (j in 0 until NeuroEngine.PULSES_PER_PATH) {
            val k = p * NeuroEngine.PULSES_PER_PATH + j
            if (k < h.pulses.size) h.pulses[k].enabled = on
        }
    }

    // Halo shells wrap the focused lobe in every mode: its gyri in both hemispheres, plus the
    // segment meshes for the brainstem.
    var used = 0
    fun halo(x: Float, y: Float, z: Float, radiusM: Float) {
        if (used >= h.halos.size) return
        h.halos[used].place(Vector3(x, y, z), Vector3(radiusM * HALO_SCALE))
        h.halos[used].enabled = true
        used++
    }
    for (i in NeuroEngine.haloGyrusIndices(lobe)) {
        halo(sb.sphereX(i), sb.sphereY(i), sb.sphereZ(i), sb.sphereRadiusM(i))
    }
    if (lobe == LobeId.BRAINSTEM) {
        for (i in 0 until sb.brainstemSegmentCount) {
            halo(
                (sb.brainstemAx(i) + sb.brainstemBx(i)) / 2f,
                (sb.brainstemAy(i) + sb.brainstemBy(i)) / 2f,
                (sb.brainstemAz(i) + sb.brainstemBz(i)) / 2f,
                sb.brainstemRadiusM(i) * 1.1f
            )
        }
    }
    for (j in used until h.halos.size) h.halos[j].enabled = false

    // Highlight tint: the lobe colour, or neutral white in fMRI mode, where colour encodes the z-score.
    if (fmri) {
        rgb[0] = 0.92f
        rgb[1] = 0.96f
        rgb[2] = 1.0f
    } else {
        val reg = NeuroEngine.region(lobe)
        rgb[0] = reg.r
        rgb[1] = reg.g
        rgb[2] = reg.b
    }
    h.haloMat.apply {
        setBaseColor(color(rgb[0], rgb[1], rgb[2], HALO_OPACITY))
        setEmissiveColor(color(rgb[0] * 0.6f, rgb[1] * 0.6f, rgb[2] * 0.6f, HALO_OPACITY))
        setOpacity(HALO_OPACITY)
    }

    // Accent lights: one outside each hemisphere cluster of the focused lobe, or a single one for a
    // midline structure. NeuroEngine.accentLightsMm owns the placement.
    val lights = NeuroEngine.accentLightsMm(lobe)
    val v = h.point
    h.accentLights.forEachIndexed { i, entity ->
        val light = entity.components[PointLightComponent::class.java]
        if (i < lights.size) {
            sb.toScene(lights[i][0], lights[i][1], lights[i][2], v)
            entity.components[TransformComponent::class.java]?.setPosition(Vector3(v[0], v[1], v[2]))
            light?.color = color(rgb[0], rgb[1], rgb[2])
            light?.intensity = ACCENT_LIGHT_INTENSITY
        } else {
            light?.intensity = 0f
        }
    }
}

private fun applyNeuroState(
    h: NeuroSceneHandles,
    lobe: LobeId,
    mode: VisualMode,
    boldTask: BoldTask,
    pitchDeg: Float,
    yawDeg: Float,
    scale: Float,
    pulseClockS: Float
) {
    val key = "${lobe.name}|${mode.name}|${boldTask.name}"
    if (key != h.appliedKey) {
        applyNeuroPools(h, lobe, mode, boldTask)
        h.appliedKey = key
    }
    h.spinGroup.components[TransformComponent::class.java]?.apply {
        setEulerAngles(EulerAngles(pitchDeg, yawDeg, 0f))
        setScaleVector(Vector3(scale))
    }
    if (h.pulsesActive) {
        val p3 = h.point
        for (p in h.pathPulsing.indices) {
            if (!h.pathPulsing[p]) continue
            for (j in 0 until NeuroEngine.PULSES_PER_PATH) {
                val k = p * NeuroEngine.PULSES_PER_PATH + j
                if (k >= h.pulses.size) break
                NeuroEngine.pointAlongPath(h.scaled.pathsM[p], NeuroEngine.pulsePhase(pulseClockS, h.pathDelayMs[p], j), p3)
                h.pulses[k].components[TransformComponent::class.java]?.setPosition(Vector3(p3[0], p3[1], p3[2]))
            }
        }
    }
}

private fun disposeScene(h: NeuroSceneHandles?) {
    h ?: return
    h.hudAttachment?.removeFromParent()
    h.sceneRoot.removeFromParent()
    h.sceneRoot.takeIf { it.valid }?.destroy()
    h.collisionShape.takeIf { it.valid }?.close()
    h.physicsMaterial.takeIf { it.valid }?.close()
    h.meshesToClose.forEach { m -> m.takeIf { it.valid }?.close() }
    h.materialsToClose.forEach { m -> m.takeIf { it.valid }?.close() }
}

/** Shared SpatialView host used by the Mixed stage and the volumetric container. */
@Composable
private fun NeuroSpatialScene(
    modifier: Modifier,
    rootPos: Vector3,
    targetRadiusM: Float,
    panelId: String,
    panelPos: Vector3,
    panelEuler: EulerAngles,
    panelScale: Vector3,
    initialYaw: Float,
    onOpen: (Boolean) -> Unit,
    panelContent: @Composable () -> Unit
) {
    val context = LocalContext.current
    val lobe = NeuroStore.selectedLobe
    val mode = NeuroStore.visualMode
    val boldTask = NeuroStore.boldTask
    val autoSpin = NeuroStore.autoSpin

    var handles by remember { mutableStateOf<NeuroSceneHandles?>(null) }
    var yaw by remember { mutableFloatStateOf(initialYaw) }
    var pitch by remember { mutableFloatStateOf(10f) }
    var userScale by remember { mutableFloatStateOf(1f) }
    var isScaling by remember { mutableStateOf(false) }
    var pulseClock by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(autoSpin) {
        while (true) {
            delay(33L)
            if (autoSpin && !isScaling) yaw = (yaw + 0.55f) % 360f
            // Only moving pulses need the clock; without them a still scene triggers no updates.
            if (handles?.pulsesActive == true) pulseClock += 0.033f
        }
    }

    DisposableEffect(Unit) {
        onOpen(true)
        onDispose {
            onOpen(false)
            disposeScene(handles)
            handles = null
        }
    }

    SpatialView(
        modifier = modifier
            .pointerInput(Unit) {
                detectSpatialDragGesture(
                    targetedToEntity = handles?.sceneRoot?.let { TargetEntity.hit(it) },
                    context = context,
                    onDrag = { drag ->
                        if (!isScaling) {
                            yaw = (yaw + drag.dragAmount.x * 160f) % 360f
                            pitch = (pitch - drag.dragAmount.y * 120f).coerceIn(-75f, 75f)
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                detectSpatialScaleGesture(
                    targetedToEntity = handles?.sceneRoot?.let { TargetEntity.hit(it) },
                    context = context,
                    onScaleStart = { isScaling = true },
                    onScaleEnd = { isScaling = false },
                    onScale = { sv -> userScale = (userScale * sv.scaleValue).coerceIn(0.4f, 2.2f) }
                )
            },
        initial = { content, attachments ->
            val panel = attachments.entity(panelId)?.apply {
                components[TransformComponent::class.java]?.apply {
                    setPosition(panelPos)
                    setEulerAngles(panelEuler)
                    setScaleVector(panelScale)
                }
                content.addEntity(this)
            }
            val h = buildNeuroScene(content, rootPos, targetRadiusM, panel)
            applyNeuroState(h, lobe, mode, boldTask, pitch, yaw, userScale, pulseClock)
            handles = h
        },
        update = { _, _ ->
            handles?.let { applyNeuroState(it, lobe, mode, boldTask, pitch, yaw, userScale, pulseClock) }
        },
        attachments = {
            AttachmentPanel(id = panelId) { panelContent() }
        }
    )
}

/** Fixed-label button: the label never changes with selection, so the row never reflows. */
@Composable
private fun RowScope.HudButton(id: String, label: String, onClick: () -> Unit) {
    Button(
        modifier = Modifier.weight(1f).semantics { contentDescription = id },
        onClick = onClick
    ) { Text(label, maxLines = 1) }
}

@Composable
private fun HudLobeRow(lobes: List<Pair<LobeId, String>>) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        lobes.forEach { (lobe, id) -> HudButton(id, lobe.label) { NeuroStore.select(lobe) } }
    }
}

@Composable
fun NeuroMixedStage() {
    val spatialNavigator = LocalSpatialNavigator.current
    val scope = rememberCoroutineScope()
    val f = NeuroEngine::formatFixed
    val lobe = NeuroStore.selectedLobe
    val region = NeuroStore.region
    val mode = NeuroStore.visualMode
    val boldTask = NeuroStore.boldTask
    val telemetry = NeuroStore.telemetry
    val tractNames = NeuroStore.activeTracts.joinToString(", ") { it.name }.ifEmpty { "none" }
    val autoSpin = NeuroStore.autoSpin

    NeuroSpatialScene(
        modifier = Modifier,
        rootPos = Vector3(-0.34f, 1.40f, -1.72f),
        targetRadiusM = 0.30f,
        panelId = STAGE_PANEL_ATTACHMENT_ID,
        panelPos = Vector3(0.68f, 1.42f, -1.78f),
        panelEuler = EulerAngles(0f, -16f, 0f),
        panelScale = Vector3(1.42f),
        initialYaw = 205f,
        onOpen = { NeuroStore.isMixedStageOpen = it }
    ) {
        Column(
            modifier = Modifier
                .width(480.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Color(0xF00A1226))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // The badge shares the label row, so the lobe name below keeps the full panel width
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "NEUROATLAS XR • 3D MIXED STAGE",
                    style = PicoTheme.typography.labelMedium, color = Color(0xFF22D3EE), maxLines = 1
                )
                Badge { Text(mode.label, maxLines = 1) }
            }
            Text(region.fullName, style = PicoTheme.typography.headlineSmall, color = Color.White, maxLines = 1)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF14203D))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    "Volume ${f(telemetry.lobeVolumeCm3, 0)} cm³  |  BOLD z ${f(telemetry.boldZScore, 2)}",
                    style = PicoTheme.typography.titleSmall, color = Color.White, maxLines = 1
                )
                Text(
                    "${boldTask.label}  |  neural latency ${f(telemetry.boldLatencyMs, 2)} ms",
                    style = PicoTheme.typography.bodySmall, color = Color(0xFFFBBF24), maxLines = 1
                )
                Text(
                    "Conduction ${f(telemetry.meanConductionVelocityMs, 1)} m/s mean  |  ${telemetry.activeTractCount} active tract(s)",
                    style = PicoTheme.typography.bodySmall, color = Color(0xFF67E8F9), maxLines = 1
                )
                Text(tractNames, style = PicoTheme.typography.bodySmall, color = Color(0xFFA7F3D0), maxLines = 2)
            }

            Text("Lobe Focus: ${lobe.label}", style = PicoTheme.typography.labelMedium, color = Color(0xFF94A3B8), maxLines = 1)
            HudLobeRow(
                listOf(
                    LobeId.FRONTAL to "stage_lobe_frontal",
                    LobeId.PARIETAL to "stage_lobe_parietal",
                    LobeId.TEMPORAL to "stage_lobe_temporal"
                )
            )
            HudLobeRow(
                listOf(
                    LobeId.OCCIPITAL to "stage_lobe_occipital",
                    LobeId.CEREBELLUM to "stage_lobe_cerebellum",
                    LobeId.BRAINSTEM to "stage_lobe_brainstem"
                )
            )

            Text("Visual Mode: ${mode.label}", style = PicoTheme.typography.labelMedium, color = Color(0xFF94A3B8), maxLines = 1)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HudButton("stage_mode_anatomy", VisualMode.ANATOMICAL.shortLabel) { NeuroStore.setMode(VisualMode.ANATOMICAL) }
                HudButton("stage_mode_tracts", VisualMode.CONNECTOME.shortLabel) { NeuroStore.setMode(VisualMode.CONNECTOME) }
                HudButton("stage_mode_fmri", VisualMode.FMRI_BOLD.shortLabel) { NeuroStore.setMode(VisualMode.FMRI_BOLD) }
            }

            Button(
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "stage_spin" },
                onClick = { NeuroStore.autoSpin = !NeuroStore.autoSpin }
            ) { Text(if (autoSpin) "Spin ON" else "Spin OFF", maxLines = 1) }

            Button(
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "stage_exit_btn" },
                onClick = {
                    scope.launch {
                        NeuroStore.isMixedStageOpen = false
                        spatialNavigator.closeStage()
                        spatialNavigator.restoreWindowContainer()
                    }
                }
            ) { Text("Return to Workbench", maxLines = 1) }
        }
    }
}

@Composable
fun WindowContainerScope.NeuroVolume(modifier: Modifier = Modifier) {
    val spatialNavigator = LocalSpatialNavigator.current
    val f = NeuroEngine::formatFixed
    val region = NeuroStore.region
    val mode = NeuroStore.visualMode
    val boldTask = NeuroStore.boldTask
    val telemetry = NeuroStore.telemetry
    val autoSpin = NeuroStore.autoSpin

    Box(modifier = modifier) {
        NeuroSpatialScene(
            modifier = Modifier,
            rootPos = Vector3(0f, -0.02f, -0.10f),
            targetRadiusM = 0.28f,
            panelId = VOLUME_HUD_ATTACHMENT_ID,
            panelPos = Vector3(0f, 0.36f, -0.05f),
            panelEuler = EulerAngles(0f, 0f, 0f),
            panelScale = Vector3(1f),
            initialYaw = 205f,
            onOpen = { NeuroStore.isVolumeOpen = it }
        ) {
            Column(
                modifier = Modifier
                    .width(460.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xE60A1226))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "3D VOLUME • ${region.id.label}",
                        style = PicoTheme.typography.titleMedium, color = Color.White, maxLines = 1
                    )
                    Badge { Text(mode.label, maxLines = 1) }
                }
                Text(
                    "Volume ${f(telemetry.lobeVolumeCm3, 0)} cm³ | BOLD z ${f(telemetry.boldZScore, 2)} (${boldTask.label})",
                    style = PicoTheme.typography.bodySmall, color = Color(0xFFFBBF24), maxLines = 1
                )
                Text(
                    "Conduction ${f(telemetry.meanConductionVelocityMs, 1)} m/s | ${telemetry.activeTractCount} active tract(s)",
                    style = PicoTheme.typography.bodySmall, color = Color(0xFF67E8F9), maxLines = 1
                )
            }
        }

        Toolbar(cornerSize = 48.dp) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    modifier = Modifier.semantics { contentDescription = "volume_next_lobe" },
                    onClick = { NeuroStore.cycleLobe() }
                ) { Text("Next Lobe", maxLines = 1) }
                Button(
                    modifier = Modifier.semantics { contentDescription = "volume_cycle_mode" },
                    onClick = { NeuroStore.cycleMode() }
                ) { Text(mode.shortLabel, maxLines = 1) }
                Button(
                    modifier = Modifier.semantics { contentDescription = "volume_spin" },
                    onClick = { NeuroStore.autoSpin = !NeuroStore.autoSpin }
                ) { Text(if (autoSpin) "Spin: ON" else "Spin: OFF", maxLines = 1) }
                Button(
                    modifier = Modifier.semantics { contentDescription = "volume_close" },
                    onClick = {
                        NeuroStore.isVolumeOpen = false
                        spatialNavigator.closeWindowContainer(WINDOW_CONTAINER_3D_VOLUME, VOLUME_INSTANCE_ID)
                    }
                ) { Text("Close 3D", maxLines = 1) }
            }
        }
    }
}

/** Opens or closes the Mixed-Reality stage following the documented PICO sequence. */
suspend fun toggleMixedStage(spatialNavigator: SpatialNavigator) {
    if (NeuroStore.isMixedStageOpen) {
        NeuroStore.isMixedStageOpen = false
        spatialNavigator.closeStage()
        spatialNavigator.restoreWindowContainer()
    } else {
        if (NeuroStore.isVolumeOpen) {
            spatialNavigator.closeWindowContainer(WINDOW_CONTAINER_3D_VOLUME, VOLUME_INSTANCE_ID)
            NeuroStore.isVolumeOpen = false
        }
        spatialNavigator.openStage(STAGE_ID, StageStyle.Mixed)
        NeuroStore.isMixedStageOpen = true
        delay(150L)
        spatialNavigator.minimizeWindowContainer()
    }
}
