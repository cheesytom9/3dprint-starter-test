package com.printstarter.customizer.geometry

data class Vec2(val x: Double, val y: Double)

/**
 * Builds a closed solid from horizontal cross-sections stacked bottom to top.
 *
 * Every section must be a simple polygon, counter-clockwise seen from above,
 * with the same number of points: point j of one section connects to point j of
 * the next. That restriction keeps the mesh watertight without a CSG engine.
 */
object Loft {
    fun build(sections: List<Pair<Double, List<Vec2>>>): Mesh {
        require(sections.size >= 2) { "need at least two sections" }
        val n = sections.first().second.size
        require(n >= 3 && sections.all { it.second.size == n }) { "sections must share a point count" }

        val vertices = ArrayList<Vec3>(n * sections.size)
        for ((z, pts) in sections) pts.mapTo(vertices) { Vec3(it.x, it.y, z) }

        val tris = ArrayList<Int>()
        // Side walls: two triangles per edge between neighbouring sections.
        for (s in 0 until sections.size - 1) {
            val lo = s * n
            val hi = (s + 1) * n
            for (j in 0 until n) {
                val k = (j + 1) % n
                tris += listOf(lo + j, lo + k, hi + k)
                tris += listOf(lo + j, hi + k, hi + j)
            }
        }

        // Caps: the polygon triangulated once, reversed for the bottom so it faces down.
        val cap = triangulate(sections.first().second)
        val top = (sections.size - 1) * n
        for (i in cap.indices step 3) {
            tris += listOf(cap[i], cap[i + 2], cap[i + 1])
            tris += listOf(top + cap[i], top + cap[i + 1], top + cap[i + 2])
        }
        return Mesh(vertices, tris.toIntArray())
    }

    /** Ear-clipping triangulation of a simple CCW polygon; returns CCW index triples. */
    fun triangulate(poly: List<Vec2>): List<Int> {
        val idx = poly.indices.toMutableList()
        val out = ArrayList<Int>((poly.size - 2) * 3)
        var guard = 0
        while (idx.size > 3) {
            var clipped = false
            for (i in idx.indices) {
                val a = idx[(i + idx.size - 1) % idx.size]
                val b = idx[i]
                val c = idx[(i + 1) % idx.size]
                if (cross(poly[a], poly[b], poly[c]) <= 1e-12) continue // reflex or flat corner
                val blocked = idx.any { p ->
                    p != a && p != b && p != c && insideTriangle(poly[p], poly[a], poly[b], poly[c])
                }
                if (blocked) continue
                out += listOf(a, b, c)
                idx.removeAt(i)
                clipped = true
                break
            }
            if (!clipped) {
                // Only straight (collinear) corners left: drop one; it adds no area.
                check(++guard < poly.size) { "polygon is not simple" }
                val i = idx.indices.minBy { i ->
                    kotlin.math.abs(cross(poly[idx[(i + idx.size - 1) % idx.size]], poly[idx[i]], poly[idx[(i + 1) % idx.size]]))
                }
                val a = idx[(i + idx.size - 1) % idx.size]
                out += listOf(a, idx[i], idx[(i + 1) % idx.size])
                idx.removeAt(i)
            }
        }
        out += idx
        return out
    }

    private fun cross(a: Vec2, b: Vec2, c: Vec2) = (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)

    private fun insideTriangle(p: Vec2, a: Vec2, b: Vec2, c: Vec2): Boolean =
        cross(a, b, p) >= -1e-12 && cross(b, c, p) >= -1e-12 && cross(c, a, p) >= -1e-12
}
