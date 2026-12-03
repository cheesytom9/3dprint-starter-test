package com.printstarter.customizer

import com.printstarter.customizer.design.Design
import com.printstarter.customizer.design.DesignException
import com.printstarter.customizer.design.DesignGenerator
import com.printstarter.customizer.design.Expr
import com.printstarter.customizer.design.ExprException
import com.printstarter.customizer.geometry.CsgThread
import com.printstarter.customizer.geometry.Solid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import kotlin.math.PI

class ExprTest {
    private val v = mapOf("a" to 2.0, "b" to 3.0)

    @Test fun arithmeticAndPrecedence() {
        assertEquals(14.0, Expr.eval("a + b * 4", v), 1e-12)
        assertEquals(20.0, Expr.eval("(a + b) * 4", v), 1e-12)
        assertEquals(-8.0, Expr.eval("-a ^ b", v), 1e-12)
        assertEquals(1.0, Expr.eval("b % a", v), 1e-12)
        assertEquals(2.5e-3, Expr.eval("2.5e-3", v), 1e-15)
    }

    @Test fun functionsUseDegrees() {
        assertEquals(1.0, Expr.eval("sin(90)", v), 1e-12)
        assertEquals(45.0, Expr.eval("atan2(1, 1)", v), 1e-12)
        assertEquals(3.0, Expr.eval("max(a, b, 1)", v), 1e-12)
        assertEquals(PI, Expr.eval("PI", v), 1e-12)
    }

    @Test fun logicAndTernary() {
        assertEquals(1.0, Expr.eval("a < b && !(a == b)", v), 0.0)
        assertEquals(0.0, Expr.eval("a > b || false", v), 0.0)
        assertEquals(7.0, Expr.eval("a > 1 ? b + 4 : 0", v), 0.0)
    }

    @Test fun errorsAreReported() {
        for (bad in listOf("a +", "c * 2", "foo(1)", "(a", "a / 0", "2 $ 3")) {
            try { Expr.eval(bad, v); fail("expected an error for $bad") } catch (_: ExprException) {}
        }
    }
}

class CsgTest {
    private fun vol(s: Solid) = s.toMesh().volume()

    @Test fun primitivesHaveTheRightVolume() {
        assertEquals(24.0, vol(Solid.cube(2.0, 3.0, 4.0, false)), 1e-9)
        val n = Solid.segments(5.0)
        // A regular n-gon prism: (n/2) r² sin(2π/n) h.
        assertEquals(n / 2.0 * 25 * kotlin.math.sin(2 * PI / n) * 10, vol(Solid.cylinder(10.0, 5.0, 5.0, false)), 1e-6)
        assertEquals(4.0 / 3 * PI * 125, vol(Solid.sphere(5.0)), 4.0 / 3 * PI * 125 * 0.02)
        // Rounded box = box minus the material the rounding removes along edges and corners.
        val (x, y, z, r) = listOf(20.0, 10.0, 6.0, 2.0)
        val exact = x * y * z - (4 - PI) * r * r * ((x - 2 * r) + (y - 2 * r) + (z - 2 * r)) - (8 - 4.0 / 3 * PI) * r * r * r
        assertEquals(exact, vol(Solid.roundedBox(x, y, z, r, false)), exact * 0.01)
    }

    @Test fun booleansHaveTheRightVolume() = CsgThread.run {
        val box = Solid.cube(10.0, 10.0, 10.0, true)
        val hole = Solid.cylinder(12.0, 3.0, 3.0, true)
        val holeVol = vol(Solid.cylinder(10.0, 3.0, 3.0, true))
        assertEquals(1000.0 - holeVol, vol(box.subtract(hole)), 1e-6)
        val other = Solid.cube(10.0, 10.0, 10.0, false) // overlaps one octant: 5×5×5
        assertEquals(2000.0 - 125.0, vol(box.union(other)), 1e-6)
        assertEquals(125.0, vol(box.intersect(other)), 1e-6)
    }

    @Test fun extrudeAcceptsConcaveOutlinesInEitherWinding() {
        val l = listOf(0.0 to 0.0, 10.0 to 0.0, 10.0 to 2.0, 2.0 to 2.0, 2.0 to 8.0, 0.0 to 8.0)
            .map { com.printstarter.customizer.geometry.Vec2(it.first, it.second) }
        assertEquals(32.0 * 5, vol(Solid.extrude(l, 5.0, false)), 1e-9)
        assertEquals(32.0 * 5, vol(Solid.extrude(l.reversed(), 5.0, false)), 1e-9)
    }
}

class DesignTest {
    @Test fun sampleDesignBuildsChecksAndExports() {
        val design = Design.parse(HOSE_HOOK)
        val defaults = design.parameters.associate { it.key to it.default }
        assertNull(design.failedCheck(defaults))
        val mesh = design.build(defaults)
        assertTrue(mesh.triangleCount > 100)
        assertEquals(0.0, mesh.bounds().first.z, 1e-9) // sits on the plate
        assertTrue(mesh.volume() > 0)

        // A slider change reshapes the part.
        val wider = design.build(defaults + ("hose_d" to 40.0))
        assertTrue(wider.bounds().second.y > mesh.bounds().second.y && wider.bounds().second.z > mesh.bounds().second.z)

        assertNotNull(design.failedCheck(defaults + ("screw_d" to 9.0) + ("wall" to 8.0)))

        // Written out so the OpenSCAD export can be compared with the app's own mesh.
        File("build/test-output").mkdirs()
        File("build/test-output/hose-hook.scad").writeText(design.toScad(defaults))
        File("build/test-output/hose-hook.stl").outputStream().use { mesh.writeBinaryStl(it) }
    }

