package com.printstarter.customizer.design

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.errors.BadRequestException
import com.anthropic.errors.InternalServerException
import com.anthropic.errors.OverloadedException
import com.anthropic.errors.PermissionDeniedException
import com.anthropic.errors.RateLimitException
import com.anthropic.errors.UnauthorizedException
import com.anthropic.helpers.BetaMessageAccumulator
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.BetaThinkingConfigAdaptive
import com.anthropic.models.beta.messages.MessageCreateParams

/** Progress shown while Claude works. */
sealed interface GenerationProgress {
    data object Thinking : GenerationProgress
    data class Writing(val characters: Int) : GenerationProgress
    data class Repairing(val problem: String) : GenerationProgress
}

class GenerationException(message: String) : Exception(message)

/**
 * Asks Claude for a parametric design. The reply is constrained to [SCHEMA] with
 * structured outputs; the app then builds it, and if it doesn't build, sends the
 * error back once for Claude to fix.
 */
class DesignGenerator(apiKey: String) {
    private val client: AnthropicClient = AnthropicOkHttpClient.builder().apiKey(apiKey).build()

    /**
     * New design from a prompt, or a change to [current] (with its slider
     * [values]) when given. Blocking: call off the main thread.
     */
    fun generate(
        prompt: String,
        current: Design? = null,
        currentJson: String? = null,
        values: Map<String, Double> = emptyMap(),
        onProgress: (GenerationProgress) -> Unit,
    ): Pair<Design, String> {
        val request = if (current != null && currentJson != null) {
            """
            |Here is the current design (JSON):
            |$currentJson
            |
            |The user's current slider values: ${values.entries.joinToString { "${it.key} = ${Design.fmt(it.value)}" }}
            |Use these values as the new defaults unless the change below says otherwise.
            |
            |Change it as follows:
            |$prompt
            """.trimMargin()
        } else {
            "Design this part:\n$prompt"
        }

        var json = ask(request, onProgress)
        var problem = problemWith(json)
        if (problem != null) {
            onProgress(GenerationProgress.Repairing(problem))
            json = ask(
                """
                |$request
                |
                |A previous attempt produced this design:
                |$json
                |
                |It fails to build in the app with this error:
                |$problem
                |
                |Return a corrected, complete design.
                """.trimMargin(),
                onProgress,
            )
            problem = problemWith(json)
            if (problem != null) throw GenerationException("Claude's design didn't build: $problem Try rephrasing the request.")
        }
        return Design.parse(json) to json
    }

    /** Null when the design parses and builds at its defaults. */
    private fun problemWith(json: String): String? = try {
        val design = Design.parse(json)
        val defaults = design.parameters.associate { it.key to it.default }
        design.failedCheck(defaults)?.let { "At the default values this check fails: $it" }
            ?: run { design.build(defaults); null }
    } catch (e: DesignException) {
        e.message
    }

