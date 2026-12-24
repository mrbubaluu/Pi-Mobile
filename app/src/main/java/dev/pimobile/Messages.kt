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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import android.widget.TextView
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.noties.markwon.Markwon
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import kotlinx.coroutines.launch

@Composable
fun Messages(vm:Chat,headerHeight:Dp,footerHeight:Dp) = key(vm.current) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val showDown by remember { derivedStateOf {list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 100} }
    val ctx = LocalContext.current
    val renderer = remember(ctx) {
        Markwon.builder(ctx).usePlugin(StrikethroughPlugin.create()).build()
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(),state=list,reverseLayout=true,
            contentPadding=PaddingValues(start=18.dp,end=18.dp,top=headerHeight+16.dp,bottom=footerHeight+14.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp, Alignment.Bottom)) {
            items(vm.rows.asReversed(),key={it.str("id")}) { row ->
                when(row.str("role")) {
                    "user" -> UserRow(row.str("text"))
                    "tool" -> ToolRow(row)
                    "assistant" -> AssistantRow(row, renderer,vm.state.optBoolean("hideThinking"))
                    else -> SelectionContainer { Text(row.str("text"),color=Muted,fontSize=14.sp) }
                }
            }
            if (vm.more) item {
                Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.Center) {
                    TextButton(onClick=vm::older,enabled=!vm.loadingOlder) {Text("Cargar anteriores")}
                }
            }
        }
        if (showDown) SmallFloatingActionButton(
            onClick={scope.launch {list.animateScrollToItem(0)}},
            shape=CircleShape,containerColor=Raised,contentColor=Ink,
            modifier=Modifier.align(Alignment.BottomCenter).padding(bottom=footerHeight+6.dp)
        ) {Icon(icons.ArrowDownward,"Último mensaje")}
    }
}

@Composable
fun UserRow(text:String) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
        Box(Modifier.fillMaxWidth(.87f).wrapContentWidth(Alignment.End)
            .background(Color(0xFF252525),RoundedCornerShape(22.dp,22.dp,5.dp,22.dp))
            .padding(horizontal=16.dp,vertical=12.dp)) {
            SelectionContainer {Text(text,color=Ink,fontSize=16.sp,lineHeight=23.sp)}
        }
    }
}

@Composable
fun CopyText(text:String) {
    val clipboard = LocalClipboardManager.current
    Icon(icons.ContentCopy,"Copiar",tint=Muted,modifier=Modifier.clip(CircleShape)
        .clickable {clipboard.setText(AnnotatedString(text))}.padding(7.dp).size(17.dp))
}

@Composable
fun AssistantRow(row:JSONObject,renderer:Markwon,hideThinking:Boolean) {
    val text = row.str("text")
    val thinking = if (hideThinking) "" else row.str("thinking")
    val streaming = row.optBoolean("running")
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Image(painterResource(R.drawable.icon),"Pi",Modifier.size(24.dp))
            Text("Pi",fontSize=15.sp,color=Ink,fontWeight=FontWeight.Bold,modifier=Modifier.padding(horizontal=9.dp))
            if (thinking.isNotBlank()) {
                Row(Modifier.clip(CircleShape).clickable { expanded = !expanded }.padding(5.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Text(if (streaming && text.isBlank()) "Pensando…" else "Razonamiento",color=Muted,fontSize=13.sp)
                    Icon(if(expanded) icons.ExpandLess else icons.ExpandMore,null,tint=Muted,modifier=Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.weight(1f))
            if (!streaming && text.isNotEmpty()) CopyText(text)
        }
        if (expanded) SelectionContainer { Text(thinking, color=Muted,fontSize=14.sp,lineHeight=20.sp,
            modifier=Modifier.padding(vertical=9.dp)) }
        if (text.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            if (streaming || row.optBoolean("failed")) {
                Text(text,color=if(row.optBoolean("failed")) Red else Ink,fontSize=16.sp,lineHeight=24.sp)
            } else {
                AndroidView(modifier=Modifier.fillMaxWidth(), factory={context ->
                    TextView(context).apply {
                        textSize=16.5f
                        setTextColor(Ink.toArgb())
                        setLinkTextColor(Mint.toArgb())
                        setLineSpacing(0f,1.18f)
                        setTextIsSelectable(true)
                    }
                }, update={ view ->
                    if (view.tag != text) {
                        renderer.setMarkdown(view,text)
                        view.tag=text
                    }
                })
            }
        }
    }
}

@Composable
fun ToolRow(row:JSONObject) {
    val running = row.optBoolean("running")
    val failed = row.optBoolean("failed")
    val title = row.str("title")
    val args = row.str("args")
    val output = row.str("text")
    val info = remember(args) { runCatching {JSONObject(args)}.getOrNull() }
    val subtitle = info?.let { it.str("command").ifBlank { it.str("path").ifBlank { it.str("pattern") } } } ?: args
    var expanded by remember {mutableStateOf(false)}
    val tone = when {failed->Red; running->Lavender; else->Mint}
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Surface)
        .border(1.dp,Edge,RoundedCornerShape(16.dp))) {
        Row(Modifier.fillMaxWidth().clickable { expanded=!expanded }.padding(13.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Icon(when (title) {
                "read" -> icons.Description
                "edit","write" -> icons.EditNote
                "find","grep","ls" -> icons.Search
                else -> icons.Terminal
            },null,tint=tone,modifier=Modifier.size(22.dp))
            Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
                Text(when (title) {
                    "read"->"Lectura"; "edit"->"Edición"; "write"->"Escritura"; "bash"->"Bash"
                    "grep","find"->"Búsqueda"; "ls"->"Directorio"; else->title
                },fontWeight=FontWeight.Medium,color=Ink,fontSize=15.sp)
                val hint = if (running && output.isNotBlank()) output.trim().lines().last() else subtitle
                if (hint.isNotBlank()) Text(hint,fontFamily=FontFamily.Monospace,fontSize=12.sp,color=Muted,
                    maxLines=1,overflow=TextOverflow.Ellipsis)
            }
            if (running) CircularProgressIndicator(Modifier.size(15.dp),color=tone,strokeWidth=2.dp)
            else Icon(if (failed) icons.ErrorOutline else icons.Check,if(failed) "Error" else "Completada",
                tint=tone,modifier=Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Icon(if(expanded) icons.ExpandLess else icons.ExpandMore,"Detalles",tint=Muted)
        }
        if (expanded) {
            HorizontalDivider(color=Edge)
            if (args.isNotBlank()) CodeBlock("Entrada",args,Muted)
            CodeBlock(if(failed) "Error" else "Salida",output.ifBlank { if(running) "Ejecutando…" else "Sin salida" },if(failed) Red else Ink)
        }
    }
}

@Composable
fun CodeBlock(label:String,text:String,color:Color) {
    Column(Modifier.padding(horizontal=14.dp,vertical=7.dp)) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(label,color=Muted,fontSize=13.sp,modifier=Modifier.weight(1f))
            CopyText(text)
        }
        SelectionContainer {
            Text(text,Modifier.fillMaxWidth().heightIn(max=300.dp).verticalScroll(rememberScrollState()).padding(bottom=6.dp),
                color=color,fontFamily=FontFamily.Monospace,fontSize=12.sp,lineHeight=18.sp)
        }
    }
}