    @Test fun brokenDesignsGiveUsefulErrors() {
        val bad = HOSE_HOOK.replace("\"root\": \"hook\"", "\"root\": \"nope\"")
        try {
            Design.parse(bad).build(emptyMap()); fail()
        } catch (e: DesignException) {
            assertTrue(e.message!!.contains("nope"))
        }
        val badExpr = HOSE_HOOK.replace("\"hose_d / 2 + wall\"", "\"hose_d / 2 + wal\"")
        try {
            Design.parse(badExpr).build(emptyMap()); fail()
        } catch (e: DesignException) {
            assertTrue(e.message!!, e.message!!.contains("wal"))
        }
    }

    @Test fun schemaListsEveryOp() {
        val nodes = (DesignGenerator.SCHEMA["properties"] as Map<*, *>)["nodes"] as Map<*, *>
        val op = (((nodes["items"] as Map<*, *>)["properties"] as Map<*, *>)["op"] as Map<*, *>)
        assertEquals(Design.OPS, op["enum"])
    }

    companion object {
        /** A design in the format Claude returns: a wall hook for a garden hose. */
        val HOSE_HOOK = """
        {
          "name": "Garden hose wall hook",
          "summary": "A wall plate with a curved saddle that holds a coiled hose.",
          "print_notes": "Print lying on its back plate; no supports needed.",
          "parameters": [
            {"key": "hose_d", "label": "Hose diameter", "help": "Outer diameter of the hose", "unit": "mm", "default": 30, "min": 15, "max": 50, "step": 1},
            {"key": "wall", "label": "Thickness", "help": "Plastic thickness", "unit": "mm", "default": 4, "min": 2, "max": 8, "step": 0.5},
            {"key": "width", "label": "Width", "help": "Width of the hook", "unit": "mm", "default": 25, "min": 15, "max": 40, "step": 1},
            {"key": "screw_d", "label": "Screw hole", "help": "Clearance hole for the screws", "unit": "mm", "default": 4.5, "min": 3, "max": 9, "step": 0.1}
          ],
          "derived": [
            {"name": "plate_h", "expr": "hose_d * 2 + 20"},
            {"name": "arm", "expr": "hose_d / 2 + wall"}
          ],
          "checks": [
            {"condition": "screw_d < width - 2 * wall", "message": "The screw hole is wider than the plate."}
          ],
          "nodes": [
            {"id": "plate", "op": "rounded_cube", "args": ["width", "plate_h", "wall", "min(2, wall / 2)"], "children": [], "center": false, "comment": "Back plate against the wall"},
            {"id": "saddle_outer", "op": "cylinder", "args": ["width", "hose_d / 2 + wall", "hose_d / 2 + wall"], "children": [], "center": false, "comment": ""},
            {"id": "saddle_inner", "op": "cylinder", "args": ["width + 2", "hose_d / 2", "hose_d / 2"], "children": [], "center": false, "comment": ""},
            {"id": "inner_shift", "op": "translate", "args": ["0", "0", "-1"], "children": ["saddle_inner"], "center": false, "comment": ""},
            {"id": "top_cut", "op": "cube", "args": ["hose_d + 2 * wall + 2", "hose_d / 2 + wall + 1", "width + 4"], "children": [], "center": false, "comment": "Open the top half of the ring"},
            {"id": "top_cut_pos", "op": "translate", "args": ["-(hose_d / 2 + wall + 1)", "0", "-2"], "children": ["top_cut"], "center": false, "comment": ""},
            {"id": "saddle", "op": "difference", "args": [], "children": ["saddle_outer", "inner_shift", "top_cut_pos"], "center": false, "comment": "Half ring the hose rests in"},
            {"id": "saddle_rot", "op": "rotate", "args": ["0", "90", "0"], "children": ["saddle"], "center": false, "comment": "Ring axis along X"},
            {"id": "saddle_pos", "op": "translate", "args": ["0", "plate_h - 8", "arm"], "children": ["saddle_rot"], "center": false, "comment": ""},
            {"id": "body", "op": "union", "args": [], "children": ["plate", "saddle_pos"], "center": false, "comment": ""},
            {"id": "screw", "op": "cylinder", "args": ["wall + 2", "screw_d / 2", "screw_d / 2"], "children": [], "center": false, "comment": "Screw clearance"},
            {"id": "screw1", "op": "translate", "args": ["width / 2", "10", "-1"], "children": ["screw"], "center": false, "comment": ""},
            {"id": "screw2", "op": "translate", "args": ["width / 2", "plate_h - hose_d - 14", "-1"], "children": ["screw"], "center": false, "comment": ""},
            {"id": "hook", "op": "difference", "args": [], "children": ["body", "screw1", "screw2"], "center": false, "comment": ""}
          ],
          "root": "hook"
        }
        """.trimIndent()
    }
}
