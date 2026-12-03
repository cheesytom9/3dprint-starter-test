package com.printstarter.customizer

import com.printstarter.customizer.models.CableClip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File

class CableClipTest {
    private val defaults = CableClip.defaults()

    @Test
    fun defaultClipIsWatertightWithNoDegenerateTriangles() {
        val mesh = CableClip.build(defaults)
        assertTrue("mesh must be closed and consistently oriented", mesh.isWatertight())
        mesh.forEachTriangle { a, b, c ->
            assertTrue("zero-area triangle", ((b - a) cross (c - a)).length() > 1e-9)
        }
        assertTrue("outward-facing triangles give a positive volume", mesh.volume() > 0)
    }

    @Test
    fun defaultClipMatchesTheScadDimensions() {
        val (lo, hi) = CableClip.build(defaults).bounds()
        // outer = cable_d + 2 * wall = 10 mm square; height 10 mm.
        assertEquals(10.0, hi.x - lo.x, 0.01)
        assertEquals(10.0, hi.y - lo.y, 0.01)
        assertEquals(10.0, hi.z - lo.z, 0.05)
        assertEquals(0.0, lo.z, 1e-9) // sits on the build plate
    }

    @Test
    fun everySliderExtremeBuildsAClosedMesh() {
        val ranges = CableClip.parameters.associate { it.key to listOf(it.min, it.default, it.max) }
        var checked = 0
        for (cable in ranges.getValue("cable_d"))
            for (opening in ranges.getValue("opening_w"))
                for (wall in ranges.getValue("wall"))
                    for (height in ranges.getValue("height")) {
                        val v = mapOf("cable_d" to cable, "opening_w" to opening, "wall" to wall, "height" to height)
                        if (CableClip.validate(v) != null) continue
                        val mesh = CableClip.build(v)
                        assertTrue("not watertight for $v", mesh.isWatertight())
                        assertTrue("non-positive volume for $v", mesh.volume() > 0)
                        checked++
                    }
        assertTrue(checked > 20)
    }

    @Test
    fun openingWiderThanCableIsRejected() {
        assertNotNull(CableClip.validate(defaults + ("opening_w" to 6.0)))
        assertNull(CableClip.validate(defaults))
    }

    @Test
    fun stlHasTheRightSize() {
        val mesh = CableClip.build(defaults)
        val bytes = ByteArrayOutputStream().also { mesh.writeBinaryStl(it) }.toByteArray()
        assertEquals(84 + 50 * mesh.triangleCount, bytes.size)
        // Written out so it can be compared with OpenSCAD's own export.
        File("build/test-output").mkdirs()
        File("build/test-output/cable-clip.stl").writeBytes(bytes)
    }
}
