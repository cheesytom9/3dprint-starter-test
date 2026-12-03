package com.printstarter.customizer.geometry

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Constructive solid geometry with BSP trees (the csg.js algorithm): solids are
 * sets of convex polygons, and union / difference / intersection clip one
 * solid's polygons against the other's BSP tree.
 *
 * The recursion is as deep as the BSP tree, so run boolean operations through
 * [CsgThread] rather than on a small-stack thread such as the UI thread.
 */
class Solid internal constructor(internal val polygons: List<Poly>) {

    fun union(other: Solid): Solid {
        if (polygons.isEmpty()) return other
        if (other.polygons.isEmpty()) return this
        val a = BspNode(polygons.map { it.copy() })
        val b = BspNode(other.polygons.map { it.copy() })
        a.clipTo(b); b.clipTo(a); b.invert(); b.clipTo(a); b.invert()
        a.build(b.allPolygons())
        return Solid(a.allPolygons())
    }

    fun subtract(other: Solid): Solid {
        if (polygons.isEmpty() || other.polygons.isEmpty()) return this
        val a = BspNode(polygons.map { it.copy() })
        val b = BspNode(other.polygons.map { it.copy() })
        a.invert(); a.clipTo(b); b.clipTo(a); b.invert(); b.clipTo(a); b.invert()
        a.build(b.allPolygons()); a.invert()
        return Solid(a.allPolygons())
    }

    fun intersect(other: Solid): Solid {
        if (polygons.isEmpty() || other.polygons.isEmpty()) return Solid(emptyList())
        val a = BspNode(polygons.map { it.copy() })
        val b = BspNode(other.polygons.map { it.copy() })
        a.invert(); b.clipTo(a); b.invert(); a.clipTo(b); b.clipTo(a)
        a.build(b.allPolygons()); a.invert()
        return Solid(a.allPolygons())
    }

    /** Applies an affine transform (row-major 3x4); flips faces when it mirrors. */
    fun transform(m: DoubleArray): Solid {
        val det = m[0] * (m[5] * m[10] - m[6] * m[9]) - m[1] * (m[4] * m[10] - m[6] * m[8]) + m[2] * (m[4] * m[9] - m[5] * m[8])
        fun apply(v: Vec3) = Vec3(
            m[0] * v.x + m[1] * v.y + m[2] * v.z + m[3],
            m[4] * v.x + m[5] * v.y + m[6] * v.z + m[7],
            m[8] * v.x + m[9] * v.y + m[10] * v.z + m[11],
        )
        return Solid(polygons.mapNotNull { p ->
            val pts = p.vertices.map(::apply)
            Poly.of(if (det < 0) pts.reversed() else pts)
        })
    }

    /**
     * Triangulated, vertex-welded mesh. BSP clipping can leave T-junctions, so
     * the result is closed for slicing purposes but not strictly two-manifold;
     * slicers repair that automatically.
     */
    fun toMesh(): Mesh {
        val index = HashMap<Triple<Long, Long, Long>, Int>()
        val vertices = ArrayList<Vec3>()
        fun id(v: Vec3): Int {
            val key = Triple((v.x * 1e5).roundToLong(), (v.y * 1e5).roundToLong(), (v.z * 1e5).roundToLong())
            return index.getOrPut(key) { vertices += v; vertices.size - 1 }
        }
        val tris = ArrayList<Int>()
        for (p in polygons) {
            val ids = p.vertices.map(::id)
            for (i in 1 until ids.size - 1) {
                val a = ids[0]; val b = ids[i]; val c = ids[i + 1]
                if (a != b && b != c && a != c) tris += listOf(a, b, c)
            }
        }
        return Mesh(vertices, tris.toIntArray())
    }

