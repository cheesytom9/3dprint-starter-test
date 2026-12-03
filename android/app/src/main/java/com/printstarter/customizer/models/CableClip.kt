package com.printstarter.customizer.models

import com.printstarter.customizer.geometry.Loft
import com.printstarter.customizer.geometry.Mesh
import com.printstarter.customizer.geometry.Vec2
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Port of models/example/example.scad: a rounded block with a cable bore and a
 * snap-through slot.
 *
 * OpenSCAD builds it with CSG (rounded_cube minus cylinder minus cube). Here the
 * same shape is lofted from horizontal slices: each slice is the rounded square
 * of the sphere-hull rounded_cube at that height, with the bore and slot cut
 * out, which gives one C-shaped polygon.
 */
object CableClip : ParametricModel {
    // From lib/common.scad: default FDM clearance for sliding/snap fits.
    private const val TOLERANCE = 0.2

    // From example.scad: rounded_cube(..., radius = 1.5).
    private const val CORNER_RADIUS = 1.5

    // Smoothness: cylinder $fn = 60 in the .scad; rounding slices per edge.
    private const val BORE_SEGMENTS = 60
    private const val CORNER_SEGMENTS = 8
    private const val ROUNDING_SLICES = 6

    override val id = "cable-clip"
    override val name = "Cable clip"
    override val description = "Snap-on clip for a round cable. The opening is narrower than the cable so it clicks in and stays put."

    override val parameters = listOf(
        Parameter("cable_d", "Cable diameter", "Outer diameter of the cable, measured with calipers", 6.0, 2.0, 20.0),
        Parameter("opening_w", "Opening width", "Gap the cable snaps through; smaller than the cable for grip", 4.5, 1.0, 19.0),
        // CLAUDE.md: walls under 1.2 mm wobble while printing.
        Parameter("wall", "Wall thickness", "Plastic around the cable", 2.0, 1.2, 6.0),
        Parameter("height", "Height", "Length of the clip along the cable", 10.0, 4.0, 40.0, 0.5),
    )

    override val printNotes =
        "Print standing up, as shown: a flat face sits on the plate and no supports are needed. " +
            "PLA is fine indoors; use PETG or ABS near heat."

    override fun validate(values: Map<String, Double>): String? {
        val cable = values.getValue("cable_d")
        val opening = values.getValue("opening_w")
        return when {
            opening >= cable - 0.3 -> "The opening must be at least 0.3 mm narrower than the cable, or the clip won't grip."
            else -> null
        }
    }

    override fun build(values: Map<String, Double>): Mesh {
        validate(values)?.let { throw IllegalArgumentException(it) }
        val cableD = values.getValue("cable_d")
        val openingW = values.getValue("opening_w")
        val wall = values.getValue("wall")
        val height = values.getValue("height")

        val outer = cableD + 2 * wall
        val boreR = (cableD + TOLERANCE) / 2
        // Keep the rounding smaller than the wall beside the bore, so the bore never
        // breaks through the rounded bottom and top edges on thin walls.
        val r = min(min(CORNER_RADIUS, wall - TOLERANCE / 2 - 0.2), height / 2 - 0.01)

        // Slices through the bottom rounding of the sphere hull, then mirrored to the
        // top. Angles start half a step up, like OpenSCAD's sphere rings, so the
        // lowest slice still has a small corner radius and no corners collapse.
        val angles = (0 until ROUNDING_SLICES).map { (it + 0.5) * (PI / 2) / ROUNDING_SLICES } + (PI / 2)
        val z0 = r - r * cos(angles.first())
        val lower = angles.map { a -> (r - r * cos(a) - z0) to r * sin(a) }
        val upper = lower.reversed().map { (z, rr) -> (height - 2 * z0 - z) to rr }
        val slices = (lower + upper).distinctBy { it.first }

        val sections = slices.map { (z, rr) -> z to section(outer, r, rr, boreR, openingW) }
        return Loft.build(sections)
    }

    /** The clip's outline at one height, counter-clockwise, as a single C-shaped polygon. */
    private fun section(outer: Double, r: Double, rr: Double, boreR: Double, openingW: Double): List<Vec2> {
        val c = outer / 2
        val halfSlot = openingW / 2
        val bottom = r - rr // the rounded square's bottom edge at this height
        val pts = ArrayList<Vec2>()

        pts += Vec2(c + halfSlot, bottom)
        // Four rounded corners, starting at the bottom right, going counter-clockwise.
        val centres = listOf(Vec2(outer - r, r), Vec2(outer - r, outer - r), Vec2(r, outer - r), Vec2(r, r))
        centres.forEachIndexed { i, ctr ->
            val start = -PI / 2 + i * PI / 2
            for (s in 0..CORNER_SEGMENTS) {
                val a = start + s * (PI / 2) / CORNER_SEGMENTS
                pts += Vec2(ctr.x + rr * cos(a), ctr.y + rr * sin(a))
            }
        }
        pts += Vec2(c - halfSlot, bottom)

        // Up the left slot wall to the bore, round the bore clockwise (it's a hole),
        // then down the right slot wall back to the start.
        val alpha = asin(halfSlot / boreR)
        val slotTop = c - sqrt(boreR * boreR - halfSlot * halfSlot)
        pts += Vec2(c - halfSlot, slotTop)
        val sweep = 2 * PI - 2 * alpha
        val steps = max(3, ceil(BORE_SEGMENTS * sweep / (2 * PI)).toInt())
        val from = 1.5 * PI - alpha
        for (s in 1 until steps) {
            val a = from - s * sweep / steps
            pts += Vec2(c + boreR * cos(a), c + boreR * sin(a))
        }
        pts += Vec2(c + halfSlot, slotTop)
        return pts
    }
}
