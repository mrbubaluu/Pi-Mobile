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
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import android.view.WindowManager
import androidx.compose.ui.platform.LocalView

private val names=mapOf("ask" to "Preguntar","always" to "Siempre","never" to "Nunca",
    "all" to "Todos","one-at-a-time" to "Uno a uno","auto" to "Automático","dark" to "Oscuro",
    "light" to "Claro","none" to "Ninguna","tree" to "Árbol","fork" to "Rama",
    "default" to "Predeterminado","no-tools" to "Sin herramientas","user-only" to "Solo usuario",
    "labeled-only" to "Con etiqueta","off" to "Desactivado","minimal" to "Mínimo","low" to "Bajo",
    "medium" to "Medio","high" to "Alto","xhigh" to "Muy alto","max" to "Máximo",
    "true" to "Activado","false" to "Desactivado","header" to "Solo cabecera","regular" to "Clásico",
    "fullscreen" to "Pantalla completa","streaming" to "Durante la respuesta","final" to "Al terminar",
    "idle" to "También en reposo","hidden" to "Oculta","transcript" to "Transcripción","resume-hint" to "Cómo reanudar")

fun LazyListScope.management(vm:Chat,page:String,query:String,change:(String)->Unit) {
    when(page) {
        "native" -> {
            item {
                Intro(icons.Terminal,"Terminal del servidor",vm.project+" · Pi "+vm.piVersion)
                Spacer(Modifier.height(10.dp))
                Group {
                    Option(icons.AutoAwesome,"Abrir Pi en esta sesión","Interfaz interactiva de Pi",tone=Mint){vm.native()}
                    Option(icons.Terminal,"Abrir terminal Bash","Ejecutar comandos sin Pi con tu usuario del servidor"){vm.native(shell=true)}
                }
                Section("Comandos de Pi")
                Text("Elige uno para prepararlo. Pulsa Intro para ejecutarlo.",color=Muted,
                    fontSize=14.sp,lineHeight=19.sp,modifier=Modifier.padding(start=10.dp,bottom=12.dp))
                Search("Buscar comandos",query,change)
            }
            items(vm.nativeCommands.filter { it.str("name").contains(query,true) }) {cmd ->
                Option(icons.Keyboard,"/"+cmd.str("name"),nativeHint(cmd)) {vm.native("/"+cmd.str("name"))}
            }
        }
        "providers" -> {
            item {
                Group {
                    Option(icons.AddCircleOutline,"Añadir proveedor personalizado","Ollama u otra API compatible",tone=Mint) {
                        vm.edit(JSONObject(),"provider")
                    }
                }
                Section("Acceso a proveedores")
            }
            items(vm.providers.filter { (it.str("name")+" "+it.str("id")).contains(query,true) }) {p->
                val active = p.optBoolean("stored")
                val method=when {
                    active -> "Credencial guardada en Pi"
                    p.str("source").isNotBlank() -> "Configurado en el servidor"
                    p.optBoolean("oauth") && p.optBoolean("api") -> "OAuth o clave de API"
                    p.optBoolean("oauth") -> "OAuth"
                    p.optBoolean("api") -> "Clave de API"
                    else -> "Autenticación del entorno"
                }
                Option(if(active) icons.Verified else icons.Hub,p.str("name"),method,active) {vm.edit(p,"provider")}
            }
        }
        "preferences" -> {
            item {Intro(icons.Tune,"Preferencias globales","Recarga Pi al terminar para aplicar los cambios al chat.")}
            vm.preferences.filter { (it.str("label")+" "+it.str("id")+" "+it.str("group")).contains(query,true) }
                .groupBy {it.str("group")}.forEach { (group,fields)->
                    item(key=group) {
                        Section(group)
                        Group {
                            fields.forEachIndexed { index,f ->
                                if(index>0) HorizontalDivider(Modifier.padding(horizontal=16.dp),color=Edge.copy(.65f))
                                Preference(vm,f)
                            }
                        }
                    }
                }
        }
    }
}

@Composable
private fun Preference(vm:Chat,f:JSONObject) {
    if(f.str("kind")=="switch") {
        Toggle(f.str("label"),f.optBoolean("value")) {
            vm.manage("preference","key" to f.str("id"),"value" to it)
        }
    } else {
        val value=f.str("value")
        val hint=when {
            f.optBoolean("secret") && f.optBoolean("configured") -> "Configurado · valor oculto"
            f.str("id")=="markdown.codeBlockIndent" -> value.length.toString()+" caracteres"
            value.isBlank() -> "Predeterminado"
            else -> names[value] ?: value
        }
        Option(icons.Tune,f.str("label"),hint) {vm.edit(f,"preference")}
    }
}

