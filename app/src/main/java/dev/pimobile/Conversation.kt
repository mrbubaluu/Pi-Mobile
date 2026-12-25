package dev.pimobile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun Conversation(vm:Chat) {
    val pages=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val context = LocalContext.current
    val avatars = remember(context.applicationContext) { CallAvatarLibrary(context.applicationContext) }
    var editAvatar by rememberSaveable { mutableStateOf(false) }
    if (vm.dialog in listOf("provider","preference","oauth")) { ManageDialog(vm); return }
    if (vm.state.optBoolean("native")) { NativeScreen(vm); return }
    if (vm.sheet.isNotEmpty()) {
        key(vm.sheet) {
            MenuEntrance {
                pages.SaveableStateProvider(vm.sheet) { Panel(vm) { editAvatar = true } }
            }
        }
        if (editAvatar && vm.sheet == "theme") CallAvatarEditor(avatars, inCall = false) { editAvatar = false }
        vm.questions.firstOrNull()?.let { q -> key(q.str("id")) { Extension(vm,q) } }
        return
    }
    var confirmCall by remember { mutableStateOf(false) }
    var callSession by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    val mic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (!allowed) vm.notice = "Activa el permiso del micrófono para grabar"
        else if (callSession.isEmpty()) vm.record()
        else if (vm.current == callSession) vm.startCall()
        callSession = ""
    }
    if (confirmCall) CallConfirmation(vm, dismiss={confirmCall=false}) {
        confirmCall = false
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED) vm.startCall()
        else {
            callSession = vm.current
            mic.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    val call = vm.call
    var askedVoiceNotifications by rememberSaveable { mutableStateOf(false) }
    val voiceNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(call, vm.recording) {
        if ((call != null || vm.recording) && !askedVoiceNotifications &&
            android.os.Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askedVoiceNotifications = true
            voiceNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val focus = LocalFocusManager.current
    LaunchedEffect(vm.sheet,vm.dialog) {
        if (vm.sheet.isNotEmpty() || vm.dialog.isNotEmpty()) focus.clearFocus()
    }
    Box(Modifier.fillMaxSize()) {
        val density=LocalDensity.current
        var headerHeight by remember { mutableStateOf(74.dp) }
        var footerHeight by remember { mutableStateOf(116.dp) }
        if (vm.rows.isNotEmpty()) {
            Messages(vm,headerHeight,footerHeight)
            // Paint over the list, below the controls. The fade has no touch target.
            Spacer(Modifier.fillMaxWidth().height(headerHeight+32.dp).background(Brush.verticalGradient(
                0f to Bg, .28f to Bg.copy(.88f), .55f to Bg.copy(.68f),
                .77f to Bg.copy(.30f), 1f to Bg.copy(0f)
            )))
            Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(footerHeight+18.dp)
                .background(Brush.verticalGradient(0f to Bg.copy(0f), .55f to Bg.copy(.15f), 1f to Bg.copy(.65f))))
        } else Box(Modifier.fillMaxSize().padding(top=headerHeight,bottom=footerHeight)) {
            if (call != null) Box(Modifier.align(Alignment.Center)) { Brand(76) }
            else if (vm.ready && !vm.busy) Welcome(vm)
            else CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp),strokeWidth=2.dp)
        }
        if (call != null && !editAvatar) CallAvatarLayer(vm, call, avatars.selected, headerHeight, footerHeight, Modifier.matchParentSize())
        Column(Modifier.fillMaxWidth().onSizeChanged {headerHeight=with(density){it.height.toDp()}}
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))) {
            if (call == null) Header(vm) else CallHeader(vm) { editAvatar = true }
            if(vm.starting) LinearProgressIndicator(Modifier.fillMaxWidth(),color=Ink,trackColor=Surface)
            if (!vm.ready) {
                Row(Modifier.fillMaxWidth().background(Raised).clickable { vm.connect() }.padding(9.dp),
                    horizontalArrangement=Arrangement.Center, verticalAlignment=Alignment.CenterVertically) {
                    Text(vm.connection,color=Muted,fontSize=13.sp)
                    Spacer(Modifier.width(10.dp))
                    Icon(icons.Refresh,"Reconectar",tint=Mint,modifier=Modifier.size(17.dp))
                }
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            .onSizeChanged {footerHeight=with(density){it.height.toDp()}}) {
            val state = vm.state
            val status = when {
                state.optBoolean("terminalLocked") -> "Otro móvil está usando esta terminal"
                state.optBoolean("compacting") -> "Compactando contexto"
                state.optBoolean("bash") -> "Ejecutando en el servidor"
                state.str("retry").isNotBlank() -> state.str("retry")
                vm.busy -> "Pi está trabajando"
                else -> ""
            }
            AnimatedVisibility(visible=status.isNotBlank(),
                enter=fadeIn(tween(160)) + expandVertically(tween(200, easing=FastOutSlowInEasing)),
                exit=fadeOut(tween(120)) + shrinkVertically(tween(160))) {
                Row(Modifier.padding(start=12.dp,end=12.dp,bottom=6.dp).fillMaxWidth()
                        .background(Surface.copy(.96f),CircleShape).padding(horizontal=14.dp,vertical=5.dp), verticalAlignment=Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth=2.dp)
                    Spacer(Modifier.width(11.dp))
                    Text(status, color=Muted,fontSize=14.sp,modifier=Modifier.weight(1f))
                    if (state.optBoolean("streaming")) {
                        val label = if (vm.mode=="steer") "Redirigir" else "En cola"
                        Text(label + if (call==null) " ▾" else " ⇄",color=Mint,fontSize=13.sp,
                            modifier=Modifier.clickable(enabled=status.isNotBlank()) {
                                if (call==null) vm.show("queue")
                                else vm.mode = if (vm.mode=="steer") "followUp" else "steer"
                            }.padding(6.dp))
                    }
                }
            }
            (state.strings("widgets") + state.strings("queued")).takeLast(3).forEach {
                Text(it,color=Lavender,fontSize=13.sp,maxLines=2,overflow=TextOverflow.Ellipsis,
                    modifier=Modifier.padding(horizontal=14.dp,vertical=3.dp).background(Surface,RoundedCornerShape(14.dp))
                            .clickable(enabled=call==null) {vm.show("queue")}.padding(horizontal=10.dp,vertical=4.dp))
            }
            if (vm.notice.isNotBlank()) LaunchedEffect(vm.notice) { delay(8500); vm.notice = "" }
            AnimatedVisibility(visible=vm.notice.isNotBlank(),
                enter=fadeIn(tween(160)) + expandVertically(tween(200, easing=FastOutSlowInEasing)),
                exit=fadeOut(tween(120)) + shrinkVertically(tween(160))) {
                Row(Modifier.padding(horizontal=12.dp,vertical=5.dp).fillMaxWidth().background(Raised,RoundedCornerShape(15.dp)),
                    verticalAlignment=Alignment.CenterVertically) {
                    Text(vm.notice, Modifier.weight(1f).padding(12.dp),fontSize=14.sp,color=Ink,maxLines=5)
                    Action(icons.Close,"Cerrar aviso") {vm.notice=""}
                }
            }
            if (call != null) {
                CallPresence(vm, call)
                CallControls(vm, call)
            } else Composer(vm, phone={confirmCall=true}) {
                if(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED) vm.record()
                else mic.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }
    if (editAvatar) CallAvatarEditor(avatars, inCall = call != null) { editAvatar = false }
    if (vm.dialog.isNotBlank()) Dialogs(vm)
    vm.questions.firstOrNull()?.let { q -> key(q.str("id")) { Extension(vm,q) } }
}

