package com.bedirai.neuroatlas

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * NeuroEngine: pure-Kotlin neuroanatomy, connectome, fMRI BOLD and scene math for NeuroAtlas XR.
 *
 * This file imports only kotlin.* so every function runs in plain JVM unit tests.
 *
 * Coordinate convention (MNI / Talairach style, millimetres):
 *   x = left (-) / right (+), y = posterior (-) / anterior (+), z = inferior (-) / superior (+),
 *   origin near the anterior commissure.
 *
 * The sphere atlas is a stylised teaching model. Lobe volumes, conduction velocities and BOLD
 * weights are representative textbook values for education, not patient measurements.
 */

enum class LobeId(val key: String, val label: String) {
    FRONTAL("frontal", "Frontal"),
    PARIETAL("parietal", "Parietal"),
    TEMPORAL("temporal", "Temporal"),
    OCCIPITAL("occipital", "Occipital"),
    CEREBELLUM("cerebellum", "Cerebellum"),
    BRAINSTEM("brainstem", "Brainstem")
}

enum class Hemisphere { LEFT, RIGHT, MIDLINE }

enum class VisualMode(val label: String, val shortLabel: String, val key: String) {
    ANATOMICAL("Anatomical", "Anatomy", "anatomy"),
    CONNECTOME("Connectome", "Tracts", "tracts"),
    FMRI_BOLD("fMRI BOLD", "fMRI", "fmri")
}

enum class BoldTask(val label: String) {
    LANGUAGE("Language Task"),
    VISUAL_SPATIAL("Visual-Spatial"),
    MOTOR("Motor Execution"),
    RESTING_DMN("Resting DMN")
}

/** One of the six modelled regions. [volumeCm3] is a representative adult bilateral total. */
data class BrainRegion(
    val id: LobeId,
    val fullName: String,
    val functions: String,
    val clinicalSummary: String,
    val lesionDeficit: String,
    val volumeCm3: Float,
    val r: Float,
    val g: Float,
    val b: Float
)

/** One sphere of the sculpted brain. Sulcus accents are small dark spheres seated in a groove. */
data class GyrusSphere(
    val name: String,
    val lobe: LobeId,
    val hemisphere: Hemisphere,
    val xMm: Float,
    val yMm: Float,
    val zMm: Float,
    val radiusMm: Float,
    val isSulcusAccent: Boolean
)

/** Axis segment of the brainstem, rendered as a capsule or cylinder between A (rostral) and B (caudal). */
data class BrainstemSegment(
    val name: String,
    val axMm: Float,
    val ayMm: Float,
    val azMm: Float,
    val bxMm: Float,
    val byMm: Float,
    val bzMm: Float,
    val radiusMm: Float
) {
    /** Axis length between the two end points (the cylinder section of a capsule). */
    val heightMm: Float
        get() {
            val dx = bxMm - axMm
            val dy = byMm - ayMm
            val dz = bzMm - azMm
            return sqrt(dx * dx + dy * dy + dz * dz)
        }
}

/**
 * Polyline with precomputed cumulative arc lengths so [NeuroEngine.pointAlongPath] never allocates.
 * [points] holds interleaved x, y, z triples in any unit (mm for the atlas, metres for the scene).
 */
class Polyline(val points: FloatArray) {
    init {
        require(points.size % 3 == 0) { "points must hold x,y,z triples" }
    }

    val count: Int = points.size / 3

    /** cumulative[i] = arc length from point 0 to point i. */
    val cumulative: FloatArray = FloatArray(count)
    val length: Float

    init {
        var acc = 0f
        for (i in 1 until count) {
            val dx = points[3 * i] - points[3 * i - 3]
            val dy = points[3 * i + 1] - points[3 * i - 2]
            val dz = points[3 * i + 2] - points[3 * i - 1]
            acc += sqrt(dx * dx + dy * dy + dz * dz)
            cumulative[i] = acc
        }
        length = acc
    }

    val segmentCount: Int get() = if (count > 0) count - 1 else 0
    fun x(i: Int): Float = points[3 * i]
    fun y(i: Int): Float = points[3 * i + 1]
    fun z(i: Int): Float = points[3 * i + 2]
}

data class TractNode(val label: String, val xMm: Float, val yMm: Float, val zMm: Float)

/**
 * White-matter tract definition.
 *
 * [nodes] is the ordered polyline as declared on [side] (LEFT for lateralised bundles, MIDLINE for
 * the corpus callosum, which is its own mirror). When [bilateral] is true a mirrored RIGHT path is
 * generated as well. [connects] holds the lobes of the two terminations ([originLobe] and
 * [terminalLobe]) plus cortical hubs on the way; [related] holds lobes whose white matter the bundle
 * crosses or whose loop it feeds without terminating there.
 */
data class TractDef(
    val key: String,
    val name: String,
    val function: String,
    val lesionDeficit: String,
    val bilateral: Boolean,
    val side: Hemisphere,
    val nodes: List<TractNode>,
    val originLobe: LobeId,
    val terminalLobe: LobeId,
    val connects: Set<LobeId>,
    val related: Set<LobeId>,
    /** Representative conduction velocity for the fibre class, metres per second. */
    val conductionVelocityMs: Float,
    /** Relative myelination, 0 (unmyelinated) to 1 (heavily myelinated). */
    val myelinationIndex: Float,
    val r: Float,
    val g: Float,
    val b: Float
)

/** One concrete 3D path of a tract in one hemisphere. */
class TractPath(val tract: TractDef, val hemisphere: Hemisphere, val polylineMm: Polyline) {
    val lengthMm: Float get() = polylineMm.length
    val segmentCount: Int get() = polylineMm.segmentCount
}

data class TractTelemetry(
    val name: String,
    val function: String,
    val lengthMm: Float,
    val conductionVelocityMs: Float,
    val conductionDelayMs: Float,
    val myelinationIndex: Float,
    val lesionDeficit: String
)

/** The four workbench KPIs plus the latency shown next to the z-score. */
data class LobeTelemetry(
    val lobe: LobeId,
    val mode: VisualMode,
    val task: BoldTask,
    val lobeVolumeCm3: Float,
    val boldZScore: Float,
    val boldLatencyMs: Float,
    val meanConductionVelocityMs: Float,
    val activeTractCount: Int
)

/** Midpoint, length and the shortest-arc unit quaternion rotating +Y onto the segment direction. */
class SegmentGeometry(
    val mx: Float,
    val my: Float,
    val mz: Float,
    val length: Float,
    val qx: Float,
    val qy: Float,
    val qz: Float,
    val qw: Float
)

data class PoolSizes(
    val gyri: Int,
    val sulci: Int,
    val tractSegments: Int,
    val pulses: Int,
    val halos: Int,
    val brainstemSegments: Int,
    /** Transparent twins of the gyrus spheres, shown instead of the opaque ones in Connectome mode. */
    val glassGyri: Int,
    /** Transparent twins of the brainstem segments. */
    val glassBrainstemSegments: Int
) {
    val total: Int
        get() = gyri + sulci + tractSegments + pulses + halos + brainstemSegments + glassGyri + glassBrainstemSegments
}

/** One shared-material group of the 3D scene: a lobe in one hemisphere, or its midline members. */
data class CortexGroup(val lobe: LobeId, val hemisphere: Hemisphere)

/**
 * Modeled render load of one visual mode in its busiest reachable state: the pooled entities that
 * are enabled with [peakLobe] focused, and the mesh + material batches among them.
 */
data class SceneLoad(
    val mode: VisualMode,
    val peakLobe: LobeId,
    val visibleEntities: Int,
    val meshMaterialBatches: Int
)

/**
 * Atlas scaled into PICO scene metres. Sphere indices match [NeuroEngine.GYRI], path indices match
 * [NeuroEngine.tractPaths] and brainstem indices match [NeuroEngine.brainstemSegments].
 */