private fun nativeHint(cmd:JSONObject):String = when(cmd.str("name")) {
    "settings"->"Preferencias originales"
    "thinking"->"Nivel de razonamiento"
    "bug"->"Enviar un informe a los desarrolladores de Pi"
    "model"->"Elegir modelo"
    "scoped-models"->"Modelos que se alternan con Ctrl+P"
    "export"->"Exportar HTML o JSONL"
    "import"->"Importar un archivo de sesión"
    "share"->"Compartir en Radius o GitHub"
    "copy"->"Copiar en el servidor"
    "name"->"Renombrar el chat"
    "session"->"Información de la sesión"
    "changelog"->"Novedades de Pi"
    "hotkeys"->"Atajos de teclado"
    "fork"->"Bifurcar desde una pregunta"
    "clone"->"Duplicar la rama"
    "tree"->"Navegar por el árbol"
    "trust"->"Confiar en una carpeta"
    "login"->"Conectar proveedor"
    "logout"->"Desconectar proveedor"
    "new"->"Nueva conversación"
    "compact"->"Compactar contexto"
    "resume"->"Reanudar otro chat"
    "reload"->"Recargar recursos y extensiones"
    "quit"->"Salir de Pi"
    else->cmd.str("description")
}

private val apiNames=linkedMapOf(
    "openai-completions" to "OpenAI · Chat Completions",
    "openai-responses" to "OpenAI · Responses",
    "anthropic-messages" to "Anthropic · Messages",
    "google-generative-ai" to "Google · Generative AI"
)

@Composable
private fun ApiPicker(api:String,select:(String)->Unit) {
    var expanded by remember { mutableStateOf(false) }
    Group {
        Row(Modifier.fillMaxWidth().clickable {expanded=!expanded}.padding(horizontal=16.dp,vertical=11.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Icon(icons.Link,null,tint=Muted,modifier=Modifier.size(21.dp))
            Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
                Text("Protocolo de la API",color=Muted,fontSize=13.sp,lineHeight=18.sp)
                Text(apiNames.getValue(api),color=Ink,fontSize=15.sp,lineHeight=21.sp,fontWeight=FontWeight.Medium)
            }
            Icon(if(expanded) icons.ExpandLess else icons.ExpandMore,null,tint=Muted)
        }
        if(expanded) apiNames.forEach { (id,title)->
            Option(icons.Code,title,selected=api==id) {select(id); expanded=false}
        }
    }
}

