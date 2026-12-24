package dev.pimobile

import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

@Composable
fun ProjectLinks(vm:Chat) {
    Option(icons.FolderOpen,"Explorador de archivos","Ver código en "+vm.project){vm.show("files")}
    Option(icons.AccountTree,"Git","Cambios, historial y ramas"){vm.show("git")}
}

@Composable
fun ProjectScreen(vm:Chat,b:ProjectBrowser) {
    BackHandler { b.back() }
    var confirm by remember { mutableStateOf("") }
    val writeAllowed=vm.ready && !vm.busy && !b.loading && b.error.isBlank()
    fun confirm(action:String) {confirm=action}
    LaunchedEffect(vm.busy,vm.ready) {
        if(vm.ready && !vm.busy && !b.loading && !b.hasDetail && !b.writing && b.tab!="Archivos" && confirm.isEmpty()) b.refresh()
    }
    val title=when {
        b.filePath.isNotEmpty()->"Código"
        b.gitPath.isNotEmpty()->"Diferencias"
        b.detail.has("id")->"Commit"
        else->vm.project.ifBlank {"Proyecto"}
    }
    Page(title,b::back,{vm.sheet=""},enabled=!b.writing) {
        if(!b.hasDetail) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom=8.dp),
                horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                listOf("Archivos","Cambios","Historial","Ramas").forEach {name->
                    val active=name==b.tab
                    Text(name,modifier=Modifier.bubble(if(active) DarkMint else Surface).clickable(enabled=!b.loading){b.switch(name)}
                        .padding(horizontal=14.dp,vertical=12.dp),color=if(active) Mint else Ink,fontSize=14.sp,fontWeight=FontWeight.Medium)
                }
            }
        }
        if(b.loading) LinearProgressIndicator(Modifier.fillMaxWidth(),color=Mint,trackColor=Raised)
        if(b.error.isNotBlank()) Text(b.error,Modifier.padding(10.dp),color=Red,fontSize=14.sp)
        if(b.hint.isNotBlank()) Text(b.hint,Modifier.padding(10.dp),color=Mint,fontSize=14.sp)
        if(!vm.ready) Text(vm.connection,Modifier.padding(10.dp),color=Muted)
        when {
            b.hasDetail->key(b.filePath,b.gitPath,b.detail.str("id")) {
                SourceViewer(b,writeAllowed){confirm(if(b.detail.str("area")=="index") "Retirar del índice" else "Preparar archivo")}
            }
            b.tab=="Archivos"->FileTree(b,vm)
            else->GitView(b,writeAllowed){confirm("Crear commit")}
        }
    }
    if(confirm.isNotEmpty()) {
        val commit=confirm=="Crear commit"
        AlertDialog(onDismissRequest={confirm=""},containerColor=Surface,title={Text(confirm,color=Ink)},
            text={
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(b.status.str("name")+" · "+b.status.str("branch"),color=Mint)
                    if(commit) {
                        Text(b.message,Modifier.padding(vertical=12.dp),color=Ink)
                        Text("Incluye todo el índice. El commit se guarda en el servidor.",color=Muted)
                        b.status.objects("files").filter {it.has("index")}.forEach {
                            Text(it.str("path"),color=Ink,modifier=Modifier.padding(top=6.dp),fontFamily=FontFamily.Monospace,fontSize=13.sp)
                        }
                    } else {
                        Text(b.gitPath,color=Ink,modifier=Modifier.padding(vertical=12.dp))
                        Text(if(b.detail.str("area")=="index") "Conservarás el archivo en disco y retirarás sus cambios del índice."
                             else "Se prepararán todos los cambios de este archivo para el próximo commit.",color=Muted)
                    }
                }
            },
            dismissButton={TextButton(onClick={confirm=""}){Text("Cancelar",color=Muted)}},
            confirmButton={TextButton(enabled=writeAllowed,onClick={confirm="";if(commit) b.commit() else b.stage()}){Text("Confirmar",color=Mint)}})
    }
}

