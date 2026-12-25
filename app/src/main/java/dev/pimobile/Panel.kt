package dev.pimobile

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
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
import java.text.DateFormat
import java.util.Date

private val titles = mapOf(
    "chats" to "Conversaciones", "models" to "Modelo", "projects" to "Proyectos", "settings" to "Opciones de Pi",
    "commands" to "Acciones y comandos", "stats" to "Uso de la sesión", "thinking" to "Razonamiento",
    "queue" to "Cola de mensajes", "fork" to "Crear una rama", "tree" to "Árbol de sesión",
    "usage" to "Uso y créditos", "theme" to "Tema", "providers" to "Proveedores", "preferences" to "Ajustes de Pi", "native" to "Modo nativo"
)

@Composable
private fun CompletionAlertSetting(vm:Chat) {
    val context=LocalContext.current
    var denied by remember { mutableStateOf(false) }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        denied=!allowed
        if(allowed) vm.changeCompletionAlerts(true)
    }
    if(vm.completionAlertsAvailable || vm.completionAlerts) {
        Toggle("Avisar cuando termine un chat",vm.completionAlerts) { enabled ->
            denied=false
            if(enabled && Build.VERSION.SDK_INT>=33 &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED) {
                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else vm.changeCompletionAlerts(enabled)
        }
        if(denied) Text("Permite las notificaciones en los ajustes de Android.",color=Muted,fontSize=13.sp,
            modifier=Modifier.padding(horizontal=12.dp,vertical=6.dp))
    } else Text("Actualiza el puente para recibir avisos de chats terminados.",color=Muted,fontSize=13.sp,
        modifier=Modifier.padding(horizontal=12.dp,vertical=6.dp))
}

