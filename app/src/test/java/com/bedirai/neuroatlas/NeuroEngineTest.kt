package com.bedirai.neuroatlas

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class NeuroEngineTest {
    private val cerebralLobes = listOf(LobeId.FRONTAL, LobeId.PARIETAL, LobeId.TEMPORAL, LobeId.OCCIPITAL)
    private val sides = listOf(Hemisphere.LEFT, Hemisphere.RIGHT)

    private fun dist(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float): Float {
        val dx = bx - ax
        val dy = by - ay
        val dz = bz - az
        return sqrt(dx * dx + dy * dy + dz * dz)
    }

    private fun dist(a: GyrusSphere, b: GyrusSphere) = dist(a.xMm, a.yMm, a.zMm, b.xMm, b.yMm, b.zMm)

    /** Polyline length computed straight from the declared nodes, independent of the engine. */
    private fun nodeLength(t: TractDef): Float {
        var acc = 0f
        for (i in 1 until t.nodes.size) {
            val a = t.nodes[i - 1]
            val b = t.nodes[i]
            acc += dist(a.xMm, a.yMm, a.zMm, b.xMm, b.yMm, b.zMm)
        }
        return acc
    }

    /** Rotates the +Y unit vector by the quaternion of the geometry. */
    private fun rotatedY(g: SegmentGeometry): FloatArray {
        val x = g.qx
        val y = g.qy
        val z = g.qz
        val w = g.qw
        return floatArrayOf(2f * (x * y - w * z), 1f - 2f * (x * x + z * z), 2f * (y * z + w * x))
    }

    private fun peakZ(task: BoldTask, lobe: LobeId): Float =
        maxOf(
            NeuroEngine.boldZScore(task, lobe, Hemisphere.LEFT),
            NeuroEngine.boldZScore(task, lobe, Hemisphere.RIGHT)
        )

    private fun lobesByPeakZ(task: BoldTask): List<LobeId> = LobeId.values().sortedByDescending { peakZ(task, it) }

    // ---------------------------------------------------------------- regions

    @Test fun sixLobesWithExpectedIdsAndLabels() {
        assertEquals(6, NeuroEngine.LOBES.size)
        assertEquals(
            listOf("frontal", "parietal", "temporal", "occipital", "cerebellum", "brainstem"),
            NeuroEngine.LOBES.map { it.id.key }
        )
        assertEquals(
            listOf("Frontal", "Parietal", "Temporal", "Occipital", "Cerebellum", "Brainstem"),
            NeuroEngine.LOBES.map { it.id.label }
        )
        assertEquals("Prefrontal / Frontal Lobe", NeuroEngine.region(LobeId.FRONTAL).fullName)
        assertEquals("Brainstem & Thalamus Relay", NeuroEngine.region(LobeId.BRAINSTEM).fullName)
        assertEquals(6, NeuroEngine.LOBES.map { Triple(it.r, it.g, it.b) }.toSet().size)
        LobeId.values().forEach { assertEquals(it, NeuroEngine.region(it).id) }
    }

    @Test fun everyLobeHasGyriVolumeAndSummary() {
        NeuroEngine.LOBES.forEach { r ->
            assertTrue("${r.id} gyri", NeuroEngine.lobeSpheres(r.id, Hemisphere.MIDLINE).size >= 5)
            assertTrue("${r.id} volume", r.volumeCm3 > 0f)
            assertTrue(r.clinicalSummary.isNotBlank() && r.functions.isNotBlank() && r.lesionDeficit.isNotBlank())
            assertTrue("${r.id} bounding radius", NeuroEngine.lobeBoundingRadiusMm(r.id, Hemisphere.LEFT) > 10f)
        }
        val total = NeuroEngine.LOBES.map { it.volumeCm3 }.sum()
        assertTrue("whole brain volume $total cm3", total in 1000f..1500f)
        assertEquals(LobeId.FRONTAL, NeuroEngine.LOBES.maxByOrNull { it.volumeCm3 }!!.id)
        assertEquals(LobeId.BRAINSTEM, NeuroEngine.LOBES.minByOrNull { it.volumeCm3 }!!.id)
        assertTrue(NeuroEngine.region(LobeId.FRONTAL).functions.contains("Broca"))
        assertTrue(NeuroEngine.region(LobeId.TEMPORAL).functions.contains("Wernicke"))
        assertTrue(NeuroEngine.region(LobeId.OCCIPITAL).functions.contains("V1"))
    }

    @Test fun bilateralSymmetryOfGyri() {
        val left = NeuroEngine.GYRI.filter { it.hemisphere == Hemisphere.LEFT }
        val right = NeuroEngine.GYRI.filter { it.hemisphere == Hemisphere.RIGHT }
        assertTrue(left.isNotEmpty())
        assertEquals(left.size, right.size)
        left.forEach { l ->
            assertTrue("${l.name} must be left of the midline", l.xMm < 0f)
            val mirrors = right.filter {
                it.xMm == -l.xMm && it.yMm == l.yMm && it.zMm == l.zMm && it.radiusMm == l.radiusMm &&
                    it.lobe == l.lobe && it.isSulcusAccent == l.isSulcusAccent
            }
            assertEquals("mirror of ${l.name}", 1, mirrors.size)
        }
        right.forEach { assertTrue(it.xMm > 0f) }
        LobeId.values().forEach { lobe ->
            val cl = NeuroEngine.lobeCentroidMm(lobe, Hemisphere.LEFT)
            val cr = NeuroEngine.lobeCentroidMm(lobe, Hemisphere.RIGHT)
            assertEquals(-cl[0], cr[0], 1e-4f)
            assertEquals(cl[1], cr[1], 1e-4f)
            assertEquals(cl[2], cr[2], 1e-4f)
            assertEquals(0f, NeuroEngine.lobeCentroidMm(lobe, Hemisphere.MIDLINE)[0], 1e-4f)
        }
    }

    @Test fun midlineStructuresOnAxisAndBrainstemDescends() {
        val midline = NeuroEngine.GYRI.filter { it.hemisphere == Hemisphere.MIDLINE }
        assertEquals(5, midline.size)
        midline.forEach { assertEquals(it.name, 0f, it.xMm, 0f) }
        val names = midline.map { it.name }
        assertTrue(names.contains("Midbrain") && names.contains("Pons") && names.contains("Medulla oblongata"))
        assertEquals(2, midline.count { it.lobe == LobeId.CEREBELLUM && it.name.contains("vermis") })

        val thalami = NeuroEngine.GYRI.filter { it.name == "Thalamus" }
        assertEquals(setOf(Hemisphere.LEFT, Hemisphere.RIGHT), thalami.map { it.hemisphere }.toSet())
        thalami.forEach { assertEquals(LobeId.BRAINSTEM, it.lobe) }

        val brainstemFloor = NeuroEngine.lobeSpheres(LobeId.BRAINSTEM, Hemisphere.MIDLINE).minOf { it.zMm - it.radiusMm }
        val cerebrumFloor = cerebralLobes.minOf { lobe ->
            NeuroEngine.lobeSpheres(lobe, Hemisphere.MIDLINE).minOf { it.zMm - it.radiusMm }
        }
        assertTrue("brainstem $brainstemFloor below cerebrum $cerebrumFloor", brainstemFloor < cerebrumFloor)
        assertTrue("brainstem floor $brainstemFloor", brainstemFloor in -62f..-50f)

        val segs = NeuroEngine.brainstemSegments
        assertEquals(listOf("Midbrain", "Pons", "Medulla oblongata"), segs.map { it.name })
        segs.forEach {
            assertEquals(0f, it.axMm, 0f)
            assertEquals(0f, it.bxMm, 0f)
            assertTrue("${it.name} descends", it.bzMm < it.azMm)
            assertEquals(dist(it.axMm, it.ayMm, it.azMm, it.bxMm, it.byMm, it.bzMm), it.heightMm, 1e-4f)
        }
        assertEquals(18f, segs[0].heightMm, 1e-4f)
        assertTrue(segs[0].azMm > segs[1].azMm && segs[1].azMm > segs[2].azMm)
    }

    @Test fun anatomicalOrderingOfLobeCentroids() {
        fun c(lobe: LobeId) = NeuroEngine.lobeCentroidMm(lobe, Hemisphere.LEFT)
        val frontal = c(LobeId.FRONTAL)
        val parietal = c(LobeId.PARIETAL)
        val temporal = c(LobeId.TEMPORAL)
        val occipital = c(LobeId.OCCIPITAL)
        val cerebellum = c(LobeId.CEREBELLUM)
        val brainstem = c(LobeId.BRAINSTEM)
        assertTrue("frontal anterior of parietal", frontal[1] > parietal[1])
        assertTrue("parietal anterior of occipital", parietal[1] > occipital[1])
        assertTrue("temporal inferior to parietal", temporal[2] < parietal[2])
        assertTrue("temporal inferior to frontal", temporal[2] < frontal[2])
        assertTrue("cerebellum inferior to occipital", cerebellum[2] < occipital[2])
        assertTrue("cerebellum posterior to brainstem", cerebellum[1] < brainstem[1])
        LobeId.values().filter { it != LobeId.TEMPORAL }.forEach {
            assertTrue("temporal more lateral than $it", abs(temporal[0]) > abs(c(it)[0]))
        }
        // Left centroids sit in the left hemisphere, anterior frontal and posterior occipital.
        assertTrue(frontal[0] < 0f && frontal[1] > 0f && occipital[1] < -60f)
    }

    @Test fun atlasFitsHeadBoundsAndClustersAreContiguous() {
        NeuroEngine.GYRI.forEach { s ->
            assertTrue("${s.name} x", s.xMm - s.radiusMm >= -72f && s.xMm + s.radiusMm <= 72f)
            assertTrue("${s.name} y", s.yMm - s.radiusMm >= -108f && s.yMm + s.radiusMm <= 74f)
            assertTrue("${s.name} z", s.zMm - s.radiusMm >= -62f && s.zMm + s.radiusMm <= 82f)
            assertTrue(s.radiusMm > 0f)
        }
        // Every lobe cluster is one connected blob of overlapping spheres.
        for (lobe in LobeId.values()) for (side in sides) {
            val s = NeuroEngine.lobeSpheres(lobe, side)
            val seen = BooleanArray(s.size)
            val stack = ArrayDeque<Int>()
            stack.add(0)
            seen[0] = true
            while (stack.isNotEmpty()) {
                val i = stack.removeLast()
                for (j in s.indices) {
                    if (!seen[j] && dist(s[i], s[j]) < s[i].radiusMm + s[j].radiusMm) {
                        seen[j] = true
                        stack.add(j)
                    }
                }
            }
            assertTrue("$lobe $side cluster is contiguous", seen.all { it })
        }
    }

    @Test fun sulcusAccentsSitInSurfaceGrooves() {
        val accents = NeuroEngine.GYRI.filter { it.isSulcusAccent }
        val gyri = NeuroEngine.GYRI.filter { !it.isSulcusAccent }
        assertEquals(
            setOf("Central sulcus", "Sylvian fissure", "Parieto-occipital sulcus"),
            accents.map { it.name }.toSet()
        )
        accents.forEach { a ->
            val sameSide = gyri.filter { it.hemisphere == a.hemisphere }
            assertTrue("${a.name} touches a gyrus", sameSide.any { dist(a, it) < a.radiusMm + it.radiusMm })
            assertTrue("${a.name} is not buried", sameSide.all { dist(a, it) + a.radiusMm > it.radiusMm })
            assertTrue("${a.name} is smaller than every gyrus", gyri.all { a.radiusMm < it.radiusMm })
        }
    }

    // ---------------------------------------------------------------- tracts

    @Test fun fiveTractsWithExactNames() {
        assertEquals(
            listOf(
                "Arcuate Fasciculus", "Corticospinal Tract", "Corpus Callosum", "Optic Radiation", "Default Mode Network"
            ),
            NeuroEngine.TRACTS.map { it.name }
        )
        assertEquals(5, NeuroEngine.TRACTS.map { it.key }.toSet().size)
        NeuroEngine.TRACTS.forEach { t ->
            assertTrue("${t.name} is a curved multi-segment bundle", t.nodes.size >= 4)
            t.nodes.forEach { assertTrue(it.label.isNotBlank()) }
            assertTrue(t.function.isNotBlank() && t.lesionDeficit.isNotBlank())
            assertTrue(t.myelinationIndex in 0f..1f)
            assertTrue(t.conductionVelocityMs > 0f)
        }
    }

    @Test fun tractEndpointsLieInsideDeclaredLobes() {
        NeuroEngine.tractPaths().forEach { p ->
            val line = p.polylineMm
            val last = line.count - 1
            assertTrue(
                "${p.tract.name} ${p.hemisphere} origin in ${p.tract.originLobe}",
                NeuroEngine.isInsideLobe(p.tract.originLobe, line.x(0), line.y(0), line.z(0), 2f)
            )
            assertTrue(
                "${p.tract.name} ${p.hemisphere} termination in ${p.tract.terminalLobe}",
                NeuroEngine.isInsideLobe(p.tract.terminalLobe, line.x(last), line.y(last), line.z(last), 2f)
            )
            assertTrue(p.tract.originLobe in p.tract.connects && p.tract.terminalLobe in p.tract.connects)
        }
        assertEquals(setOf(LobeId.FRONTAL, LobeId.TEMPORAL), NeuroEngine.tractByKey("arcuate").connects)
        assertEquals(setOf(LobeId.FRONTAL, LobeId.BRAINSTEM), NeuroEngine.tractByKey("corticospinal").connects)
        assertEquals(setOf(LobeId.BRAINSTEM, LobeId.OCCIPITAL), NeuroEngine.tractByKey("optic").connects)
        assertEquals(setOf(LobeId.FRONTAL), NeuroEngine.tractByKey("callosum").connects)
        assertEquals(setOf(LobeId.FRONTAL, LobeId.PARIETAL, LobeId.TEMPORAL), NeuroEngine.tractByKey("dmn").connects)

        // Named anatomical anchors: Broca, Wernicke, thalamus (LGN), medulla (pyramid).
        fun inside(n: TractNode, sphereName: String, side: Hemisphere): Boolean =
            NeuroEngine.GYRI.filter { it.name.startsWith(sphereName) && it.hemisphere == side }
                .any { dist(n.xMm, n.yMm, n.zMm, it.xMm, it.yMm, it.zMm) <= it.radiusMm }
        val arcuate = NeuroEngine.tractByKey("arcuate")
        assertTrue(inside(arcuate.nodes.first(), "Inferior frontal gyrus", Hemisphere.LEFT))
        assertTrue(inside(arcuate.nodes.last(), "Superior temporal gyrus (posterior", Hemisphere.LEFT))
        assertTrue(inside(NeuroEngine.tractByKey("optic").nodes.first(), "Thalamus", Hemisphere.LEFT))
        assertTrue(inside(NeuroEngine.tractByKey("corticospinal").nodes.first(), "Precentral gyrus", Hemisphere.LEFT))
        assertTrue(inside(NeuroEngine.tractByKey("corticospinal").nodes.last(), "Medulla oblongata", Hemisphere.MIDLINE))
        // A point far outside the head is in no lobe.
        LobeId.values().forEach { assertFalse(NeuroEngine.isInsideLobe(it, 300f, 300f, 300f, 2f)) }
    }

    @Test fun bilateralTractsExpandToMirroredPaths() {
        val paths = NeuroEngine.tractPaths()
        assertEquals(8, paths.size)
        fun of(key: String) = paths.filter { it.tract.key == key }

        val arcuate = of("arcuate")
        assertEquals(listOf(Hemisphere.LEFT), arcuate.map { it.hemisphere })
        for (i in 0 until arcuate[0].polylineMm.count) assertTrue(arcuate[0].polylineMm.x(i) < 0f)

        listOf("corticospinal", "optic", "dmn").forEach { key ->
            val both = of(key)
            assertEquals(key, listOf(Hemisphere.LEFT, Hemisphere.RIGHT), both.map { it.hemisphere })
            val l = both[0].polylineMm
            val r = both[1].polylineMm
            assertEquals(l.count, r.count)
            for (i in 0 until l.count) {
                assertTrue("$key left node $i", l.x(i) < 0f)
                assertEquals(-l.x(i), r.x(i), 0f)
                assertEquals(l.y(i), r.y(i), 0f)
                assertEquals(l.z(i), r.z(i), 0f)
            }
            assertEquals(both[0].lengthMm, both[1].lengthMm, 1e-4f)
        }

        val cc = of("callosum")
        assertEquals(listOf(Hemisphere.MIDLINE), cc.map { it.hemisphere })
        val line = cc[0].polylineMm
        val n = line.count
        assertTrue(line.x(0) < 0f && line.x(n - 1) > 0f)
        assertTrue("callosum crosses the midline", (0 until n).any { line.x(it) == 0f })
        for (i in 0 until n) {
            assertEquals(-line.x(i), line.x(n - 1 - i), 0f)
            assertEquals(line.y(i), line.y(n - 1 - i), 0f)
            assertEquals(line.z(i), line.z(n - 1 - i), 0f)
        }
    }

    @Test fun geodesicLengthSumsSegments() {
        val legs = Polyline(floatArrayOf(0f, 0f, 0f, 3f, 0f, 0f, 3f, 4f, 0f, 3f, 4f, 12f))
        assertEquals(19f, NeuroEngine.geodesicLengthMm(legs), 1e-5f)
        assertEquals(19f, legs.length, 1e-5f)
        assertEquals(3, legs.segmentCount)
        assertEquals(13f, NeuroEngine.euclideanMm(0f, 0f, 0f, 3f, 4f, 12f), 1e-5f)
        assertEquals(5f, NeuroEngine.euclideanMm(1f, 1f, 1f, 4f, 5f, 1f), 1e-5f)
        assertEquals(0f, NeuroEngine.geodesicLengthMm(Polyline(floatArrayOf(1f, 2f, 3f))), 0f)

        NeuroEngine.tractPaths().forEach { p ->
            val line = p.polylineMm
            val last = line.count - 1
            val chord = NeuroEngine.euclideanMm(line.x(0), line.y(0), line.z(0), line.x(last), line.y(last), line.z(last))
            val geodesic = NeuroEngine.geodesicLengthMm(p)
            assertEquals(nodeLength(p.tract), geodesic, 1e-3f)
            assertTrue("${p.tract.name}: curved path $geodesic > chord $chord", geodesic > chord + 1f)
        }
    }

    @Test fun tractLengthsAreAnatomicallyPlausible() {
        val ranges = mapOf(
            "arcuate" to 70f..130f,
            "corticospinal" to 100f..160f,
            "callosum" to 60f..130f,
            "optic" to 70f..120f,
            "dmn" to 150f..260f
        )
        NeuroEngine.TRACTS.forEach { t ->
            val len = NeuroEngine.tractTelemetry(t).lengthMm
            assertTrue("${t.name} length $len mm", len in ranges.getValue(t.key))
        }
    }

    @Test fun conductionDelayIsDistanceOverVelocity() {
        assertEquals(2.0f, NeuroEngine.conductionDelayMs(120f, 60f), 0f)
        assertEquals(2.5f, NeuroEngine.conductionDelayMs(95f, 38f), 0f)
        assertEquals(0f, NeuroEngine.conductionDelayMs(0f, 10f), 0f)
        NeuroEngine.TRACTS.forEach { t ->
            val tele = NeuroEngine.tractTelemetry(t)
            assertEquals(t.name, nodeLength(t), tele.lengthMm, 1e-3f)
            assertEquals(t.name, nodeLength(t) / t.conductionVelocityMs, tele.conductionDelayMs, 1e-4f)
            assertEquals(t.conductionVelocityMs, tele.conductionVelocityMs, 0f)
            assertEquals(t.myelinationIndex, tele.myelinationIndex, 0f)
        }
        // Heavily myelinated corticospinal fibres are the fastest, callosal fibres the slowest.
        assertEquals("Corticospinal Tract", NeuroEngine.TRACTS.maxByOrNull { it.conductionVelocityMs }!!.name)
        assertEquals("Corpus Callosum", NeuroEngine.TRACTS.minByOrNull { it.conductionVelocityMs }!!.name)
        assertTrue(
            NeuroEngine.tractTelemetry(NeuroEngine.tractByKey("corticospinal")).conductionDelayMs <
                NeuroEngine.tractTelemetry(NeuroEngine.tractByKey("callosum")).conductionDelayMs
        )
    }

    @Test fun conductionDelayRejectsInvalidInput() {
        listOf(0f to 100f, -5f to 100f, Float.NaN to 100f).forEach { (velocity, length) ->
            try {
                NeuroEngine.conductionDelayMs(length, velocity)
                fail("velocity $velocity must be rejected")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message!!.contains("velocity"))
            }
        }
        try {
            NeuroEngine.conductionDelayMs(-1f, 50f)
            fail("negative length must be rejected")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("length"))
        }
    }

    // ---------------------------------------------------------------- fMRI BOLD

    @Test fun zScoreFormula() {
        assertEquals(1.0f, NeuroEngine.zScore(12f, 10f, 2f), 0f)
        assertEquals(-2.0f, NeuroEngine.zScore(7f, 10f, 1.5f), 0f)
        assertEquals(0f, NeuroEngine.zScore(10f, 10f, 3f), 0f)
        // Documented guard: a non-positive SD yields 0 instead of Infinity / NaN.
        assertEquals(0f, NeuroEngine.zScore(5f, 1f, 0f), 0f)
    }

    @Test fun boldZScoreMatchesBlockDesignStatistic() {
        for (task in BoldTask.values()) for (lobe in LobeId.values()) for (side in sides) {
            val series = NeuroEngine.boldSeries(task, lobe, side)
            assertEquals(80, series.size)
            // Independent restatement of the design: TR 2 s, 20 s rest then 20 s task, 6 s haemodynamic lag.
            val taskSamples = ArrayList<Double>()
            val restSamples = ArrayList<Double>()
            for (i in series.indices) {
                val t = i * 2 - 6
                if (t >= 0 && t % 40 >= 20) taskSamples.add(series[i].toDouble()) else restSamples.add(series[i].toDouble())
            }
            val restMean = restSamples.average()
            val restSd = sqrt(restSamples.sumOf { (it - restMean) * (it - restMean) } / (restSamples.size - 1))
            val expected = (taskSamples.average() - restMean) / restSd
            assertEquals("$task $lobe $side", expected, NeuroEngine.boldZScore(task, lobe, side).toDouble(), 1e-3)
        }
        // The first rest block is pure baseline and the series is deterministic.
        val a = NeuroEngine.boldSeries(BoldTask.MOTOR, LobeId.FRONTAL, Hemisphere.LEFT)
        val b = NeuroEngine.boldSeries(BoldTask.MOTOR, LobeId.FRONTAL, Hemisphere.LEFT)
        assertTrue(a.contentEquals(b))
        assertTrue(a.maxOrNull()!! > 1.5f)
    }

    @Test fun boldZScoreIncreasesWithActivationWeight() {
        val samples = ArrayList<Pair<Float, Float>>()
        for (task in BoldTask.values()) for (lobe in LobeId.values()) for (side in sides) {
            val w = NeuroEngine.boldActivation(task, lobe, side)
            assertTrue("$task $lobe $side weight $w", w in 0f..1f)
            samples.add(w to NeuroEngine.boldZScore(task, lobe, side))
        }
        val sorted = samples.sortedBy { it.first }
        for (i in 1 until sorted.size) {
            val lo = sorted[i - 1]
            val hi = sorted[i]
            if (hi.first > lo.first) assertTrue("z rises from $lo to $hi", hi.second > lo.second)
            else assertEquals(lo.second, hi.second, 1e-5f)
        }
        assertEquals(
            (NeuroEngine.boldActivation(BoldTask.LANGUAGE, LobeId.FRONTAL, Hemisphere.LEFT) +
                NeuroEngine.boldActivation(BoldTask.LANGUAGE, LobeId.FRONTAL, Hemisphere.RIGHT)) / 2f,
            NeuroEngine.boldActivation(BoldTask.LANGUAGE, LobeId.FRONTAL, Hemisphere.MIDLINE),
            1e-6f
        )
    }

    @Test fun boldTaskNetworksMatchFunctionalAnatomy() {
        // Language: left-lateralised, peaking in frontal (Broca) / temporal (Wernicke) cortex.
        assertTrue(
            NeuroEngine.boldZScore(BoldTask.LANGUAGE, LobeId.FRONTAL, Hemisphere.LEFT) >
                NeuroEngine.boldZScore(BoldTask.LANGUAGE, LobeId.FRONTAL, Hemisphere.RIGHT)
        )
        assertTrue(NeuroEngine.boldLateralityIndex(BoldTask.LANGUAGE, LobeId.FRONTAL) > 0.2f)
        assertTrue(NeuroEngine.boldLateralityIndex(BoldTask.LANGUAGE, LobeId.TEMPORAL) > 0.2f)
        assertEquals(setOf(LobeId.FRONTAL, LobeId.TEMPORAL), lobesByPeakZ(BoldTask.LANGUAGE).take(2).toSet())

        // Visual-spatial: occipital first, then parietal (dorsal stream).
        assertEquals(listOf(LobeId.OCCIPITAL, LobeId.PARIETAL), lobesByPeakZ(BoldTask.VISUAL_SPATIAL).take(2))

        // Motor: frontal motor cortex and (crossed, right) cerebellum.
        assertEquals(setOf(LobeId.FRONTAL, LobeId.CEREBELLUM), lobesByPeakZ(BoldTask.MOTOR).take(2).toSet())
        assertTrue(NeuroEngine.boldLateralityIndex(BoldTask.MOTOR, LobeId.FRONTAL) > 0f)
        assertTrue(NeuroEngine.boldLateralityIndex(BoldTask.MOTOR, LobeId.CEREBELLUM) < 0f)

        // Resting DMN: symmetric frontal / parietal hubs.
        assertEquals(setOf(LobeId.FRONTAL, LobeId.PARIETAL), lobesByPeakZ(BoldTask.RESTING_DMN).take(2).toSet())
        assertEquals(0f, NeuroEngine.boldLateralityIndex(BoldTask.RESTING_DMN, LobeId.PARIETAL), 1e-6f)

        // Strongly recruited regions clear the conventional z > 3.1 threshold, idle regions do not.
        assertTrue(peakZ(BoldTask.VISUAL_SPATIAL, LobeId.OCCIPITAL) > 3.1f)
        assertTrue(peakZ(BoldTask.MOTOR, LobeId.TEMPORAL) < 3.1f)
    }

    @Test fun haemodynamicResponseShape() {
        assertEquals(0f, NeuroEngine.hrf(0f), 0f)
        assertEquals(0f, NeuroEngine.hrf(-3f), 0f)
        var peakT = 0f
        var peakV = -1f
        var troughT = 0f
        var troughV = 1f
        for (i in 0..600) {
            val t = i * 0.05f
            val v = NeuroEngine.hrf(t)
            if (v > peakV) { peakV = v; peakT = t }
            if (v < troughV) { troughV = v; troughT = t }
        }
        assertTrue("peak at $peakT s", peakT in 4f..6.5f)
        assertEquals(1f, peakV, 1e-3f)
        assertEquals(peakT, NeuroEngine.boldTimeToPeakS(), 0.06f)
        assertTrue("undershoot $troughV at $troughT s", troughV < 0f && troughT in 10f..20f)
        assertTrue(abs(troughV) < 0.25f)
        assertTrue(abs(NeuroEngine.hrf(30f)) < 0.01f)
    }

    @Test fun activeTractsFollowModeAndTask() {
        fun names(mode: VisualMode, lobe: LobeId, task: BoldTask) = NeuroEngine.activeTracts(mode, lobe, task).map { it.name }
        // fMRI mode: the task network, whatever lobe is selected.
        LobeId.values().forEach { lobe ->
            assertEquals(listOf("Arcuate Fasciculus"), names(VisualMode.FMRI_BOLD, lobe, BoldTask.LANGUAGE))
            assertEquals(listOf("Optic Radiation"), names(VisualMode.FMRI_BOLD, lobe, BoldTask.VISUAL_SPATIAL))
            assertEquals(listOf("Corticospinal Tract"), names(VisualMode.FMRI_BOLD, lobe, BoldTask.MOTOR))
            assertEquals(
                listOf("Default Mode Network", "Corpus Callosum"),
                names(VisualMode.FMRI_BOLD, lobe, BoldTask.RESTING_DMN)
            )
        }
        // Anatomical / connectome mode: tracts touching the selected lobe, independent of the task.
        listOf(VisualMode.ANATOMICAL, VisualMode.CONNECTOME).forEach { mode ->
            assertEquals(
                listOf("Arcuate Fasciculus", "Corticospinal Tract", "Corpus Callosum", "Default Mode Network"),
                names(mode, LobeId.FRONTAL, BoldTask.VISUAL_SPATIAL)
            )
            assertEquals(listOf("Optic Radiation"), names(mode, LobeId.OCCIPITAL, BoldTask.MOTOR))
            assertEquals(listOf("Corticospinal Tract", "Optic Radiation"), names(mode, LobeId.BRAINSTEM, BoldTask.LANGUAGE))
            assertEquals(
                listOf("Arcuate Fasciculus", "Optic Radiation", "Default Mode Network"),
                names(mode, LobeId.TEMPORAL, BoldTask.LANGUAGE)
            )
            LobeId.values().forEach { assertTrue("$it has a tract", names(mode, it, BoldTask.LANGUAGE).isNotEmpty()) }
        }
        assertEquals(NeuroEngine.tractsForLobe(LobeId.PARIETAL).map { it.key }, listOf("arcuate", "callosum", "dmn"))
    }

    @Test fun lobeTelemetryKpisAreConsistent() {
        val frontal = NeuroEngine.lobeTelemetry(LobeId.FRONTAL, VisualMode.CONNECTOME, BoldTask.LANGUAGE)
        assertEquals(4, frontal.activeTractCount)
        // (35 + 60 + 10 + 15) / 4 m/s
        assertEquals(30.0f, frontal.meanConductionVelocityMs, 1e-4f)
        assertEquals(440f, frontal.lobeVolumeCm3, 0f)
        assertEquals(peakZ(BoldTask.LANGUAGE, LobeId.FRONTAL), frontal.boldZScore, 0f)

        val occipital = NeuroEngine.lobeTelemetry(LobeId.OCCIPITAL, VisualMode.ANATOMICAL, BoldTask.VISUAL_SPATIAL)
        assertEquals(1, occipital.activeTractCount)
        assertEquals(25.0f, occipital.meanConductionVelocityMs, 1e-4f)

        // (15 + 10) / 2 m/s for the resting network in fMRI mode.
        val dmn = NeuroEngine.lobeTelemetry(LobeId.PARIETAL, VisualMode.FMRI_BOLD, BoldTask.RESTING_DMN)
        assertEquals(2, dmn.activeTractCount)
        assertEquals(12.5f, dmn.meanConductionVelocityMs, 1e-4f)

        for (mode in VisualMode.values()) for (lobe in LobeId.values()) for (task in BoldTask.values()) {
            val t = NeuroEngine.lobeTelemetry(lobe, mode, task)
            val tracts = NeuroEngine.activeTracts(mode, lobe, task)
            assertEquals(tracts.size, t.activeTractCount)
            assertEquals(tracts.map { it.conductionVelocityMs }.average().toFloat(), t.meanConductionVelocityMs, 1e-4f)
            assertEquals(NeuroEngine.region(lobe).volumeCm3, t.lobeVolumeCm3, 0f)
        }

        // Latency = conduction delay of the task tract + 0.8 ms per synapse (1 terminal, 2 related, 3 remote).
        val cstDelay = nodeLength(NeuroEngine.tractByKey("corticospinal")) / 60f
        assertEquals(cstDelay + 0.8f, NeuroEngine.boldLatencyMs(BoldTask.MOTOR, LobeId.FRONTAL), 1e-4f)
        assertEquals(cstDelay + 1.6f, NeuroEngine.boldLatencyMs(BoldTask.MOTOR, LobeId.CEREBELLUM), 1e-4f)
        assertEquals(cstDelay + 2.4f, NeuroEngine.boldLatencyMs(BoldTask.MOTOR, LobeId.OCCIPITAL), 1e-4f)
    }

    // ---------------------------------------------------------------- XR port audit

    @Test fun portBenchmarkRatios() {
        val p = NeuroEngine.portMetrics()
        val paths = NeuroEngine.tractPaths()
        // Connectome mode with the frontal lobe focused, the busiest state the stage can reach,
        // counted by hand: every gyrus sphere except the three midline brainstem spheres (drawn as
        // segments), the three segments, every tube segment, three pulses on each path of a tract
        // that touches the frontal lobe, and the frontal halo shells (8 gyri per hemisphere).
        val gyrusSpheres = NeuroEngine.GYRI.count { !it.isSulcusAccent } - 3
        val frontalShells = NeuroEngine.GYRI.count { !it.isSulcusAccent && it.lobe == LobeId.FRONTAL }
        val frontalPaths = paths.count { LobeId.FRONTAL in it.tract.connects || LobeId.FRONTAL in it.tract.related }
        assertEquals(6, frontalPaths)
        assertEquals(8, paths.size)
        val legacyObjects = gyrusSpheres + NeuroEngine.brainstemSegments.size +
            paths.sumOf { it.tract.nodes.size - 1 } + frontalPaths * 3 + frontalShells
        assertEquals(135, legacyObjects)
        assertEquals(legacyObjects, p.legacyDrawCalls)
        // Native batches: 13 sphere material groups + 3 brainstem meshes + 5 tract materials + pulses + halos.
        assertEquals(13 + 3 + 5 + 1 + 1, p.nativeDrawCalls)
        assertTrue(p.nativeDrawCalls in 1 until p.legacyDrawCalls)

        assertEquals(p.legacyDrawCalls.toFloat() / p.nativeDrawCalls, p.drawCallReduction, 1e-5f)
        assertTrue(p.drawCallReduction > 1f)
        assertEquals(p.legacyFrameTimeMs / p.nativeFrameTimeMs, p.frameTimeSpeedup, 1e-5f)
        assertTrue(p.frameTimeSpeedup > 1f)
        assertEquals(1000f / p.nativeFrameTimeMs, p.nativeFps, 1e-3f)
        assertEquals(1000f / p.legacyFrameTimeMs, p.legacyFps, 1e-3f)
        assertTrue(p.nativeFps > p.legacyFps)
        // Stated frame model: 9.0 ms base + 0.075 ms per draw call.
        assertEquals(9.0f + 0.075f * p.legacyDrawCalls, p.legacyFrameTimeMs, 1e-3f)
        assertEquals(9.0f + 0.075f * p.nativeDrawCalls, p.nativeFrameTimeMs, 1e-3f)
        assertEquals(1000f / 90f, p.frameBudgetMs, 1e-4f)
        assertTrue(p.nativeWithinFrameBudget)
        // The figures as the Port subwindow, README.md and DEVPOST_SUBMISSION.md print them.
        val f = NeuroEngine::formatFixed
        assertEquals("5.9", f(p.drawCallReduction, 1))
        assertEquals("19.13", f(p.legacyFrameTimeMs, 2))
        assertEquals("52", f(p.legacyFps, 0))
        assertEquals("10.73", f(p.nativeFrameTimeMs, 2))
        assertEquals("93", f(p.nativeFps, 0))
        assertEquals("1.78", f(p.frameTimeSpeedup, 2))
        assertEquals(62, p.legacyMeshAllocationsPerModeToggle)

        assertEquals(0, p.nativeMeshAllocationsPerModeToggle)
        assertTrue(p.legacyMeshAllocationsPerModeToggle > 0)
        assertEquals(
            NeuroEngine.GYRUS_POOL + NeuroEngine.GLASS_GYRUS_POOL + NeuroEngine.SULCUS_POOL +
                NeuroEngine.TRACT_SEGMENT_POOL + NeuroEngine.PULSE_POOL + NeuroEngine.HALO_POOL +
                NeuroEngine.BRAINSTEM_SEGMENT_POOL + NeuroEngine.GLASS_BRAINSTEM_SEGMENT_POOL,
            p.pooledEntityCount
        )
        assertEquals(228, p.pooledEntityCount)
        assertEquals(NeuroEngine.POOL_CAPACITY.total, p.pooledEntityCount)
        // Unit sphere, unit cylinder, midbrain cylinder, pons capsule, medulla capsule.
        assertEquals(5, p.nativeUniqueMeshCount)
        // Legacy: one geometry per gyrus, sulcus accent, brainstem segment, tube segment, pulse and halo.
        assertEquals(60 + 24 + 3 + 38 + 24 + 16, p.legacyUniqueMeshCount)
        assertTrue(p.nativeUniqueMeshCount < p.legacyUniqueMeshCount)

        val basis = p.basis.lowercase()
        assertTrue(basis.contains("modeled") && basis.contains("estimate") && basis.contains("not device measurements"))

        val rows = NeuroEngine.PORT_AUDIT_ROWS
        assertEquals(7, rows.size)
        rows.forEach { assertTrue(it.topic.isNotBlank() && it.legacyWebXr.isNotBlank() && it.nativePico.isNotBlank()) }
        val native = rows.joinToString(" ") { it.nativePico }
        listOf("ECS", "AttachmentPanel", "StageStyle.Mixed", "Form.Volumetric", "Subwindow", "pico-cli").forEach {
            assertTrue("audit covers $it", native.contains(it))
        }
    }

    @Test fun poolSizesMatchTheBuiltScene() {
        val need = NeuroEngine.requiredPoolSizes()
        // 58 mirrored gyri + 2 cerebellar vermis spheres; the 3 midline brainstem spheres are segments.
        assertEquals(NeuroEngine.GYRI.count { !it.isSulcusAccent } - 3, need.gyri)
        assertEquals(NeuroEngine.GYRI.count { it.isSulcusAccent }, need.sulci)
        assertEquals(NeuroEngine.tractPaths().sumOf { it.polylineMm.count - 1 }, need.tractSegments)
        assertEquals(NeuroEngine.tractPaths().size * NeuroEngine.PULSES_PER_PATH, need.pulses)
        assertEquals(60, need.gyri)
        assertEquals(24, need.sulci)
        assertEquals(38, need.tractSegments)
        assertEquals(24, need.pulses)
        // Frontal lobe: 8 gyri per hemisphere.
        assertEquals(16, need.halos)
        assertEquals(3, need.brainstemSegments)
        assertEquals(need.gyri, need.glassGyri)
        assertEquals(need.brainstemSegments, need.glassBrainstemSegments)
        assertEquals(228, need.total)

        // The stage builds exactly the pools: no missing and no idle entities.
        assertEquals(need.gyri, NeuroEngine.GYRUS_POOL)
        assertEquals(need.glassGyri, NeuroEngine.GLASS_GYRUS_POOL)
        assertEquals(need.sulci, NeuroEngine.SULCUS_POOL)
        assertEquals(need.tractSegments, NeuroEngine.TRACT_SEGMENT_POOL)
        assertEquals(need.pulses, NeuroEngine.PULSE_POOL)
        assertEquals(need.halos, NeuroEngine.HALO_POOL)
        assertEquals(need.brainstemSegments, NeuroEngine.BRAINSTEM_SEGMENT_POOL)
        assertEquals(need.glassBrainstemSegments, NeuroEngine.GLASS_BRAINSTEM_SEGMENT_POOL)
        assertEquals(need, NeuroEngine.POOL_CAPACITY)
        assertEquals(need.total, NeuroEngine.POOLED_ENTITY_TOTAL)
        LobeId.values().forEach { assertTrue("halo pool covers ${it.label}", NeuroEngine.haloCount(it) <= NeuroEngine.HALO_POOL) }
        assertEquals(5, NeuroEngine.haloCount(LobeId.BRAINSTEM))
        assertEquals(10, NeuroEngine.haloCount(LobeId.CEREBELLUM))
        // The shells wrap exactly the drawn gyri of the focused lobe, in both hemispheres.
        LobeId.values().forEach { lobe ->
            val wrapped = NeuroEngine.haloGyrusIndices(lobe)
            assertEquals(wrapped.size, wrapped.toSet().size)
            assertTrue(wrapped.all { it in NeuroEngine.SCENE_GYRUS_INDICES && NeuroEngine.GYRI[it].lobe == lobe })
            assertEquals(NeuroEngine.SCENE_GYRUS_INDICES.count { NeuroEngine.GYRI[it].lobe == lobe }, wrapped.size)
            assertEquals(wrapped.size + (if (lobe == LobeId.BRAINSTEM) 3 else 0), NeuroEngine.haloCount(lobe))
        }
        cerebralLobes.forEach { lobe ->
            val wrapped = NeuroEngine.haloGyrusIndices(lobe).map { NeuroEngine.GYRI[it].hemisphere }
            assertEquals(wrapped.count { it == Hemisphere.LEFT }, wrapped.count { it == Hemisphere.RIGHT })
            assertEquals(wrapped.size, 2 * wrapped.count { it == Hemisphere.LEFT })
        }
    }

    @Test fun brainstemIsDrawnOnceAsSegments() {
        val gyri = NeuroEngine.GYRI
        val skipped = gyri.filter { NeuroEngine.isDrawnAsBrainstemSegment(it) }
        // Exactly the structures that exist as segments are skipped as spheres.
        assertEquals(NeuroEngine.brainstemSegments.map { it.name }.toSet(), skipped.map { it.name }.toSet())
        assertEquals(3, skipped.size)
        skipped.forEach { s ->
            val seg = NeuroEngine.brainstemSegments.first { it.name == s.name }
            // The sphere centre sits on the segment: within one radius of the segment midpoint.
            val d = dist(
                s.xMm, s.yMm, s.zMm,
                (seg.axMm + seg.bxMm) / 2f, (seg.ayMm + seg.byMm) / 2f, (seg.azMm + seg.bzMm) / 2f
            )
            assertTrue("${s.name} sphere overlaps its segment", d < s.radiusMm)
        }

        val drawn = NeuroEngine.SCENE_GYRUS_INDICES.map { gyri[it] }
        assertEquals(drawn.size, NeuroEngine.SCENE_GYRUS_INDICES.toSet().size)
        assertTrue(drawn.none { it.isSulcusAccent || NeuroEngine.isDrawnAsBrainstemSegment(it) })
        // The thalamus pair and the cerebellar vermis stay spheres.
        assertEquals(2, drawn.count { it.name == "Thalamus" })
        assertEquals(2, drawn.count { it.hemisphere == Hemisphere.MIDLINE })
        assertTrue(drawn.filter { it.hemisphere == Hemisphere.MIDLINE }.all { it.lobe == LobeId.CEREBELLUM })

        val sulci = NeuroEngine.SCENE_SULCUS_INDICES.map { gyri[it] }
        assertTrue(sulci.all { it.isSulcusAccent })
        // Every sphere is drawn exactly one way: gyrus entity, sulcus entity or brainstem segment.
        assertEquals(gyri.size, drawn.size + sulci.size + skipped.size)
    }

    @Test fun cortexGroupsCoverEverySphere() {
        val groups = NeuroEngine.CORTEX_GROUPS
        assertEquals(groups.size, groups.toSet().size)
        // Six lobes left and right, plus the cerebellar vermis and the brainstem axis on the midline.
        assertEquals(14, groups.size)
        assertEquals(
            setOf(LobeId.CEREBELLUM, LobeId.BRAINSTEM),
            groups.filter { it.hemisphere == Hemisphere.MIDLINE }.map { it.lobe }.toSet()
        )
        NeuroEngine.GYRI.filter { !it.isSulcusAccent }.forEach {
            val i = NeuroEngine.cortexGroupIndex(it.lobe, it.hemisphere)
            assertTrue(i in groups.indices)
            assertEquals(CortexGroup(it.lobe, it.hemisphere), groups[i])
        }
        assertEquals(-1, NeuroEngine.cortexGroupIndex(LobeId.FRONTAL, Hemisphere.MIDLINE))
    }

    @Test fun sceneLoadPerVisualMode() {
        val anatomy = NeuroEngine.sceneLoad(VisualMode.ANATOMICAL)
        val tracts = NeuroEngine.sceneLoad(VisualMode.CONNECTOME)
        val fmri = NeuroEngine.sceneLoad(VisualMode.FMRI_BOLD)
        // Every mode peaks with the frontal lobe focused: its 16 halo shells and their one batch.
        // Anatomical / fMRI: 60 gyri + 3 brainstem segments + 24 sulci + 16 halos;
        // batches = 13 sphere groups + 3 brainstem meshes + sulci + halos.
        assertEquals(60 + 3 + 24 + 16, anatomy.visibleEntities)
        assertEquals(13 + 3 + 1 + 1, anatomy.meshMaterialBatches)
        assertEquals(anatomy.visibleEntities, fmri.visibleEntities)
        assertEquals(anatomy.meshMaterialBatches, fmri.meshMaterialBatches)
        // Connectome: 60 glass gyri + 3 glass segments + 38 tube segments + 16 halos + 18 pulses on
        // the 6 paths that touch the frontal lobe; batches = 13 sphere groups + 3 brainstem meshes +
        // 5 tracts + pulses + halos.
        assertEquals(60 + 3 + 38 + 18 + 16, tracts.visibleEntities)
        assertEquals(13 + 3 + 5 + 1 + 1, tracts.meshMaterialBatches)
        // The pulse pool and the halo pool are never both enabled in full, so the peak is below
        // the sum of the Connectome pools.
        assertTrue(
            tracts.visibleEntities < NeuroEngine.GLASS_GYRUS_POOL + NeuroEngine.GLASS_BRAINSTEM_SEGMENT_POOL +
                NeuroEngine.TRACT_SEGMENT_POOL + NeuroEngine.PULSE_POOL + NeuroEngine.HALO_POOL
        )
        // Each figure is the largest total the stage can enable in that mode, and the audit basis
        // names the lobe that reaches it.
        VisualMode.values().forEach { mode ->
            val load = NeuroEngine.sceneLoad(mode)
            assertEquals(LobeId.FRONTAL, load.peakLobe)
            val totals = LobeId.values().flatMap { lobe ->
                BoldTask.values().map { NeuroEngine.enabledPoolEntities(mode, lobe, it).total }
            }
            assertEquals(totals.maxOrNull(), load.visibleEntities)
            assertEquals(
                load.visibleEntities,
                NeuroEngine.enabledPoolEntities(mode, load.peakLobe, BoldTask.LANGUAGE).total
            )
        }
        assertTrue(NeuroEngine.PORT_BASIS.contains(LobeId.FRONTAL.label + " lobe focused"))
        // The audit quotes the busiest mode, and no mode ever enables more than the pooled total.
        val busiest = VisualMode.values().maxByOrNull { NeuroEngine.sceneLoad(it).visibleEntities }
        assertEquals(NeuroEngine.PORT_AUDIT_MODE, busiest)
        VisualMode.values().forEach {
            val load = NeuroEngine.sceneLoad(it)
            assertEquals(it, load.mode)
            assertTrue(load.visibleEntities <= NeuroEngine.POOLED_ENTITY_TOTAL)
            assertTrue(load.meshMaterialBatches < load.visibleEntities)
        }
    }

    @Test fun enabledPoolEntitiesPerLobeAndMode() {
        // Per focused lobe, counted by hand from the tract and atlas tables: tract paths that pulse
        // in Connectome mode (three pulses each) and halo shells (drawn gyri of the lobe in both
        // hemispheres; the brainstem relay has the thalamus pair and the three segment meshes).
        val expected = mapOf(
            LobeId.FRONTAL to intArrayOf(6, 16),
            LobeId.PARIETAL to intArrayOf(4, 12),
            LobeId.TEMPORAL to intArrayOf(5, 12),
            LobeId.OCCIPITAL to intArrayOf(2, 8),
            LobeId.CEREBELLUM to intArrayOf(2, 10),
            LobeId.BRAINSTEM to intArrayOf(4, 5)
        )
        assertEquals(LobeId.values().toSet(), expected.keys)
        val connectomeTotals = HashMap<LobeId, Int>()
        for (lobe in LobeId.values()) {
            val paths = expected.getValue(lobe)[0]
            val shells = expected.getValue(lobe)[1]
            for (task in BoldTask.values()) {
                // Connectome: glass twins and every tube on, opaque tissue off, pulses on active paths.
                val c = NeuroEngine.enabledPoolEntities(VisualMode.CONNECTOME, lobe, task)
                assertEquals(PoolSizes(0, 0, 38, paths * 3, shells, 0, 60, 3), c)
                assertEquals(60 + 3 + 38 + paths * 3 + shells, c.total)
                connectomeTotals[lobe] = c.total
                // Anatomical and fMRI: opaque gyri, sulci and brainstem segments on, no tube, no pulse.
                for (mode in listOf(VisualMode.ANATOMICAL, VisualMode.FMRI_BOLD)) {
                    val o = NeuroEngine.enabledPoolEntities(mode, lobe, task)
                    assertEquals(PoolSizes(60, 24, 0, 0, shells, 3, 0, 0), o)
                    assertEquals(60 + 24 + 3 + shells, o.total)
                }
            }
        }
        assertEquals(
            mapOf(
                LobeId.FRONTAL to 135,
                LobeId.PARIETAL to 125,
                LobeId.TEMPORAL to 128,
                LobeId.OCCIPITAL to 115,
                LobeId.CEREBELLUM to 117,
                LobeId.BRAINSTEM to 118
            ),
            connectomeTotals
        )

        // Every state fits its pools, and no state enables the whole pulse pool: no lobe touches
        // all five tracts, so at most 18 of the 24 pulses run at once.
        val cap = NeuroEngine.POOL_CAPACITY
        var maxPulses = 0
        for (mode in VisualMode.values()) for (lobe in LobeId.values()) for (task in BoldTask.values()) {
            val e = NeuroEngine.enabledPoolEntities(mode, lobe, task)
            assertTrue(e.gyri <= cap.gyri && e.sulci <= cap.sulci && e.tractSegments <= cap.tractSegments)
            assertTrue(e.pulses <= cap.pulses && e.halos in 1..cap.halos)
            assertTrue(e.brainstemSegments <= cap.brainstemSegments && e.glassGyri <= cap.glassGyri)
            assertTrue(e.glassBrainstemSegments <= cap.glassBrainstemSegments)
            assertTrue(e.total < NeuroEngine.POOLED_ENTITY_TOTAL)
            maxPulses = maxOf(maxPulses, e.pulses)
        }
        assertEquals(18, maxPulses)
        assertTrue(maxPulses < NeuroEngine.PULSE_POOL)
        // Each pulse still has a state that uses it: every tract path pulses for at least one lobe.
        NeuroEngine.tractPaths().forEach { path ->
            assertTrue(LobeId.values().any { lobe -> NeuroEngine.tractsForLobe(lobe).any { it.key == path.tract.key } })
        }
    }

    // ---------------------------------------------------------------- BOLD heat map

    @Test fun heatRampRunsCoolToHot() {
        val c = FloatArray(3)
        NeuroEngine.heatRamp(0f, c)
        assertEquals(0.16f, c[0], 1e-6f); assertEquals(0.24f, c[1], 1e-6f); assertEquals(0.62f, c[2], 1e-6f)
        assertTrue("cold end is blue", c[2] > c[0] && c[2] > c[1])
        NeuroEngine.heatRamp(1f, c)
        assertEquals(1.00f, c[0], 1e-6f); assertEquals(0.93f, c[1], 1e-6f); assertEquals(0.35f, c[2], 1e-6f)
        assertTrue("hot end is warm", c[0] > c[2] && c[1] > c[2])
        // Halfway between the teal stop (0.35) and the orange stop (0.65).
        NeuroEngine.heatRamp(0.5f, c)
        assertEquals((0.12f + 1.00f) / 2f, c[0], 1e-4f)
        assertEquals((0.66f + 0.55f) / 2f, c[1], 1e-4f)
        assertEquals((0.70f + 0.12f) / 2f, c[2], 1e-4f)
        // Relative luminance never decreases along the ramp (hotter reads brighter), blue only
        // falls once the ramp turns warm, and input is clamped.
        var lastLuminance = -1f
        for (i in 0..100) {
            NeuroEngine.heatRamp(i / 100f, c)
            assertTrue(c.all { it in 0f..1f })
            val luminance = 0.2126f * c[0] + 0.7152f * c[1] + 0.0722f * c[2]
            assertTrue("luminance is monotonic at $i", luminance >= lastLuminance - 1e-5f)
            lastLuminance = luminance
        }
        val warm = FloatArray(3)
        NeuroEngine.heatRamp(0.35f, c)
        NeuroEngine.heatRamp(0.65f, warm)
        assertTrue("teal to orange gains red and loses blue", warm[0] > c[0] && warm[2] < c[2])
        val lo = FloatArray(3)
        val hi = FloatArray(3)
        NeuroEngine.heatRamp(-3f, lo)
        NeuroEngine.heatRamp(0f, c)
        assertTrue(lo.contentEquals(c))
        NeuroEngine.heatRamp(9f, hi)
        NeuroEngine.heatRamp(1f, c)
        assertTrue(hi.contentEquals(c))
        NeuroEngine.heatRamp(Float.NaN, lo)
        NeuroEngine.heatRamp(0f, c)
        assertTrue(lo.contentEquals(c))

        assertEquals(0f, NeuroEngine.boldHeat01(1f), 1e-6f)
        assertEquals(0.5f, NeuroEngine.boldHeat01(4f), 1e-6f)
        assertEquals(1f, NeuroEngine.boldHeat01(7f), 1e-6f)
        assertEquals(0f, NeuroEngine.boldHeat01(-2f), 1e-6f)
        assertEquals(1f, NeuroEngine.boldHeat01(40f), 1e-6f)
        assertEquals(0f, NeuroEngine.boldHeat01(Float.NaN), 1e-6f)
        // Every modelled z-score lands on the ramp without saturating both ends at once.
        BoldTask.values().forEach { task ->
            val heats = LobeId.values().flatMap { lobe ->
                sides.map { NeuroEngine.boldHeat01(NeuroEngine.boldZScore(task, lobe, it)) }
            }
            assertEquals(12, heats.size)
            assertTrue(heats.maxOrNull()!! > 0.6f)
            assertTrue(heats.minOrNull()!! < 0.4f)
        }
    }

    // ---------------------------------------------------------------- focus highlight

    @Test fun accentLightsSitOutsideTheFocusedLobe() {
        val clearance = NeuroEngine.ACCENT_LIGHT_CLEARANCE_MM
        assertEquals(20f, clearance, 0f)
        val solids = NeuroEngine.GYRI.filter { !it.isSulcusAccent }
        fun gap(p: FloatArray, s: GyrusSphere) = dist(p[0], p[1], p[2], s.xMm, s.yMm, s.zMm) - s.radiusMm

        LobeId.values().forEach { lobe ->
            val lights = NeuroEngine.accentLightsMm(lobe)
            assertTrue("${lobe.label} lights fit the pool", lights.size in 1..NeuroEngine.ACCENT_LIGHT_POOL)
            lights.forEach { p ->
                // Outside the tissue: no sphere of the atlas, sulcus accents included, contains the light.
                NeuroEngine.GYRI.forEach { assertTrue("${lobe.label} light is outside ${it.name}", gap(p, it) > 0f) }
                // The focused lobe is the structure nearest to its light, at about the stated clearance.
                val nearest = solids.minByOrNull { gap(p, it) }!!
                assertEquals("structure nearest to the ${lobe.label} light", lobe, nearest.lobe)
                val own = gap(p, nearest)
                assertTrue("${lobe.label} light gap $own", own >= clearance - 0.01f && own <= clearance * 1.5f)
                val other = solids.filter { it.lobe != lobe }.minOf { gap(p, it) }
                assertTrue("${lobe.label} light is nearer to its lobe ($own) than to any other ($other)", own < other)
            }
        }

        // Lateral lobes get one light per hemisphere, left first, mirrored exactly across the midline.
        (cerebralLobes + LobeId.CEREBELLUM).forEach { lobe ->
            val lights = NeuroEngine.accentLightsMm(lobe)
            assertEquals(2, lights.size)
            assertTrue(lights[0][0] < -NeuroEngine.ACCENT_LIGHT_MIN_LATERAL_MM)
            assertEquals(-lights[0][0], lights[1][0], 0f)
            assertEquals(lights[0][1], lights[1][1], 0f)
            assertEquals(lights[0][2], lights[1][2], 0f)
            // Each light is beyond its own hemisphere centroid, as seen from the atlas centre.
            val centroid = NeuroEngine.lobeCentroidMm(lobe, Hemisphere.LEFT)
            val c = NeuroEngine.atlasCenterMm()
            assertTrue(
                dist(c[0], c[1], c[2], lights[0][0], lights[0][1], lights[0][2]) >
                    dist(c[0], c[1], c[2], centroid[0], centroid[1], centroid[2])
            )
        }

        // Temporal lobes are lateral: their bilateral centroid lies near the brain centre, above the
        // brainstem, so the lights must be aimed per hemisphere. Hand-computed left light:
        // centre (0, -17.5, 8.5), left centroid (-48.0, -21.8, -13.0), reach 75.3 mm + 20 mm clearance.
        val temporal = NeuroEngine.accentLightsMm(LobeId.TEMPORAL)
        assertEquals(-86.7f, temporal[0][0], 0.15f)
        assertEquals(-25.3f, temporal[0][1], 0.15f)
        assertEquals(-30.3f, temporal[0][2], 0.15f)
        temporal.forEach { p ->
            val toTemporal = solids.filter { it.lobe == LobeId.TEMPORAL }.minOf { gap(p, it) }
            val toBrainstem = solids.filter { it.lobe == LobeId.BRAINSTEM }.minOf { gap(p, it) }
            assertTrue("temporal light is far from the brainstem", toBrainstem > 2f * toTemporal)
        }

        // The brainstem relay is a midline structure: one light on the midline, below the medulla.
        val stem = NeuroEngine.accentLightsMm(LobeId.BRAINSTEM)
        assertEquals(1, stem.size)
        assertEquals(0f, stem[0][0], 1e-3f)
        assertEquals(-46.3f, stem[0][1], 0.15f)
        assertEquals(-76.5f, stem[0][2], 0.15f)
        val medulla = solids.first { it.name == "Medulla oblongata" }
        assertTrue(stem[0][2] < medulla.zMm - medulla.radiusMm)

        // A larger clearance moves the light further out along the same ray.
        val c = NeuroEngine.atlasCenterMm()
        assertEquals(0f, c[0], 1e-4f)
        assertEquals(-17.5f, c[1], 1e-3f)
        assertEquals(8.5f, c[2], 1e-3f)
        val near = NeuroEngine.accentLightsMm(LobeId.OCCIPITAL, 10f)[0]
        val far = NeuroEngine.accentLightsMm(LobeId.OCCIPITAL, 40f)[0]
        assertEquals(30f, dist(near[0], near[1], near[2], far[0], far[1], far[2]), 1e-2f)
        assertEquals(
            30f,
            dist(c[0], c[1], c[2], far[0], far[1], far[2]) - dist(c[0], c[1], c[2], near[0], near[1], near[2]),
            1e-2f
        )
    }

    // ---------------------------------------------------------------- scene math

    @Test fun mniToSceneIsAScaledRotation() {
        val out = FloatArray(3)
        NeuroEngine.mniToScene(10f, 20f, 30f, 0.002f, out)
        assertEquals(0.02f, out[0], 1e-7f)
        assertEquals(0.06f, out[1], 1e-7f)
        assertEquals(-0.04f, out[2], 1e-7f)

        // Left stays at negative X, superior maps to up (+Y), anterior maps to -Z.
        NeuroEngine.mniToScene(-40f, 0f, 0f, 0.003f, out)
        assertTrue(out[0] < 0f && out[1] == 0f && out[2] == 0f)
        NeuroEngine.mniToScene(0f, 0f, 50f, 0.003f, out)
        assertTrue(out[1] > 0f)
        NeuroEngine.mniToScene(0f, 60f, 0f, 0.003f, out)
        assertTrue(out[2] < 0f)

        // Distances scale exactly by metersPerMm.
        val a = FloatArray(3)
        val b = FloatArray(3)
        val s = 0.0033f
        NeuroEngine.mniToScene(-48f, 20f, 12f, s, a)
        NeuroEngine.mniToScene(-54f, -40f, 12f, s, b)
        val mm = dist(-48f, 20f, 12f, -54f, -40f, 12f)
        assertEquals(mm * s, dist(a[0], a[1], a[2], b[0], b[1], b[2]), 1e-6f)

        // Proper rotation: the images of the x, y, z axes form a right-handed basis (determinant +1).
        val ex = FloatArray(3)
        val ey = FloatArray(3)
        val ez = FloatArray(3)
        NeuroEngine.mniToScene(1f, 0f, 0f, 1f, ex)
        NeuroEngine.mniToScene(0f, 1f, 0f, 1f, ey)
        NeuroEngine.mniToScene(0f, 0f, 1f, 1f, ez)
        val det = ex[0] * (ey[1] * ez[2] - ey[2] * ez[1]) -
            ex[1] * (ey[0] * ez[2] - ey[2] * ez[0]) +
            ex[2] * (ey[0] * ez[1] - ey[1] * ez[0])
        assertEquals(1f, det, 1e-6f)
    }

    @Test fun scaledSceneFitsTargetRadius() {
        val brain = NeuroEngine.computeScaledScene(0.30f)
        assertEquals(NeuroEngine.GYRI.size, brain.sphereCount)
        assertEquals(0.30f, brain.maxSurfaceRadiusM(), 1e-3f)
        var maxSurface = 0f
        for (i in 0 until brain.sphereCount) {
            val g = NeuroEngine.GYRI[i]
            assertEquals(g.radiusMm * brain.metersPerMm, brain.sphereRadiusM(i), 1e-7f)
            if (g.hemisphere == Hemisphere.LEFT) assertTrue(brain.sphereX(i) < 0f)
            if (g.hemisphere == Hemisphere.RIGHT) assertTrue(brain.sphereX(i) > 0f)
            if (g.hemisphere == Hemisphere.MIDLINE) assertEquals(0f, brain.sphereX(i), 1e-6f)
            val surface = dist(0f, 0f, 0f, brain.sphereX(i), brain.sphereY(i), brain.sphereZ(i)) + brain.sphereRadiusM(i)
            assertTrue("sphere $i inside the target radius", surface <= 0.30f + 1e-4f)
            maxSurface = maxOf(maxSurface, surface)
        }
        assertEquals(0.30f, maxSurface, 1e-3f)
        assertEquals(0f, brain.centerXMm, 1e-4f)

        // Pairwise distances keep their ratio to the atlas.
        val g0 = NeuroEngine.GYRI[0]
        val g9 = NeuroEngine.GYRI[9]
        assertEquals(
            dist(g0, g9) * brain.metersPerMm,
            dist(brain.sphereX(0), brain.sphereY(0), brain.sphereZ(0), brain.sphereX(9), brain.sphereY(9), brain.sphereZ(9)),
            1e-5f
        )

        // Linear in the target radius.
        val half = NeuroEngine.computeScaledScene(0.15f)
        assertEquals(brain.metersPerMm, half.metersPerMm * 2f, 1e-7f)
        assertEquals(0.15f, half.maxSurfaceRadiusM(), 1e-3f)
        assertEquals(brain.sphereY(3), half.sphereY(3) * 2f, 1e-6f)

        // Tract paths and the brainstem axis are scaled with the same factor.
        val paths = NeuroEngine.tractPaths()
        assertEquals(paths.size, brain.pathsM.size)
        for (i in paths.indices) {
            assertEquals(paths[i].polylineMm.count, brain.pathsM[i].count)
            assertEquals(paths[i].lengthMm * brain.metersPerMm, brain.pathsM[i].length, 1e-5f)
        }
        assertEquals(3, brain.brainstemSegmentCount)
        for (i in 0 until brain.brainstemSegmentCount) {
            assertTrue("brainstem segment $i descends in scene Y", brain.brainstemBy(i) < brain.brainstemAy(i))
            assertEquals(0f, brain.brainstemAx(i), 1e-6f)
            assertEquals(NeuroEngine.brainstemSegments[i].radiusMm * brain.metersPerMm, brain.brainstemRadiusM(i), 1e-7f)
        }
        // toScene agrees with the stored sphere centres.
        val out = FloatArray(3)
        brain.toScene(g9.xMm, g9.yMm, g9.zMm, out)
        assertEquals(brain.sphereX(9), out[0], 1e-6f)
        assertEquals(brain.sphereY(9), out[1], 1e-6f)
        assertEquals(brain.sphereZ(9), out[2], 1e-6f)
    }

    @Test fun segmentGeometryQuaternionAlignsYAxis() {
        fun check(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, expectedLength: Float) {
            val g = NeuroEngine.segmentGeometry(ax, ay, az, bx, by, bz)
            assertEquals(expectedLength, g.length, 1e-5f)
            assertEquals((ax + bx) / 2f, g.mx, 1e-6f)
            assertEquals((ay + by) / 2f, g.my, 1e-6f)
            assertEquals((az + bz) / 2f, g.mz, 1e-6f)
            assertEquals(1f, sqrt(g.qx * g.qx + g.qy * g.qy + g.qz * g.qz + g.qw * g.qw), 1e-5f)
            val r = rotatedY(g)
            assertEquals((bx - ax) / expectedLength, r[0], 1e-5f)
            assertEquals((by - ay) / expectedLength, r[1], 1e-5f)
            assertEquals((bz - az) / expectedLength, r[2], 1e-5f)
        }
        check(0f, 0f, 0f, 3f, 4f, 0f, 5f)
        check(1f, 2f, 3f, 4f, -2f, 15f, 13f)
        check(0f, 0f, 0f, 0f, 2f, 0f, 2f) // already aligned: identity
        check(0f, 1f, 0f, 0f, -1f, 0f, 2f) // antiparallel: straight down
        check(2f, 0f, 0f, -2f, 0f, 0f, 4f)
        check(0f, 0f, -1f, 0f, 0f, 6f, 7f)

        val up = NeuroEngine.segmentGeometry(0f, 0f, 0f, 0f, 2f, 0f)
        assertEquals(1f, up.qw, 1e-6f)
        val degenerate = NeuroEngine.segmentGeometry(1f, 1f, 1f, 1f, 1f, 1f)
        assertEquals(0f, degenerate.length, 0f)
        assertEquals(1f, degenerate.qw, 0f)

        // Every scaled tract segment gets a finite unit rotation along its direction.
        val brain = NeuroEngine.computeScaledScene()
        brain.pathsM.forEach { p ->
            for (i in 1 until p.count) {
                val len = dist(p.x(i - 1), p.y(i - 1), p.z(i - 1), p.x(i), p.y(i), p.z(i))
                check(p.x(i - 1), p.y(i - 1), p.z(i - 1), p.x(i), p.y(i), p.z(i), len)
            }
        }
    }

    @Test fun pointAlongPathUsesArcLength() {
        val path = Polyline(floatArrayOf(0f, 0f, 0f, 3f, 0f, 0f, 3f, 4f, 0f))
        val out = FloatArray(3)
        fun at(t: Float): List<Float> {
            NeuroEngine.pointAlongPath(path, t, out)
            return listOf(out[0], out[1], out[2])
        }
        assertEquals(listOf(0f, 0f, 0f), at(0f))
        assertEquals(listOf(3f, 0.5f, 0f), at(0.5f)) // arc length 3.5 of 7
        assertEquals(listOf(3f, 4f, 0f), at(1f))
        NeuroEngine.pointAlongPath(path, 1.5f / 7f, out)
        assertEquals(1.5f, out[0], 1e-5f)
        assertEquals(0f, out[1], 1e-5f)
        // Clamped outside 0..1.
        assertEquals(listOf(0f, 0f, 0f), at(-2f))
        assertEquals(listOf(3f, 4f, 0f), at(5f))
        assertEquals(listOf(0f, 0f, 0f), at(Float.NaN))

        // Constant speed on a real tract: equal steps in t cover equal arc length.
        val tract = NeuroEngine.tractPaths().first { it.tract.key == "arcuate" }.polylineMm
        val prev = FloatArray(3)
        NeuroEngine.pointAlongPath(tract, 0f, prev)
        assertEquals(tract.x(0), prev[0], 1e-5f)
        var travelled = 0f
        val steps = 400
        for (i in 1..steps) {
            NeuroEngine.pointAlongPath(tract, i / steps.toFloat(), out)
            val step = dist(prev[0], prev[1], prev[2], out[0], out[1], out[2])
            assertTrue("step $i length $step", step <= tract.length / steps + 1e-3f)
            travelled += step
            prev[0] = out[0]; prev[1] = out[1]; prev[2] = out[2]
        }
        assertEquals(tract.x(tract.count - 1), out[0], 1e-4f)
        assertEquals(tract.length, travelled, 0.5f)
    }

    @Test fun pulsesTravelFasterOnFasterTracts() {
        assertEquals(0f, NeuroEngine.pulsePhase(0f, 2f, 0), 0f)
        assertEquals(1f / 3f, NeuroEngine.pulsePhase(0f, 2f, 1), 1e-6f)
        assertEquals(2f / 3f, NeuroEngine.pulsePhase(0f, 2f, 2), 1e-6f)
        // 2 ms delay crosses in 1.2 s, 8 ms delay in 4.8 s (0.6 s of screen time per ms).
        assertEquals(1.2f, NeuroEngine.pulseTravelSeconds(2f), 1e-6f)
        assertEquals(0.25f, NeuroEngine.pulsePhase(0.3f, 2f, 0), 1e-5f)
        assertEquals(0.0625f, NeuroEngine.pulsePhase(0.3f, 8f, 0), 1e-5f)
        // Wraps around after one traversal.
        assertEquals(0.5f, NeuroEngine.pulsePhase(1.8f, 2f, 0), 1e-4f)
        val cst = NeuroEngine.tractTelemetry(NeuroEngine.tractByKey("corticospinal")).conductionDelayMs
        val cc = NeuroEngine.tractTelemetry(NeuroEngine.tractByKey("callosum")).conductionDelayMs
        assertTrue(NeuroEngine.pulsePhase(0.5f, cst, 0) > NeuroEngine.pulsePhase(0.5f, cc, 0))
        for (i in 0..200) {
            val p = NeuroEngine.pulsePhase(i * 0.37f, cst, i % 3)
            assertTrue("phase $p", p >= 0f && p < 1f)
        }
    }

    @Test fun canvasProjections() {
        val out = FloatArray(3)
        // Yaw 0: seen from behind, left on the left, superior up, posterior nearer the viewer.
        NeuroEngine.projectYaw(10f, 20f, 30f, 0f, out)
        assertEquals(10f, out[0], 1e-5f)
        assertEquals(30f, out[1], 1e-5f)
        assertEquals(-20f, out[2], 1e-5f)
        // Yaw pi/2: sagittal view of the left hemisphere with anterior on the left.
        NeuroEngine.projectYaw(10f, 20f, 30f, (PI / 2).toFloat(), out)
        assertEquals(-20f, out[0], 1e-4f)
        assertEquals(30f, out[1], 1e-5f)
        assertEquals(-10f, out[2], 1e-4f)
        // A full turn returns to the start and the projection preserves length.
        NeuroEngine.projectYaw(10f, 20f, 30f, (2 * PI).toFloat(), out)
        assertEquals(10f, out[0], 1e-3f)
        NeuroEngine.projectYaw(-48f, 20f, 12f, 0.7f, out)
        assertEquals(dist(0f, 0f, 0f, -48f, 20f, 12f), dist(0f, 0f, 0f, out[0], out[1], out[2]), 1e-3f)
        // Axial: top-down, left on the left, anterior up, superior as depth.
        NeuroEngine.projectAxial(-12f, 34f, 56f, out)
        assertEquals(listOf(-12f, 34f, 56f), listOf(out[0], out[1], out[2]))
    }

    // ---------------------------------------------------------------- copilot text

    @Test fun offlineFallbackIsDeterministicAndGrounded() {
        val lobe = LobeId.TEMPORAL
        val mode = VisualMode.CONNECTOME
        val task = BoldTask.LANGUAGE
        val arcuate = NeuroEngine.tractTelemetry(NeuroEngine.tractByKey("arcuate"))
        val texts = CopilotTask.values().map { NeuroCopilotClient.offlineFallback(it, lobe, mode, task) }
        assertEquals(3, texts.toSet().size)
        CopilotTask.values().forEachIndexed { i, t ->
            val text = texts[i]
            assertEquals(text, NeuroCopilotClient.offlineFallback(t, lobe, mode, task))
            assertTrue(text.startsWith("Offline NeuroAtlas Brief"))
            assertTrue(text.lineSequence().first().contains(t.label))
            assertTrue(text.contains("Temporal Lobe"))
            assertTrue(text.contains("Arcuate Fasciculus"))
            assertTrue(text.contains("volume 230 cm3"))
            assertTrue(text.contains("3 active tract(s) in Connectome mode"))
            assertTrue(text.endsWith("Educational neuroanatomy only, not medical advice or diagnosis."))
            assertFalse(text.contains("**"))
            assertFalse(text.contains('\u2014'))
        }
        val pathways = NeuroCopilotClient.offlineFallback(CopilotTask.PATHWAYS, lobe, mode, task)
        assertTrue(
            pathways.contains(
                "Arcuate Fasciculus: ${NeuroEngine.formatFixed(arcuate.lengthMm, 1)} mm at 35 m/s gives a " +
                    "${NeuroEngine.formatFixed(arcuate.conductionDelayMs, 2)} ms conduction delay"
            )
        )
        val lesion = NeuroCopilotClient.offlineFallback(CopilotTask.LESION, lobe, mode, task)
        assertTrue(lesion.contains("Wernicke") && lesion.contains("Conduction aphasia"))
        // A different lobe yields a different brief.
        val occipital = NeuroCopilotClient.offlineFallback(CopilotTask.PATHWAYS, LobeId.OCCIPITAL, mode, task)
        assertNotEquals(pathways, occipital)
        assertTrue(occipital.contains("Occipital Lobe") && occipital.contains("Optic Radiation"))
        assertEquals(
            setOf("lesion", "pathways", "fmri"),
            CopilotTask.values().map { it.key }.toSet()
        )
        assertEquals(listOf("Lesion", "Pathways", "fMRI"), CopilotTask.values().map { it.label })
        assertTrue(NeuroCopilotClient.ENDPOINT.endsWith("/api/neuro-copilot"))
    }

    @Test fun copilotPayloadCarriesHemisphereData() {
        val lobe = LobeId.TEMPORAL
        val mode = VisualMode.CONNECTOME
        val task = BoldTask.LANGUAGE
        val fields = NeuroCopilotClient.lobeFields(lobe, mode, task)
        fun number(key: String): Float = (fields.getValue(key) as Double).toFloat()

        // The fMRI question asks for lateralisation, so both hemispheres and the index are in the payload.
        val zLeft = NeuroEngine.boldZScore(task, lobe, Hemisphere.LEFT)
        val zRight = NeuroEngine.boldZScore(task, lobe, Hemisphere.RIGHT)
        assertTrue(CopilotTask.FMRI.question.contains("lateralisation"))
        assertEquals(zLeft, number("boldZScoreLeft"), 0.005f)
        assertEquals(zRight, number("boldZScoreRight"), 0.005f)
        assertEquals(maxOf(zLeft, zRight), number("boldZScore"), 0.005f)
        assertEquals((zLeft - zRight) / (abs(zLeft) + abs(zRight)), number("boldLateralityIndex"), 0.005f)
        // Language is left-lateralised in the temporal lobe: the index is positive and passes the
        // 0.2 threshold, and the payload carries that classification so the model need not derive it.
        assertTrue(zLeft > zRight && number("boldLateralityIndex") > 0.2f)
        assertEquals("left-dominant", fields["boldLateralisation"])
        assertEquals(0.2f, NeuroEngine.LATERALITY_THRESHOLD, 0f)
        assertEquals("left-dominant", NeuroEngine.lateralityLabel(0.2f))
        assertEquals("left-dominant", NeuroEngine.lateralityLabel(1f))
        assertEquals("bilateral", NeuroEngine.lateralityLabel(0.19f))
        assertEquals("bilateral", NeuroEngine.lateralityLabel(0f))
        assertEquals("bilateral", NeuroEngine.lateralityLabel(-0.19f))
        assertEquals("bilateral", NeuroEngine.lateralityLabel(Float.NaN))
        assertEquals("right-dominant", NeuroEngine.lateralityLabel(-0.2f))
        assertEquals("right-dominant", NeuroEngine.lateralityLabel(-1f))
        LobeId.values().forEach { l ->
            BoldTask.values().forEach { t ->
                assertEquals(
                    NeuroEngine.lateralityLabel(NeuroEngine.boldLateralityIndex(t, l)),
                    NeuroCopilotClient.lobeFields(l, VisualMode.FMRI_BOLD, t)["boldLateralisation"]
                )
            }
        }
        assertEquals(NeuroEngine.boldLatencyMs(task, lobe), number("boldLatencyMs"), 0.005f)
        assertEquals(NeuroEngine.boldTimeToPeakS(), number("boldTimeToPeakS"), 0.05f)
        assertEquals(230f, number("lobeVolumeCm3"), 0f)
        assertEquals("Temporal", fields["lobe"])
        assertEquals("Temporal Lobe", fields["lobeFullName"])
        assertEquals("Connectome", fields["visualMode"])
        assertEquals("Language Task", fields["boldTask"])
        assertEquals(3, fields["activeTractCount"])
        // A right-lateralised cluster flips the sign.
        val parietal = NeuroCopilotClient.lobeFields(LobeId.PARIETAL, VisualMode.FMRI_BOLD, BoldTask.VISUAL_SPATIAL)
        assertTrue((parietal.getValue("boldLateralityIndex") as Double) < 0.0)
        assertTrue((parietal.getValue("boldZScoreRight") as Double) > (parietal.getValue("boldZScoreLeft") as Double))

        val tracts = NeuroCopilotClient.tractFields(lobe, mode, task)
        assertEquals(NeuroEngine.activeTracts(mode, lobe, task).map { it.name }, tracts.map { it["name"] })
        assertEquals(fields["activeTractCount"], tracts.size)
        val arcuate = tracts.first { it["name"] == "Arcuate Fasciculus" }
        val length = arcuate.getValue("lengthMm") as Double
        val velocity = arcuate.getValue("conductionVelocityMs") as Double
        assertEquals(35.0, velocity, 0.0)
        assertEquals(length / velocity, arcuate.getValue("conductionDelayMs") as Double, 0.006)
        assertEquals(
            setOf("name", "function", "lengthMm", "conductionVelocityMs", "conductionDelayMs", "myelinationIndex", "lesionDeficit"),
            arcuate.keys
        )
        // Every value is a JSON scalar, and no numeric field is NaN or infinite.
        (tracts + listOf(fields)).forEach { map ->
            map.values.forEach { v ->
                assertTrue(v is String || v is Int || (v is Double && !v.isNaN() && !v.isInfinite()))
            }
        }
        // The largest payload stays far below the Worker's 3,000 character telemetry cap.
        val longest = LobeId.values().maxOf { l ->
            VisualMode.values().maxOf { m ->
                BoldTask.values().maxOf { t ->
                    (NeuroCopilotClient.tractFields(l, m, t) + listOf(NeuroCopilotClient.lobeFields(l, m, t)))
                        .sumOf { map -> map.entries.sumOf { it.key.length + it.value.toString().length + 6 } }
                }
            }
        }
        assertTrue("largest telemetry is about $longest characters", longest < 2600)

        // The label names the request an answer belongs to, not the lobe that is focused later.
        assertEquals(
            "Answer: Pathways for Temporal Lobe (Connectome, Language Task)",
            NeuroCopilotClient.answerContext(CopilotTask.PATHWAYS, lobe, mode, task)
        )
        assertNotEquals(
            NeuroCopilotClient.answerContext(CopilotTask.PATHWAYS, lobe, mode, task),
            NeuroCopilotClient.answerContext(CopilotTask.PATHWAYS, LobeId.OCCIPITAL, mode, task)
        )
    }

    @Test fun sanitizeAiTextAndFixedFormatting() {
        assertEquals("Broca area: key finding", NeuroEngine.sanitizeAiText("  **Broca area**: key finding \n"))
        assertEquals("a * b", NeuroEngine.sanitizeAiText("a * b"))
        assertEquals("", NeuroEngine.sanitizeAiText(" **** "))
        assertEquals("2.95", NeuroEngine.formatFixed(2.954f, 2))
        assertEquals("119", NeuroEngine.formatFixed(118.5f, 0))
        assertEquals("-1.3", NeuroEngine.formatFixed(-1.25f, 1))
        assertEquals("0.00", NeuroEngine.formatFixed(-0.004f, 2))
        assertEquals("0.80", NeuroEngine.formatFixed(0.8f, 2))
        assertEquals("12.05", NeuroEngine.formatFixed(12.05f, 2))
        assertEquals("n/a", NeuroEngine.formatFixed(Float.NaN, 2))
    }
}