class ScaledBrain(
    val targetRadiusM: Float,
    val metersPerMm: Float,
    val centerXMm: Float,
    val centerYMm: Float,
    val centerZMm: Float,
    private val sphereCentersM: FloatArray,
    private val sphereRadiiM: FloatArray,
    val pathsM: List<Polyline>,
    private val brainstemM: FloatArray
) {
    val sphereCount: Int get() = sphereRadiiM.size
    fun sphereX(i: Int): Float = sphereCentersM[3 * i]
    fun sphereY(i: Int): Float = sphereCentersM[3 * i + 1]
    fun sphereZ(i: Int): Float = sphereCentersM[3 * i + 2]
    fun sphereRadiusM(i: Int): Float = sphereRadiiM[i]

    /** Largest distance from the brain centre to any sphere surface, metres. */
    fun maxSurfaceRadiusM(): Float {
        var m = 0f
        for (i in 0 until sphereCount) {
            val x = sphereX(i)
            val y = sphereY(i)
            val z = sphereZ(i)
            val r = sqrt(x * x + y * y + z * z) + sphereRadiiM[i]
            if (r > m) m = r
        }
        return m
    }

    /** Maps any atlas point in mm into this scene (recentred, rotated, scaled). Writes out[0..2]. */
    fun toScene(xMm: Float, yMm: Float, zMm: Float, out: FloatArray) {
        NeuroEngine.mniToScene(xMm - centerXMm, yMm - centerYMm, zMm - centerZMm, metersPerMm, out)
    }

    val brainstemSegmentCount: Int get() = brainstemM.size / 7
    fun brainstemAx(i: Int): Float = brainstemM[7 * i]
    fun brainstemAy(i: Int): Float = brainstemM[7 * i + 1]
    fun brainstemAz(i: Int): Float = brainstemM[7 * i + 2]
    fun brainstemBx(i: Int): Float = brainstemM[7 * i + 3]
    fun brainstemBy(i: Int): Float = brainstemM[7 * i + 4]
    fun brainstemBz(i: Int): Float = brainstemM[7 * i + 5]
    fun brainstemRadiusM(i: Int): Float = brainstemM[7 * i + 6]
}

/**
 * XR port audit figures: legacy WebXR / Three.js DOM scene graph versus the native PICO OS 6
 * Spatial SDK 6.2.8 build. Every figure is a modeled design estimate, see [basis].
 */
data class PortMetrics(
    val legacyDrawCalls: Int,
    val nativeDrawCalls: Int,
    val legacyFrameTimeMs: Float,
    val nativeFrameTimeMs: Float,
    val legacyMeshAllocationsPerModeToggle: Int,
    val nativeMeshAllocationsPerModeToggle: Int,
    val pooledEntityCount: Int,
    val legacyUniqueMeshCount: Int,
    val nativeUniqueMeshCount: Int,
    val frameBudgetMs: Float,
    val basis: String
) {
    val legacyFps: Float get() = 1000f / legacyFrameTimeMs
    val nativeFps: Float get() = 1000f / nativeFrameTimeMs
    val drawCallReduction: Float get() = legacyDrawCalls.toFloat() / nativeDrawCalls.toFloat()
    val frameTimeSpeedup: Float get() = legacyFrameTimeMs / nativeFrameTimeMs
    val nativeWithinFrameBudget: Boolean get() = nativeFrameTimeMs <= frameBudgetMs
}

data class PortAuditRow(val topic: String, val legacyWebXr: String, val nativePico: String)

object NeuroEngine {

    // ------------------------------------------------------------------------------------------
    // Entity pool sizing: single source of truth for the 3D stage.
    // ------------------------------------------------------------------------------------------
    // The atlas is static, so every pool is sized exactly to what Neuro3DStage builds once; the
    // poolSizesMatchTheBuiltScene unit test keeps these constants equal to requiredPoolSizes().
    const val GYRUS_POOL = 60
    const val GLASS_GYRUS_POOL = 60
    const val SULCUS_POOL = 24
    const val TRACT_SEGMENT_POOL = 38
    const val PULSE_POOL = 24
    const val HALO_POOL = 16
    const val BRAINSTEM_SEGMENT_POOL = 3
    const val GLASS_BRAINSTEM_SEGMENT_POOL = 3
    const val PULSES_PER_PATH = 3
    const val POOLED_ENTITY_TOTAL =
        GYRUS_POOL + GLASS_GYRUS_POOL + SULCUS_POOL + TRACT_SEGMENT_POOL + PULSE_POOL + HALO_POOL +
            BRAINSTEM_SEGMENT_POOL + GLASS_BRAINSTEM_SEGMENT_POOL

    /**
     * Shared meshes of the native build: unit sphere, unit cylinder and one mesh per brainstem
     * segment (midbrain cylinder, pons capsule, medulla capsule).
     */
    const val NATIVE_UNIQUE_MESHES = 2 + BRAINSTEM_SEGMENT_POOL

    /** Accent point lights the 3D stage builds once: one per hemisphere of the focused lobe. */
    const val ACCENT_LIGHT_POOL = 2

    /** Gap in atlas mm between the outer surface of a focused cluster and its accent light. */
    const val ACCENT_LIGHT_CLEARANCE_MM = 20f

    /** A hemisphere cluster gets its own accent light when its centroid is at least this far off the midline. */
    const val ACCENT_LIGHT_MIN_LATERAL_MM = 10f

    // ------------------------------------------------------------------------------------------
    // Regions
    // ------------------------------------------------------------------------------------------
    val LOBES: List<BrainRegion> = listOf(
        BrainRegion(
            LobeId.FRONTAL, "Prefrontal / Frontal Lobe",
            "Executive function, Broca's area (speech production), primary motor cortex",
            "Plans, decides and initiates voluntary movement. Broca's area in the left inferior frontal gyrus " +
                "drives speech production and the precentral gyrus holds the primary motor map.",
            "Dysexecutive syndrome, expressive (Broca) aphasia, contralateral hemiparesis",
            440f, 0.36f, 0.62f, 0.98f
        ),
        BrainRegion(
            LobeId.PARIETAL, "Parietal Lobe",
            "Somatosensory integration, spatial attention, visuomotor mapping",
            "Integrates touch, proprioception and vision into a body-centred map of space. The postcentral gyrus " +
                "holds the primary somatosensory cortex and the right inferior parietal lobule steers spatial attention.",
            "Contralateral sensory loss, hemispatial neglect, apraxia, Gerstmann syndrome",
            225f, 0.98f, 0.76f, 0.28f
        ),
        BrainRegion(
            LobeId.TEMPORAL, "Temporal Lobe",
            "Auditory processing, Wernicke's area (language comprehension), hippocampal memory",
            "Decodes sound and language and binds new episodic memories. Wernicke's area sits in the left posterior " +
                "superior temporal gyrus and the hippocampus lies in the medial temporal wall.",
            "Receptive (Wernicke) aphasia, anterograde amnesia, contralateral upper quadrantanopia",
            230f, 0.34f, 0.84f, 0.56f
        ),
        BrainRegion(
            LobeId.OCCIPITAL, "Occipital Lobe",
            "Primary visual cortex V1 to V4: retinotopy, form, colour and motion analysis",
            "Receives the retinotopic visual map at the calcarine cortex (V1) and passes it through V2 to V4 " +
                "for form and colour analysis.",
            "Contralateral homonymous hemianopia, cortical blindness, visual agnosia",
            115f, 0.96f, 0.45f, 0.60f
        ),
        BrainRegion(
            LobeId.CEREBELLUM, "Cerebellum",
            "Fine motor coordination, balance, motor learning and timing",
            "Compares intended with actual movement and corrects the error in real time. Each hemisphere tunes the " +
                "limbs on its own side and the midline vermis stabilises gait and posture.",
            "Ipsilateral limb ataxia, intention tremor, dysmetria, wide-based gait",
            140f, 0.72f, 0.55f, 0.96f
        ),
        BrainRegion(
            LobeId.BRAINSTEM, "Brainstem & Thalamus Relay",
            "Autonomic homeostasis, arousal, cranial nerve nuclei, thalamic sensory gateway",
            "Midbrain, pons and medulla regulate breathing, heart rate and arousal and carry every long tract. " +
                "The paired thalami relay nearly all sensory input to the cortex.",
            "Crossed cranial nerve and long tract signs, coma, locked-in syndrome, thalamic sensory loss",
            40f, 0.95f, 0.60f, 0.36f
        )
    )

    fun region(lobe: LobeId): BrainRegion = LOBES.first { it.id == lobe }

    // ------------------------------------------------------------------------------------------
    // Sculpted bilateral sphere atlas
    // ------------------------------------------------------------------------------------------
    private class HemiSpec(
        val name: String,
        val lobe: LobeId,
        val lateralMm: Float,
        val yMm: Float,
        val zMm: Float,
        val radiusMm: Float
    )