@Composable
fun Panel(vm:Chat, editAvatar: () -> Unit) {
    val page=vm.sheet
    if(page=="workspace") { ProjectScreen(vm,vm.workspace);return }
    if(page=="newProject") { ProjectPickerScreen(vm);return }
    val s=vm.state
    val close={vm.sheet=""}
    val back={vm.previous()}
    val choose:(String)->Unit={ close();vm.dialog=it }
    androidx.activity.compose.BackHandler(onBack=back)
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var deleteTarget by remember(vm,page) { mutableStateOf<JSONObject?>(null) }
    deleteTarget?.let { item ->
        AlertDialog(onDismissRequest={deleteTarget=null},containerColor=Surface,
            title={Text("¿Eliminar conversación?",color=Ink)},
            text={Text("«${item.str("title")}» se eliminará del historial del servidor. No se puede deshacer.",color=Muted)},
            dismissButton={TextButton(onClick={deleteTarget=null}) {Text("Cancelar")}},
            confirmButton={TextButton(enabled=vm.canDelete(item),onClick={deleteTarget=null;vm.deleteSession(item)}) {
                Text("Eliminar",color=Red)
            }})
    }
    val search=when(page) {
        "models" -> "Buscar modelos o proveedores"
        "chats" -> "Buscar conversaciones"
        "providers" -> "Buscar proveedores"
        "preferences" -> "Buscar ajustes"
        else -> ""
    }
    Page(titles[page].orEmpty(),back,if(vm.path.isNotEmpty()) close else null) {
        if(page!="theme" && vm.manageError.isNotBlank() && vm.dialog.isEmpty()) Text(vm.manageError,color=Red,modifier=Modifier.padding(12.dp))
        if(page!="theme" && vm.changedSettings) {
            Option(icons.Refresh,"Recargar Pi","Aplicar cambios en este chat",tone=Mint) {vm.reloadPi()}
        }
        if(search.isNotBlank()) Search(search,query){query=it}
        LazyColumn(Modifier.fillMaxWidth().weight(1f),contentPadding=PaddingValues(bottom=32.dp)) {
            when(page) {
                "providers","preferences","native" -> management(vm,page,query){query=it}
                "chats" -> {
                    item {
                        Group {
                            Option(icons.Dns,"Servidores",vm.server.name){vm.pickServer=true}
                            Option(icons.Add,"Nuevo chat",vm.project,tone=Mint) {vm.open(vm.project)}
                            Option(icons.CreateNewFolder,"Nuevo proyecto",tone=Mint){vm.pickFolder()}
                            Option(icons.FolderOpen,"Cambiar proyecto") {vm.show("projects")}
                        }
                        Section("Recientes")
                    }
                    items(vm.sessions.filter {
                        (it.str("title")+" "+it.str("project")).contains(query,true)
                    }) { item ->
                        val active = item.optBoolean("active")
                        val whenText = DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(item.optLong("modified")))
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                Option(if(active) icons.Bolt else icons.ChatBubbleOutline,item.str("title"),
                                    item.str("project")+" · "+whenText,item.str("id")==vm.current,
                                    if(active) Mint else Ink) {vm.open(item.str("project"),item.str("id"))}
                            }
                            if (vm.deleteSessionsAvailable) Action(icons.DeleteOutline,"Eliminar conversación: ${item.str("title")}",
                                tint=Red,enabled=vm.canDelete(item)) {deleteTarget=item}
                        }
                    }
                }
                "projects" -> {
                    item {
                        Group { Option(icons.CreateNewFolder,"Nuevo proyecto","Elegir o crear una carpeta en el servidor",tone=Mint){vm.pickFolder()} }
                        Section("Proyectos de "+vm.server.name)
                    }
                    item {
                        Group { vm.projects.forEach {Option(icons.FolderOpen,it,selected=it==vm.project) {vm.open(it)}} }
                    }
                    item {Option(icons.History,"Reanudar conversación",tone=Mint){vm.show("chats")}}
                }
                "models" -> {
                    val current = s.optJSONObject("model")
                    item {
                        Group {
                            Option(icons.AddCircleOutline,"Conectar proveedor"){vm.show("providers")}
                            Option(icons.Psychology,"Razonamiento",s.str("level"),tone=Lavender){vm.show("thinking")}
                        }
                        Section("Modelos disponibles en Pi")
                        if(vm.models.isEmpty()) Section("No hay modelos disponibles todavía")
                    }
                    items(vm.models.filter {
                        (it.str("name")+" "+it.str("id")+" "+it.str("provider")).contains(query,true)
                    }) { m ->
                        Option(icons.AutoAwesome,m.str("name").ifBlank {m.str("id")},m.str("provider")+" · "+m.str("id"),
                            current?.str("id")==m.str("id") && current.str("provider")==m.str("provider")) {
                            vm.send("set_model","provider" to m.str("provider"),"modelId" to m.str("id")); close()
                        }
                    }
                }
                "settings" -> {
                    item {
                        Group {
                            Option(icons.Dns,"Servidores",vm.server.name+" · "+vm.server.host){vm.pickServer=true}
                            Option(icons.Terminal,"Modo nativo","Pi o Bash en "+vm.project,tone=Mint){vm.show("native")}
                            ProjectLinks(vm)
                            Option(icons.Palette,"Tema","Apariencia, color de acento y avatar de llamada"){vm.show("theme")}
                        }
                        Section("Agente")
                        Group {
                            Option(icons.Insights,"Uso y créditos",s.optJSONObject("model")?.str("provider").orEmpty()){vm.show("usage")}
                            Option(icons.Hub,"Proveedores","Claves de API, OAuth y modelos locales"){vm.show("providers")}
                            Option(icons.Tune,"Ajustes de Pi","Preferencias globales del servidor"){vm.show("preferences")}
                            Option(icons.AutoAwesome,"Modelo",vm.model){vm.show("models")}
                            Option(icons.Psychology,"Razonamiento",s.str("level")){vm.show("thinking")}
                        }
                        Section("Sesión")
                        Group {
                            Option(icons.List,"Cola de mensajes"){vm.show("queue")}
                            Option(icons.Terminal,"Acciones y comandos"){vm.show("commands")}
                            Option(icons.Refresh,"Recargar Pi","Volver a abrir la sesión actual"){vm.reloadPi()}
                        }
                        if(vm.voiceAvailable) {
                            Section("Dictado local")
                            Group {
                                Option(icons.MicNone,"Rápido",if (vm.voiceStream) "Nemotron · En directo" else "Detección automática",!vm.precise) { vm.voiceQuality(false) }
                                Option(icons.RecordVoiceOver,"Mayor precisión","Whisper Turbo · Español · Requiere más tiempo",vm.precise) { vm.voiceQuality(true) }
                                if (vm.callAgentAvailable) {
                                    Toggle("Mostrar botón de llamada",vm.showCallButton,vm::displayCallButton)
                                }
                            }
                        }
                        Section("Conversación")
                        Group {
                            CompletionAlertSetting(vm)
                            Option(icons.DriveFileRenameOutline,"Cambiar nombre"){choose("name")}
                            Option(icons.Insights,"Uso y coste"){vm.show("stats")}
                            Option(icons.AccountTree,"Árbol de sesión","Ver el historial de Pi"){vm.show("tree")}
                            Option(icons.AccountTree,"Crear una rama","Partir de una pregunta anterior"){vm.show("fork")}
                            Option(icons.ContentCopy,"Duplicar conversación"){vm.send("clone");close()}
                            Option(icons.Compress,"Compactar contexto"){choose("compact")}
                            Option(icons.FileDownload,"Exportar HTML al servidor"){vm.send("export_html");close()}
                        }
                        Section("Automatización")
                        Group {
                            Toggle("Compactación automática",s.optBoolean("auto")) {vm.send("set_auto_compaction","enabled" to it)}
                            Toggle("Reintentos automáticos",s.optBoolean("autoRetry",true)) {vm.send("set_auto_retry","enabled" to it)}
                        }
                        Section("Conexión")
                        Group {
                            Option(icons.Refresh,vm.server.host,"Tailscale · Reconectar"){close();vm.connect()}
                            Option(icons.Logout,"Desvincular este móvil",tone=Red){choose("forget")}
                        }
                    }
                }
                "theme" -> item { ThemeOptions(editAvatar) }
                "queue" -> {
                    item {
                        Section("Si Pi está trabajando")
                        Group {
                            Option(icons.SubdirectoryArrowRight,"Redirigir","Dar la indicación durante el turno",vm.mode=="steer"){vm.mode="steer"}
                            Option(icons.Schedule,"Poner en cola","Enviar cuando Pi termine",vm.mode=="followUp"){vm.mode="followUp"}
                        }
                        Section("Agrupar indicaciones")
                        Group {
                            Toggle("Redirecciones juntas",s.str("steering")=="all") {
                                vm.send("set_steering_mode","mode" to if(it) "all" else "one-at-a-time")
                            }
                            Toggle("Mensajes en cola juntos",s.str("follow")=="all") {
                                vm.send("set_follow_up_mode","mode" to if(it) "all" else "one-at-a-time")
                            }
                        }
                        if(s.strings("queued").isNotEmpty()) Option(icons.Undo,"Recuperar en el borrador","Retira los mensajes pendientes: solo se recupera el texto"){vm.send("clear_queue")}
                        Section("Pendientes · "+s.strings("queued").size)
                    }
                    items(s.strings("queued")) {Text(it,Modifier.padding(14.dp),color=Ink)}
                }
                "thinking" -> {
                    val levels = listOf("off" to "Desactivado","minimal" to "Mínimo","low" to "Bajo",
                        "medium" to "Medio","high" to "Alto","xhigh" to "Muy alto","max" to "Máximo").filter { !s.has("levels") || it.first in s.strings("levels") }
                    item {Section("Niveles compatibles con "+vm.model)}
                    item {
                        Group {
                            levels.forEach { (key,title) ->
                                Option(icons.Psychology,title,key,s.str("level")==key) {
                                    vm.send("set_thinking_level","level" to key); close()
                                }
                            }
                        }
                    }
                }
                "commands" -> {
                    item {
                        Group {
                            Option(icons.CreateNewFolder,"Nuevo proyecto","Elegir o crear una carpeta",tone=Mint){vm.pickFolder()}
                            Option(icons.Terminal,"Modo nativo","Pi o terminal Bash",tone=Mint){vm.show("native")}
                            ProjectLinks(vm)
                            Option(icons.Code,"Ejecutar un comando","! incluye la salida en el contexto. !! la excluye.") {
                                vm.draft="!"; close()
                            }
                        }
                        Section("Agente")
                        Group {
                            Option(icons.Hub,"Proveedores","/login · /logout"){vm.show("providers")}
                            Option(icons.AutoAwesome,"Elegir modelo","/model"){vm.show("models")}
                            Option(icons.Tune,"Todas las opciones","/settings"){vm.show("settings")}
                        }
                        Section("Conversación")
                        Group {
                            Option(icons.FolderOpen,"Cambiar proyecto"){vm.show("projects")}
                            Option(icons.Insights,"Uso de la sesión","/session"){vm.show("stats")}
                            Option(icons.AccountTree,"Crear una rama","/fork"){vm.show("fork")}
                            Option(icons.Compress,"Compactar contexto","/compact"){choose("compact")}
                        }
                        if (vm.commands.isNotEmpty()) Section("Extensiones, habilidades y plantillas")
                    }
                    items(vm.commands) {cmd ->
                        Option(icons.Bolt,"/"+cmd.str("name"),cmd.str("description")) {
                            vm.draft="/"+cmd.str("name")+" "; close()
                        }
                    }
                }
                "tree" -> {
                    item {Section("Últimas entradas · Vista de lectura")}
                    items(vm.tree) {entry ->
                        val color = if(entry.optBoolean("current")) Mint else Ink
                        Column(Modifier.padding(start=(entry.optInt("depth").coerceAtMost(5)*16+12).dp,
                            end=10.dp,top=10.dp,bottom=10.dp)) {
                            Text(entry.str("role")+" · "+entry.str("id"),fontSize=12.sp,color=Muted)
                            Text(entry.str("text"),fontSize=15.sp,color=color,maxLines=3,overflow=TextOverflow.Ellipsis)
                        }
                    }
                }
                "fork" -> {
                    item {Section(if(vm.branches.isEmpty()) "Aún no hay preguntas" else "Se abrirá la pregunta como borrador en otra rama")}
                    items(vm.branches) {entry ->
                        Option(icons.AccountTree,entry.str("text")) {vm.send("fork","entryId" to entry.str("entryId"));close()}
                    }
                }
                "usage" -> item { ProviderUsage(vm) }
                "stats" -> item {
                    Stats(vm.stats)
                    Text(if(vm.state.str("billing")=="subscription")
                        "El modelo activo usa una suscripción. El coste en céntimos de dólar es la estimación de Pi para toda la sesión. La cuota disponible se consulta por separado."
                    else "Pi estima el coste de todos los modelos de esta sesión en dólares. Sin una tarifa registrada, puede mostrar cero.",
                        color=Muted,fontSize=14.sp,lineHeight=19.sp,modifier=Modifier.padding(12.dp))
                    Option(icons.Insights,"Uso y créditos",vm.state.optJSONObject("model")?.str("provider").orEmpty()){vm.show("usage")}
                }
            }
        }
    }
}