    companion object {
        val EMPTY = Solid(emptyList())

        fun cube(sx: Double, sy: Double, sz: Double, center: Boolean): Solid {
            val o = if (center) Vec3(-sx / 2, -sy / 2, -sz / 2) else Vec3(0.0, 0.0, 0.0)
            fun p(x: Int, y: Int, z: Int) = Vec3(o.x + x * sx, o.y + y * sy, o.z + z * sz)
            val faces = listOf(
                listOf(p(0, 0, 0), p(0, 0, 1), p(0, 1, 1), p(0, 1, 0)), // -x
                listOf(p(1, 0, 0), p(1, 1, 0), p(1, 1, 1), p(1, 0, 1)), // +x
                listOf(p(0, 0, 0), p(1, 0, 0), p(1, 0, 1), p(0, 0, 1)), // -y
                listOf(p(0, 1, 0), p(0, 1, 1), p(1, 1, 1), p(1, 1, 0)), // +y
                listOf(p(0, 0, 0), p(0, 1, 0), p(1, 1, 0), p(1, 0, 0)), // -z
                listOf(p(0, 0, 1), p(1, 0, 1), p(1, 1, 1), p(0, 1, 1)), // +z
            )
            return Solid(faces.mapNotNull { Poly.of(it) })
        }

        /** OpenSCAD-style cylinder or cone along +Z; base at z = 0 unless centred. */
        fun cylinder(h: Double, r1: Double, r2: Double, center: Boolean): Solid {
            val n = segments(max(r1, r2))
            val z0 = if (center) -h / 2 else 0.0
            val z1 = z0 + h
            fun ring(r: Double, z: Double) = (0 until n).map { i ->
                val a = 2 * PI * i / n
                Vec3(r * cos(a), r * sin(a), z)
            }
            val bottom = ring(r1, z0)
            val top = ring(r2, z1)
            val polys = ArrayList<Poly?>()
            if (r1 > EPS) polys += Poly.of(bottom.reversed())
            if (r2 > EPS) polys += Poly.of(top)
            for (i in 0 until n) {
                val j = (i + 1) % n
                when {
                    r1 <= EPS -> polys += Poly.of(listOf(bottom[i], top[j], top[i]))
                    r2 <= EPS -> polys += Poly.of(listOf(bottom[i], bottom[j], top[i]))
                    else -> polys += Poly.of(listOf(bottom[i], bottom[j], top[j], top[i]))
                }
            }
            return Solid(polys.filterNotNull())
        }

        fun sphere(r: Double): Solid = roundedBox(0.0, 0.0, 0.0, r, center = true)

        /**
         * Box with edges and corners rounded to radius r: the same shape as
         * lib/common.scad's rounded_cube (a hull of eight spheres). Built from a
         * sphere cut into octants and pushed out to the box corners; the seam
         * rows are duplicated, one copy per side, so the quads between the copies
         * become the flat faces and straight edge bands. With zero size it is a
         * sphere.
         */
        fun roundedBox(sx: Double, sy: Double, sz: Double, r: Double, center: Boolean): Solid {
            val hx = max(0.0, sx / 2 - r); val hy = max(0.0, sy / 2 - r); val hz = max(0.0, sz / 2 - r)
            val c = if (center) Vec3(0.0, 0.0, 0.0) else Vec3(sx / 2, sy / 2, sz / 2)
            val quarter = max(2, segments(r) / 4)
            // Longitude samples, quadrant by quadrant, seam angles included twice.
            val qx = intArrayOf(1, -1, -1, 1); val qy = intArrayOf(1, 1, -1, -1)
            val thetas = ArrayList<Triple<Double, Int, Int>>()
            for (q in 0 until 4) for (k in 0..quarter) thetas += Triple((q + k.toDouble() / quarter) * PI / 2, qx[q], qy[q])
            // Latitude samples from the bottom pole up, the equator included twice.
            val phis = ArrayList<Pair<Double, Int>>()
            for (k in 0..quarter) phis += (k.toDouble() / quarter * PI / 2) to -1
            for (k in 0..quarter) phis += (PI / 2 + k.toDouble() / quarter * PI / 2) to 1
            fun p(i: Int, j: Int): Vec3 {
                val (phi, zs) = phis[i]
                val (theta, xs, ys) = thetas[j % thetas.size]
                return Vec3(
                    c.x + r * sin(phi) * cos(theta) + xs * hx,
                    c.y + r * sin(phi) * sin(theta) + ys * hy,
                    c.z - r * cos(phi) + zs * hz,
                )
            }
            val polys = ArrayList<Poly?>()
            for (i in 0 until phis.size - 1) for (j in thetas.indices) {
                // Counter-clockwise seen from outside.
                val pts = listOf(p(i, j), p(i, j + 1), p(i + 1, j + 1), p(i + 1, j)).distinctBy { key(it) }
                polys += Poly.of(pts)
            }
            // The poles collapse to points per quadrant; the rectangle between them is the flat top/bottom.
            val bottom = (0 until 4).map { q -> Vec3(c.x + qx[q] * hx, c.y + qy[q] * hy, c.z - r - hz) }
            val top = (0 until 4).map { q -> Vec3(c.x + qx[q] * hx, c.y + qy[q] * hy, c.z + r + hz) }
            polys += Poly.of(bottom.reversed().distinctBy { key(it) })
            polys += Poly.of(top.distinctBy { key(it) })
            return Solid(polys.filterNotNull())
        }

        /** Straight extrusion of a simple polygon (XY, any winding) along +Z. */
        fun extrude(points: List<Vec2>, h: Double, center: Boolean): Solid {
            require(points.size >= 3) { "a polygon needs at least 3 points" }
            val area = points.indices.sumOf { i ->
                val a = points[i]; val b = points[(i + 1) % points.size]
                a.x * b.y - b.x * a.y
            }
            require(abs(area) > EPS) { "polygon has no area" }
            val pts = if (area < 0) points.reversed() else points
            val z0 = if (center) -h / 2 else 0.0
            val z1 = z0 + h
            val tri = Loft.triangulate(pts)
            val polys = ArrayList<Poly?>()
            for (i in tri.indices step 3) {
                val (a, b, cc) = listOf(pts[tri[i]], pts[tri[i + 1]], pts[tri[i + 2]])
                polys += Poly.of(listOf(Vec3(a.x, a.y, z1), Vec3(b.x, b.y, z1), Vec3(cc.x, cc.y, z1)))
                polys += Poly.of(listOf(Vec3(a.x, a.y, z0), Vec3(cc.x, cc.y, z0), Vec3(b.x, b.y, z0)))
            }
            for (i in pts.indices) {
                val a = pts[i]; val b = pts[(i + 1) % pts.size]
                polys += Poly.of(listOf(Vec3(a.x, a.y, z0), Vec3(b.x, b.y, z0), Vec3(b.x, b.y, z1), Vec3(a.x, a.y, z1)))
            }
            return Solid(polys.filterNotNull())
        }

        /** Circle segment count: smooth enough to print round, capped to keep CSG fast. */
        fun segments(r: Double): Int = (2 * PI * r / 0.7).toInt().coerceIn(24, 96)

        private fun key(v: Vec3) = Triple((v.x * 1e6).roundToLong(), (v.y * 1e6).roundToLong(), (v.z * 1e6).roundToLong())
    }
}

