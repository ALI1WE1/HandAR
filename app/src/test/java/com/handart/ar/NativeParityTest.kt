package com.handart.ar

import com.handart.ar.core.Vec3
import com.handart.ar.nativecore.NativeCore
import com.handart.ar.render.CubeMesh
import com.handart.ar.scene.CubeObject
import com.handart.ar.scene.PhysicsSolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

/**
 * Pins the Kotlin reference implementations (the fallback used on a plain JVM) to the golden
 * vectors in `src/test/resources`. The very same files are checked against the C++ core by
 * `src/main/cpp/tests/host_test.cpp`, so passing both means native and Kotlin agree.
 */
class NativeParityTest {

    private fun lines(name: String): List<String> =
        javaClass.classLoader!!.getResourceAsStream(name)!!.bufferedReader().readLines()

    private fun tokens(line: String): List<String> = line.trim().split(Regex("\\s+"))

    private fun assertClose(expected: Float, actual: Float, tolerance: Float, what: String) {
        val scale = max(1f, max(abs(expected), abs(actual)))
        assertTrue(
            "$what: expected=$expected actual=$actual",
            abs(expected - actual) <= tolerance * scale
        )
    }

    private fun assertStateMatches(expected: FloatArray, actual: FloatArray, what: String) {
        assertEquals("$what: length", expected.size, actual.size)
        for (i in expected.indices) {
            assertClose(expected[i], actual[i], 1e-4f, "$what [cube ${i / NativeCore.PHYSICS_STRIDE} field ${i % NativeCore.PHYSICS_STRIDE}]")
        }
    }

    // ---------------------------------------------------------------------------- physics

    @Test
    fun kotlinPhysicsFallback_matchesGoldenVectors() {
        var dt = 0f
        var steps = 0
        var held = -1
        var cubeCount = 0
        val params = ArrayList<Float>()
        val scales = ArrayList<Float>()
        val initial = ArrayList<Float>()
        val snapSteps = ArrayList<Int>()
        val snapStates = ArrayList<ArrayList<Float>>()

        for (raw in lines("physics_golden.txt")) {
            if (raw.isBlank() || raw.startsWith("#")) continue
            val t = tokens(raw)
            when (t[0]) {
                "dt" -> dt = t[1].toFloat()
                "steps" -> steps = t[1].toInt()
                "held" -> held = t[1].toInt()
                "params" -> for (i in 1 until t.size) params.add(t[i].toFloat())
                "scales" -> for (i in 1 until t.size) scales.add(t[i].toFloat())
                "cubes" -> cubeCount = t[1].toInt()
                "snap" -> {
                    snapSteps.add(t[1].toInt())
                    snapStates.add(ArrayList())
                }
                "cube" -> {
                    val target = if (snapStates.isEmpty()) initial else snapStates.last()
                    for (i in 1 until t.size) target.add(t[i].toFloat())
                }
            }
        }

        assertEquals("params", NativeCore.PHYSICS_PARAM_COUNT, params.size)
        assertEquals("scales", cubeCount, scales.size)
        assertEquals("initial state", cubeCount * NativeCore.PHYSICS_STRIDE, initial.size)
        assertTrue("snapshots", snapSteps.isNotEmpty())

        val cubes = ArrayList<CubeObject>()
        for (i in 0 until cubeCount) {
            val o = i * NativeCore.PHYSICS_STRIDE
            val c = CubeObject(i + 1, Vec3(initial[o], initial[o + 1], initial[o + 2]), Vec3(1f, 1f, 1f), 0)
            c.vel.set(initial[o + 3], initial[o + 4], initial[o + 5])
            c.angVel.set(initial[o + 6], initial[o + 7], initial[o + 8])
            c.quat.set(initial[o + 9], initial[o + 10], initial[o + 11], initial[o + 12])
            c.scale = scales[i]
            c.spawnT = 1f
            if (initial[o + 15].toInt() and NativeCore.FLAG_INACTIVE != 0) c.startDeath()
            cubes.add(c)
        }
        val heldCube = if (held >= 0) cubes[held] else null

        val solver = PhysicsSolver()
        solver.pack(cubes, heldCube)
        assertStateMatches(initial.toFloatArray(), solver.packedState(), "packed initial state")

        var checked = 0
        for (step in 1..steps) {
            solver.stepKotlin(cubes, heldCube, dt)
            val snap = snapSteps.indexOf(step)
            if (snap >= 0) {
                solver.pack(cubes, heldCube)
                assertStateMatches(snapStates[snap].toFloatArray(), solver.packedState(), "step $step")
                checked++
            }
        }
        assertEquals("every checkpoint reached", snapSteps.size, checked)
    }

    // ------------------------------------------------------------------------------- mesh

    @Test
    fun kotlinMeshFallback_matchesGoldenVectors() {
        var eps = 0f
        var lat = 0
        var lon = 0
        var vertexCount = 0
        var indexCount = 0
        var checksum = 0L
        val samples = ArrayList<Pair<Int, FloatArray>>()
        val indexSamples = ArrayList<Pair<Int, Int>>()

        for (raw in lines("mesh_golden.txt")) {
            if (raw.isBlank() || raw.startsWith("#")) continue
            val t = tokens(raw)
            when (t[0]) {
                "eps" -> eps = t[1].toFloat()
                "lat" -> lat = t[1].toInt()
                "lon" -> lon = t[1].toInt()
                "vertexCount" -> vertexCount = t[1].toInt()
                "indexCount" -> indexCount = t[1].toInt()
                "indexChecksum" -> checksum = t[1].toLong()
                "v" -> samples.add(t[1].toInt() to FloatArray(8) { t[2 + it].toFloat() })
                "i" -> indexSamples.add(t[1].toInt() to t[2].toInt())
            }
        }

        assertEquals(NativeCore.cubeMeshVertexCount(lat, lon), vertexCount)
        assertEquals(NativeCore.cubeMeshIndexCount(lat, lon), indexCount)

        val vertices = FloatArray(vertexCount * 8)
        val indices = ShortArray(indexCount)
        val written = CubeMesh().fillKotlin(eps, lat, lon, vertices, indices)
        assertEquals(indexCount, written)

        var actualChecksum = 0L
        for (i in indices.indices) actualChecksum = (actualChecksum + (i + 1).toLong() * indices[i]) % 1_000_000_007L
        assertEquals(checksum, actualChecksum)

        for ((index, expected) in samples) {
            for (c in 0 until 8) {
                assertClose(expected[c], vertices[index * 8 + c], 1e-6f, "vertex $index[$c]")
            }
        }
        for ((position, expected) in indexSamples) {
            assertEquals("index $position", expected, indices[position].toInt())
        }
    }
}
