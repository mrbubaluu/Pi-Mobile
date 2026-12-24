package dev.pimobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

private val codeToken=Regex("""//.*|#.*|"(?:\\.|[^"\\])*+"|'(?:\\.|[^'\\])*+'|\b(?:package|class|type|data|import|from|const|let|var|val|fun|function|return|if|else|when|for|in|while|do|new|case|switch|def|print|try|throw|catch|finally|export|async|await|struct|enum|interface|private|public|protected|static|void|override|object|extends|implements|true|false|null|None|self|this|as|yield|pass|except|raise|break|continue|internal|open|suspend|inline|abstract)\b|\b\d+(?:\.\d+)?\b|@[a-zA-Z]+""")
private data class SourceColors(
    val ink:Color,val muted:Color,val mint:Color,val mintFill:Color,val red:Color,val light:Boolean
) {
    val blue=if(light) Color(0xFF155B91) else Color(0xFF9DCFFF)
    val gold=if(light) Color(0xFF805000) else Color(0xFFFFCF85)
    val violet=if(light) Color(0xFF694298) else Color(0xFFD8B8FF)
    val blueFill=if(light) Color(0xFFE4EFFA) else Color(0xFF11202D)
    val redFill=if(light) Color(0xFFFFE4E2) else Color(0xFF351B1C)
}
private val matchFill=Color(0xFFFFCF85)

private fun SourceColors.lineText(text:String,patch:Boolean,term:String):AnnotatedString=buildAnnotatedString {
    append(text)
    if(!patch && text.length<=3000) {
        for(token in codeToken.findAll(text)) {
            val color=when(token.value[0]) {
                '#','/'->muted
                '"','\''->mint
                in '0'..'9'->gold
                '@'->blue
                else->violet
            }
            addStyle(SpanStyle(color=color),token.range.first,token.range.last+1)
        }
    }
    if(term.isNotEmpty()) {
        var i=text.indexOf(term,ignoreCase=true)
        while(i>=0) {
            addStyle(SpanStyle(color=Color.Black,background=matchFill),i,i+term.length)
            i=text.indexOf(term,i+term.length,true)
        }
    }
}