@Composable
private fun Header(vm:Chat) {
    val enabled=vm.ready && !vm.starting
    val shade=Bg
    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp,vertical=10.dp).heightIn(min=54.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Row(Modifier.bubble()) {
            Action(icons.Menu,"Conversaciones") {if(enabled) vm.show("chats") else vm.pickServer=true}
            Action(icons.PostAdd,"Nuevo chat",enabled=enabled) {vm.open(vm.project)}
        }
        Column(Modifier.weight(1f).padding(horizontal=6.dp)
            // Draw outside the ripple clip so the shadow can fade past the top and bottom of the title.
            .drawWithCache {
                val origin = Offset(size.width / 2f, size.height / 2f)
                val radius = origin.x.coerceAtLeast(1f)
                val shadow = Brush.radialGradient(
                    0f to shade, .38f to shade.copy(alpha=.94f), .68f to shade.copy(alpha=.50f),
                    1f to shade.copy(alpha=0f), center=origin, radius=radius
                )
                onDrawBehind {
                    scale(scaleX=1f, scaleY=size.height * .95f / radius, pivot=origin) {
                        drawCircle(shadow, radius=radius, center=origin)
                    }
                }
            }.clip(CircleShape)
            .clickable(enabled=enabled){vm.show("models")}.padding(vertical=5.dp,horizontal=6.dp),
            horizontalAlignment=Alignment.CenterHorizontally) {
            Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
                Box(Modifier.size(18.dp),contentAlignment=Alignment.Center) {
                    Box(Modifier.size(7.dp).background(if (vm.ready) Mint else Muted,CircleShape))
                }
                Text(vm.state.str("extensionTitle").ifBlank {vm.state.str("name").ifBlank {"Pi"}},
                    fontSize=17.sp,lineHeight=22.sp,fontWeight=FontWeight.SemiBold,color=Ink,
                    maxLines=1,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f,fill=false))
                Icon(icons.ExpandMore,"Cambiar modelo",tint=Muted,modifier=Modifier.size(18.dp))
            }
            Text(vm.model,color=Muted,fontSize=12.sp,lineHeight=17.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        Row(Modifier.bubble()) {
            Action(icons.Terminal,"Terminal",enabled=enabled) {vm.show("native")}
            Action(icons.Tune,"Opciones de Pi",enabled=enabled) {vm.show("settings")}
        }
    }
}

