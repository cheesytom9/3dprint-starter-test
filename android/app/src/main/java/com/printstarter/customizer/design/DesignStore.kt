package com.printstarter.customizer.design

import android.content.Context
import java.io.File
import java.util.UUID

data class SavedDesign(val id: String, val json: String, val design: Design, val modified: Long)

/** Generated designs, one JSON file each in the app's private storage. */
class DesignStore(context: Context) {
    private val dir = File(context.filesDir, "designs").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun all(): List<SavedDesign> = (dir.listFiles { f -> f.extension == "json" } ?: emptyArray())
        .mapNotNull { f ->
            runCatching { f.readText().let { SavedDesign(f.nameWithoutExtension, it, Design.parse(it), f.lastModified()) } }.getOrNull()
        }
        .sortedByDescending { it.modified }

    /** Saves under [id], or a new id; returns the id. */
    fun save(json: String, id: String? = null): String {
        val key = id ?: "design-" + UUID.randomUUID().toString().take(8)
        File(dir, "$key.json").writeText(json)
        return key
    }

    fun delete(id: String) {
        File(dir, "$id.json").delete()
    }

    /**
     * The user's own Anthropic API key, kept in this app's private storage
     * (other apps can't read it). Requests go straight from the phone to the
     * Claude API.
     */
    var apiKey: String
        get() = prefs.getString("anthropic_api_key", "") ?: ""
        set(value) = prefs.edit().putString("anthropic_api_key", value.trim()).apply()
}