    private fun ask(userText: String, onProgress: (GenerationProgress) -> Unit): String {
        val params = MessageCreateParams.builder()
            .model(MODEL)
            .maxTokens(64000L)
            .system(SYSTEM_PROMPT)
            // Thinking stays on (it can't be disabled on this model); high effort
            // because a design has to be geometrically right on the first try.
            .thinking(BetaThinkingConfigAdaptive.builder().build())
            .outputConfig(
                BetaOutputConfig.builder()
                    .effort(BetaOutputConfig.Effort.HIGH)
                    .format(BetaJsonOutputFormat.builder().schema(schema()).build())
                    .build(),
            )
            // If a safety classifier declines, re-run on Anthropic's recommended fallback model.
            .addBeta("server-side-fallback-2026-07-01")
            .fallbacksDefault()
            .addUserMessage(userText)
            .build()

        onProgress(GenerationProgress.Thinking)
        val acc = BetaMessageAccumulator.create()
        var chars = 0
        try {
            client.beta().messages().createStreaming(params).use { stream ->
                stream.stream().forEach { event ->
                    acc.accumulate(event)
                    event.contentBlockDelta().flatMap { it.delta().text() }.ifPresent { t ->
                        chars += t.text().length
                        onProgress(GenerationProgress.Writing(chars))
                    }
                }
            }
        } catch (e: UnauthorizedException) {
            throw GenerationException("The API key was rejected. Check it in Settings.")
        } catch (e: PermissionDeniedException) {
            throw GenerationException("This API key isn't allowed to use $MODEL.")
        } catch (e: RateLimitException) {
            throw GenerationException("Rate limited by the Claude API. Wait a minute and try again.")
        } catch (e: OverloadedException) {
            throw GenerationException("Claude is overloaded right now. Try again shortly.")
        } catch (e: InternalServerException) {
            throw GenerationException("The Claude API had an error. Try again.")
        } catch (e: BadRequestException) {
            throw GenerationException("The request was rejected: ${e.message}")
        } catch (e: AnthropicServiceException) {
            throw GenerationException("Claude API error (${e.statusCode()}): ${e.message}")
        } catch (e: AnthropicIoException) {
            throw GenerationException("Couldn't reach the Claude API. Check your internet connection.")
        }

        val message = acc.message()
        when (message.stopReason().orElse(null)) {
            BetaStopReason.REFUSAL -> throw GenerationException("Claude declined this request. Try describing the part differently.")
            BetaStopReason.MAX_TOKENS -> throw GenerationException("The design was too large to finish. Try a simpler part.")
            else -> {}
        }
        val text = message.content().mapNotNull { it.text().orElse(null)?.text() }.joinToString("")
        if (text.isBlank()) throw GenerationException("Claude returned no design. Try again.")
        return text
    }

    private fun schema(): BetaJsonOutputFormat.Schema {
        val b = BetaJsonOutputFormat.Schema.builder()
        @Suppress("UNCHECKED_CAST")
        (SCHEMA as Map<String, Any>).forEach { (k, v) -> b.putAdditionalProperty(k, JsonValue.from(v)) }
        return b.build()
    }