@Composable
fun ManageDialog(vm:Chat) {
    val obj=vm.selected
    val kind=vm.dialog
    val isSetting=kind=="preference"
    val auth=kind=="oauth"
    val custom=!isSetting && !auth && !obj.has("id")
    var id by remember(obj) { mutableStateOf(obj.str("id")) }
    var value by remember(obj,kind) { mutableStateOf(obj.str("value")) }
    var api by remember { mutableStateOf("openai-completions") }
    var url by remember { mutableStateOf("") }
    var models by remember { mutableStateOf("") }
    var reasoning by remember { mutableStateOf(false) }
    var revoke by remember { mutableStateOf(false) }
    val close={
        if(auth) vm.send("oauth_cancel")
        vm.saving=false
        vm.dialog=""
        vm.oauth=JSONObject()
        vm.manageError=""
    }
    val window=(LocalView.current.context as? android.app.Activity)?.window
    DisposableEffect(window) {
        val secure=WindowManager.LayoutParams.FLAG_SECURE
        val alreadySecure=window?.attributes?.flags?.and(secure)==secure
        window?.addFlags(secure)
        onDispose { if(!alreadySecure) window?.clearFlags(secure) }
    }
    androidx.activity.compose.BackHandler { if(!vm.saving || auth) close() }
    val title=when {
        isSetting->obj.str("label")
        custom->"Nuevo proveedor"
        revoke->"¿Cerrar sesión?"
        else->obj.str("name")
    }
    Page(title,back=close,enabled=!vm.saving || auth) {
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom=18.dp),
            verticalArrangement=Arrangement.spacedBy(15.dp)) {
                when {
                    isSetting -> {
                        Intro(icons.Tune,obj.str("group"),obj.str("id"))
                        if (id=="defaultProjectTrust") Text("Confiar siempre permite ejecutar extensiones locales de los proyectos.",color=Red,fontSize=14.sp)
                        if (obj.str("kind")=="choice") {
                            Group {
                                obj.strings("options").forEach {option->
                                    Option(if(option==value) icons.RadioButtonChecked else icons.RadioButtonUnchecked,
                                        names[option] ?: option,selected=option==value) {value=option}
                                }
                            }
                        } else {
                            val list=obj.str("kind")=="list"
                            Field(if(list)"Un elemento por línea" else "Valor",value,
                                secret=obj.optBoolean("secret"), multi=list,numeric=obj.str("kind")=="number") {value=it}
                            if(obj.has("max")) Text("De "+obj.optInt("min",0)+" a "+obj.optInt("max"),color=Muted)
                        }
                        TextButton(onClick={vm.manage("preference","key" to id,"value" to JSONObject.NULL)},enabled=!vm.saving,modifier=Modifier.fillMaxWidth().bubble()) {
                            Text("Restablecer valor de Pi")
                        }
                    }
                    custom -> {
                        Intro(icons.Hub,"Conexión","Pi usa esta dirección desde el servidor.")
                        Field("Identificador del proveedor",id,placeholder="mi-ollama",icon=icons.Badge) {
                            id=it.trim().lowercase()
                        }
                        Field("URL base",url,placeholder="http://localhost:11434/v1",icon=icons.Dns,uri=true){url=it}
                        ApiPicker(api){api=it}
                        HorizontalDivider(Modifier.padding(top=4.dp),color=Edge)
                        Text("Acceso y modelos",color=Ink,fontSize=17.sp,fontWeight=FontWeight.SemiBold,
                            modifier=Modifier.padding(start=5.dp))
                        Field("Clave de API · opcional",value,secret=true,placeholder="Sin clave para acceso local",icon=icons.Key){value=it}
                        Field("Modelos separados por comas",models,placeholder="qwen3, llama3.2",icon=icons.AutoAwesome){models=it}
                        Group { Toggle("Admite razonamiento",reasoning){reasoning=it} }
                    }
                    auth -> {
                        val flow=vm.oauth
                        val link=flow.str("url")
                        val browser=LocalUriHandler.current
                        Intro(icons.Lock,"Acceso con OAuth",if(flow.length()==0) "Preparando el acceso en Pi…" else "Completa el acceso con tu proveedor.")
                        SelectionContainer {Text(flow.str("message").ifBlank {flow.str("progress")},color=Muted)}
                        if(flow.str("code").isNotBlank()) SelectionContainer {Text(flow.str("code"),color=Mint,fontSize=24.sp)}
                        if (link.startsWith("https://")) {
                            Button(modifier=Modifier.fillMaxWidth().heightIn(min=50.dp),onClick={runCatching {browser.openUri(link)}.onFailure {vm.manageError="No hay navegador disponible"}}) {
                                Text("Abrir en el navegador")
                            }
                        }
                        flow.objects("options").forEach {opt->
                            Option(icons.Login,opt.str("label")) {vm.manage("oauth_answer","value" to opt.str("id"))}
                        }
                        if(flow.optBoolean("manual")) {
                            Text("Si el navegador no consigue volver a localhost, copia la URL completa de la barra y pégala aquí.",fontSize=14.sp)
                            Field("Código o URL de retorno",value,secret=true){value=it}
                        }
                    }
                    revoke -> Text("Se eliminará la credencial de "+obj.str("name")+" en Pi para todos los proyectos de esta cuenta.")
                    else -> {
                        val stored=obj.optBoolean("stored")
                        Intro(icons.Lock,if(stored) "Proveedor conectado" else "Conectar proveedor",
                            if(stored) "Guardar otro acceso sustituirá la credencial actual."
                            else "Pi guarda el acceso en tu servidor.")
                        if(obj.optBoolean("oauth")) {
                            Button(modifier=Modifier.fillMaxWidth().heightIn(min=52.dp),onClick={
                                vm.oauth=JSONObject()
                                vm.dialog="oauth"
                                vm.manage("oauth_begin","provider" to id)
                            },enabled=!vm.saving) {Text("Acceder con OAuth")}
                        }
                        if(obj.optBoolean("api")) Field("Clave de API",value,secret=true,icon=icons.Key,placeholder="Introduce tu clave"){value=it}
                        if(!obj.optBoolean("api") && !obj.optBoolean("oauth")) Text("Este proveedor utiliza las credenciales del entorno del servidor.")
                        if(stored) TextButton(onClick={revoke=true},modifier=Modifier.fillMaxWidth().bubble()) {Text("Cerrar sesión de Pi",color=Red)}
                    }
                }
        }
        if(vm.saving) LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=10.dp))
        if(vm.manageError.isNotBlank()) Text(vm.manageError,color=Red,fontSize=14.sp,maxLines=3,overflow=TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth().padding(vertical=10.dp),horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick=close,enabled=!vm.saving || auth,modifier=Modifier.weight(1f).height(50.dp)){Text("Cancelar")}
            if(isSetting || custom || revoke || (!auth && obj.optBoolean("api")) || (auth && vm.oauth.optBoolean("manual"))) Button(
                colors=ButtonDefaults.buttonColors(containerColor=if(revoke) Red else Ink,disabledContainerColor=Raised,disabledContentColor=Muted),
                modifier=Modifier.weight(1f).height(50.dp),
                enabled=vm.ready && !vm.saving && (revoke || isSetting || if(custom) id.isNotBlank() && url.isNotBlank() && models.isNotBlank() else value.isNotBlank()),
                onClick={
                    when {
                        auth -> vm.manage("oauth_answer","value" to value.trim())
                        isSetting -> vm.manage("preference","key" to id,"value" to value)
                        custom -> vm.manage("provider_add","provider" to id,"url" to url.trim(),"models" to models,
                            "api" to api,"reasoning" to reasoning,"key" to value)
                        revoke -> vm.manage("provider_logout","provider" to id)
                        else -> vm.manage("provider_key","provider" to id,"key" to value)
                    }
                }
            ){ Text(when {auth->"Enviar";revoke->"Cerrar sesión";else->"Guardar"}) }
        }
    }
}
