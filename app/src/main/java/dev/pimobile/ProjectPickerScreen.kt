package dev.pimobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun ProjectPickerScreen(vm:Chat) {
    val p=vm.picker
    val enabled=vm.ready && !p.loading && !p.tree.loading && vm.projectPathsReady
    val title=when(p.form) {
        "mkdir"->"Nueva carpeta"
        "jump"->"Ir a una ruta"
        "register"->"Guardar proyecto"
        else->"Nuevo proyecto"
    }
    BackHandler {p.back()}
    Page(title,p::back,p::close,enabled=!p.writing) {
        if(p.loading) LinearProgressIndicator(Modifier.fillMaxWidth(),color=Mint,trackColor=Raised)
        if(!vm.ready) Text(vm.connection,color=Muted,modifier=Modifier.padding(8.dp))
        if(p.form.isNotEmpty()) FolderForm(vm,enabled)
        else {
            val current=vm.projectPaths.str(vm.project)
            val filter=p.filter
            val visible=remember(p.folder,p.hidden,filter) {
                nodes(p.folder,true,p.hidden).filter {it.name.contains(filter,true)}
            }
            Row(Modifier.fillMaxWidth().padding(bottom=6.dp),verticalAlignment=Alignment.CenterVertically) {
                Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(enabled=enabled){p.edit("jump")}
                    .padding(6.dp),verticalAlignment=Alignment.CenterVertically) {
                    Icon(icons.Dns,null,tint=Mint,modifier=Modifier.size(21.dp))
                    Column(Modifier.weight(1f).padding(horizontal=10.dp)) {
                        Text(vm.server.name,color=Muted,fontSize=12.sp,lineHeight=16.sp,maxLines=1)
                        Text(p.path.ifBlank {"Carpeta personal"},color=Ink,fontSize=15.sp,lineHeight=19.sp,
                            fontWeight=FontWeight.Medium,maxLines=2,overflow=TextOverflow.Ellipsis)
                    }
                    Icon(icons.Edit,"Escribir ruta",modifier=Modifier.size(17.dp),tint=Muted)
                }
                Action(icons.Refresh,"Actualizar carpetas",enabled=enabled){p.browse(p.path.ifBlank {"~"},false)}
            }
            FolderBreadcrumbs(p,enabled)
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {Search("Filtrar carpetas",p.filter){p.filter=it}}
                Row(Modifier.padding(start=5.dp,bottom=12.dp).bubble()) {
                    Action(icons.Home,"Carpeta personal",Mint,enabled=enabled){p.browse("~")}
                    if(current.isNotBlank()) Action(icons.FolderSpecial,"Proyecto activo",enabled=enabled){p.browse(current)}
                    Action(if(p.hidden) icons.Visibility else icons.VisibilityOff,"Mostrar carpetas ocultas",
                        if(p.hidden) Mint else Muted,enabled=enabled){p.tree.reset();p.hidden=!p.hidden}
                }
            }
            val error=p.error.ifBlank {p.tree.error}
            if(error.isNotBlank()) Text(error,color=Red,fontSize=14.sp,lineHeight=18.sp,modifier=Modifier.padding(8.dp))
            key(p.path,p.filter) {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(),contentPadding=PaddingValues(bottom=10.dp)) {
                    if(p.path.isNotEmpty() && p.path!="/" && filter.isEmpty()) item {
                        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).clickable(enabled=enabled){p.browse(p.folder.str("parent"))}
                            .padding(start=15.dp).heightIn(min=46.dp),verticalAlignment=Alignment.CenterVertically) {
                            Icon(icons.SubdirectoryArrowLeft,"Subir un nivel",tint=Muted,modifier=Modifier.size(20.dp))
                            Text("..",color=Ink,modifier=Modifier.padding(horizontal=14.dp))
                            Text("Carpeta superior",color=Muted,fontSize=13.sp)
                        }
                    }
                    directoryRows(p.tree,visible,p.hidden,enabled) {p.browse(it.path)}
                    if(visible.isEmpty() && !p.loading && p.path.isNotBlank()) item {
                        Intro(icons.FolderOpen,if(filter.isEmpty()) "Sin subcarpetas visibles" else "Sin coincidencias",
                            if(filter.isEmpty()) "Puedes usar esta ubicación o crear una carpeta dentro." else "Prueba con otro nombre.")
                    }
                    if(p.folder.optBoolean("truncated")) item {Section("Listado parcial. Toca la ruta para escribir otra ubicación.")}
                }
            }
            HorizontalDivider(color=Edge)
            if(p.folder.optBoolean("writable")) {
                TextButton(enabled=p.canChoose,onClick={p.edit("mkdir")},modifier=Modifier.fillMaxWidth().height(50.dp)) {
                    Icon(icons.CreateNewFolder,null,tint=Mint,modifier=Modifier.size(21.dp))
                    Text("Nueva carpeta",Modifier.padding(start=9.dp),color=Mint)
                }
            } else if(p.path.isNotBlank()) Text("Sin permiso para crear carpetas aquí.",color=Muted,
                modifier=Modifier.padding(10.dp),fontSize=13.sp)
            val existing=p.existing
            Button(enabled=p.canChoose,modifier=Modifier.fillMaxWidth().padding(bottom=14.dp).height(52.dp),
                onClick={if(existing!=null) vm.open(existing) else p.edit("register")}) {
                Text(if(existing!=null) "Abrir "+existing else "Usar esta carpeta",maxLines=1,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun FolderBreadcrumbs(p:ProjectPicker,enabled:Boolean) {
    val parts=p.path.split('/').filter {it.isNotBlank()}
    val scroll=rememberScrollState()
    LaunchedEffect(p.path,scroll.maxValue) {scroll.scrollTo(scroll.maxValue)}
    Row(Modifier.fillMaxWidth().padding(bottom=10.dp).horizontalScroll(scroll),verticalAlignment=Alignment.CenterVertically) {
        val chain=listOf("/")+parts
        chain.forEachIndexed {index,name->
            val last=index==chain.lastIndex
            if(index>0) Icon(icons.ChevronRight,null,tint=Muted,modifier=Modifier.size(19.dp))
            Text(name,modifier=Modifier.clip(CircleShape).background(if(last) DarkMint else Surface)
                .clickable(enabled=enabled){p.browse("/"+parts.take(index).joinToString("/"))}
                .padding(horizontal=14.dp,vertical=10.dp),fontSize=14.sp,color=if(last) Mint else Ink)
        }
    }
}

@Composable
private fun ColumnScope.FolderForm(vm:Chat,enabled:Boolean) {
    val p=vm.picker
    val focus=LocalFocusManager.current
    val jump=p.form=="jump"
    val create=p.form=="mkdir"
    val name=p.input.trim()
    val valid=if(jump) name.startsWith('/') || name=="~" || name.startsWith("~/")
        else name.isNotEmpty() && name!="." && name!=".." && '/' !in name && '\\' !in name && name.toByteArray().size<=255
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(14.dp)) {
        Intro(if(create) icons.CreateNewFolder else icons.FolderOpen,vm.server.name,if(jump) "Usa una ruta absoluta o empieza por ~ para ir a tu carpeta personal." else p.path)
        Field(when {
            jump->"Ruta del servidor"
            create->"Nombre de la carpeta"
            else->"Nombre del proyecto"
        },p.input,placeholder=if(jump) "~/proyectos" else "Mi aplicación",icon=if(jump) icons.Dns else icons.Edit) {
            p.input=it.take(if(jump) 4096 else if(create) 255 else 80)
            p.error=""
        }
        if(p.error.isNotBlank()) Text(p.error,color=Red,fontSize=14.sp)
        if(!jump) Text(
            if(create) "Se creará una carpeta vacía y entrarás en ella. Después puedes crear más niveles o usarla como proyecto."
            else "Se abrirá un chat nuevo de Pi en esta carpeta. El proyecto quedará disponible para los móviles vinculados a este servidor.",
            color=Muted,fontSize=14.sp,lineHeight=20.sp,modifier=Modifier.padding(horizontal=6.dp)
        )
    }
    Button(onClick={focus.clearFocus();p.submit()},enabled=enabled && valid,
        modifier=Modifier.fillMaxWidth().padding(vertical=12.dp).height(52.dp)) {
        Text(if(create) "Crear y entrar" else if(jump) "Ir a la carpeta" else "Guardar y abrir")
    }
}