    companion object {
        const val MODEL = "claude-opus-5-5"

        private fun obj(vararg props: Pair<String, Any>) = mapOf(
            "type" to "object",
            "additionalProperties" to false,
            "required" to props.map { it.first },
            "properties" to mapOf(*props),
        )
        private val STR = mapOf("type" to "string")
        private val NUM = mapOf("type" to "number")
        private fun arr(items: Any) = mapOf("type" to "array", "items" to items)

        val SCHEMA: Map<String, Any> = obj(
            "name" to STR,
            "summary" to STR,
            "print_notes" to STR,
            "parameters" to arr(obj("key" to STR, "label" to STR, "help" to STR, "unit" to mapOf("type" to "string", "enum" to listOf("mm", "°", "")), "default" to NUM, "min" to NUM, "max" to NUM, "step" to NUM)),
            "derived" to arr(obj("name" to STR, "expr" to STR)),
            "checks" to arr(obj("condition" to STR, "message" to STR)),
            "nodes" to arr(
                obj(
                    "id" to STR,
                    "op" to mapOf("type" to "string", "enum" to Design.OPS),
                    "args" to arr(STR),
                    "children" to arr(STR),
                    "center" to mapOf("type" to "boolean"),
                    "comment" to STR,
                ),
            ),
            "root" to STR,
        )

        val SYSTEM_PROMPT = """
You design parametric, 3D-printable parts. A phone app builds your design with its own CSG engine, shows it in 3D, gives the user a slider for every parameter, and exports an STL for the slicer. The printers are enclosed FDM machines (Bambu Lab X1C/P1S, Elegoo Centauri Carbon 2) with a 0.4 mm nozzle and a 256 × 256 × 256 mm build volume.

# Output
Reply with one JSON object matching the schema. Everything is in millimetres; Z is up and the build plate is z = 0.

- name: short title. summary: one or two sentences on what it is and how it works.
- print_notes: orientation as modelled, whether supports are needed and where, suggested material, anything else the user should set in the slicer.
- parameters: every dimension a user might want to change (key is an identifier like cable_d; label in plain words; help says what it is and how to measure it; unit is "mm" for lengths, "°" for angles, "" for plain numbers; default, min, max, step). Pick ranges that stay printable over the whole range. 3 to 10 parameters is typical; prefer fewer, meaningful ones.
- derived: named intermediate values, evaluated in order; each may use parameters and earlier derived names (e.g. outer_d = bore_d + 2 * wall).
- checks: conditions that must hold for the part to make sense, each with a message shown when it fails (e.g. "opening_w < cable_d - 0.3"). Defaults must pass every check.
- nodes + root: the geometry as a flat list of nodes referencing children by id. root is the id of the final solid.

# Expressions
Every entry in args is a string expression over parameter and derived names: numbers, + - * / % ^, parentheses, < <= > >= == != && || !, cond ? a : b, PI, sqrt abs sin cos tan asin acos atan atan2 min max floor ceil round pow. Trig uses degrees. Write sizes as expressions of parameters so the sliders reshape the part; use bare numbers only for things that should never change.

# Node ops (args in order)
- cube: [x, y, z]. Corner at the origin, or centred if center is true.
- rounded_cube: [x, y, z, r]. Box with all edges rounded to radius r (r ≤ half the smallest side). Same placement rule as cube.
- cylinder: [h, r1, r2]. Along +Z, base radius r1, top radius r2 (cone if they differ, one may be 0). Base at z = 0, or centred on the origin if center is true.
- sphere: [r]. Centred on the origin.
- extrude: [h, x1, y1, x2, y2, x3, y3, ...]. A simple polygon in the XY plane (no self-crossings, at least 3 points), extruded up by h (centred in Z if center is true). Use it for profiles: hooks, brackets, gussets, wedges, chamfers. Rotate it to extrude along another axis.
- union: children merged.
- difference: first child minus all later children.
- intersection: the volume common to all children.
- translate [x, y, z], rotate [ax, ay, az] (degrees, applied about X, then Y, then Z, as in OpenSCAD), scale [sx, sy, sz] (positive), mirror [nx, ny, nz] (reflect across the plane through the origin with that normal): applied to the union of the children.
- center only affects cube, rounded_cube, cylinder and extrude; set it false elsewhere. args is [] for union, difference and intersection; children is [] for shapes. comment says why the node exists (shown in the exported OpenSCAD).

# Design rules
- Make it actually work for its purpose: real-world sizes, sensible clearances, enough strength for the stated load.
- Fits: add 0.2 mm clearance per side for sliding or snap fits and holes that take a part (screws, pins, cables). Screw holes: M3 = 3.4 mm, M4 = 4.5 mm, M5 = 5.5 mm diameter for clearance.
- Walls at least 1.2 mm; 2–3 mm for parts that take load.
- Lay it out to print well as modelled: a large flat face on z = 0, no overhangs steeper than 45° from vertical unless unavoidable (then say where supports go in print_notes), bridges under about 5 mm. Horizontal holes print slightly egg-shaped: make them 0.2–0.3 mm larger, or use a teardrop shape via extrude.
- Cut through-holes with cutters that extend at least 0.5 mm past both faces, and overlap unioned parts by at least 0.1 mm, so no paper-thin skins or coincident faces are left.
- Chamfer or round edges where hands touch or where it helps strength (rounded_cube, or difference with a rotated extrude wedge).
- Keep the node count reasonable (well under 150) and curves modest: the app runs the CSG on a phone.
- Fit within 256 × 256 × 256 mm at every parameter value; if the request can't fit, design it in parts or say so in print_notes.
- If the request is ambiguous, choose sensible defaults and expose them as parameters rather than asking.

When given a current design and a change, return the complete updated design, keeping parameter keys and node ids that still make sense so the user's settings carry over.
""".trim()
    }
}
