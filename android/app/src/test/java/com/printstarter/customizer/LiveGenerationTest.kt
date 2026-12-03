package com.printstarter.customizer

import com.printstarter.customizer.design.DesignGenerator
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Calls the real Claude API (costs money), so it only runs when
 * ANTHROPIC_API_KEY is set:
 *
 *   ANTHROPIC_API_KEY=sk-ant-... ./gradlew testDebugUnitTest --tests '*LiveGenerationTest*'
 *
 * Set DESIGN_PROMPT to try your own request. Output goes to build/test-output/live/.
 */
class LiveGenerationTest {
    @Test
    fun generatesABuildableDesign() {
        val key = System.getenv("ANTHROPIC_API_KEY").orEmpty()
        assumeTrue("ANTHROPIC_API_KEY not set; skipping the live API test", key.isNotBlank())
        val prompt = System.getenv("DESIGN_PROMPT")
            ?: "A desk organiser with a slot for a phone, a round cup for pens and a small tray for paper clips"

        val (design, json) = DesignGenerator(key).generate(prompt) { println("progress: $it") }
        val defaults = design.parameters.associate { it.key to it.default }
        val mesh = design.build(defaults)
        assertTrue(mesh.volume() > 0)

        val out = File("build/test-output/live").apply { mkdirs() }
        File(out, "design.json").writeText(json)
        File(out, "design.scad").writeText(design.toScad(defaults))
        File(out, "design.stl").outputStream().use { mesh.writeBinaryStl(it) }
        println("Built \"${design.name}\": ${design.parameters.size} parameters, ${design.nodes.size} nodes, ${mesh.triangleCount} triangles")
    }
}