@Composable
private fun FileTree(b:ProjectBrowser,vm:Chat) {
    val items=b.folder.objects("items")
    val tree=b.tree
    val parts=b.dir.split('/').filter {it.isNotBlank()}
    val scroll=rememberScrollState()
    LaunchedEffect(b.dir) {scroll.scrollTo(scroll.maxValue)}
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(scroll),verticalAlignment=Alignment.CenterVertically) {
            Action(icons.Home,"Raíz",Mint){b.list("")}
            parts.forEachIndexed {i,part->
                Text("›",color=Muted)
                Text(part,Modifier.clickable {b.list(parts.take(i+1).joinToString("/"))}.padding(9.dp),color=Ink,fontSize=14.sp)
            }
        }
        Action(icons.CreateNewFolder,"Nuevo proyecto desde aquí",Mint,enabled=!b.loading) {
            val root=vm.projectPaths.str(vm.project).trimEnd('/')
            vm.pickFolder(root+"/"+b.dir)
        }
        Action(if(b.hidden) icons.Visibility else icons.VisibilityOff,"Archivos ocultos",if(b.hidden) Mint else Muted,enabled=!b.loading){
            b.hidden=!b.hidden;b.list(b.dir,b.query)
        }
        Action(icons.Refresh,"Actualizar",enabled=!b.loading){b.refresh()}
    }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {Search("Buscar por nombre",b.query){b.query=it;if(it.isBlank()) b.list(b.dir)}}
        Box(Modifier.padding(start=5.dp,bottom=12.dp)){BubbleButton(icons.Search,"Buscar en subcarpetas",!b.loading){b.list(b.dir,b.query)}}
    }
    if(b.recent.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom=10.dp),
            horizontalArrangement=Arrangement.spacedBy(7.dp)) {
            b.recent.forEach {path->
                Text(path.substringAfterLast('/'),Modifier.bubble().clickable {b.read(path)}.padding(11.dp),color=Mint,fontSize=13.sp)
            }
        }
    }
    if(tree.error.isNotBlank()) Text(tree.error,Modifier.padding(8.dp),color=Red,fontSize=14.sp)
    key(b.dir,b.folder) {
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=32.dp)) {
            if(items.isEmpty() && !b.loading && b.error.isEmpty()) item {Section("No hay archivos visibles")}
            if(items.all {it.str("path").substringBeforeLast('/',"")==b.dir}) {
                directoryRows(tree,nodes(b.folder,false,b.hidden),b.hidden,vm.ready && !b.loading) {
                    if(it.directory) b.list(it.path) else b.read(it.path)
                }
            } else items(items) {file->
                val folder=file.optBoolean("dir")
                val path=file.str("path")
                val parent=path.substringBeforeLast('/',"")
                Option(if(folder) icons.Folder else icons.Description,file.str("name"),if(parent!=b.dir) parent else "",
                    tone=if(folder) Mint else Ink) { if(folder) b.list(path) else b.read(path) }
            }
            if(b.folder.optBoolean("shortened")) item {Section("Lista parcial. Busca dentro de una carpeta más concreta.")}
        }
    }
}

@Composable
private fun GitView(b:ProjectBrowser,writeAllowed:Boolean,commit:()->Unit) {
    val s=b.status
    var choose by remember {mutableStateOf(false)}
    val repos=s.strings("repos")
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable(enabled=repos.size>1){choose=!choose}.padding(8.dp)) {
            Text(s.str("name").ifBlank {"Git"}+if(repos.size>1) " ▾" else "",color=Ink,fontWeight=FontWeight.SemiBold)
            if(s.has("branch")) Text(s.str("branch")+"  ·  "+s.str("head").take(8).ifBlank {"Sin commits"},
                color=Mint,fontSize=13.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
        }
        if(b.tab=="Cambios" && s.has("branch")) Action(icons.AutoAwesome,"Revisar con Pi",Mint){b.review()}
        Action(icons.Refresh,"Actualizar",enabled=!b.loading){b.refresh()}
    }
    if(choose) {
        LazyColumn(Modifier.fillMaxSize()) {
            items(repos){item->Option(icons.Folder,item,selected=item==b.repo){choose=false;b.selectRepo(item)}}
        }
        return
    }
    if(!s.has("branch")) {
        if(!b.loading && b.error.isEmpty()) Section("No hay repositorios en esta carpeta ni en sus subcarpetas directas.")
        return
    }
    if(s.str("upstream").isNotBlank()) {
        Text(s.str("upstream")+"    ↑ "+s.optInt("ahead")+"   ↓ "+s.optInt("behind"),
            Modifier.padding(start=8.dp,bottom=10.dp),color=Muted,fontSize=14.sp)
    }
    val filter=when(b.tab) {"Cambios"->"Filtrar archivos";"Historial"->"Filtrar esta página";else->"Filtrar referencias"}
    Search(filter,b.filter){b.filter=it}
    key(b.tab,b.repo,b.history.optInt("skip")) {
        LazyColumn(Modifier.fillMaxSize(),contentPadding=PaddingValues(bottom=40.dp)) {
            when(b.tab) {
                "Cambios"->changes(b,writeAllowed,commit)
                "Historial"->commits(b)
                else->references(b)
            }
        }
    }
}