internal const val EPS = 1e-5

internal class Plane(val normal: Vec3, val w: Double) {
    fun flipped() = Plane(Vec3(-normal.x, -normal.y, -normal.z), -w)

    /** Sorts a polygon into the lists for its side, splitting it if it spans the plane. */
    fun split(p: Poly, coFront: MutableList<Poly>, coBack: MutableList<Poly>, front: MutableList<Poly>, back: MutableList<Poly>) {
        var type = 0
        val types = IntArray(p.vertices.size)
        for ((i, v) in p.vertices.withIndex()) {
            val t = (normal dot v) - w
            types[i] = if (t < -EPS) BACK else if (t > EPS) FRONT else COPLANAR
            type = type or types[i]
        }
        when (type) {
            COPLANAR -> (if ((normal dot p.plane.normal) > 0) coFront else coBack) += p
            FRONT -> front += p
            BACK -> back += p
            else -> {
                val f = ArrayList<Vec3>(); val b = ArrayList<Vec3>()
                val n = p.vertices.size
                for (i in 0 until n) {
                    val j = (i + 1) % n
                    val ti = types[i]; val tj = types[j]
                    val vi = p.vertices[i]; val vj = p.vertices[j]
                    if (ti != BACK) f += vi
                    if (ti != FRONT) b += vi
                    if ((ti or tj) == SPANNING) {
                        val t = (w - (normal dot vi)) / (normal dot (vj - vi))
                        val v = Vec3(vi.x + (vj.x - vi.x) * t, vi.y + (vj.y - vi.y) * t, vi.z + (vj.z - vi.z) * t)
                        f += v; b += v
                    }
                }
                if (f.size >= 3) front += Poly(f, p.plane)
                if (b.size >= 3) back += Poly(b, p.plane)
            }
        }
    }