    /** One hemisphere, given as lateral distance from the midline. Mirrored into LEFT and RIGHT. */
    private val HEMISPHERE_GYRI: List<HemiSpec> = listOf(
        // Frontal (8)
        HemiSpec("Frontal pole and medial prefrontal cortex", LobeId.FRONTAL, 16f, 54f, 6f, 18f),
        HemiSpec("Superior frontal gyrus (anterior)", LobeId.FRONTAL, 16f, 38f, 38f, 20f),
        HemiSpec("Superior frontal gyrus (posterior)", LobeId.FRONTAL, 17f, 10f, 56f, 20f),
        HemiSpec("Middle frontal gyrus", LobeId.FRONTAL, 38f, 30f, 28f, 20f),
        HemiSpec("Inferior frontal gyrus (Broca's area on the left)", LobeId.FRONTAL, 48f, 20f, 10f, 16f),
        HemiSpec("Precentral gyrus (primary motor cortex)", LobeId.FRONTAL, 36f, -12f, 56f, 18f),
        HemiSpec("Orbitofrontal cortex", LobeId.FRONTAL, 24f, 36f, -12f, 16f),
        HemiSpec("Ventral premotor cortex", LobeId.FRONTAL, 50f, -2f, 32f, 17f),
        // Parietal (6)
        HemiSpec("Postcentral gyrus (primary somatosensory cortex)", LobeId.PARIETAL, 38f, -32f, 56f, 18f),
        HemiSpec("Superior parietal lobule", LobeId.PARIETAL, 22f, -56f, 58f, 19f),
        HemiSpec("Supramarginal gyrus", LobeId.PARIETAL, 52f, -34f, 34f, 17f),
        HemiSpec("Angular gyrus", LobeId.PARIETAL, 46f, -62f, 34f, 17f),
        HemiSpec("Precuneus", LobeId.PARIETAL, 10f, -62f, 44f, 16f),
        HemiSpec("Posterior cingulate cortex", LobeId.PARIETAL, 8f, -46f, 28f, 14f),
        // Temporal (6)
        HemiSpec("Temporal pole", LobeId.TEMPORAL, 42f, 6f, -26f, 15f),
        HemiSpec("Superior temporal gyrus (anterior)", LobeId.TEMPORAL, 54f, -8f, -6f, 15f),
        HemiSpec("Superior temporal gyrus (posterior, Wernicke's area on the left)", LobeId.TEMPORAL, 56f, -38f, 12f, 14f),
        HemiSpec("Middle temporal gyrus", LobeId.TEMPORAL, 56f, -30f, -12f, 15f),
        HemiSpec("Inferior temporal gyrus", LobeId.TEMPORAL, 48f, -42f, -24f, 15f),
        HemiSpec("Hippocampus and parahippocampal gyrus", LobeId.TEMPORAL, 30f, -22f, -18f, 14f),
        // Occipital (4)
        HemiSpec("Occipital pole and calcarine cortex (V1)", LobeId.OCCIPITAL, 14f, -93f, 6f, 14f),
        HemiSpec("Cuneus (V2 to V3)", LobeId.OCCIPITAL, 11f, -82f, 26f, 15f),
        HemiSpec("Lateral occipital cortex (V3 to V4)", LobeId.OCCIPITAL, 34f, -82f, 10f, 17f),
        HemiSpec("Lingual gyrus (V2)", LobeId.OCCIPITAL, 18f, -74f, -6f, 15f),
        // Cerebellum (4)
        HemiSpec("Cerebellar hemisphere (lateral)", LobeId.CEREBELLUM, 34f, -66f, -36f, 20f),
        HemiSpec("Cerebellar hemisphere (posterior lobe)", LobeId.CEREBELLUM, 22f, -80f, -34f, 17f),
        HemiSpec("Cerebellar hemisphere (anterior lobe)", LobeId.CEREBELLUM, 20f, -52f, -30f, 16f),
        HemiSpec("Cerebellar tonsil", LobeId.CEREBELLUM, 16f, -60f, -46f, 14f),
        // Thalamus pair, grouped with the brainstem relay
        HemiSpec("Thalamus", LobeId.BRAINSTEM, 14f, -21f, 4f, 12f)
    )

    /** Midline structures: x is exactly 0. */
    private val MIDLINE_GYRI: List<HemiSpec> = listOf(
        HemiSpec("Midbrain", LobeId.BRAINSTEM, 0f, -28f, -12f, 11f),
        HemiSpec("Pons", LobeId.BRAINSTEM, 0f, -26f, -32f, 13f),
        HemiSpec("Medulla oblongata", LobeId.BRAINSTEM, 0f, -37f, -49f, 9f),
        HemiSpec("Cerebellar vermis (superior)", LobeId.CEREBELLUM, 0f, -62f, -24f, 13f),
        HemiSpec("Cerebellar vermis (inferior)", LobeId.CEREBELLUM, 0f, -72f, -40f, 13f)
    )

    /** Small dark accent spheres seated in the three landmark sulci of one hemisphere. */
    private val HEMISPHERE_SULCI: List<HemiSpec> = listOf(
        HemiSpec("Central sulcus", LobeId.FRONTAL, 24f, -22f, 63.5f, 4f),
        HemiSpec("Central sulcus", LobeId.FRONTAL, 37f, -22f, 71f, 4f),
        HemiSpec("Central sulcus", LobeId.FRONTAL, 50f, -22f, 63.5f, 4f),
        HemiSpec("Central sulcus", LobeId.FRONTAL, 56f, -18f, 37f, 4f),
        HemiSpec("Central sulcus", LobeId.FRONTAL, 57f, -18f, 31f, 4f),
        HemiSpec("Sylvian fissure", LobeId.TEMPORAL, 54f, 5f, 2f, 4f),
        HemiSpec("Sylvian fissure", LobeId.TEMPORAL, 58f, -10f, 9f, 4f),
        HemiSpec("Sylvian fissure", LobeId.TEMPORAL, 60f, -24f, 17f, 4f),
        HemiSpec("Sylvian fissure", LobeId.TEMPORAL, 64f, -37f, 24f, 4f),
        HemiSpec("Parieto-occipital sulcus", LobeId.OCCIPITAL, 4f, -72.5f, 34.5f, 4f),
        HemiSpec("Parieto-occipital sulcus", LobeId.OCCIPITAL, 10.5f, -77.5f, 40f, 4f),
        HemiSpec("Parieto-occipital sulcus", LobeId.OCCIPITAL, 18f, -73f, 35f, 4f)
    )

    private fun buildGyri(): List<GyrusSphere> {
        val out = ArrayList<GyrusSphere>()
        fun mirror(specs: List<HemiSpec>, accent: Boolean) {
            for (s in specs) {
                out.add(GyrusSphere(s.name, s.lobe, Hemisphere.LEFT, -s.lateralMm, s.yMm, s.zMm, s.radiusMm, accent))
                out.add(GyrusSphere(s.name, s.lobe, Hemisphere.RIGHT, s.lateralMm, s.yMm, s.zMm, s.radiusMm, accent))
            }
        }
        mirror(HEMISPHERE_GYRI, false)
        for (s in MIDLINE_GYRI) {
            out.add(GyrusSphere(s.name, s.lobe, Hemisphere.MIDLINE, 0f, s.yMm, s.zMm, s.radiusMm, false))
        }
        mirror(HEMISPHERE_SULCI, true)
        return out
    }

    /** All spheres: gyri (LEFT/RIGHT interleaved), midline structures, then sulcus accents. */
    val GYRI: List<GyrusSphere> = buildGyri()

    /** Brainstem axis for capsule / cylinder meshes, rostral to caudal. */
    val brainstemSegments: List<BrainstemSegment> = listOf(
        BrainstemSegment("Midbrain", 0f, -27f, -3f, 0f, -27f, -21f, 10f),
        BrainstemSegment("Pons", 0f, -25f, -23f, 0f, -27f, -40f, 13f),
        BrainstemSegment("Medulla oblongata", 0f, -31f, -41f, 0f, -38f, -52f, 7f)
    )

    /**
     * The midbrain, pons and medulla exist both as midline spheres in [GYRI] (used by the lobe
     * centroid, the bounds and the 2D canvas) and as [brainstemSegments]. The 3D stage draws them
     * once, as the segment meshes, and skips these spheres.
     */
    fun isDrawnAsBrainstemSegment(s: GyrusSphere): Boolean =
        !s.isSulcusAccent && s.lobe == LobeId.BRAINSTEM && s.hemisphere == Hemisphere.MIDLINE

    /** Indices into [GYRI] of the spheres the 3D stage draws as gyrus sphere entities. */
    val SCENE_GYRUS_INDICES: IntArray =
        GYRI.indices.filter { !GYRI[it].isSulcusAccent && !isDrawnAsBrainstemSegment(GYRI[it]) }.toIntArray()

    /** Indices into [GYRI] of the sulcus accent spheres. */
    val SCENE_SULCUS_INDICES: IntArray = GYRI.indices.filter { GYRI[it].isSulcusAccent }.toIntArray()

    /**
     * Material groups of the 3D scene in first-appearance order: every (lobe, hemisphere) pair that
     * owns a non-accent sphere. (BRAINSTEM, MIDLINE) is the group of the brainstem segment meshes.
     */
    val CORTEX_GROUPS: List<CortexGroup> =
        GYRI.filter { !it.isSulcusAccent }.map { CortexGroup(it.lobe, it.hemisphere) }.distinct()

    /** Index into [CORTEX_GROUPS], or -1 when the pair owns no sphere. */
    fun cortexGroupIndex(lobe: LobeId, hemisphere: Hemisphere): Int =
        CORTEX_GROUPS.indexOfFirst { it.lobe == lobe && it.hemisphere == hemisphere }

    /** Indices into [GYRI] of the drawn gyrus spheres (both hemispheres) that get a halo shell when the lobe is focused. */
    fun haloGyrusIndices(lobe: LobeId): IntArray = SCENE_GYRUS_INDICES.filter { GYRI[it].lobe == lobe }.toIntArray()