@Composable
private fun Welcome(vm:Chat) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=24.dp),
        horizontalAlignment=Alignment.CenterHorizontally) {
        Spacer(Modifier.weight(1.1f))
        Brand(62)
        Spacer(Modifier.height(8.dp))
        Text("¿Qué hacemos hoy?",color=Ink,letterSpacing=(-.8).sp,fontSize=28.sp,fontWeight=FontWeight.SemiBold,
            textAlign=TextAlign.Center,lineHeight=34.sp)
        Spacer(Modifier.height(14.dp))
        Row(Modifier.bubble().clickable{vm.show("projects")}.padding(horizontal=14.dp,vertical=9.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Icon(icons.FolderOpen,null,tint=Mint,modifier=Modifier.size(18.dp))
            Text(vm.project,color=Ink,fontSize=14.sp,modifier=Modifier.padding(horizontal=9.dp))
            Icon(icons.ExpandMore,"Cambiar proyecto",tint=Muted,modifier=Modifier.size(17.dp))
        }
        Spacer(Modifier.weight(1.6f))
        val options = listOf(
            Triple(icons.AccountTree,"Explorar el proyecto","Explícame la estructura de este proyecto y por dónde empezar. No modifiques archivos."),
            Triple(icons.Difference,"Revisar cambios","Revisa los cambios de Git y señala posibles problemas. No modifiques archivos."),
            Triple(icons.Terminal,"Ver comandos de Pi","")
        )
        Column(Modifier.widthIn(max=450.dp).fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(9.dp)) {
            options.forEach { (icon,label,prompt) ->
                Row(Modifier.fillMaxWidth().bubble()
                    .clickable {if(prompt.isBlank()) vm.show("commands") else vm.draft=prompt}
                    .padding(horizontal=17.dp,vertical=15.dp),verticalAlignment=Alignment.CenterVertically) {
                    Icon(icon,null,tint=Ink,modifier=Modifier.size(21.dp))
                    Text(label,color=Ink,fontSize=15.sp,modifier=Modifier.weight(1f).padding(horizontal=14.dp))
                    Icon(icons.NorthEast,null,tint=Muted,modifier=Modifier.size(17.dp))
                }
            }
        }
        Spacer(Modifier.height(22.dp))
    }
}

