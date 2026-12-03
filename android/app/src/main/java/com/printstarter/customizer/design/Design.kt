package com.printstarter.customizer.design

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.printstarter.customizer.geometry.CsgThread
import com.printstarter.customizer.geometry.Mesh
import com.printstarter.customizer.geometry.Solid
import com.printstarter.customizer.geometry.Vec2
import com.printstarter.customizer.geometry.Vec3
import com.printstarter.customizer.models.Parameter
import com.printstarter.customizer.models.ParametricModel
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

class DesignException(message: String) : Exception(message)

data class Derived(val name: String, val expr: String)
data class Check(val condition: String, val message: String)
data class Node(
    val id: String,
    val op: String,
    val args: List<String>,
    val children: List<String>,
    val center: Boolean,
    val comment: String,
)

/**
 * A parametric design as Claude writes it: named parameters, derived values,
 * and a flat list of CSG nodes (shapes, transforms, booleans) that reference
 * each other by id. Every size is an expression over the parameters, so the
 * sliders reshape the whole part.
 */
data class Design(
    val name: String,
    val summary: String,
    val printNotes: String,
    val parameters: List<Parameter>,
    val derived: List<Derived>,
    val checks: List<Check>,
    val nodes: List<Node>,
    val root: String,
) {
    private val byId = nodes.associateBy { it.id }

    /** Parameter values plus derived values, evaluated in order. */
    fun scope(values: Map<String, Double>): Map<String, Double> {
        val scope = LinkedHashMap<String, Double>()
        for (p in parameters) scope[p.key] = values[p.key] ?: p.default
        for (d in derived) {
            scope[d.name] = try {
                Expr.eval(d.expr, scope)
            } catch (e: ExprException) {
                throw DesignException("Derived value ${d.name}: ${e.message}")
            }
        }
        return scope
    }

    /** The first failed check's message, or null when all pass. */
    fun failedCheck(values: Map<String, Double>): String? {
        val scope = scope(values)
        return checks.firstOrNull { c ->
            try {
                Expr.eval(c.condition, scope) == 0.0
            } catch (e: ExprException) {
                throw DesignException("Check \"${c.condition}\": ${e.message}")
            }
        }?.message
    }

    /** Builds the mesh, lifted so the part rests on the build plate (z = 0). */
    fun build(values: Map<String, Double>): Mesh {
        val scope = scope(values)
        val solid = CsgThread.run { solidOf(root, scope, HashSet()) }
        val mesh = solid.toMesh()
        if (mesh.triangleCount == 0) throw DesignException("The design is empty at these values.")
        val lo = mesh.bounds().first
        return if (lo.z == 0.0) mesh else Mesh(mesh.vertices.map { Vec3(it.x, it.y, it.z - lo.z) }, mesh.triangles)
    }

    private fun solidOf(id: String, scope: Map<String, Double>, visiting: MutableSet<String>): Solid {
        val n = byId[id] ?: throw DesignException("Unknown node id '$id'.")
        if (!visiting.add(id)) throw DesignException("Node '$id' contains itself.")
        try {
            fun arg(i: Int): Double = try {
                Expr.eval(n.args[i], scope)
            } catch (e: ExprException) {
                throw DesignException("Node '$id' (${n.op}): ${e.message}")
            }
            fun need(count: Int) {
                if (n.args.size < count) throw DesignException("Node '$id' (${n.op}) needs $count args, has ${n.args.size}.")
            }
            fun positive(v: Double, what: String): Double {
                if (v <= 0) throw DesignException("Node '$id' (${n.op}): $what must be positive, is ${fmt(v)}.")
                return v
            }
            fun kids(): List<Solid> {
                if (n.children.isEmpty()) throw DesignException("Node '$id' (${n.op}) has no children.")
                return n.children.map { solidOf(it, scope, visiting) }
            }
            fun union(list: List<Solid>) = list.reduce { a, b -> a.union(b) }

            return when (n.op) {
                "cube" -> { need(3); Solid.cube(positive(arg(0), "x"), positive(arg(1), "y"), positive(arg(2), "z"), n.center) }
                "rounded_cube" -> {
                    need(4)
                    val x = positive(arg(0), "x"); val y = positive(arg(1), "y"); val z = positive(arg(2), "z")
                    val r = arg(3).coerceIn(0.01, minOf(x, y, z) / 2)
                    Solid.roundedBox(x, y, z, r, n.center)
                }
                "cylinder" -> {
                    need(3)
                    val r1 = arg(1); val r2 = arg(2)
                    if (r1 < 0 || r2 < 0 || (r1 <= 0 && r2 <= 0)) throw DesignException("Node '$id' (cylinder): radii must be ≥ 0 and not both 0.")
                    Solid.cylinder(positive(arg(0), "height"), r1, r2, n.center)
                }
                "sphere" -> { need(1); Solid.sphere(positive(arg(0), "radius")) }
                "extrude" -> {
                    need(7)
                    if ((n.args.size - 1) % 2 != 0) throw DesignException("Node '$id' (extrude): points need x and y.")
                    val pts = (1 until n.args.size step 2).map { Vec2(arg(it), arg(it + 1)) }
                    try {
                        Solid.extrude(pts, positive(arg(0), "height"), n.center)
                    } catch (e: IllegalArgumentException) {
                        throw DesignException("Node '$id' (extrude): ${e.message}")
                    } catch (e: IllegalStateException) {
                        throw DesignException("Node '$id' (extrude): the outline crosses itself.")
                    }
                }
                "union" -> union(kids())
                "difference" -> kids().let { k -> k.drop(1).fold(k.first()) { a, b -> a.subtract(b) } }
                "intersection" -> kids().reduce { a, b -> a.intersect(b) }
                "translate" -> { need(3); union(kids()).transform(translation(arg(0), arg(1), arg(2))) }
                "rotate" -> { need(3); union(kids()).transform(rotation(arg(0), arg(1), arg(2))) }
                "scale" -> {
                    need(3)
                    union(kids()).transform(doubleArrayOf(positive(arg(0), "x"), 0.0, 0.0, 0.0, 0.0, positive(arg(1), "y"), 0.0, 0.0, 0.0, 0.0, positive(arg(2), "z"), 0.0))
                }
                "mirror" -> { need(3); union(kids()).transform(mirror(arg(0), arg(1), arg(2))) }
                else -> throw DesignException("Node '$id' has unknown op '${n.op}'.")
            }
        } finally {
            visiting.remove(id)
        }
    }

    /** OpenSCAD source for the repo's models/ folder, parameters at the top. */
    fun toScad(values: Map<String, Double>): String = buildString {
        appendLine("// ${name.replace("\n", " ")}")
        summary.lines().forEach { appendLine("// $it") }
        appendLine("// Generated by Print Customizer from a Claude design.")
        printNotes.takeIf { it.isNotBlank() }?.let { appendLine("//\n// Printing: ${it.replace("\n", " ")}") }
        appendLine()
        for (p in parameters) appendLine("${p.key} = ${fmt(values[p.key] ?: p.default)}; // ${p.label}: ${p.help} [${fmt(p.min)}–${fmt(p.max)} ${p.unit}]")
        if (derived.isNotEmpty()) appendLine()
        for (d in derived) appendLine("${d.name} = ${scadExpr(d.expr)};")
        appendLine()
        for (c in checks) appendLine("assert(${scadExpr(c.condition)}, \"${c.message.replace("\"", "'")}\");")
        if (checks.isNotEmpty()) appendLine()
        appendLine("\$fn = 64;")
        appendLine()
        appendLine(ROUNDED_CUBE_SCAD)
        appendLine()
        emitScad(root, 0, HashSet())
        appendLine()
    }

    private fun StringBuilder.emitScad(id: String, depth: Int, visiting: MutableSet<String>) {
        val n = byId[id] ?: return
        if (!visiting.add(id)) return
        val pad = "    ".repeat(depth)
        val a = n.args.map(::scadExpr)
        val c = if (n.center) "true" else "false"
        if (n.comment.isNotBlank()) appendLine("$pad// ${n.comment.replace("\n", " ")}")
        val leaf = when (n.op) {
            "cube" -> "cube([${a[0]}, ${a[1]}, ${a[2]}], center = $c);"
            "rounded_cube" -> "rounded_cube([${a[0]}, ${a[1]}, ${a[2]}], ${a[3]}, center = $c);"
            "cylinder" -> "cylinder(h = ${a[0]}, r1 = ${a[1]}, r2 = ${a[2]}, center = $c);"
            "sphere" -> "sphere(r = ${a[0]});"
            "extrude" -> "linear_extrude(height = ${a[0]}, center = $c) polygon([" +
                (1 until a.size step 2).joinToString(", ") { "[${a[it]}, ${a[it + 1]}]" } + "]);"
            else -> null
        }
        if (leaf != null) appendLine(pad + leaf) else {
            val head = when (n.op) {
                "translate", "rotate", "scale", "mirror" -> "${n.op}([${a[0]}, ${a[1]}, ${a[2]}])"
                else -> "${n.op}()"
            }
            appendLine("$pad$head {")
            n.children.forEach { emitScad(it, depth + 1, visiting) }
            appendLine("$pad}")
        }
        visiting.remove(id)
    }

    fun toModel(id: String): ParametricModel = DesignModel(id, this)

    companion object {
        val OPS = listOf("cube", "rounded_cube", "cylinder", "sphere", "extrude", "union", "difference", "intersection", "translate", "rotate", "scale", "mirror")

        private val mapper = ObjectMapper()

        fun parse(json: String): Design = try {
            fromNode(mapper.readTree(json))
        } catch (e: DesignException) {
            throw e
        } catch (e: Exception) {
            throw DesignException("Couldn't read the design: ${e.message}")
        }

        private fun fromNode(j: JsonNode): Design {
            fun str(n: JsonNode, k: String) = n.get(k)?.asText() ?: throw DesignException("Missing \"$k\".")
            fun num(n: JsonNode, k: String) = n.get(k)?.takeIf { it.isNumber }?.asDouble() ?: throw DesignException("Missing number \"$k\".")
            val params = j.path("parameters").map { p ->
                val min = num(p, "min"); val max = num(p, "max")
                if (max <= min) throw DesignException("Parameter ${str(p, "key")}: max must be above min.")
                val step = num(p, "step").takeIf { it > 0 } ?: ((max - min) / 100)
                Parameter(str(p, "key"), str(p, "label"), p.path("help").asText(""), num(p, "default").coerceIn(min, max), min, max, step, p.path("unit").asText("mm"))
            }
            val design = Design(
                name = str(j, "name"),
                summary = j.path("summary").asText(""),
                printNotes = j.path("print_notes").asText(""),
                parameters = params,
                derived = j.path("derived").map { Derived(str(it, "name"), str(it, "expr")) },
                checks = j.path("checks").map { Check(str(it, "condition"), str(it, "message")) },
                nodes = j.path("nodes").map { n ->
                    Node(str(n, "id"), str(n, "op"), n.path("args").map { it.asText() }, n.path("children").map { it.asText() },
                        n.path("center").asBoolean(false), n.path("comment").asText(""))
                },
                root = str(j, "root"),
            )
            val dupes = design.nodes.groupBy { it.id }.filter { it.value.size > 1 }.keys
            if (dupes.isNotEmpty()) throw DesignException("Duplicate node ids: ${dupes.joinToString()}.")
            design.nodes.firstOrNull { it.op !in OPS }?.let { throw DesignException("Node '${it.id}' has unknown op '${it.op}'.") }
            return design
        }

        private fun translation(x: Double, y: Double, z: Double) =
            doubleArrayOf(1.0, 0.0, 0.0, x, 0.0, 1.0, 0.0, y, 0.0, 0.0, 1.0, z)

        /** OpenSCAD rotate([x, y, z]): about X first, then Y, then Z (degrees). */
        private fun rotation(ax: Double, ay: Double, az: Double): DoubleArray {
            val (cx, sx) = cos(Math.toRadians(ax)) to sin(Math.toRadians(ax))
            val (cy, sy) = cos(Math.toRadians(ay)) to sin(Math.toRadians(ay))
            val (cz, sz) = cos(Math.toRadians(az)) to sin(Math.toRadians(az))
            // R = Rz * Ry * Rx
            return doubleArrayOf(
                cz * cy, cz * sy * sx - sz * cx, cz * sy * cx + sz * sx, 0.0,
                sz * cy, sz * sy * sx + cz * cx, sz * sy * cx - cz * sx, 0.0,
                -sy, cy * sx, cy * cx, 0.0,
            )
        }

        /** OpenSCAD mirror([x, y, z]): reflect across the plane through the origin with that normal. */
        private fun mirror(x: Double, y: Double, z: Double): DoubleArray {
            val l = kotlin.math.sqrt(x * x + y * y + z * z)
            if (l == 0.0) throw DesignException("mirror needs a non-zero normal.")
            val (a, b, c) = Triple(x / l, y / l, z / l)
            return doubleArrayOf(
                1 - 2 * a * a, -2 * a * b, -2 * a * c, 0.0,
                -2 * a * b, 1 - 2 * b * b, -2 * b * c, 0.0,
                -2 * a * c, -2 * b * c, 1 - 2 * c * c, 0.0,
            )
        }

        // OpenSCAD has no ^ operator and uses degrees already; map the few differences.
        private fun scadExpr(e: String) = e.replace(Regex("""(\w+|\))\s*\^\s*(\w+|\()""")) { "pow(${it.groupValues[1]}, ${it.groupValues[2]})" }

        fun fmt(v: Double): String = String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')

        private val ROUNDED_CUBE_SCAD = """
            // Same as lib/common.scad's rounded_cube, plus a center option.
            module rounded_cube(size, radius = 1, center = false) {
                translate(center ? -size / 2 : [0, 0, 0]) hull() {
                    for (x = [radius, size[0] - radius])
                        for (y = [radius, size[1] - radius])
                            for (z = [radius, size[2] - radius])
                                translate([x, y, z]) sphere(r = radius);
                }
            }
        """.trimIndent()
    }
}

/** Shows a [Design] with the same sliders and export as the built-in models. */
class DesignModel(override val id: String, val design: Design) : ParametricModel {
    override val name get() = design.name
    override val description get() = design.summary
    override val parameters get() = design.parameters
    override val printNotes get() = design.printNotes
    override fun validate(values: Map<String, Double>): String? = try {
        design.failedCheck(values)
    } catch (e: DesignException) {
        e.message
    }
    override fun build(values: Map<String, Double>): Mesh = design.build(values)
}