private data class Line(val label:String,val body:String,val tone:Color,val fill:Color=Color.Transparent)
private val hunk=Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)""")
private fun SourceColors.linesOf(text:String,patch:Boolean):List<Line> {
    var old=0
    var next=0
    var inside=false
    return text.lineSequence().mapIndexed {i,line->
        val body=line.take(4000).replace("\t","    ")+if(line.length>4000) " …" else ""
        val match=if(patch) hunk.find(line) else null
        when {
            !patch->Line((i+1).toString(),body,ink)
            match!=null->{
                old=match.groupValues[1].toIntOrNull()?:0
                next=match.groupValues[2].toIntOrNull()?:0
                inside=true
                Line("",body,blue,blueFill)
            }
            inside && line.startsWith('+')->Line((next++).toString(),body,mint,mintFill)
            inside && line.startsWith('-')->Line((old++).toString(),body,red,redFill)
            inside && line.startsWith(' ')->{old++;Line((next++).toString(),body,ink)}
            else->{inside=false;Line("",body,if(line.startsWith("diff --git")) blue else muted)}
        }
    }.toList()
}

@Composable
fun ColumnScope.SourceViewer(b:ProjectBrowser,writeAllowed:Boolean,stage:()->Unit) {
    val result=b.detail
    val diff=result.has("patch")
    val id=result.str("id")
    val staged=result.str("area")=="index"
    val body=result.str(if(diff) "patch" else "text")
    val colors=SourceColors(Ink,Muted,Mint,DarkMint,Red,IsLightPi)
    val lines=remember(body,diff,colors){colors.linesOf(body,diff)}
    val path=b.filePath.ifBlank {b.gitPath.ifBlank {id.take(12)}}
    val details=when {
        id.isNotBlank()->"Commit · "+b.repo
        diff->if(staged) "Preparado · Índice" else "Pendiente · En disco"
        else->result.optLong("size").toString()+" bytes  ·  "+DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(result.optLong("modified")))
    }
    val clipboard=LocalClipboardManager.current
    var selecting by remember(body) { mutableStateOf(false) }
    if(selecting) CopySelection(CopySource(body)){selecting=false}
    val state=rememberLazyListState()
    val scope=rememberCoroutineScope()
    var wrap by remember { mutableStateOf(true) }
    var font by remember { mutableIntStateOf(13) }
    var searching by remember { mutableStateOf(false) }
    var term by remember { mutableStateOf("") }
    var position by remember { mutableIntStateOf(0) }
    val lineNumber=term.removePrefix(":").toIntOrNull()?.takeIf {term.startsWith(':')}
    val found=remember(term,lines) {
        when {
            term.isBlank()->emptyList()
            lineNumber!=null->listOf(lineNumber-1).filter {it in lines.indices}
            else->lines.indices.filter {lines[it].body.contains(term,true)}
        }
    }
    LaunchedEffect(found,position) {found.getOrNull(position)?.let {state.scrollToItem(it)}}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(horizontal=5.dp)) {
            Text(path,color=Ink,fontSize=14.sp,lineHeight=18.sp,fontWeight=FontWeight.Medium,maxLines=3)
            Text(details,color=Muted,fontSize=12.sp,lineHeight=17.sp)
        }
        Action(icons.Refresh,"Actualizar",enabled=!b.loading){b.refresh()}
    }
    Row(Modifier.fillMaxWidth().padding(vertical=9.dp).background(Surface,RoundedCornerShape(24.dp)).horizontalScroll(rememberScrollState()),
        verticalAlignment=Alignment.CenterVertically) {
        Action(icons.Search,"Buscar en el archivo",if(searching) Mint else Ink){searching=!searching;if(!searching) term=""}
        if(!diff) Action(icons.Difference,"Ver cambios de Git",Mint){b.compareFile()}
        if(b.gitPath.isNotEmpty()) Action(icons.Description,"Abrir archivo",Mint){b.read(b.inRepo+b.gitPath)}
        Action(icons.AutoAwesome,"Revisar con Pi"){b.review()}
        Action(icons.WrapText,"Ajustar líneas",if(wrap) Mint else Muted){wrap=!wrap}
        Action(icons.SelectAll,"Seleccionar texto",enabled=body.isNotEmpty()){selecting=true}
        Action(icons.ContentCopy,"Copiar",enabled=body.isNotEmpty()){
            clipboard.setText(AnnotatedString(body));b.hint="Contenido copiado"
        }
        if(id.isNotBlank()) Action(icons.Tag,"Copiar identificador"){clipboard.setText(AnnotatedString(id));b.hint="Identificador copiado"}
        Action(icons.Remove,"Reducir texto",enabled=font>10){font--}
        Action(icons.Add,"Aumentar texto",enabled=font<20){font++}
    }
    if(searching) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {Search("Texto o :línea",term){term=it.take(120);position=0}}
            Text(if(found.isEmpty()) "0" else (position+1).toString()+"/"+found.size,color=Muted,fontSize=12.sp)
            Action(icons.ExpandLess,"Anterior",enabled=found.isNotEmpty()){position=(position+found.size-1)%found.size}
            Action(icons.ExpandMore,"Siguiente",enabled=found.isNotEmpty()){position=(position+1)%found.size}
        }
    }
    when {
        result.optBoolean("binary")->Section("Archivo binario o con una codificación distinta de UTF-8.")
        body.isEmpty()->Section(if(diff) "Sin diferencias de texto." else "Archivo vacío.")
        else->{
            if(result.optBoolean("shortened")) Text("Vista parcial por tamaño",color=colors.gold,fontSize=13.sp)
            Column(Modifier.weight(1f).fillMaxWidth().then(if(wrap) Modifier else Modifier.horizontalScroll(rememberScrollState()))) {
                LazyColumn(Modifier.fillMaxHeight(),state=state,contentPadding=PaddingValues(bottom=32.dp)) {
                    itemsIndexed(lines) {i,line->
                        Row(Modifier.then(if(wrap) Modifier.fillMaxWidth() else Modifier).background(line.fill).padding(vertical=1.dp)) {
                            Text(line.label,modifier=Modifier.width((font*3.6).dp).padding(end=7.dp),textAlign=TextAlign.End,
                                color=if(i==found.getOrNull(position)) colors.gold else colors.muted,fontFamily=FontFamily.Monospace,
                                fontSize=(font-2).sp,lineHeight=(font+6).sp,maxLines=1)
                            Text(remember(line,term,diff,colors){colors.lineText(line.body,diff,if(lineNumber==null) term else "")},
                                modifier=if(wrap) Modifier.weight(1f) else Modifier,color=line.tone,fontFamily=FontFamily.Monospace,
                                fontSize=font.sp,lineHeight=(font+6).sp,softWrap=wrap)
                        }
                    }
                }
            }
        }
    }
    if(result.optBoolean("canStage")) {
        Button(onClick=stage,enabled=writeAllowed,modifier=Modifier.fillMaxWidth().padding(vertical=8.dp).height(48.dp)) {
            Text(if(staged) "Retirar del índice" else "Preparar archivo")
        }
    }
}
