package com.printstarter.customizer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.printstarter.customizer.design.DesignGenerator
import com.printstarter.customizer.design.DesignModel
import com.printstarter.customizer.design.DesignStore
import com.printstarter.customizer.design.GenerationProgress
import com.printstarter.customizer.design.SavedDesign
import com.printstarter.customizer.geometry.Mesh
import com.printstarter.customizer.models.ModelCatalog
import com.printstarter.customizer.models.Parameter
import com.printstarter.customizer.models.ParametricModel
import com.printstarter.customizer.render.ModelView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun CustomizerScreen() {
    val context = LocalContext.current
    val store = remember { DesignStore(context) }
    val scope = rememberCoroutineScope()

    var saved by remember { mutableStateOf(store.all()) }
    val models: List<ParametricModel> = saved.map { DesignModel(it.id, it.design) } + ModelCatalog.all
    var modelId by rememberSaveable { mutableStateOf(models.first().id) }
    val model = models.firstOrNull { it.id == modelId } ?: models.first()
    val savedDesign = saved.firstOrNull { it.id == model.id }

    // Slider values per model, kept while switching between models.
    val values = remember { mutableStateMapOf<String, Double>() }
    val current = model.parameters.associate { it.key to (values["${model.id}/${it.key}"] ?: it.default) }
    val problem = model.validate(current)

    // CSG can take a moment on a phone, so build off the main thread and keep
    // showing the last good mesh meanwhile (and while the values are invalid).
    var mesh by remember { mutableStateOf<Mesh?>(null) }
    var buildError by remember { mutableStateOf<String?>(null) }
    var building by remember { mutableStateOf(false) }
    LaunchedEffect(model.id, current, problem) {
        if (problem != null) return@LaunchedEffect
        delay(120) // let a dragged slider settle
        building = true
        val result = withContext(Dispatchers.Default) { runCatching { model.build(current) } }
        building = false
        result.onSuccess { mesh = it; buildError = null }.onFailure { buildError = it.message ?: "Couldn't build the part." }
    }

    var prompt by rememberSaveable { mutableStateOf("") }
    var progress by remember { mutableStateOf<String?>(null) }
    var genError by remember { mutableStateOf<String?>(null) }
    var showKeyDialog by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    fun generate(change: Boolean) {
        val key = store.apiKey
        if (key.isBlank()) { showKeyDialog = true; return }
        genError = null; status = null
        progress = "Claude is thinking…"
        val base = if (change) savedDesign else null
        val baseValues = current
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    DesignGenerator(key).generate(prompt.trim(), base?.design, base?.json, baseValues) { p ->
                        val text = when (p) {
                            GenerationProgress.Thinking -> "Claude is thinking…"
                            is GenerationProgress.Writing -> "Writing the design… (${p.characters} characters)"
                            is GenerationProgress.Repairing -> "Fixing a problem: ${p.problem}"
                        }
                        scope.launch { progress = text }
                    }
                }
            }
            progress = null
            result.onSuccess { (_, json) ->
                val id = store.save(json, base?.id)
                if (base != null) base.design.parameters.forEach { values.remove("$id/${it.key}") }
                saved = store.all()
                modelId = id
                prompt = ""
            }.onFailure { genError = it.message ?: "Something went wrong." }
        }
    }

    val stlExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/stl")) { uri ->
        val m = mesh
        if (uri == null || m == null) return@rememberLauncherForActivityResult
        status = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { m.writeBinaryStl(it, model.id) } ?: error("couldn't open the file")
        }.fold({ "Saved. Open the STL in your slicer to print it." }, { "Export failed: ${it.message}" })
    }
    val scadExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val d = savedDesign
        if (uri == null || d == null) return@rememberLauncherForActivityResult
        status = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(d.design.toScad(current).toByteArray()) } ?: error("couldn't open the file")
        }.fold({ "Saved the OpenSCAD source." }, { "Export failed: ${it.message}" })
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Box(Modifier.fillMaxWidth().weight(1f)) {
                val m = mesh
                if (m != null) {
                    AndroidView(factory = { ModelView(it) }, update = { it.setMesh(m) }, modifier = Modifier.fillMaxSize())
                }
                if (building || m == null) {
                    CircularProgressIndicator(Modifier.align(Alignment.TopEnd).padding(12.dp).size(24.dp), strokeWidth = 2.dp)
                }
            }
            Column(
                Modifier.fillMaxWidth().weight(1.3f).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PromptCard(
                    prompt = prompt,
                    onPrompt = { prompt = it },
                    canChange = savedDesign != null,
                    busy = progress != null,
                    progress = progress,
                    error = genError,
                    onNew = { generate(change = false) },
                    onChange = { generate(change = true) },
                    onSettings = { showKeyDialog = true },
                )

                ModelPicker(models, model, saved) { modelId = it.id; status = null; genError = null }
                Text(model.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (model.description.isNotBlank()) Text(model.description, style = MaterialTheme.typography.bodyMedium)

                for (p in model.parameters) {
                    ParameterSlider(p, current.getValue(p.key)) {
                        values["${model.id}/${p.key}"] = it
                        status = null
                    }
                }

                mesh?.let { m ->
                    val (lo, hi) = m.bounds()
                    Text(
                        "Size: ${mm(hi.x - lo.x)} × ${mm(hi.y - lo.y)} × ${mm(hi.z - lo.z)} mm · ${mm(m.volume() / 1000)} cm³ of plastic",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                (problem ?: buildError)?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { stlExporter.launch("${fileName(model.name)}.stl") }, enabled = problem == null && buildError == null && mesh != null) {
                        Text("Export STL")
                    }
                    if (savedDesign != null) {
                        OutlinedButton(onClick = { scadExporter.launch("${fileName(model.name)}.scad") }) { Text("OpenSCAD") }
                    }
                    OutlinedButton(onClick = {
                        model.parameters.forEach { values.remove("${model.id}/${it.key}") }
                        status = null
                    }) { Text("Reset") }
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

                Spacer(Modifier.height(4.dp))
                if (model.printNotes.isNotBlank()) {
                    Text("Printing", style = MaterialTheme.typography.titleSmall)
                    Text(model.printNotes, style = MaterialTheme.typography.bodySmall)
                }
                if (savedDesign != null) {
                    TextButton(onClick = {
                        store.delete(savedDesign.id)
                        saved = store.all()
                        modelId = (saved.firstOrNull()?.id ?: ModelCatalog.all.first().id)
                    }) { Text("Delete this design", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }

    if (showKeyDialog) {
        ApiKeyDialog(store.apiKey, onDismiss = { showKeyDialog = false }) { store.apiKey = it; showKeyDialog = false }
    }
}

@Composable
private fun PromptCard(
    prompt: String,
    onPrompt: (String) -> Unit,
    canChange: Boolean,
    busy: Boolean,
    progress: String?,
    error: String?,
    onNew: () -> Unit,
    onChange: () -> Unit,
    onSettings: () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Design with Claude", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onSettings) { Text("API key") }
            }
            OutlinedTextField(
                value = prompt,
                onValueChange = onPrompt,
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                minLines = 2,
                placeholder = { Text("e.g. a wall hook for a 30 mm garden hose with two M4 screw holes") },
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onNew, enabled = !busy && prompt.isNotBlank()) { Text("New design") }
                if (canChange) OutlinedButton(onClick = onChange, enabled = !busy && prompt.isNotBlank()) { Text("Change this one") }
            }
            if (progress != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(progress, style = MaterialTheme.typography.bodySmall)
                }
                Text("This usually takes one to three minutes.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        }
    }
}

@Composable
private fun ApiKeyDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var key by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Claude API key") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Designs are made by ${DesignGenerator.MODEL} through the Claude API, billed to your Anthropic account. " +
                        "Create a key at platform.claude.com under API keys. It's stored only on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedTextField(
                    value = key, onValueChange = { key = it }, singleLine = true, label = { Text("sk-ant-…") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(key) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ParameterSlider(p: Parameter, value: Double, onChange: (Double) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(p.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text("${num(value, p.step)} ${p.unit}".trimEnd(), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        }
        val steps = ((p.max - p.min) / p.step).roundToInt() - 1
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(snap(it.toDouble(), p)) },
            valueRange = p.min.toFloat()..p.max.toFloat(),
            // Sliders with hundreds of ticks are unusable; snap in code instead.
            steps = if (steps in 0..60) steps else 0,
        )
        if (p.help.isNotBlank()) Text(p.help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelPicker(models: List<ParametricModel>, selected: ParametricModel, saved: List<SavedDesign>, onPick: (ParametricModel) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = selected.name, onValueChange = {}, readOnly = true, label = { Text("Design") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            models.forEach { m ->
                val tag = if (saved.any { it.id == m.id }) "" else "  (example)"
                DropdownMenuItem(text = { Text(m.name + tag) }, onClick = { onPick(m); open = false })
            }
        }
    }
}

// Slider floats drift (5.999999); snap to the parameter's step so values stay clean.
private fun snap(v: Double, p: Parameter) = (p.min + ((v - p.min) / p.step).roundToInt() * p.step).coerceIn(p.min, p.max)

private fun num(v: Double, step: Double): String {
    val decimals = when {
        step >= 1 -> 0
        step >= 0.1 -> 1
        else -> 2
    }
    return String.format(Locale.US, "%.${decimals}f", v)
}

private fun mm(v: Double) = String.format(Locale.US, "%.1f", v)

private fun fileName(name: String) = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "design" }
