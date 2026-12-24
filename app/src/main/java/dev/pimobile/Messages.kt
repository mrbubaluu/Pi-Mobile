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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.TextUnit
import android.util.TypedValue
import org.json.JSONObject
import android.widget.TextView
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import io.noties.markwon.Markwon
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import kotlinx.coroutines.launch
import org.commonmark.node.BlockQuote
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.Code
import org.commonmark.node.Document
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import android.text.Spanned
import kotlinx.coroutines.delay

@Composable
fun Messages(vm:Chat,headerHeight:Dp,footerHeight:Dp) = key(vm.current) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val showDown = list.canScrollBackward
    val latestId = vm.rows.lastOrNull()?.str("id")
    DisposableEffect(latestId) {
        // In reverse layout, offset zero tracks the bottom as a reply grows.
        // When a row arrives, override key anchoring only if already at the bottom.
        if (latestId != null && !list.canScrollBackward) list.requestScrollToItem(0)
        onDispose { }
    }
    val ctx = LocalContext.current
    val renderer = remember(ctx) {
        Markwon.builder(ctx)
            .usePlugin(StrikethroughPlugin.create())
            .usePlugin(TablePlugin.create(ctx))
            .build()
    }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(),state=list,reverseLayout=true,
            contentPadding=PaddingValues(start=18.dp,end=18.dp,top=headerHeight+16.dp,bottom=footerHeight+14.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp, Alignment.Bottom)) {
            items(vm.rows.asReversed(),key={it.str("id")}) { row ->
                val images: @Composable () -> Unit = { PrivateChatImages(vm,row.strings("images")) }
                when(row.str("role")) {
                    "user" -> UserRow(row.str("text"), images)
                    "tool" -> ToolRow(row, images)
                    "assistant" -> AssistantRow(row, renderer,vm.state.optBoolean("hideThinking"),images)
                    else -> Column { SelectableProse(row.str("text"),Muted,14.sp,20.sp); images() }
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
fun UserRow(text:String, images:@Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
        Column(Modifier.fillMaxWidth(.87f).wrapContentWidth(Alignment.End)
            .background(Raised,RoundedCornerShape(22.dp,22.dp,5.dp,22.dp))
            .padding(horizontal=16.dp,vertical=12.dp)) {
            if (text.isNotBlank()) SelectableProse(text,Ink,16.sp,23.sp)
            images()
        }
    }
}

@Composable
fun CopyText(text:String) {
    val clipboard = LocalClipboardManager.current
    Icon(icons.ContentCopy,"Copiar",tint=Muted,modifier=Modifier.clip(CircleShape)
        .clickable {clipboard.setText(AnnotatedString(text))}.padding(7.dp).size(17.dp))
}

// Sample the latest patch without waiting for a pause in a continuous stream.
@Composable
private fun streamingMarkdown(text:String):String {
    val latest by rememberUpdatedState(text)
    var visible by remember { mutableStateOf(text) }
    LaunchedEffect(Unit) {
        snapshotFlow { latest }.collect {
            visible=it
            delay(150)
        }
    }
    return visible
}

@Composable
fun AssistantRow(row:JSONObject,renderer:Markwon,hideThinking:Boolean,images:@Composable () -> Unit = {}) {
    val text = row.str("text")
    val thinking = if (hideThinking) "" else row.str("thinking")
    val streaming = row.optBoolean("running")
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            PiMark(Modifier.size(24.dp), "Pi")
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
        if (expanded) SelectableProse(thinking,Muted,14.sp,20.sp,Modifier.padding(vertical=9.dp))
        if (text.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            if (row.optBoolean("failed")) {
                SelectableProse(text,Red,16.sp,24.sp)
            } else {
                val markdown=if(streaming) streamingMarkdown(text) else text
                val (parts,links)=remember(markdown,renderer,streaming){
                    val document=renderer.parse(markdown)
                    val links=if(streaming) emptyList() else imageLinks(document)
                    messageParts(renderer,document) to links
                }
                Column(verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    parts.forEach {part->
                        when(part) {
                            is MessagePart.Prose->{
                                FormattedText(renderer,part.content)
                                part.nested.forEachIndexed {index,block->
                                    Row(Modifier.fillMaxWidth().bubble().padding(horizontal=14.dp),
                                        verticalAlignment=Alignment.CenterVertically) {
                                        Text("Bloque "+(index+1)+" · "+block.label,color=Muted,fontSize=13.sp,modifier=Modifier.weight(1f))
                                        CopyBlockButton(block.text)
                                    }
                                }
                            }
                            is MessagePart.Snippet->SharedBlock(part.label,part.text,part.quote)
                        }
                    }
                    ExternalChatImages(links)
                }
            }
        }
        images()
    }
}

@Composable
fun ToolRow(row:JSONObject,images:@Composable () -> Unit = {}) {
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
        if ((row.optJSONArray("images")?.length() ?: 0) > 0) Column(Modifier.padding(horizontal=12.dp)) { images() }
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

internal sealed interface MessagePart {
    data class Prose(val content:Spanned,val nested:List<Snippet>):MessagePart
    data class Snippet(val label:String,val text:String,val quote:Spanned?=null):MessagePart
}

// Use the existing Markdown parser, including its handling of nested, indented,
// longer or tilde fences. Copy the literal, never the fence or its language tag.
internal fun messageParts(renderer:Markwon,text:String) = messageParts(renderer,renderer.parse(text))

private fun messageParts(renderer:Markwon,document:Node):List<MessagePart> {
    val result=mutableListOf<MessagePart>()
    var prose=Document()
    fun flush() {
        if(prose.firstChild!=null) {
            // Preserve list numbering when a list item contains a code block.
            val nested=mutableListOf<MessagePart.Snippet>()
            prose.accept(object:AbstractVisitor() {
                override fun visit(block:FencedCodeBlock) {
                    nested.add(MessagePart.Snippet(block.info.orEmpty().take(30).ifBlank {"Texto"},block.literal.removeSuffix("\n")))
                }
                override fun visit(block:IndentedCodeBlock) {
                    nested.add(MessagePart.Snippet("Código",block.literal.removeSuffix("\n")))
                }
            })
            result.add(MessagePart.Prose(linkedProse(renderer.render(prose)),nested))
            prose=Document()
        }
    }
    fun snippet(label:String,body:String) {
        flush()
        result.add(MessagePart.Snippet(label,body.removeSuffix("\n")))
    }
    var node:Node?=document.firstChild
    while(node!=null) {
        val next=node.next
        val only=node.firstChild?.takeIf {it.next==null}
        when {
            node is FencedCodeBlock->snippet(node.info.orEmpty().substringBefore(' ').take(30).ifBlank {"Texto"},node.literal)
            node is IndentedCodeBlock->snippet("Código",node.literal)
            node is BlockQuote->{
                val doc=Document()
                doc.appendChild(node)
                flush()
                val quote=linkedProse(renderer.render(doc))
                result.add(MessagePart.Snippet("Cita",quote.toString().removeSuffix("\n"),quote))
            }
            node is Paragraph && only is Code->snippet("Código",only.literal)
            else->prose.appendChild(node)
        }
        node=next
    }
    flush()
    return result
}

@Composable
private fun FormattedText(renderer:Markwon,content:Spanned) {
    LinkedTextView(content,Ink,16.5.sp,Modifier.fillMaxWidth(),renderer=renderer)
}

@Composable
private fun SelectableProse(text:String,color:Color,size:TextUnit,lineHeight:TextUnit,modifier:Modifier=Modifier) {
    val linked=remember(text){linkedPlainText(text)}
    if(linked==null) SelectionContainer { Text(text,modifier,color=color,fontSize=size,lineHeight=lineHeight) }
    else LinkedTextView(linked,color,size,modifier,lineHeight)
}

@Composable
private fun LinkedTextView(content:Spanned,color:Color,size:TextUnit,modifier:Modifier,
    lineHeight:TextUnit?=null,renderer:Markwon?=null,monospace:Boolean=false) {
    val linkColor = Mint.toArgb()
    AndroidView(modifier=modifier,factory={context->
        TextView(context).apply {
            includeFontPadding=false
            setTextIsSelectable(true)
            movementMethod=ChatLinkMovement(context)
        }
    },update={view->
        view.textSize=size.value
        view.setTextColor(color.toArgb())
        view.setLinkTextColor(linkColor)
        if(monospace) view.typeface=android.graphics.Typeface.MONOSPACE
        if(lineHeight==null) view.setLineSpacing(0f,1.18f)
        else {
            val px=TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,lineHeight.value,view.resources.displayMetrics)
            view.setLineSpacing(px-view.paint.fontSpacing,1f)
        }
        if(view.tag!==content) {
            if(renderer==null) view.text=content else renderer.setParsedMarkdown(view,content)
            view.tag=content
        }
    })
}

@Composable
private fun CopyBlockButton(text:String) {
    val clipboard=LocalClipboardManager.current
    var copied by remember(text){mutableStateOf(false)}
    LaunchedEffect(copied){if(copied){delay(1700);copied=false}}
    TextButton(onClick={clipboard.setText(AnnotatedString(text));copied=true}) {
        Icon(if(copied) icons.Check else icons.ContentCopy,null,tint=if(copied) Mint else Ink,modifier=Modifier.size(16.dp))
        Text(if(copied) "Copiado" else "Copiar",fontSize=13.sp,modifier=Modifier.padding(start=7.dp),color=if(copied) Mint else Ink)
    }
}

@Composable
private fun SharedBlock(label:String,text:String,quote:Spanned?=null) {
    var select by remember(text){mutableStateOf(false)}
    val shape=RoundedCornerShape(18.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(Surface).border(1.dp,Edge,shape)) {
        Row(Modifier.fillMaxWidth().padding(start=15.dp,end=8.dp),verticalAlignment=Alignment.CenterVertically) {
            Text(label,Modifier.weight(1f),fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=Muted)
            Action(icons.SelectAll,"Seleccionar fragmento",Muted){select=true}
            CopyBlockButton(text)
        }
        HorizontalDivider(color=Edge)
        if(quote!=null) LinkedTextView(quote,Ink,14.sp,Modifier.fillMaxWidth().padding(15.dp),20.sp,monospace=true)
        else SelectionContainer {
            Text(text,Modifier.fillMaxWidth().padding(15.dp),color=Ink,fontFamily=FontFamily.Monospace,
                fontSize=14.sp,lineHeight=20.sp)
        }
    }
    if(select) CopySelection(CopySource(text)){select=false}
}