private fun LazyListScope.changes(b:ProjectBrowser,writeAllowed:Boolean,commit:()->Unit) {
    val s=b.status
    val files=s.objects("files")
    val locked=s.optBoolean("inProgress") || s.optInt("conflicts")>0
    if(locked) item {Text("Hay conflictos o una operación en curso. Resuélvelos en la terminal.",color=Red)}
    if(s.optBoolean("truncated")) item {Section("Mostrando los primeros "+files.size+" de "+s.optInt("count")+" archivos.")}
    if(files.isEmpty()) item {Intro(icons.CheckCircle,"Todo al día","No hay cambios locales.")}
    if(files.isNotEmpty() && files.none {it.str("path").contains(b.filter,true)}) item {Section("No hay coincidencias")}
    if(files.any {it.conflict()} ) {
        item {Section("Conflictos")}
        items(files.filter {it.conflict() && it.str("path").contains(b.filter,true)}) {
            Option(icons.Warning,it.str("path"),tone=Red){b.diff(it.str("path"),"work")}
        }
    }
    for((area,label) in listOf("index" to "Preparados","work" to "Pendientes")) {
        val list=files.filter {it.has(area) && !it.conflict() && it.str("path").contains(b.filter,true)}
        if(list.isEmpty()) continue
        val stats=s.optJSONObject(area+"Stats")
        item {
            Row(Modifier.fillMaxWidth().padding(top=12.dp,start=8.dp,end=8.dp,bottom=6.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(label+"  ·  "+list.size,Modifier.weight(1f),fontWeight=FontWeight.Medium,color=Ink)
                if(stats!=null && b.filter.isBlank()) {
                    Text("+"+stats.optInt("added"),color=Mint,fontFamily=FontFamily.Monospace)
                    Text("   −"+stats.optInt("removed"),color=Red,fontFamily=FontFamily.Monospace)
                }
            }
        }
        items(list) {f->
            val code=f.str(area)
            val path=f.str("path")
            val title=when(code) {
                "?"->"Sin seguimiento";"M"->"Modificado";"A"->"Añadido";"D"->"Eliminado"
                "R"->"Renombrado desde "+f.str("old");"C"->"Copiado";"T"->"Cambio de tipo";else->code
            }
            val tone=when(code) {"D"->Red;"?","A"->Mint;else->Color(0xFFFFCF85)}
            Row(Modifier.fillMaxWidth().clickable {b.diff(path,area)}.padding(vertical=10.dp,horizontal=8.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).background(tone.copy(.13f),RoundedCornerShape(10.dp)),contentAlignment=Alignment.Center){
                    Text(code,color=tone,fontWeight=FontWeight.SemiBold,fontFamily=FontFamily.Monospace)
                }
                Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
                    Text(path.substringAfterLast('/'),color=Ink,fontSize=15.sp,fontWeight=FontWeight.Medium)
                    Text(listOf(title,path.substringBeforeLast('/',"")).filter {it.isNotBlank()}.joinToString(" · "),color=Muted,fontSize=12.sp,lineHeight=16.sp)
                }
                Icon(icons.ChevronRight,null,tint=Muted)
            }
        }
        if(area=="index" && !locked && !s.optBoolean("truncated") && b.filter.isBlank()) item {
            Spacer(Modifier.height(6.dp))
            Field("",b.message,multi=true,placeholder="Mensaje del commit"){b.message=it.take(4000)}
            Button(onClick=commit,enabled=writeAllowed && b.message.isNotBlank(),
                modifier=Modifier.fillMaxWidth().padding(vertical=10.dp).height(48.dp)) {
                Text("Crear commit · "+list.size)
            }
        }
    }
}

private fun JSONObject.conflict()=optBoolean("conflict")

private fun LazyListScope.commits(b:ProjectBrowser) {
    val log=b.history
    val skip=log.optInt("skip")
    val commits=log.objects("commits").filter {
        (it.str("author")+" "+it.str("title")+" "+it.str("id")+" "+it.str("refs")).contains(b.filter,true)
    }
    if(commits.isEmpty() && !b.loading) item {Section("No hay commits que mostrar")}
    items(commits) {
        val time=DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it.optLong("at")))
        Option(icons.Commit,it.str("title").ifBlank {"Sin título"},
            listOf(it.str("id").take(8),it.str("author"),time,it.str("refs")).filter {s->s.isNotBlank()}.joinToString(" · ")){b.showCommit(it.str("id"))}
    }
    if(skip>0) item {Option(icons.ExpandLess,"Más recientes"){b.log((skip-40).coerceAtLeast(0))}}
    if(log.optBoolean("more")) item {Option(icons.ExpandMore,"Más antiguos"){b.log(skip+40)}}
}

private fun LazyListScope.references(b:ProjectBrowser) {
    val s=b.status
    val refs=s.objects("refs").filter {it.str("name").contains(b.filter,true)}
    for((kind,title) in listOf("heads" to "Ramas locales","remotes" to "Ramas remotas","tags" to "Etiquetas")) {
        val list=refs.filter {it.str("kind")==kind}
        if(list.isEmpty()) continue
        item {Section(title+" · "+list.size)}
        items(list) {ref->
            Column(Modifier.fillMaxWidth().padding(10.dp)) {
                Text(ref.str("name"),color=if(kind=="heads" && ref.str("name")==s.str("branch")) Mint else Ink)
                Text(listOf(ref.str("id"),ref.str("tracking"),ref.str("track"),ref.str("subject")).filter {it.isNotBlank()}.joinToString(" · "),
                    color=Muted,fontSize=13.sp,lineHeight=18.sp)
            }
        }
    }
    for((k,title) in listOf("remotes" to "Remotos","stashes" to "Cambios guardados · stash")) {
        val list=s.strings(k).filter {it.contains(b.filter,true)}
        if(list.isNotEmpty()) {
            item {Section(title)}
            items(list){Text(it,Modifier.padding(10.dp),color=Ink)}
        }
    }
    item {Section("Datos locales. Las referencias remotas reflejan el último fetch del servidor.")}
}
