package com.printstarter.customizer.models

import com.printstarter.customizer.geometry.Mesh

/** One adjustable value, shown as a slider. All values are millimetres. */
data class Parameter(
    val key: String,
    val label: String,
    val help: String,
    val default: Double,
    val min: Double,
    val max: Double,
    val step: Double = 0.1,
    val unit: String = "mm",
)

/**
 * A model the app can customize. Each one is a Kotlin port of a model in the
 * repo's `models/` folder; keep the two in step when either changes.
 */
interface ParametricModel {
    val id: String
    val name: String
    val description: String
    val parameters: List<Parameter>

    /** Printing advice shown under the controls (orientation, supports, ...). */
    val printNotes: String

    /** Returns a reason the values can't make a printable part, or null if they can. */
    fun validate(values: Map<String, Double>): String?

    fun build(values: Map<String, Double>): Mesh

    fun defaults(): Map<String, Double> = parameters.associate { it.key to it.default }
}

object ModelCatalog {
    val all: List<ParametricModel> = listOf(CableClip)
}
