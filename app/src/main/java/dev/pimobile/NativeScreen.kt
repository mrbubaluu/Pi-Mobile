package dev.pimobile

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.delay

private val controls = listOf("Esc" to "\u001b","Tab" to "\t","↑" to "\u001b[A","↓" to "\u001b[B",
    "←" to "\u001b[D","→" to "\u001b[C","Ctrl+C" to "\u0003","⌫" to "\u007f","⇧Tab" to "\u001b[Z",
    "Ctrl+D" to "\u0004","Ctrl+P" to "\u0010","Ctrl+O" to "\u000f","Ctrl+T" to "\u0014",
    "Ctrl+G" to "\u0007","Ctrl+L" to "\u000c","Ctrl+X" to "\u0018","Ctrl+Z" to "\u001a",
    "Ctrl+A" to "\u0001","Ctrl+E" to "\u0005","Ctrl+R" to "\u0012","Ctrl+U" to "\u0015",
    "Inicio" to "\u001b[H","Fin" to "\u001b[F","Re Pág" to "\u001b[5~","Av Pág" to "\u001b[6~")

@Composable
fun NativeScreen(vm:Chat) {
    val shell=vm.state.str("terminalKind")=="shell"
    var confirm by remember { mutableStateOf(false) }
    var line by remember { mutableStateOf(vm.nativeDraft.also {vm.nativeDraft=""}) }
    var direct by remember { mutableStateOf(line.isEmpty()) }
    var terminal by remember { mutableStateOf<TerminalView?>(null) }
    var font by rememberSaveable { mutableIntStateOf(12) }
    val pixels=with(LocalDensity.current){font.sp.toPx()}
    var dimensions by remember { mutableStateOf(50 to 24) }
    var retry by remember { mutableIntStateOf(0) }
    var timeout by remember { mutableStateOf(false) }
    val frame=vm.terminalFrame
    var received by remember(vm.terminalConnection) { mutableStateOf(false) }
    val hasOutput=received || frame?.let(::terminalText)?.isNotBlank()==true
    LaunchedEffect(hasOutput) { if(hasOutput) received=true }
    val enabled=vm.ready && !vm.starting && frame!=null && (hasOutput || timeout)
    var selection by remember { mutableStateOf<CopySource?>(null) }
    val keyboard=LocalSoftwareKeyboardController.current
    val write:(String)->Unit = {data->
        if(enabled && vm.ready && !vm.starting) {
            val cursor=frame?.optBoolean("applicationCursor")==true && data.length==3 &&
                data.startsWith("\u001b[") && data.last() in "ABCDHF"
            vm.send("terminal_write","data" to if(cursor) "\u001bO"+data.last() else data)
        }
    }
    val enter = {
        if(enabled) {
            if(direct) write("\r") else {
                write(line.filter { it >= ' ' && it != '\u007f' }+"\r")
                line=""
            }
        }
    }
    // Send attach even before the first layout pass. A fresh snapshot means the
    // socket changed and the server must bind this view to the PTY again.
    LaunchedEffect(vm.ready,vm.terminalConnection,retry) {
        timeout=false
        if(vm.ready) {
            vm.send("terminal_attach","frames" to true,"cols" to dimensions.first,"rows" to dimensions.second)
            delay(7000)
            timeout=vm.terminalFrame?.let(::terminalText).isNullOrBlank()
        }
    }
    LaunchedEffect(dimensions,vm.ready) {
        delay(100)
        if(vm.ready && !vm.starting) vm.send("terminal_size","cols" to dimensions.first,"rows" to dimensions.second)
    }
    BackHandler { confirm=true }
    var compact by remember { mutableStateOf(false) }
    val compactHeight=with(LocalDensity.current){250.dp.toPx()}
    Column(Modifier.fillMaxSize().onSizeChanged {compact=it.height<compactHeight}
        .padding(horizontal=10.dp).padding(bottom=if(compact) 2.dp else 8.dp)) {
        if(!compact || !enabled) Row(Modifier.fillMaxWidth().height(64.dp),verticalAlignment=Alignment.CenterVertically) {
            Row(Modifier.width(96.dp).bubble()) {
                Action(icons.ChevronLeft,"Volver al chat"){confirm=true}
                Action(icons.ContentCopy,"Seleccionar y copiar",enabled=frame!=null) {
                    keyboard?.hide()
                    selection=terminalSource(frame!!)
                }
            }
            Column(Modifier.weight(1f),horizontalAlignment=Alignment.CenterHorizontally) {
                Text(if(shell) "Bash" else "Pi · TUI",fontWeight=FontWeight.SemiBold,fontSize=17.sp,color=Ink)
                Text(vm.project,color=Muted,fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            Row(Modifier.width(96.dp),horizontalArrangement=Arrangement.End) {
                Row(Modifier.bubble()) {
                    Action(icons.Remove,"Reducir letra",enabled=font>8){font--}
                    Action(icons.Add,"Ampliar letra",enabled=font<20){font++}
                }
            }
        }
        if(vm.notice.isNotBlank()) Text(vm.notice,Modifier.clickable {vm.notice=""}.padding(6.dp),color=Red)
        if(vm.starting) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(Modifier.weight(1f).fillMaxWidth().padding(vertical=5.dp)) {
            AndroidView(modifier=Modifier.fillMaxSize(),factory={ctx->
                TerminalView(ctx).apply {
                    terminal=this
                    measured={dimensions=it}
                    scroll={if(vm.ready && !vm.starting) vm.send("terminal_scroll","delta" to it)}
                    focusInput={direct=true}
                    selectText={keyboard?.hide();selection=it}
                }
            }, update={view->
                view.write=write
                view.display(frame,pixels)
            },onRelease={ terminal=null })
            if(!vm.ready || frame==null || !hasOutput) {
                Column(Modifier.align(Alignment.Center).bubble().padding(horizontal=22.dp,vertical=12.dp),
                    horizontalAlignment=Alignment.CenterHorizontally) {
                    Text(when {
                        !vm.ready -> vm.connection
                        timeout -> "Sin salida de la terminal"
                        shell -> "Abriendo Bash…"
                        else -> "Abriendo Pi…"
                    },color=Muted,fontSize=14.sp)
                    if(!vm.ready || timeout) TextButton(onClick={
                        vm.notice=""
                        if(!vm.ready) vm.connect() else retry++
                    }){Text("Reconectar")}
                    if(!vm.ready) TextButton(onClick={vm.pickServer=true}){Text("Servidores")}
                }
            }
            if(frame!=null && frame.optInt("offset")>0) {
                Box(Modifier.align(Alignment.BottomEnd)){
                    BubbleButton(icons.ArrowDownward,"Última línea"){vm.send("terminal_scroll","delta" to -300)}
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            if(compact && direct) {
                BubbleButton(icons.ChevronLeft,"Volver al chat"){confirm=true}
                BubbleButton(icons.KeyboardReturn,"Intro",enabled){enter()}
            }
            controls.forEach { (text,seq)->
                Box(Modifier.bubble().clickable(enabled=enabled){write(seq)}.height(42.dp).widthIn(min=44.dp)
                    .padding(horizontal=12.dp),contentAlignment=Alignment.Center) {
                    Text(text,color=if(enabled) Ink else Muted,fontSize=if(text.length==1) 18.sp else 13.sp,fontWeight=FontWeight.Medium)
                }
            }
        }
        if(!compact || !direct) Spacer(Modifier.height(9.dp))
        if(!compact || !direct) Row(Modifier.bubble().fillMaxWidth().padding(4.dp),verticalAlignment=Alignment.CenterVertically) {
            if(direct) {
                Action(icons.EditNote,"Preparar línea") { keyboard?.hide(); terminal?.clearFocus(); direct=false }
                Row(Modifier.weight(1f).clickable(enabled=enabled){terminal?.keyboard()}.height(48.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.Center) {
                    Icon(icons.Keyboard,"Teclado de la terminal",tint=Mint)
                    Spacer(Modifier.width(10.dp))
                    Text("Teclado directo",color=Ink,fontSize=14.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
                }
            } else {
                Action(icons.Keyboard,"Teclado de la terminal") {direct=true;terminal?.keyboard()}
                BasicTextField(line,{line=it.take(10000)},Modifier.weight(1f),singleLine=true,
                    textStyle=TextStyle(color=Ink,fontFamily=FontFamily.Monospace,fontSize=15.sp),
                    cursorBrush=SolidColor(Mint),
                    keyboardOptions=KeyboardOptions(imeAction=ImeAction.Send,autoCorrectEnabled=false,keyboardType=KeyboardType.Ascii),
                    keyboardActions=KeyboardActions(onSend={enter()}),
                    decorationBox={field -> if(line.isEmpty()) Text(if(shell) "Escribir un comando" else "Escribir en Pi",color=Muted);field()})
            }
            FilledIconButton(onClick=enter,enabled=enabled){Icon(icons.KeyboardReturn,"Intro")}
        }
    }
    selection?.let {CopySelection(it){selection=null}}
    if(confirm) AlertDialog(
        onDismissRequest={confirm=false},title={Text("¿Volver al chat?")},containerColor=Surface,
        text={Text(if(shell) "Se cerrará Bash. Los comandos que sigan ejecutándose podrían interrumpirse."
            else "Se cerrará esta terminal y se volverá a abrir la sesión de origen. Si Pi sigue trabajando, el turno se interrumpirá.")},
        confirmButton={Button(enabled=!vm.starting,onClick={
            if(vm.ready) {
                vm.starting=true
                vm.send("terminal_close")
            } else vm.connect()
            confirm=false
        }){Text(if(vm.ready) "Volver al chat" else "Reconectar")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("Continuar")}}
    )
}
