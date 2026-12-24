package dev.pimobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun RgbAccentDialog(initial: RgbAccent, dark: Boolean, dismiss: () -> Unit, apply: (RgbAccent) -> Unit) {
    var red by rememberSaveable(initial.rgb) { mutableStateOf(((initial.rgb shr 16) and 255).toString()) }
    var green by rememberSaveable(initial.rgb) { mutableStateOf(((initial.rgb shr 8) and 255).toString()) }
    var blue by rememberSaveable(initial.rgb) { mutableStateOf((initial.rgb and 255).toString()) }
    val r = channel(red)
    val g = channel(green)
    val b = channel(blue)
    val draft = if (r != null && g != null && b != null) RgbAccent((r shl 16) or (g shl 8) or b) else null
    val preview = remember(dark, draft) { draft?.let { accentScheme(dark, it) } }

    AlertDialog(onDismissRequest = dismiss, containerColor = Surface,
        title = { Text("Selector RGB") },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Ajusta cada canal o escribe un valor de 0 a 255.", color = Muted)
                RgbChannel("Rojo", red, ImeAction.Next) { red = it }
                RgbChannel("Verde", green, ImeAction.Next) { green = it }
                RgbChannel("Azul", blue, ImeAction.Done) { blue = it }
                if (draft != null && preview != null) {
                    val shape = RoundedCornerShape(8.dp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Spacer(Modifier.size(24.dp).background(draft.color, shape).border(1.dp, Edge, shape))
                        Text(draft.hex, color = Ink)
                    }
                    Text("Vista previa del acento", color = preview.secondary,
                        modifier = Modifier.background(preview.secondaryContainer, shape).padding(horizontal = 12.dp, vertical = 8.dp))
                    if (preview.secondary != draft.color) Text("Se ajusta el brillo del acento para mantener el contraste.", color = Muted)
                }
            }
        },
        confirmButton = { TextButton(enabled = draft != null, onClick = { draft?.let(apply) }) { Text("Aplicar") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancelar") } })
}

private fun channel(value: String) = value.toIntOrNull()?.takeIf { it in 0..255 }

@Composable
private fun RgbChannel(label: String, value: String, imeAction: ImeAction, change: (String) -> Unit) {
    Column {
        Text(label, color = Ink)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Slider(value = (value.toIntOrNull() ?: 0).coerceIn(0, 255).toFloat(), valueRange = 0f..255f,
                onValueChange = { change(it.roundToInt().toString()) },
                modifier = Modifier.weight(1f).semantics { contentDescription = "Ajustar $label" })
            OutlinedTextField(value, { if (it.length <= 3 && it.all { digit -> digit in '0'..'9' }) change(it) },
                singleLine = true, isError = value.isNotEmpty() && channel(value) == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = imeAction),
                modifier = Modifier.width(80.dp).semantics { contentDescription = "Valor de $label" })
        }
    }
}