    /** Halo shells needed to wrap a focused lobe: one per drawn gyrus sphere, plus the brainstem segments. */
    fun haloCount(lobe: LobeId): Int =
        haloGyrusIndices(lobe).size + (if (lobe == LobeId.BRAINSTEM) brainstemSegments.size else 0)

    /**
     * Non-accent spheres of a lobe. LEFT and RIGHT include the lobe's midline members (the vermis
     * belongs to both cerebellar halves, the brainstem axis to both sides). MIDLINE selects the
     * whole bilateral structure.
     */
    fun lobeSpheres(lobe: LobeId, hemisphere: Hemisphere): List<GyrusSphere> =
        GYRI.filter {
            !it.isSulcusAccent && it.lobe == lobe &&
                (hemisphere == Hemisphere.MIDLINE || it.hemisphere == hemisphere || it.hemisphere == Hemisphere.MIDLINE)
        }

    /** Volume-weighted (radius cubed) centroid of [lobeSpheres] as (x, y, z) in mm. */
    fun lobeCentroidMm(lobe: LobeId, hemisphere: Hemisphere): FloatArray {
        val spheres = lobeSpheres(lobe, hemisphere)
        var sx = 0.0
        var sy = 0.0
        var sz = 0.0
        var sw = 0.0
        for (s in spheres) {
            val w = s.radiusMm.toDouble().pow(3)
            sx += w * s.xMm
            sy += w * s.yMm
            sz += w * s.zMm
            sw += w
        }
        if (sw <= 0.0) return floatArrayOf(0f, 0f, 0f)
        return floatArrayOf((sx / sw).toFloat(), (sy / sw).toFloat(), (sz / sw).toFloat())
    }

    /** Radius of the sphere around [lobeCentroidMm] that encloses every sphere surface of the cluster. */
    fun lobeBoundingRadiusMm(lobe: LobeId, hemisphere: Hemisphere): Float {
        val c = lobeCentroidMm(lobe, hemisphere)
        var m = 0f
        for (s in lobeSpheres(lobe, hemisphere)) {
            m = max(m, euclideanMm(c[0], c[1], c[2], s.xMm, s.yMm, s.zMm) + s.radiusMm)
        }
        return m
    }

    /** True when the point lies inside (or within [toleranceMm] of) any gyrus sphere of the lobe. */
    fun isInsideLobe(lobe: LobeId, xMm: Float, yMm: Float, zMm: Float, toleranceMm: Float = 0f): Boolean =
        lobeSpheres(lobe, Hemisphere.MIDLINE).any {
            euclideanMm(xMm, yMm, zMm, it.xMm, it.yMm, it.zMm) <= it.radiusMm + toleranceMm
        }

    /** Centre of the atlas bounding box as (x, y, z) in mm: the point [computeScaledScene] recentres on. */
    fun atlasCenterMm(): FloatArray {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var minZ = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var maxZ = -Float.MAX_VALUE
        for (s in GYRI) {
            minX = min(minX, s.xMm - s.radiusMm); maxX = max(maxX, s.xMm + s.radiusMm)
            minY = min(minY, s.yMm - s.radiusMm); maxY = max(maxY, s.yMm + s.radiusMm)
            minZ = min(minZ, s.zMm - s.radiusMm); maxZ = max(maxZ, s.zMm + s.radiusMm)
        }
        return floatArrayOf((minX + maxX) / 2f, (minY + maxY) / 2f, (minZ + maxZ) / 2f)
    }

    /**
     * Accent light positions for a focused lobe as (x, y, z) in atlas mm. A lobe whose hemisphere
     * centroid lies at least [ACCENT_LIGHT_MIN_LATERAL_MM] off the midline gets one light per
     * hemisphere (left first, then its exact mirror); a midline structure gets a single light.
     * Each light sits on the ray from the atlas centre through its cluster centroid, [clearanceMm]
     * beyond the farthest surface of that cluster along the ray. It is therefore outside the
     * tissue and never closer than [clearanceMm] to a sphere of its own cluster.
     */
    fun accentLightsMm(lobe: LobeId, clearanceMm: Float = ACCENT_LIGHT_CLEARANCE_MM): List<FloatArray> {
        if (abs(lobeCentroidMm(lobe, Hemisphere.LEFT)[0]) < ACCENT_LIGHT_MIN_LATERAL_MM) {
            return listOf(accentLightMm(lobe, Hemisphere.MIDLINE, clearanceMm))
        }
        val left = accentLightMm(lobe, Hemisphere.LEFT, clearanceMm)
        return listOf(left, floatArrayOf(-left[0], left[1], left[2]))
    }

    private fun accentLightMm(lobe: LobeId, hemisphere: Hemisphere, clearanceMm: Float): FloatArray {
        val c = atlasCenterMm()
        val centroid = lobeCentroidMm(lobe, hemisphere)
        var dx = centroid[0] - c[0]
        var dy = centroid[1] - c[1]
        var dz = centroid[2] - c[2]
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        if (len > 1e-3f) {
            dx /= len
            dy /= len
            dz /= len
        } else {
            // A cluster centred on the atlas centre has no outward direction: light it from above.
            dx = 0f
            dy = 0f
            dz = 1f
        }
        var reach = 0f
        for (s in lobeSpheres(lobe, hemisphere)) {
            reach = max(reach, (s.xMm - c[0]) * dx + (s.yMm - c[1]) * dy + (s.zMm - c[2]) * dz + s.radiusMm)
        }
        val d = reach + clearanceMm
        return floatArrayOf(c[0] + dx * d, c[1] + dy * d, c[2] + dz * d)
    }

    // ------------------------------------------------------------------------------------------
    // White-matter tracts
    // ------------------------------------------------------------------------------------------
    val TRACTS: List<TractDef> = listOf(
        TractDef(
            key = "arcuate",
            name = "Arcuate Fasciculus",
            function = "Language: links Broca's area with Wernicke's area for repetition and phonological processing",
            lesionDeficit = "Conduction aphasia: fluent speech with impaired repetition",
            bilateral = false,
            side = Hemisphere.LEFT,
            nodes = listOf(
                TractNode("Broca's area (left inferior frontal gyrus)", -48f, 20f, 12f),
                TractNode("Frontal opercular white matter", -42f, 0f, 26f),
                TractNode("Inferior parietal white matter", -40f, -36f, 30f),
                TractNode("Temporo-parietal bend", -44f, -50f, 20f),
                TractNode("Wernicke's area (left posterior superior temporal gyrus)", -54f, -40f, 12f)
            ),
            originLobe = LobeId.FRONTAL,
            terminalLobe = LobeId.TEMPORAL,
            connects = setOf(LobeId.FRONTAL, LobeId.TEMPORAL),
            related = setOf(LobeId.PARIETAL),
            conductionVelocityMs = 35f,
            myelinationIndex = 0.80f,
            r = 0.20f, g = 0.90f, b = 1.00f
        ),
        TractDef(
            key = "corticospinal",
            name = "Corticospinal Tract",
            function = "Motor: carries voluntary movement commands from the precentral gyrus to the spinal cord",
            lesionDeficit = "Contralateral spastic hemiparesis with a Babinski sign",
            bilateral = true,
            side = Hemisphere.LEFT,
            nodes = listOf(
                TractNode("Precentral gyrus (primary motor cortex)", -34f, -14f, 58f),
                TractNode("Corona radiata", -26f, -16f, 34f),
                TractNode("Posterior limb of the internal capsule", -20f, -14f, 8f),
                TractNode("Cerebral peduncle (midbrain)", -10f, -22f, -14f),
                TractNode("Basis pontis", -6f, -24f, -32f),
                TractNode("Medullary pyramid", -4f, -36f, -50f)
            ),
            originLobe = LobeId.FRONTAL,
            terminalLobe = LobeId.BRAINSTEM,
            connects = setOf(LobeId.FRONTAL, LobeId.BRAINSTEM),
            // Corticopontine fibres descend with the tract and relay to the cerebellum through the pons.
            related = setOf(LobeId.CEREBELLUM),
            conductionVelocityMs = 60f,
            myelinationIndex = 0.95f,
            r = 1.00f, g = 0.80f, b = 0.25f
        ),
        TractDef(
            key = "callosum",
            name = "Corpus Callosum",
            function = "Inter-hemispheric bridge: transfers information between homologous left and right cortex",
            lesionDeficit = "Disconnection (split-brain) syndrome, alien hand, left-hand tactile anomia",
            bilateral = false,
            side = Hemisphere.MIDLINE,
            nodes = listOf(
                TractNode("Left superior frontal cortex", -22f, 8f, 52f),
                TractNode("Left centrum semiovale", -20f, 4f, 34f),
                TractNode("Left callosal radiation", -9f, 2f, 26f),
                TractNode("Callosal body at the midline", 0f, 2f, 24f),
                TractNode("Right callosal radiation", 9f, 2f, 26f),
                TractNode("Right centrum semiovale", 20f, 4f, 34f),
                TractNode("Right superior frontal cortex", 22f, 8f, 52f)
            ),
            originLobe = LobeId.FRONTAL,
            terminalLobe = LobeId.FRONTAL,
            connects = setOf(LobeId.FRONTAL),
            related = setOf(LobeId.PARIETAL),
            conductionVelocityMs = 10f,
            myelinationIndex = 0.70f,
            r = 0.62f, g = 0.96f, b = 0.92f
        ),
        TractDef(
            key = "optic",
            name = "Optic Radiation",
            function = "Visual: relays the retinotopic map from the lateral geniculate nucleus to the primary visual cortex",
            lesionDeficit = "Contralateral homonymous quadrantanopia or hemianopia (Meyer's loop lesion: upper quadrant)",
            bilateral = true,
            side = Hemisphere.LEFT,
            nodes = listOf(
                TractNode("Lateral geniculate nucleus (thalamus)", -22f, -26f, -2f),
                TractNode("Meyer's loop (anterior temporal sweep)", -32f, -14f, -10f),
                TractNode("Sagittal stratum", -34f, -48f, 2f),
                TractNode("Posterior optic radiation", -24f, -74f, 6f),
                TractNode("Primary visual cortex V1 (calcarine)", -10f, -84f, 6f)
            ),
            originLobe = LobeId.BRAINSTEM,
            terminalLobe = LobeId.OCCIPITAL,
            connects = setOf(LobeId.BRAINSTEM, LobeId.OCCIPITAL),
            related = setOf(LobeId.TEMPORAL),
            conductionVelocityMs = 25f,
            myelinationIndex = 0.85f,
            r = 1.00f, g = 0.62f, b = 0.20f
        ),
        TractDef(
            key = "dmn",
            name = "Default Mode Network",
            function = "Resting state: couples medial prefrontal, posterior cingulate / precuneus and angular / " +
                "lateral temporal hubs through the cingulum and parieto-temporal association fibres",
            lesionDeficit = "Disrupted self-referential thought and episodic recall; early hypoconnectivity in Alzheimer's disease",
            bilateral = true,
            side = Hemisphere.LEFT,
            nodes = listOf(
                TractNode("Medial prefrontal cortex", -8f, 50f, 12f),
                TractNode("Anterior cingulum", -8f, 32f, 22f),
                TractNode("Dorsal cingulum bundle", -8f, -4f, 36f),
                TractNode("Posterior cingulate cortex / precuneus", -8f, -50f, 30f),
                TractNode("Angular gyrus", -44f, -64f, 32f),
                TractNode("Lateral temporal cortex (middle temporal gyrus)", -56f, -32f, -10f)
            ),
            originLobe = LobeId.FRONTAL,
            terminalLobe = LobeId.TEMPORAL,
            connects = setOf(LobeId.FRONTAL, LobeId.PARIETAL, LobeId.TEMPORAL),
            related = emptySet(),
            conductionVelocityMs = 15f,
            myelinationIndex = 0.65f,
            r = 0.30f, g = 1.00f, b = 0.75f
        )
    )

