package com.printstarter.customizer.geometry

import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    fun length() = sqrt(this dot this)
    fun normalized(): Vec3 {
        val l = length()
        return if (l == 0.0) Vec3(0.0, 0.0, 0.0) else Vec3(x / l, y / l, z / l)
    }
}

/**
 * Indexed triangle mesh in millimetres. Triangles are counter-clockwise seen from
 * outside, which is what STL and the slicers expect.
 */
class Mesh(val vertices: List<Vec3>, val triangles: IntArray) {
    init {
        require(triangles.size % 3 == 0) { "triangle index count must be a multiple of 3" }
    }

    val triangleCount: Int get() = triangles.size / 3

    fun bounds(): Pair<Vec3, Vec3> {
        var minX = Double.MAX_VALUE; var minY = Double.MAX_VALUE; var minZ = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE; var maxY = -Double.MAX_VALUE; var maxZ = -Double.MAX_VALUE
        for (v in vertices) {
            if (v.x < minX) minX = v.x; if (v.x > maxX) maxX = v.x
            if (v.y < minY) minY = v.y; if (v.y > maxY) maxY = v.y
            if (v.z < minZ) minZ = v.z; if (v.z > maxZ) maxZ = v.z
        }
        return Vec3(minX, minY, minZ) to Vec3(maxX, maxY, maxZ)
    }

    /** Enclosed volume in mm³ (divergence theorem; only meaningful for a closed mesh). */
    fun volume(): Double {
        var sum = 0.0
        forEachTriangle { a, b, c -> sum += a dot (b cross c) }
        return sum / 6.0
    }

    inline fun forEachTriangle(action: (Vec3, Vec3, Vec3) -> Unit) {
        for (t in 0 until triangleCount) {
            action(vertices[triangles[3 * t]], vertices[triangles[3 * t + 1]], vertices[triangles[3 * t + 2]])
        }
    }

    /**
     * True when every edge is shared by exactly two triangles running in opposite
     * directions: the mesh is closed and consistently oriented, so it will slice.
     */
    fun isWatertight(): Boolean {
        val directed = HashMap<Long, Int>()
        fun key(a: Int, b: Int) = (a.toLong() shl 32) or (b.toLong() and 0xffffffffL)
        for (t in 0 until triangleCount) {
            for (e in 0 until 3) {
                val a = triangles[3 * t + e]
                val b = triangles[3 * t + (e + 1) % 3]
                if (a == b) return false
                directed.merge(key(a, b), 1, Int::plus)
            }
        }
        return directed.all { (k, count) ->
            val a = (k shr 32).toInt()
            val b = k.toInt()
            count == 1 && directed[key(b, a)] == 1
        }
    }

    /** Binary STL, the format every slicer (Bambu Studio, ElegooSlicer, OrcaSlicer) opens. */
    fun writeBinaryStl(out: OutputStream, name: String = "model") {
        val header = ByteArray(80)
        name.toByteArray(Charsets.US_ASCII).copyInto(header, endIndex = minOf(name.length, 80))
        out.write(header)
        val buf = ByteBuffer.allocate(4 + triangleCount * 50).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(triangleCount)
        forEachTriangle { a, b, c ->
            val n = ((b - a) cross (c - a)).normalized()
            for (v in listOf(n, a, b, c)) {
                buf.putFloat(v.x.toFloat()); buf.putFloat(v.y.toFloat()); buf.putFloat(v.z.toFloat())
            }
            buf.putShort(0)
        }
        out.write(buf.array())
        out.flush()
    }
}
