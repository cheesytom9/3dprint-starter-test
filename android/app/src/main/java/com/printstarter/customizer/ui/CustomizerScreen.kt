package com.printstarter.customizer.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.printstarter.customizer.geometry.Mesh
import com.printstarter.customizer.models.ModelCatalog
import com.printstarter.customizer.models.Parameter
import com.printstarter.customizer.models.ParametricModel
import com.printstarter.customizer.render.ModelView
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun CustomizerScreen() {
    var modelId by rememberSaveable { mutableStateOf(ModelCatalog.all.first().id) }
    val model = ModelCatalog.all.first { it.id == modelId }
    // Slider values per model, kept while switching between models.
    val values = remember { mutableStateMapOf<String, Double>() }
    val current = model.parameters.associate { it.key to (values["$modelId/${it.key}"] ?: it.default) }

    val problem = model.validate(current)
    val built = remember(modelId, current) { if (problem == null) model.build(current) else null }
    // While the values are invalid, keep showing (and exporting) the last valid part.
    val lastGood = remember { object { var mesh: Mesh? = null } }
    if (built != null) lastGood.mesh = built
    val mesh = lastGood.mesh ?: remember(modelId) { model.build(model.defaults()) }

    val context = LocalContext.current
    var status by remember { mutableStateOf<String?>(null) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/stl")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        status = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { mesh.writeBinaryStl(it, model.id) }
                ?: error("couldn't open the file")
        }.fold({ "Saved. Open the STL in your slicer to print it." }, { "Export failed: ${it.message}" })
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            AndroidView(
                factory = { ModelView(it) },
                update = { it.setMesh(mesh) },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            Column(
                Modifier.fillMaxWidth().weight(1.2f).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (ModelCatalog.all.size > 1) ModelPicker(model) { modelId = it.id; status = null }
                Text(model.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(model.description, style = MaterialTheme.typography.bodyMedium)

                for (p in model.parameters) {
                    ParameterSlider(p, current.getValue(p.key)) {
                        values["$modelId/${p.key}"] = it
                        status = null
                    }
                }

                val (lo, hi) = mesh.bounds()
                Text(
                    "Size: ${mm(hi.x - lo.x)} × ${mm(hi.y - lo.y)} × ${mm(hi.z - lo.z)} mm · " +
                        "${mm(mesh.volume() / 1000)} cm³ of plastic",
                    style = MaterialTheme.typography.bodySmall,
                )
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { exporter.launch("${model.id}.stl") }, enabled = problem == null) { Text("Export STL") }
                    OutlinedButton(onClick = {
                        model.parameters.forEach { values.remove("$modelId/${it.key}") }
                        status = null
                    }) { Text("Reset") }
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }

                Spacer(Modifier.height(4.dp))
                Text("Printing", style = MaterialTheme.typography.titleSmall)
                Text(model.printNotes, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ParameterSlider(p: Parameter, value: Double, onChange: (Double) -> Unit) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(p.label, style = MaterialTheme.typography.bodyLarge)
            Text("${mm(value)} mm", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
        }
        val steps = ((p.max - p.min) / p.step).roundToInt() - 1
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(snap(it.toDouble(), p)) },
            valueRange = p.min.toFloat()..p.max.toFloat(),
            steps = steps.coerceAtLeast(0),
        )
        Text(p.help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelPicker(selected: ParametricModel, onPick: (ParametricModel) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = selected.name, onValueChange = {}, readOnly = true, label = { Text("Model") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            ModelCatalog.all.forEach { m ->
                DropdownMenuItem(text = { Text(m.name) }, onClick = { onPick(m); open = false })
            }
        }
    }
}

// Slider floats drift (5.999999); snap to the parameter's step so values stay clean.
private fun snap(v: Double, p: Parameter) = (p.min + ((v - p.min) / p.step).roundToInt() * p.step).coerceIn(p.min, p.max)

private fun mm(v: Double) = String.format(Locale.US, "%.1f", v)