@Composable
fun Stats(stats:JSONObject) {
    val tokens = stats.optJSONObject("tokens")
    val context = stats.optJSONObject("contextUsage")
    if (tokens == null) {Section("Consultando a Pi…");return}
    val details = listOf(
        "Preguntas" to stats.str("userMessages"),
        "Respuestas" to stats.str("assistantMessages"),
        "Herramientas" to stats.str("toolCalls"),
        "Tokens de entrada" to tokens.str("input"),
        "Tokens de salida" to tokens.str("output"),
        "Tokens en caché" to tokens.str("cacheRead"),
        "Contexto utilizado" to contextPercent(context),
        "Tokens en contexto" to (context?.let {if(it.isNull("tokens")) "—" else "%,d".format(it.optLong("tokens"))} ?: "—"),
        "Ventana del modelo" to (context?.let {if(it.isNull("contextWindow")) "—" else "%,d".format(it.optLong("contextWindow"))} ?: "—"),
        "Coste en céntimos" to sessionCents(stats),
        "Coste estimado" to (if(stats.isNull("cost")) "—" else "%.5f USD".format(stats.optDouble("cost")))
    )
    Group {
        details.forEach { (key,value) ->
            Row(Modifier.fillMaxWidth().padding(14.dp)) {
                Text(key,color=Muted,modifier=Modifier.weight(1f))
                Text(value,color=Ink,fontFamily=FontFamily.Monospace)
            }
        }
    }
}
