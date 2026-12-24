package dev.pimobile

import android.animation.ValueAnimator
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

@Composable
internal fun CallAvatarCropEditor(draft: PreparedAvatarGif, modifier: Modifier, save: (AvatarCrop) -> Unit) {
    var crop by remember(draft) { mutableStateOf(AvatarCrop()) }
    val aspect = draft.image.aspect
    val play = ValueAnimator.areAnimatorsEnabled()
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 10.dp, bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.widthIn(max = 300.dp).fillMaxWidth().aspectRatio(1f)
            .background(Raised, CircleShape).border(1.dp, Edge, CircleShape)
            .semantics { contentDescription = "Vista previa del recorte circular" }
            .pointerInput(draft) {
                detectTransformGestures { center, pan, zoom, _ ->
                    val side = size.width.toFloat()
                    if (side > 0f) crop = crop.transform(aspect, zoom, center.x / side, center.y / side, pan.x / side, pan.y / side)
                }
            }, contentAlignment = Alignment.Center) {
            GifArtwork(draft.image, Modifier.matchParentSize().padding(1.dp), crop = crop, play = play)
        }
        Text("Arrastra el GIF para encuadrarlo. Usa dos dedos o el control para acercar.",
            color = Muted, textAlign = TextAlign.Center)
        Column(Modifier.widthIn(max = 320.dp).fillMaxWidth()) {
            Text("Zoom", color = Ink)
            Slider(value = crop.zoom, onValueChange = { crop = crop.copy(zoom = it).constrained(aspect) },
                valueRange = 1f..MaxAvatarZoom, modifier = Modifier.semantics { contentDescription = "Zoom del GIF" })
        }
        TextButton(onClick = { crop = AvatarCrop() }) { Text("Restablecer recorte") }
        Button(onClick = { save(crop) }, modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth()) {
            Text("Guardar GIF")
        }
    }
}
