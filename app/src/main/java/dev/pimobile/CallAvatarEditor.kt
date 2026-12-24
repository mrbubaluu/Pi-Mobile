package dev.pimobile

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.sin

@Composable
internal fun CallAvatarEditor(library: CallAvatarLibrary, inCall: Boolean, close: () -> Unit) {
    var choice by rememberSaveable { mutableStateOf(library.selected.id) }
    val avatar = library.avatar(choice)
    var importing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<PreparedAvatarGif?>(null) }
    var managing by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { draft?.discard() } }
    var error by rememberSaveable { mutableStateOf("") }
    var remove by remember { mutableStateOf<CallAvatar?>(null) }
    val scope = rememberCoroutineScope()
    val grid = rememberLazyGridState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !importing) {
            importing = true
            error = ""
            scope.launch {
                try {
                    draft = library.prepareGif(uri)
                } catch (e: CancellationException) { throw e }
                catch (e: AvatarImportException) { error = e.message.orEmpty() }
                catch (_: Exception) { error = "No se pudo importar el GIF." }
                finally { importing = false }
            }
        }
    }
    val prepared = draft
    val back = {
        when {
            prepared != null -> { prepared.discard(); draft = null; error = "" }
            managing -> { managing = false; error = "" }
            else -> close()
        }
    }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Bg).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 550.dp).fillMaxSize().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    val subpage = prepared != null || managing
                    BubbleButton(if (subpage) icons.ChevronLeft else icons.Close,
                        if (subpage) "Volver a la galería" else "Cerrar editor de avatar", click = back)
                    Text(when {
                        prepared != null -> "Recorte circular"
                        managing -> "Administrar avatares"
                        else -> "Avatar de llamada"
                    }, Modifier.weight(1f).padding(horizontal = 8.dp), color = Ink,
                        fontSize = 20.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    if (subpage) Spacer(Modifier.size(48.dp))
                    else FilledIconButton(enabled = !importing, onClick = { library.select(avatar.id); close() },
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Mint, contentColor = Bg)) {
                        Icon(icons.Check, "Aplicar avatar")
                    }
                }
                if (error.isNotEmpty()) Text(error, color = Red, fontSize = 14.sp,
                    modifier = Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite })
                if (prepared != null) CallAvatarCropEditor(prepared, Modifier.weight(1f)) { crop ->
                    try {
                        choice = library.saveGif(prepared, crop).id
                        draft = null
                        error = ""
                        grid.requestScrollToItem(0)
                    } catch (e: AvatarImportException) { error = e.message.orEmpty() }
                }
                else if (managing) ManageAvatars(library.gifs, library.selected, Modifier.weight(1f)) { remove = it }
                else LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.weight(1f), state = grid,
                    contentPadding = PaddingValues(bottom = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        AvatarPreview(avatar, importing) { remove = avatar }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) { Text("Incluidos", color = Muted, fontWeight = FontWeight.Medium) }
                    items(CallAvatarPresets, key = { it.id }) { option ->
                        AvatarTile(option, option == avatar) { choice = option.id }
                    }
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(Modifier.padding(top = 8.dp)) {
                            Text("Personalizados", color = Ink, fontWeight = FontWeight.Medium)
                            Text(if (inCall) "El selector puede cerrar la llamada. Pi seguirá trabajando." else "Los GIF se guardan solo en este móvil.",
                                color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
                            TextButton(enabled = !importing && library.gifs.isNotEmpty(), onClick = {
                                error = ""
                                managing = true
                            }) {
                                Icon(icons.DeleteOutline, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Administrar avatares")
                            }
                        }
                    }
                    item(key = "import") {
                        AvatarTile(null, selected = false, importing = importing) {
                            error = ""
                            if (library.gifs.size >= MaxAvatarGifs) error = "Elimina un GIF para añadir otro (máximo $MaxAvatarGifs)."
                            else try { picker.launch(arrayOf("image/gif")) }
                            catch (_: ActivityNotFoundException) { error = "No hay un selector de archivos disponible." }
                        }
                    }
                    items(library.gifs, key = { it.id }) { option ->
                        AvatarTile(option, option == avatar) { choice = option.id }
                    }
                }
            }
        }
    }
    remove?.let { entry ->
        AlertDialog(onDismissRequest = { remove = null }, containerColor = Surface,
            title = { Text("¿Eliminar este GIF?") },
            text = { Text("Se quitará «${entry.name}» de la galería. El archivo original no se borrará.") },
            dismissButton = { TextButton(onClick = { remove = null }) { Text("Cancelar") } },
            confirmButton = { TextButton(onClick = {
                if (library.delete(entry)) {
                    if (choice == entry.id) choice = library.selected.id
                    error = ""
                } else error = "No se pudo eliminar el GIF."
                remove = null
            }) { Text("Eliminar", color = Red) } })
    }
}

@Composable
private fun ManageAvatars(entries: List<CallAvatar>, active: CallAvatar, modifier: Modifier, delete: (CallAvatar) -> Unit) {
    if (entries.isEmpty()) {
        Text("No quedan GIF personalizados.", modifier.padding(top = 16.dp), color = Muted)
        return
    }
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(entries, key = { it.id }) { entry ->
            Row(Modifier.fillMaxWidth().background(Surface, RoundedCornerShape(16.dp)).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                CallAvatarArt(entry, Modifier.size(48.dp), animate = false)
                Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                    Text(entry.name, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (entry.id == active.id) Text("En uso", color = Muted, fontSize = 13.sp)
                }
                Action(icons.DeleteOutline, "Eliminar ${entry.name}", tint = Red) { delete(entry) }
            }
        }
    }
}

@Composable
private fun AvatarPreview(avatar: CallAvatar, importing: Boolean, delete: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
        .background(Brush.verticalGradient(listOf(Raised, Surface))).padding(bottom = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(154.dp), contentAlignment = Alignment.Center) {
            val phase by rememberAvatarPhase()
            CallAvatarArt(avatar, Modifier.size(136.dp).graphicsLayer {
                val scale = if (avatar == ChatOnlyAvatar) 1f else .96f + .04f * sin(phase)
                scaleX = scale
                scaleY = scale
            }, animate = true)
            if (avatar.gif != null) Box(Modifier.align(Alignment.TopEnd).padding(4.dp)) {
                Action(icons.DeleteOutline, "Eliminar GIF", enabled = !importing, click = delete)
            }
        }
        Text(avatar.name, color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 19.sp,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp))
        Text(if (avatar == ChatOnlyAvatar) "Sin avatar ni sombreado" else "Vista previa",
            color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun AvatarTile(avatar: CallAvatar?, selected: Boolean, importing: Boolean = false, choose: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val input = if (avatar == null) Modifier.clickable(enabled = !importing, role = Role.Button, onClick = choose)
        else Modifier.selectable(selected, role = Role.RadioButton, onClick = choose)
    Column(Modifier.fillMaxWidth().clip(shape).background(if (selected) DarkMint else Surface)
        .border(1.dp, if (selected) Mint else Edge, shape).then(input).padding(horizontal = 5.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(60.dp), contentAlignment = Alignment.Center) {
            when {
                avatar != null -> CallAvatarArt(avatar, Modifier.matchParentSize(), animate = false)
                importing -> CircularProgressIndicator(Modifier.size(24.dp), color = Mint, strokeWidth = 2.dp)
                else -> Icon(icons.Add, null, tint = Mint, modifier = Modifier.size(31.dp))
            }
        }
        Text(avatar?.name ?: if (importing) "Importando…" else "Importar GIF", color = if (selected || avatar == null) Mint else Ink,
            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