    fun tractByKey(key: String): TractDef = TRACTS.first { it.key == key }

    private fun polylineOf(nodes: List<TractNode>, mirrorX: Boolean): Polyline {
        val p = FloatArray(nodes.size * 3)
        for (i in nodes.indices) {
            p[3 * i] = if (mirrorX) -nodes[i].xMm else nodes[i].xMm
            p[3 * i + 1] = nodes[i].yMm
            p[3 * i + 2] = nodes[i].zMm
        }
        return Polyline(p)
    }

    private val TRACT_PATHS: List<TractPath> by lazy {
        val out = ArrayList<TractPath>()
        for (t in TRACTS) {
            out.add(TractPath(t, t.side, polylineOf(t.nodes, false)))
            if (t.bilateral) out.add(TractPath(t, Hemisphere.RIGHT, polylineOf(t.nodes, true)))
        }
        out
    }

    /** Expanded paths: bilateral tracts yield a LEFT and a mirrored RIGHT path. Stable order. */
    fun tractPaths(): List<TractPath> = TRACT_PATHS

    fun pathsFor(tract: TractDef): List<TractPath> = TRACT_PATHS.filter { it.tract.key == tract.key }

    fun euclideanMm(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val dz = bz - az
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    /** Geodesic length = sum of the polyline segment lengths (same unit as the points). */
    fun geodesicLengthMm(path: Polyline): Float {
        var acc = 0f
        for (i in 1 until path.count) {
            acc += euclideanMm(path.x(i - 1), path.y(i - 1), path.z(i - 1), path.x(i), path.y(i), path.z(i))
        }
        return acc
    }

    fun geodesicLengthMm(path: TractPath): Float = geodesicLengthMm(path.polylineMm)

    /**
     * Conduction delay in milliseconds: millimetres divided by metres per second is milliseconds.
     * Throws IllegalArgumentException for a velocity that is zero, negative or NaN and for a
     * negative or NaN length, so the result is never Infinity or NaN.
     */
    fun conductionDelayMs(lengthMm: Float, velocityMs: Float): Float {
        require(velocityMs > 0f) { "conduction velocity must be > 0 m/s, was $velocityMs" }
        require(lengthMm >= 0f) { "tract length must be >= 0 mm, was $lengthMm" }
        return lengthMm / velocityMs
    }

    fun tractTelemetry(tract: TractDef): TractTelemetry {
        val length = geodesicLengthMm(pathsFor(tract).first())
        return TractTelemetry(
            name = tract.name,
            function = tract.function,
            lengthMm = length,
            conductionVelocityMs = tract.conductionVelocityMs,
            conductionDelayMs = conductionDelayMs(length, tract.conductionVelocityMs),
            myelinationIndex = tract.myelinationIndex,
            lesionDeficit = tract.lesionDeficit
        )
    }

    /** Tracts that terminate in, pass a hub of, or cross the white matter of the lobe. */
    fun tractsForLobe(lobe: LobeId): List<TractDef> = TRACTS.filter { lobe in it.connects || lobe in it.related }

    /** Tracts of the functional network recruited by a BOLD task; the first one is the primary tract. */
    fun taskTracts(task: BoldTask): List<TractDef> = when (task) {
        BoldTask.LANGUAGE -> listOf(tractByKey("arcuate"))
        BoldTask.VISUAL_SPATIAL -> listOf(tractByKey("optic"))
        BoldTask.MOTOR -> listOf(tractByKey("corticospinal"))
        BoldTask.RESTING_DMN -> listOf(tractByKey("dmn"), tractByKey("callosum"))
    }

    /** ANATOMICAL / CONNECTOME: tracts touching the selected lobe. FMRI_BOLD: the task network. */
    fun activeTracts(mode: VisualMode, lobe: LobeId, boldTask: BoldTask): List<TractDef> =
        if (mode == VisualMode.FMRI_BOLD) taskTracts(boldTask) else tractsForLobe(lobe)

    // ------------------------------------------------------------------------------------------
    // fMRI BOLD model (deterministic, no randomness)
    // ------------------------------------------------------------------------------------------
    const val BOLD_TR_S = 2f
    const val BOLD_SAMPLES = 80
    const val BOLD_REST_S = 20f
    const val BOLD_TASK_S = 20f

    /** Haemodynamic lag used to label a sample as task or rest. */
    const val BOLD_LAG_S = 6f

    /** Plateau percent signal change of a region with activation weight 1. */
    const val BOLD_PEAK_PSC = 2.0f
    const val SYNAPTIC_DELAY_MS = 0.8f

    private const val HRF_WINDOW_S = 32.0
    private const val GAMMA_6 = 120.0 // 5!
    private const val GAMMA_16 = 1307674368000.0 // 15!

    /** Canonical double-gamma (shape 6 response, shape 16 undershoot, ratio 1/6), not normalised. */
    private fun hrfRaw(t: Double): Double {
        if (t <= 0.0) return 0.0
        val e = exp(-t)
        return t.pow(5) * e / GAMMA_6 - t.pow(15) * e / GAMMA_16 / 6.0
    }

    /** [peak value, time of peak in seconds] found on a 10 ms grid. */
    private val HRF_PEAK: DoubleArray by lazy {
        var best = 0.0
        var bestT = 0.0
        var i = 0
        while (i <= 3200) {
            val t = i * 0.01
            val v = hrfRaw(t)
            if (v > best) {
                best = v
                bestT = t
            }
            i++
        }
        doubleArrayOf(best, bestT)
    }

    private fun hrfD(t: Double): Double = hrfRaw(t) / HRF_PEAK[0]

    /** Canonical haemodynamic response, peak normalised to 1. hrf(0) == 0, undershoot near 15 s. */
    fun hrf(tSeconds: Float): Float = hrfD(tSeconds.toDouble()).toFloat()

    fun boldTimeToPeakS(): Float = HRF_PEAK[1].toFloat()

    /** Task-by-region activation weights, [lobe.ordinal * 2 + (0 = left, 1 = right)]. */
    private val BOLD_WEIGHTS: Map<BoldTask, FloatArray> = mapOf(
        // Left-lateralised perisylvian language network, crossed right cerebellar support.
        BoldTask.LANGUAGE to floatArrayOf(
            0.92f, 0.38f, 0.45f, 0.22f, 0.95f, 0.42f, 0.15f, 0.15f, 0.20f, 0.34f, 0.18f, 0.18f
        ),
        // Occipital first, then the dorsal stream with right parietal dominance for spatial attention.
        BoldTask.VISUAL_SPATIAL to floatArrayOf(
            0.30f, 0.36f, 0.70f, 0.82f, 0.35f, 0.38f, 0.95f, 0.97f, 0.15f, 0.15f, 0.40f, 0.40f
        ),
        // Right-hand execution: left motor cortex, right cerebellum, brainstem relay.
        BoldTask.MOTOR to floatArrayOf(
            0.93f, 0.48f, 0.50f, 0.30f, 0.10f, 0.10f, 0.12f, 0.12f, 0.45f, 0.85f, 0.60f, 0.60f
        ),
        // Symmetric default mode hubs.
        BoldTask.RESTING_DMN to floatArrayOf(
            0.85f, 0.85f, 0.92f, 0.92f, 0.66f, 0.66f, 0.12f, 0.12f, 0.18f, 0.18f, 0.22f, 0.22f
        )
    )

    /** Activation weight in 0..1. MIDLINE returns the mean of both hemispheres. */
    fun boldActivation(task: BoldTask, lobe: LobeId, hemisphere: Hemisphere): Float {
        val w = BOLD_WEIGHTS.getValue(task)
        val left = w[lobe.ordinal * 2]
        val right = w[lobe.ordinal * 2 + 1]
        return when (hemisphere) {
            Hemisphere.LEFT -> left
            Hemisphere.RIGHT -> right
            Hemisphere.MIDLINE -> (left + right) / 2f
        }
    }

    fun zScore(sample: Float, mean: Float, sd: Float): Float = if (sd > 0f) (sample - mean) / sd else 0f

    /** Block design: rest first, then task, repeating. */
    private fun boxcar(t: Double): Double {
        if (t < 0.0) return 0.0
        val c = t % (BOLD_REST_S + BOLD_TASK_S).toDouble()
        return if (c >= BOLD_REST_S) 1.0 else 0.0
    }

    /** True when sample [index] belongs to a task block after the haemodynamic lag. */
    fun isTaskSample(index: Int): Boolean = boxcar((index * BOLD_TR_S - BOLD_LAG_S).toDouble()) == 1.0

    /** Boxcar convolved with the HRF, normalised so a long block plateaus near 1. */
    private val BOLD_UNIT_RESPONSE: FloatArray by lazy {
        val dt = 0.5
        var area = 0.0
        var u = 0.0
        while (u < HRF_WINDOW_S) {
            area += hrfD(u) * dt
            u += dt
        }
        FloatArray(BOLD_SAMPLES) { i ->
            val t = (i * BOLD_TR_S).toDouble()
            var c = 0.0
            var v = 0.0
            while (v < HRF_WINDOW_S) {
                c += boxcar(t - v) * hrfD(v) * dt
                v += dt
            }
            (c / area).toFloat()
        }
    }

    /** Fixed deterministic baseline ripple in percent signal change (stands in for scanner noise). */
    private val BOLD_RIPPLE: FloatArray by lazy {
        FloatArray(BOLD_SAMPLES) { i ->
            val t = (i * BOLD_TR_S).toDouble()
            (0.30 * sin(2.0 * PI * t / 13.0) + 0.12 * sin(2.0 * PI * t / 4.6 + 1.3)).toFloat()
        }
    }

    /** Percent-signal-change time series sampled every [BOLD_TR_S] seconds. */
    fun boldSeries(task: BoldTask, lobe: LobeId, hemisphere: Hemisphere): FloatArray {
        val amp = BOLD_PEAK_PSC * boldActivation(task, lobe, hemisphere)
        val unit = BOLD_UNIT_RESPONSE
        val ripple = BOLD_RIPPLE
        return FloatArray(BOLD_SAMPLES) { i -> amp * unit[i] + ripple[i] }
    }

    /** (mean of task-block samples - mean of rest-block samples) / sample SD of rest-block samples. */
    fun boldZScore(task: BoldTask, lobe: LobeId, hemisphere: Hemisphere): Float {
        val s = boldSeries(task, lobe, hemisphere)
        var taskSum = 0.0
        var taskN = 0
        var restSum = 0.0
        var restN = 0
        for (i in s.indices) {
            if (isTaskSample(i)) {
                taskSum += s[i]
                taskN++
            } else {
                restSum += s[i]
                restN++
            }
        }
        if (taskN == 0 || restN < 2) return 0f
        val taskMean = taskSum / taskN
        val restMean = restSum / restN
        var ss = 0.0
        for (i in s.indices) {
            if (!isTaskSample(i)) {
                val d = s[i] - restMean
                ss += d * d
            }
        }
        val sd = sqrt(ss / (restN - 1))
        return zScore(taskMean.toFloat(), restMean.toFloat(), sd.toFloat())
    }

    /** (zLeft - zRight) / (|zLeft| + |zRight|): +1 fully left-lateralised, -1 fully right. */
    fun boldLateralityIndex(task: BoldTask, lobe: LobeId): Float {
        val l = boldZScore(task, lobe, Hemisphere.LEFT)
        val r = boldZScore(task, lobe, Hemisphere.RIGHT)
        val d = abs(l) + abs(r)
        return if (d > 0f) (l - r) / d else 0f
    }

    /** A laterality index of at least this magnitude counts as lateralised, a smaller one as bilateral. */
    const val LATERALITY_THRESHOLD = 0.2f

    /** Classifies a laterality index as "left-dominant", "right-dominant" or "bilateral" (NaN is bilateral). */
    fun lateralityLabel(index: Float): String = when {
        index.isNaN() || abs(index) < LATERALITY_THRESHOLD -> "bilateral"
        index > 0f -> "left-dominant"
        else -> "right-dominant"
    }

    /** z-score at the cold end of the heat ramp. */
    const val BOLD_HEAT_Z_MIN = 1f

    /** z-score at the hot end of the heat ramp. */
    const val BOLD_HEAT_Z_MAX = 7f

    /** Position 0..1 of a z-score on the heat ramp (NaN counts as 0). */
    fun boldHeat01(z: Float): Float =
        if (z.isNaN()) 0f else ((z - BOLD_HEAT_Z_MIN) / (BOLD_HEAT_Z_MAX - BOLD_HEAT_Z_MIN)).coerceIn(0f, 1f)

    private val HEAT_STOPS = floatArrayOf(
        // t, r, g, b: slate blue, teal, orange, bright yellow
        0.00f, 0.16f, 0.24f, 0.62f,
        0.35f, 0.12f, 0.66f, 0.70f,
        0.65f, 1.00f, 0.55f, 0.12f,
        1.00f, 1.00f, 0.93f, 0.35f
    )

    /** Cool-to-hot colour ramp for BOLD activation. [t] is clamped to 0..1; writes r, g, b to out[0..2]. */
    fun heatRamp(t: Float, out: FloatArray) {
        val tt = if (t.isNaN()) 0f else t.coerceIn(0f, 1f)
        var i = 0
        while (i < HEAT_STOPS.size / 4 - 2 && tt > HEAT_STOPS[4 * (i + 1)]) i++
        val t0 = HEAT_STOPS[4 * i]
        val t1 = HEAT_STOPS[4 * (i + 1)]
        val f = ((tt - t0) / (t1 - t0)).coerceIn(0f, 1f)
        for (c in 0 until 3) {
            val a = HEAT_STOPS[4 * i + 1 + c]
            val b = HEAT_STOPS[4 * (i + 1) + 1 + c]
            out[c] = a + (b - a) * f
        }
    }

    fun primaryTract(task: BoldTask): TractDef = taskTracts(task).first()

    /**
     * Neural latency before the haemodynamic response: conduction delay of the task's primary tract
     * plus [SYNAPTIC_DELAY_MS] per synapse (1 for a lobe the tract terminates in, 2 for a lobe it
     * crosses or feeds, 3 for a lobe reached only by polysynaptic relay).
     */
    fun boldLatencyMs(task: BoldTask, lobe: LobeId): Float {
        val tract = primaryTract(task)
        val synapses = when (lobe) {
            in tract.connects -> 1
            in tract.related -> 2
            else -> 3
        }
        return tractTelemetry(tract).conductionDelayMs + synapses * SYNAPTIC_DELAY_MS
    }

    /** Workbench KPIs: lobe volume, peak BOLD z-score across hemispheres, mean velocity, tract count. */
    fun lobeTelemetry(lobe: LobeId, mode: VisualMode, task: BoldTask): LobeTelemetry {
        val tracts = activeTracts(mode, lobe, task)
        val meanVelocity =
            if (tracts.isEmpty()) 0f else tracts.map { it.conductionVelocityMs }.sum() / tracts.size
        return LobeTelemetry(
            lobe = lobe,
            mode = mode,
            task = task,
            lobeVolumeCm3 = region(lobe).volumeCm3,
            boldZScore = max(boldZScore(task, lobe, Hemisphere.LEFT), boldZScore(task, lobe, Hemisphere.RIGHT)),
            boldLatencyMs = boldLatencyMs(task, lobe),
            meanConductionVelocityMs = meanVelocity,
            activeTractCount = tracts.size
        )
    }

    // ------------------------------------------------------------------------------------------
    // Scene math
    // ------------------------------------------------------------------------------------------

    /**
     * MNI millimetres to PICO scene metres: sceneX = x, sceneY = z (up), sceneZ = -y. This is a
     * proper rotation (determinant +1) times [metersPerMm], so left stays at negative X and
     * distances scale exactly. With the viewer looking down -Z the brain faces away from the viewer.
     */
    fun mniToScene(xMm: Float, yMm: Float, zMm: Float, metersPerMm: Float, out: FloatArray) {
        out[0] = xMm * metersPerMm
        out[1] = zMm * metersPerMm
        out[2] = -yMm * metersPerMm
    }

    /**
     * Scales the atlas so the farthest sphere surface from the bounding-box centre sits exactly at
     * [targetRadiusM], recentred on that bounding centre.
     */
    fun computeScaledScene(targetRadiusM: Float = 0.30f): ScaledBrain {
        val center = atlasCenterMm()
        val cx = center[0]
        val cy = center[1]
        val cz = center[2]
        var maxSurfaceMm = 1e-3f
        for (s in GYRI) {
            maxSurfaceMm = max(maxSurfaceMm, euclideanMm(cx, cy, cz, s.xMm, s.yMm, s.zMm) + s.radiusMm)
        }
        val scale = targetRadiusM / maxSurfaceMm

        val tmp = FloatArray(3)
        val centers = FloatArray(GYRI.size * 3)
        val radii = FloatArray(GYRI.size)
        for (i in GYRI.indices) {
            val s = GYRI[i]
            mniToScene(s.xMm - cx, s.yMm - cy, s.zMm - cz, scale, tmp)
            centers[3 * i] = tmp[0]
            centers[3 * i + 1] = tmp[1]
            centers[3 * i + 2] = tmp[2]
            radii[i] = s.radiusMm * scale
        }
        val paths = tractPaths().map { p ->
            val src = p.polylineMm
            val pts = FloatArray(src.count * 3)
            for (i in 0 until src.count) {
                mniToScene(src.x(i) - cx, src.y(i) - cy, src.z(i) - cz, scale, tmp)
                pts[3 * i] = tmp[0]
                pts[3 * i + 1] = tmp[1]
                pts[3 * i + 2] = tmp[2]
            }
            Polyline(pts)
        }
        val stem = FloatArray(brainstemSegments.size * 7)
        for (i in brainstemSegments.indices) {
            val b = brainstemSegments[i]
            mniToScene(b.axMm - cx, b.ayMm - cy, b.azMm - cz, scale, tmp)
            stem[7 * i] = tmp[0]
            stem[7 * i + 1] = tmp[1]
            stem[7 * i + 2] = tmp[2]
            mniToScene(b.bxMm - cx, b.byMm - cy, b.bzMm - cz, scale, tmp)
            stem[7 * i + 3] = tmp[0]
            stem[7 * i + 4] = tmp[1]
            stem[7 * i + 5] = tmp[2]
            stem[7 * i + 6] = b.radiusMm * scale
        }
        return ScaledBrain(targetRadiusM, scale, cx, cy, cz, centers, radii, paths, stem)
    }

    /**
     * Placement of a unit Y-axis cylinder between A and B: midpoint, length and the shortest-arc
     * quaternion rotating +Y onto the direction A to B. A segment pointing straight down (-Y) uses a
     * half turn about X; a zero-length segment returns the identity rotation.
     */
    fun segmentGeometry(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float): SegmentGeometry {
        var dx = bx - ax
        var dy = by - ay
        var dz = bz - az
        val len = sqrt(dx * dx + dy * dy + dz * dz)
        val mx = (ax + bx) / 2f
        val my = (ay + by) / 2f
        val mz = (az + bz) / 2f
        if (len < 1e-9f) return SegmentGeometry(mx, my, mz, 0f, 0f, 0f, 0f, 1f)
        dx /= len
        dy /= len
        dz /= len
        // axis = Y x d = (dz, 0, -dx), w = 1 + Y.d = 1 + dy
        if (1f + dy < 1e-6f) return SegmentGeometry(mx, my, mz, len, 1f, 0f, 0f, 0f)
        var qx = dz
        var qz = -dx
        var qw = 1f + dy
        val n = sqrt(qx * qx + qz * qz + qw * qw)
        qx /= n
        qz /= n
        qw /= n
        return SegmentGeometry(mx, my, mz, len, qx, 0f, qz, qw)
    }

    /**
     * Constant-speed position along a polyline: [t] = 0 is the first point, 1 the last, measured by
     * arc length. Writes out[0..2] and allocates nothing. [t] is clamped to 0..1 (NaN counts as 0).
     */
    fun pointAlongPath(path: Polyline, t: Float, out: FloatArray) {
        val n = path.count
        if (n == 0) {
            out[0] = 0f; out[1] = 0f; out[2] = 0f
            return
        }
        if (n == 1 || path.length <= 0f) {
            out[0] = path.x(0); out[1] = path.y(0); out[2] = path.z(0)
            return
        }
        val tt = if (t.isNaN()) 0f else t.coerceIn(0f, 1f)
        val target = tt * path.length
        var seg = 0
        while (seg < n - 2 && path.cumulative[seg + 1] < target) seg++
        val start = path.cumulative[seg]
        val segLen = path.cumulative[seg + 1] - start
        val f = if (segLen > 1e-9f) ((target - start) / segLen).coerceIn(0f, 1f) else 0f
        out[0] = path.x(seg) + (path.x(seg + 1) - path.x(seg)) * f
        out[1] = path.y(seg) + (path.y(seg + 1) - path.y(seg)) * f
        out[2] = path.z(seg) + (path.z(seg + 1) - path.z(seg)) * f
    }

    /** Seconds of on-screen travel per millisecond of real conduction delay (slow motion factor). */
    const val PULSE_SECONDS_PER_MS = 0.6f

    /** On-screen seconds one pulse needs to traverse a path with the given conduction delay. */
    fun pulseTravelSeconds(delayMs: Float): Float = max(delayMs, 0.05f) * PULSE_SECONDS_PER_MS

    /**
     * Position 0..1 of pulse [index] of [pulsesPerPath] at [timeS]. Pulses are evenly spaced and
     * complete a traversal in [pulseTravelSeconds], so faster tracts show faster pulses.
     */
    fun pulsePhase(timeS: Float, delayMs: Float, index: Int, pulsesPerPath: Int = PULSES_PER_PATH): Float {
        val spacing = if (pulsesPerPath > 0) index.toFloat() / pulsesPerPath else 0f
        val p = timeS / pulseTravelSeconds(delayMs) + spacing
        val frac = p - floor(p)
        return if (frac >= 1f || frac.isNaN()) 0f else frac
    }

    /**
     * Orthographic projection for the rotating 2D canvas. The atlas is turned by [yawRad] about the
     * vertical axis and viewed like the 3D stage: out[0] = screen right, out[1] = screen up,
     * out[2] = depth (larger is nearer the viewer). Yaw 0 looks from behind (left on the left),
     * yaw pi/2 is a sagittal view of the left hemisphere with anterior on the left.
     */
    fun projectYaw(xMm: Float, yMm: Float, zMm: Float, yawRad: Float, out: FloatArray) {
        val c = cos(yawRad)
        val s = sin(yawRad)
        val sceneZ = -yMm
        out[0] = xMm * c + sceneZ * s
        out[1] = zMm
        out[2] = -xMm * s + sceneZ * c
    }

    /** Axial (top-down) projection: out[0] = x (left on the left), out[1] = y (anterior up), out[2] = z depth. */
    fun projectAxial(xMm: Float, yMm: Float, zMm: Float, out: FloatArray) {
        out[0] = xMm
        out[1] = yMm
        out[2] = zMm
    }

    /** Pool sizes the 3D scene needs for the current atlas. */
    fun requiredPoolSizes(): PoolSizes {
        val paths = tractPaths()
        return PoolSizes(
            gyri = SCENE_GYRUS_INDICES.size,
            sulci = SCENE_SULCUS_INDICES.size,
            tractSegments = paths.sumOf { it.segmentCount },
            pulses = paths.size * PULSES_PER_PATH,
            // One halo shell per drawn structure of the selected lobe (both hemispheres).
            halos = LobeId.values().maxOf { haloCount(it) },
            brainstemSegments = brainstemSegments.size,
            glassGyri = SCENE_GYRUS_INDICES.size,
            glassBrainstemSegments = brainstemSegments.size
        )
    }

    val POOL_CAPACITY: PoolSizes = PoolSizes(
        gyri = GYRUS_POOL,
        sulci = SULCUS_POOL,
        tractSegments = TRACT_SEGMENT_POOL,
        pulses = PULSE_POOL,
        halos = HALO_POOL,
        brainstemSegments = BRAINSTEM_SEGMENT_POOL,
        glassGyri = GLASS_GYRUS_POOL,
        glassBrainstemSegments = GLASS_BRAINSTEM_SEGMENT_POOL
    )

    /**
     * Pooled entities that are enabled in one scene state, by pool. It mirrors what
     * Neuro3DStage.applyNeuroPools switches on: the opaque gyri, sulci and brainstem segments
     * outside Connectome mode; their glass twins and every tube segment in Connectome mode; pulses
     * on the paths of the active tracts, in Connectome mode only; and one halo shell per drawn
     * structure of the focused lobe in every mode.
     */
    fun enabledPoolEntities(mode: VisualMode, lobe: LobeId, boldTask: BoldTask): PoolSizes {
        val need = requiredPoolSizes()
        val connectome = mode == VisualMode.CONNECTOME
        val active = activeTracts(mode, lobe, boldTask)
        val pulsingPaths =
            if (connectome) tractPaths().count { path -> active.any { it.key == path.tract.key } } else 0
        return PoolSizes(
            gyri = if (connectome) 0 else need.gyri,
            sulci = if (connectome) 0 else need.sulci,
            tractSegments = if (connectome) need.tractSegments else 0,
            pulses = pulsingPaths * PULSES_PER_PATH,
            halos = haloCount(lobe),
            brainstemSegments = if (connectome) 0 else need.brainstemSegments,
            glassGyri = if (connectome) need.glassGyri else 0,
            glassBrainstemSegments = if (connectome) need.glassBrainstemSegments else 0
        )
    }

    /**
     * Modeled render load of the 3D scene in one visual mode, taken at the busiest state the scene
     * can reach. [SceneLoad.visibleEntities] is the largest [enabledPoolEntities] total over the six
     * focus lobes and the BOLD tasks, and [SceneLoad.peakLobe] is the lobe that reaches it. No lobe
     * activates every tract path, so the pulse pool is never enabled in full and the figure stays
     * below the sum of the pool sizes.
     * [SceneLoad.meshMaterialBatches] counts the distinct mesh and material pairs in that state: one
     * per sphere material group, one per brainstem segment mesh and one for the halo shells of the
     * focused lobe, then the sulci (Anatomical and fMRI) or one per tract plus the pulses (Connectome).
     */
    fun sceneLoad(mode: VisualMode): SceneLoad {
        var peakLobe = LobeId.values().first()
        var peak = -1
        for (lobe in LobeId.values()) for (task in BoldTask.values()) {
            val total = enabledPoolEntities(mode, lobe, task).total
            if (total > peak) {
                peak = total
                peakLobe = lobe
            }
        }
        val sphereGroups = SCENE_GYRUS_INDICES.map { CortexGroup(GYRI[it].lobe, GYRI[it].hemisphere) }.distinct().size
        val cortexBatches = sphereGroups + brainstemSegments.size
        val batches = if (mode == VisualMode.CONNECTOME) cortexBatches + TRACTS.size + 1 + 1 else cortexBatches + 1 + 1
        return SceneLoad(mode, peakLobe, peak, batches)
    }

    /** The visual mode with the most enabled entities; the port audit quotes its figures. */
    val PORT_AUDIT_MODE: VisualMode = VisualMode.CONNECTOME

    // ------------------------------------------------------------------------------------------
    // XR port audit (modeled design estimates)
    // ------------------------------------------------------------------------------------------

    /** Modeled fixed frame cost (scene update, compositor) in ms, same for both builds. */
    const val FRAME_BASE_MS = 9.0f

    /** Modeled CPU plus GPU cost of one draw call in ms. */
    const val DRAW_CALL_COST_MS = 0.075f

    /** 90 Hz frame budget. */
    const val FRAME_BUDGET_MS = 1000f / 90f

    const val PORT_BASIS =
        "Modeled design estimates, not device measurements. Draw calls are for Connectome mode with the " +
            "Frontal lobe focused, the busiest state the scene can reach. " +
            "Legacy = one draw call and one geometry per visible un-instanced mesh (gyrus, tube segment, " +
            "pulse, halo shell) in a WebXR / Three.js scene graph. Native = one batch per shared mesh and material pair " +
            "over the enabled pooled ECS entities, assuming the runtime batches entities that share a mesh " +
            "and material. Frame time = 9.0 ms base + 0.075 ms per draw call."

    fun portMetrics(): PortMetrics {
        val need = requiredPoolSizes()
        val load = sceneLoad(PORT_AUDIT_MODE)
        val legacyDraws = load.visibleEntities
        val nativeDraws = load.meshMaterialBatches
        return PortMetrics(
            legacyDrawCalls = legacyDraws,
            nativeDrawCalls = nativeDraws,
            legacyFrameTimeMs = FRAME_BASE_MS + legacyDraws * DRAW_CALL_COST_MS,
            nativeFrameTimeMs = FRAME_BASE_MS + nativeDraws * DRAW_CALL_COST_MS,
            // The legacy scene rebuilds tube and pulse geometry when the visual mode changes.
            legacyMeshAllocationsPerModeToggle = need.tractSegments + need.pulses,
            nativeMeshAllocationsPerModeToggle = 0,
            pooledEntityCount = POOLED_ENTITY_TOTAL,
            // Legacy: one geometry per object; it has no glass twins because it swaps materials instead.
            legacyUniqueMeshCount = need.total - need.glassGyri - need.glassBrainstemSegments,
            nativeUniqueMeshCount = NATIVE_UNIQUE_MESHES,
            frameBudgetMs = FRAME_BUDGET_MS,
            basis = PORT_BASIS
        )
    }

    val PORT_AUDIT_ROWS: List<PortAuditRow> = listOf(
        PortAuditRow(
            "Scene graph",
            "Three.js Object3D tree, one Mesh and geometry per gyrus, tube and pulse",
            "Spatial ECS: pooled ModelEntity lists sharing a unit sphere and a unit cylinder mesh"
        ),
        PortAuditRow(
            "HUD",
            "DOM overlay or textured quad redrawn by hand",
            "AttachmentPanel: live SpatialUI panel anchored beside the brain in the stage"
        ),
        PortAuditRow(
            "Mixed reality",
            "navigator.xr immersive-ar session with manual passthrough handling",
            "StageStyle.Mixed opened with openStage and blended by the system compositor"
        ),
        PortAuditRow(
            "3D window",
            "Canvas viewport inside a flat browser page",
            "WindowContainer with Form.Volumetric: a bounded volume placed in the room"
        ),
        PortAuditRow(
            "Side panels",
            "Popup windows or iframes",
            "Subwindow: detached native panels for the port audit, tracts and copilot"
        ),
        PortAuditRow(
            "Mode switch",
            "Disposes and rebuilds tube geometry and materials, per-frame object churn",
            "Zero mesh allocation after the scene build: only transforms and materials change"
        ),
        PortAuditRow(
            "Verification",
            "Manual testing in a browser",
            "Gradle JUnit tests of the pure-Kotlin NeuroEngine run on every build. The pico-cli emulator " +
                "pass is a follow-up step that is not scripted in this repository"
        )
    )

    // ------------------------------------------------------------------------------------------
    // Text helpers
    // ------------------------------------------------------------------------------------------

    /** Removes markdown bold markers and trims, so AI answers render cleanly in Text(...). */
    fun sanitizeAiText(raw: String): String = raw.replace("**", "").trim()

    /** Locale-independent fixed-point formatting with a '.' decimal separator; NaN / Infinity give "n/a". */
    fun formatFixed(value: Float, decimals: Int): String {
        if (value.isNaN() || value.isInfinite()) return "n/a"
        val d = decimals.coerceIn(0, 6)
        var scale = 1L
        repeat(d) { scale *= 10L }
        val scaled = (abs(value.toDouble()) * scale).roundToLong()
        val sign = if (value < 0f && scaled != 0L) "-" else ""
        val whole = scaled / scale
        if (d == 0) return "$sign$whole"
        val frac = (scaled % scale).toString().padStart(d, '0')
        return "$sign$whole.$frac"
    }
}