    companion object {
        const val COPLANAR = 0
        const val FRONT = 1
        const val BACK = 2
        const val SPANNING = 3

        fun of(a: Vec3, b: Vec3, c: Vec3): Plane? {
            val n = (b - a) cross (c - a)
            if (n.length() < 1e-12) return null
            val nn = n.normalized()
            return Plane(nn, nn dot a)
        }
    }
}

internal class Poly(val vertices: List<Vec3>, val plane: Plane) {
    fun copy() = Poly(vertices, plane)
    fun flipped() = Poly(vertices.reversed(), plane.flipped())

    companion object {
        /** Builds a polygon, or null when it is degenerate (no area). */
        fun of(vertices: List<Vec3>): Poly? {
            if (vertices.size < 3) return null
            // Use the largest-area corner so near-collinear starts don't skew the normal.
            var best: Plane? = null
            var bestLen = 0.0
            for (i in 1 until vertices.size - 1) {
                val n = (vertices[i] - vertices[0]) cross (vertices[i + 1] - vertices[0])
                val l = n.length()
                if (l > bestLen) { bestLen = l; best = Plane.of(vertices[0], vertices[i], vertices[i + 1]) }
            }
            return best?.let { Poly(vertices, it) }
        }
    }
}

internal class BspNode(polygons: List<Poly> = emptyList()) {
    private var plane: Plane? = null
    private var front: BspNode? = null
    private var back: BspNode? = null
    private var polys = ArrayList<Poly>()

    init {
        if (polygons.isNotEmpty()) build(polygons)
    }

    fun invert() {
        polys = ArrayList(polys.map { it.flipped() })
        plane = plane?.flipped()
        front?.invert(); back?.invert()
        val t = front; front = back; back = t
    }

    fun clipPolygons(list: List<Poly>): List<Poly> {
        val pl = plane ?: return list.toList()
        val f = ArrayList<Poly>(); val b = ArrayList<Poly>()
        for (p in list) pl.split(p, f, b, f, b)
        val ff = front?.clipPolygons(f) ?: f
        val bb = back?.clipPolygons(b) ?: emptyList()
        return ff + bb
    }

    fun clipTo(bsp: BspNode) {
        polys = ArrayList(bsp.clipPolygons(polys))
        front?.clipTo(bsp)
        back?.clipTo(bsp)
    }

    fun allPolygons(): List<Poly> {
        val out = ArrayList<Poly>()
        collect(out)
        return out
    }

    private fun collect(out: MutableList<Poly>) {
        out += polys
        front?.collect(out)
        back?.collect(out)
    }

    fun build(list: List<Poly>) {
        if (list.isEmpty()) return
        val pl = plane ?: list[0].plane.also { plane = it }
        val f = ArrayList<Poly>(); val b = ArrayList<Poly>()
        for (p in list) pl.split(p, polys, polys, f, b)
        if (f.isNotEmpty()) (front ?: BspNode().also { front = it }).build(f)
        if (b.isNotEmpty()) (back ?: BspNode().also { back = it }).build(b)
    }
}

/** Runs CSG work on a thread with a large stack: BSP recursion can go deep. */
object CsgThread {
    fun <T> run(block: () -> T): T {
        var result: Result<T>? = null
        val t = Thread(null, { result = runCatching(block) }, "csg", 256L * 1024 * 1024)
        t.start()
        t.join()
        return result!!.getOrThrow()
    }
}