@Composable
fun Composer(vm:Chat, phone:()->Unit, record:()->Unit) {
    val focus = LocalFocusManager.current
    val context = LocalContext.current
    val canSend = vm.ready && vm.canChangeServer && !vm.state.optBoolean("bash") && !vm.state.optBoolean("terminalLocked")
    val hasMessage = vm.draft.isNotBlank() || vm.attachments.isNotEmpty() || vm.files.isNotEmpty()
    var pickerSession by rememberSaveable(vm.server.id) { mutableStateOf("") }
    var fileSession by rememberSaveable(vm.server.id) { mutableStateOf("") }
    var cameraSession by rememberSaveable(vm.server.id) { mutableStateOf("") }
    var cameraFile by rememberSaveable(vm.server.id) { mutableStateOf("") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MaxChatImages)) { uris ->
        vm.attachImages(pickerSession,uris)
        pickerSession = ""
    }
    val documents = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.attachFiles(fileSession,uris)
        fileSession = ""
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        ChatCamera.find(context,cameraFile)?.let { file ->
            if (taken) vm.attachImages(cameraSession,listOf(ChatCamera.uri(context,file)),temporary=file)
            else file.delete()
        }
        cameraFile = ""
        cameraSession = ""
    }
    val imageLabel = if (vm.modelAcceptsImages) "Adjuntar imágenes" else "El modelo activo no admite imágenes"
    val canAttach = canSend && vm.modelAcceptsImages && vm.attachments.size < MaxChatImages
    val pickImages:()->Unit = {
        focus.clearFocus()
        pickerSession = vm.current
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val takePhoto:()->Unit = {
        focus.clearFocus()
        runCatching {
            val file = ChatCamera.create(context)
            cameraSession = vm.current
            cameraFile = file.name
            camera.launch(ChatCamera.uri(context,file))
        }.onFailure {
            ChatCamera.find(context,cameraFile)?.delete()
            cameraFile = ""
            cameraSession = ""
            vm.notice = "No se pudo abrir la cámara"
        }
    }
    val imageInMenu = vm.draft.isNotEmpty() && vm.chatImagesAvailable && !vm.transcribing && !vm.recording
    val fileInMenu = vm.chatFilesAvailable && !vm.transcribing && !vm.recording
    var actionsOpen by remember(vm.current, imageInMenu, fileInMenu, vm.ready) { mutableStateOf(false) }
    var imageMenuOpen by remember(vm.current, vm.draft.isEmpty(), vm.ready) { mutableStateOf(false) }
    val imageOptions: @Composable ColumnScope.(() -> Unit) -> Unit = { dismiss ->
        DropdownMenuItem(text={Text(imageLabel)},leadingIcon={Icon(icons.Image,null)},
            enabled=canAttach,onClick={dismiss();pickImages()})
        DropdownMenuItem(text={Text("Hacer foto")},leadingIcon={Icon(icons.PhotoCamera,null)},
            enabled=canAttach,onClick={dismiss();takePhoto()})
    }
    val mint = Mint
    Column(Modifier.padding(horizontal=12.dp).padding(bottom=12.dp).fillMaxWidth()
        .animateContentSize(tween(200, easing=FastOutSlowInEasing))
        .background(Surface,RoundedCornerShape(32.dp)).border(1.dp,Edge,RoundedCornerShape(32.dp)).padding(6.dp)) {
        if ((vm.recording || vm.transcribing) && vm.voicePreview.isNotBlank()) {
            Text(vm.voicePreview.takeLast(170), color=Muted, fontSize=15.sp, maxLines=4,
                modifier=Modifier.padding(horizontal=14.dp, vertical=6.dp))
        }
        if (vm.recording) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Action(icons.DeleteOutline,"Descartar",Red) {vm.stopRecording(false)}
                Text("%d:%02d".format(vm.seconds/60,vm.seconds%60),color=Ink,fontSize=14.sp)
                Canvas(Modifier.weight(1f).height(42.dp).padding(horizontal=12.dp)) {
                    val w = size.width/32
                    repeat(32) {
                        val h = (vm.levels.getOrNull(it) ?: 0f) * size.height * .44f + 2.dp.toPx()
                        drawLine(mint,Offset(w*it,center.y-h),Offset(w*it,center.y+h),w*.58f,StrokeCap.Round)
                    }
                }
                FilledIconButton(onClick={vm.stopRecording(true)}) {Icon(icons.Check,"Transcribir")}
            }
        } else {
            if (vm.transcribing) {
                Row(Modifier.padding(15.dp),verticalAlignment=Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp)
                    Text(if(vm.precise) "Whisper Turbo · Transcribiendo…" else "Finalizando dictado…",color=Ink,modifier=Modifier.padding(start=10.dp))
                }
            } else {
                if (vm.attachments.isNotEmpty()) {
                    Row(Modifier.padding(horizontal=10.dp,vertical=5.dp), horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                        vm.attachments.forEach { attachment -> key(attachment) {
                            Box(Modifier.size(68.dp).clip(RoundedCornerShape(12.dp))) {
                                Image(remember(attachment) { attachment.thumbnail.asImageBitmap() },"Imagen adjunta",
                                    Modifier.matchParentSize(),contentScale=ContentScale.Crop)
                                Box(Modifier.align(Alignment.TopEnd).background(Surface.copy(.88f),CircleShape)) {
                                    Action(icons.Close,"Quitar imagen",enabled=!vm.sending && !vm.preparingImages) { vm.removeImage(attachment) }
                                }
                            }
                        } }
                    }
                }
                vm.files.forEach { file -> key(file.id) {
                    Row(Modifier.padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                        Icon(icons.AttachFile,null,tint=Mint,modifier=Modifier.size(18.dp))
                        Text(file.name,Modifier.weight(1f).padding(start=8.dp),color=Ink,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Action(icons.Close,"Quitar archivo ${file.name}",enabled=!vm.sending && !vm.uploadingFiles) { vm.removeFile(file) }
                    }
                } }
                if (vm.uploadingFiles) {
                    Row(Modifier.padding(horizontal=14.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp)
                        Text("Subiendo archivos…",Modifier.padding(start=10.dp),color=Muted)
                    }
                }
                Row(verticalAlignment=Alignment.CenterVertically) {
                    BasicTextField(
                        value=vm.draft, onValueChange={if(it.length<=50000) vm.draft=it},
                        modifier=Modifier.weight(1f).padding(horizontal=14.dp,vertical=10.dp),
                        readOnly=vm.sending, maxLines=6, cursorBrush=SolidColor(Mint),
                        textStyle=TextStyle(color=Ink,fontSize=17.sp,lineHeight=23.sp),
                        decorationBox={field ->
                            if (vm.draft.isEmpty()) Text(if(vm.busy) "Añade una indicación…" else "Mensaje para Pi",color=Muted,fontSize=17.sp)
                            field()
                        }
                    )
                    if (vm.preparingImages) {
                        CircularProgressIndicator(Modifier.padding(horizontal=13.dp).size(19.dp),strokeWidth=2.dp)
                    } else if (vm.draft.isEmpty() && vm.chatImagesAvailable) {
                        Box {
                            Action(icons.Image,imageLabel,enabled=canAttach) { imageMenuOpen=true }
                            DropdownMenu(expanded=imageMenuOpen,onDismissRequest={imageMenuOpen=false}) {
                                imageOptions { imageMenuOpen=false }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Box {
                    Box(Modifier.padding(4.dp).size(40.dp).clip(CircleShape).background(Raised)) {
                        Action(icons.Add,"Acciones",enabled=vm.ready) {
                            if (imageInMenu || fileInMenu) actionsOpen=true else vm.show("commands")
                        }
                    }
                    if (imageInMenu || fileInMenu) DropdownMenu(expanded=actionsOpen,onDismissRequest={actionsOpen=false}) {
                        if (imageInMenu) imageOptions { actionsOpen=false }
                        if (fileInMenu) DropdownMenuItem(text={Text("Adjuntar archivos")},leadingIcon={Icon(icons.AttachFile,null)},
                            enabled=canSend && vm.files.size < MaxChatFiles,onClick={
                                actionsOpen=false
                                focus.clearFocus()
                                fileSession=vm.current
                                documents.launch(arrayOf("*/*"))
                            })
                        DropdownMenuItem(text={Text("Acciones y comandos")},leadingIcon={Icon(icons.Terminal,null)},
                            onClick={actionsOpen=false;vm.show("commands")})
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal=6.dp)) {
                    Text(vm.server.name+" · "+vm.project, color=Muted,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis,
                        modifier=Modifier.fillMaxWidth().clip(CircleShape).clickable(enabled=vm.ready) {vm.show("projects")}.padding(vertical=2.dp))
                    if(vm.stats.has("tokens")) SessionMeter(vm)
                }
                if(vm.voiceAvailable) {
                    Action(icons.MicNone,"Grabar audio",enabled=canSend){focus.clearFocus();record()}
                    if (vm.callAgentAvailable && vm.showCallButton) {
                        Action(icons.Call,"Llamar a Pi",Mint,canSend) { focus.clearFocus(); phone() }
                    }
                }
                if (vm.busy && !vm.state.optBoolean("terminalLocked")) {
                    FilledIconButton(onClick={
                        vm.send(when {
                            vm.state.optBoolean("bash") -> "abort_bash"
                            vm.state.str("retry").isNotBlank() -> "abort_retry"
                            else -> "abort"
                        })
                    },enabled=vm.ready, colors=IconButtonDefaults.filledIconButtonColors(containerColor=Ink,contentColor=Bg)) {
                        Icon(icons.Stop,"Interrumpir")
                    }
                }
                if (!vm.busy || hasMessage) {
                    FilledIconButton(onClick={focus.clearFocus(); vm.submit()},enabled=canSend && hasMessage,
                        colors=IconButtonDefaults.filledIconButtonColors(disabledContainerColor=Raised,disabledContentColor=Muted)) {
                        Icon(icons.ArrowUpward,"Enviar")
                    }
                }
            }
        }
    }
}
