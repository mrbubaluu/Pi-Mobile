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
import android.app.Application
import android.content.Context
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.lifecycle.AndroidViewModel
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.UUID
import org.json.JSONArray

data class ServerProfile(val id:String,val name:String,val host:String,val cert:String) {
    companion object {
        val initial=ServerProfile("default","Servidor principal",BuildConfig.HOST,BuildConfig.CERT)

        fun importProfile(name:String,input:String):ServerProfile {
            val parts=input.filterNot(Char::isWhitespace).split('|')
            require(parts.size==3 && parts[0]=="pimobile-v1") {"Pega el perfil completo de pi-mobile profile"}
            val host=parts[1]
            val ip=host.substringBefore(':')
            val octets=ip.split('.').map {it.toIntOrNull() ?: -1}
            val port=host.substringAfter(':',"").toIntOrNull() ?: 0
            require(octets.size==4 && octets[0]==100 && octets[1] in 64..127 &&
                octets.all {it in 0..255} && port in 1..65535 && host==octets.joinToString(".")+":"+port) {
                "El perfil debe incluir una IPv4 de Tailscale y un puerto válido"
            }
            val cert=runCatching {
                val der=Base64.decode(parts[2],Base64.DEFAULT)
                val leaf=CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate
                leaf.checkValidity()
                require(leaf.subjectAlternativeNames?.any{it[0]==7 && it[1]==ip}==true)
                leaf.verify(leaf.publicKey)
                Base64.encodeToString(leaf.encoded,Base64.NO_WRAP)
            }.getOrElse {throw IllegalArgumentException("El certificado no es válido para la IP del perfil")}
            return ServerProfile(UUID.randomUUID().toString(),name.trim().take(40).ifBlank {ip},host,cert)
        }
    }
}

internal fun loadProfiles(context:Context):List<ServerProfile> {
    val saved=context.getSharedPreferences("pi-servers",Context.MODE_PRIVATE).getString("profiles",null)
        ?: return listOfNotNull(ServerProfile.initial.takeIf {it.cert.isNotBlank()})
    val data=JSONArray(saved)
    return List(data.length()) {i->
        val o=data.getJSONObject(i)
        ServerProfile(o.str("id"),o.str("name"),o.str("host"),o.str("cert"))
    }
}

// One live Chat per selected server. Replacing it also discards its pending
// callbacks, OAuth flow and terminal frames. The original Vault keeps its name.
class Fleet(app:Application):AndroidViewModel(app) {
    private val store=app.getSharedPreferences("pi-servers",Context.MODE_PRIVATE)
    var profiles by mutableStateOf(loadProfiles(app))
        private set
    private data class ActiveDraft(val session:String,val text:String,val images:List<DraftImage>)
    private val drafts=mutableMapOf<String,ActiveDraft>()
    private val selected=profiles.find {it.id==store.getString("active","")} ?: profiles.firstOrNull()
    var chat by mutableStateOf(selected?.let {Chat(app,it)})
        private set
    init { if(!store.contains("profiles")) persist() }
    private fun persist() {
        val data=JSONArray()
        for(p in profiles) data.put(JSONObject().put("id",p.id).put("name",p.name).put("host",p.host).put("cert",p.cert))
        store.edit().putString("profiles",data.toString()).putString("active",chat?.server?.id).apply()
    }
    fun add(name:String,data:String) {
        val p=ServerProfile.importProfile(name,data)
        require(profiles.none {it.host==p.host}) {"Ya existe ese servidor. Para cambiar el certificado, elimina antes el perfil anterior."}
        profiles=profiles+p
        select(p)
    }
    fun select(next:ServerProfile?) {
        val old=chat
        if(old!=null && next?.id==old.server.id) {
            old.pickServer=false
            if(old.current.isNotBlank()) old.sheet=""
            return
        }
        if(old!=null) {
            if(old.current.isNotBlank() && (old.draft.isNotBlank() || old.attachments.isNotEmpty()))
                drafts[old.server.id]=ActiveDraft(old.current,old.draft,old.attachments)
            old.deactivate()
        }
        chat=next?.let {profile->
            Chat(getApplication(),profile).also {vm->
                drafts.remove(profile.id)?.let {(id,text,images)->vm.restoreDraft(id,text,images)}
            }
        }
        persist()
    }
    fun remove(profile:ServerProfile) {
        profiles=profiles.filterNot {it.id==profile.id}
        if(chat?.server?.id==profile.id) select(profiles.firstOrNull()) else persist()
        drafts.remove(profile.id)
        Vault(getApplication(),profile.id).clear()
        CompletionNotifications.schedule(getApplication())
    }
    internal fun openCompleted(profileId:String,project:String,session:String) {
        val profile=profiles.find {it.id==profileId} ?: return
        if (chat?.server?.id!=profileId && chat?.canChangeServer==false) {
            chat?.notice="Termina la llamada o el envío para cambiar de servidor"
            return
        }
        select(profile)
        chat?.openCompleted(project,session)
    }
    override fun onCleared() {chat?.deactivate()}
}

@Composable
fun FleetScreen(fleet:Fleet) {
    val vm=fleet.chat
    key(vm?.server?.id) {
        when {
            vm==null || vm.pickServer -> ServerPicker(fleet)
            vm.paired -> Conversation(vm)
            else -> Pairing(vm)
        }
    }
}

@Composable
private fun ServerPicker(fleet:Fleet) {
    val vm=fleet.chat
    var adding by remember { mutableStateOf(fleet.profiles.isEmpty()) }
    var remove by remember { mutableStateOf<ServerProfile?>(null) }
    var error by remember { mutableStateOf("") }
    val back={
        if(adding && fleet.profiles.isNotEmpty()) adding=false else if(vm!=null) vm.pickServer=false
        error=""
    }
    BackHandler(enabled=vm!=null,onBack=back)
    Page(if(adding) "Añadir servidor" else "Servidores",back=back,enabled=vm!=null) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom=18.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)) {
            if(adding) {
                var name by remember {mutableStateOf("")}
                var data by remember {mutableStateOf("")}
                Intro(icons.Dns,"Conectar por Tailscale","En el nuevo servidor, ejecuta esta orden y copia el resultado.")
                Group { CodeBlock("Perfil del servidor","~/.local/bin/pi-mobile profile",Mint) }
                Field("Nombre",name,placeholder="Servidor de casa",icon=icons.Dns){name=it.take(40)}
                Field("Perfil de conexión",data,multi=true,placeholder="pimobile-v1|100.…"){data=it.take(12000);error=""}
                Text("Usa solo perfiles de tus propios equipos. Después introduce el código de ocho dígitos que genera pi-mobile pair.",
                    color=Muted,fontSize=14.sp,lineHeight=20.sp)
                if(error.isNotBlank()) Text(error,color=Red,fontSize=14.sp)
                Button(enabled=data.isNotBlank(),modifier=Modifier.fillMaxWidth().height(52.dp),onClick={
                    runCatching {fleet.add(name,data)}.onFailure {error=it.message?:"Perfil no válido"}
                }) {Text("Guardar y conectar")}
            } else {
                Intro(icons.Dns,"Tus equipos","Cada servidor tiene sus propios chats, proyectos y credenciales.")
                if(vm?.canChangeServer==false) Text("Espera a que termine el envío, la grabación o el cambio de sesión.",color=Muted)
                Group {
                    fleet.profiles.forEach { p->
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Box(Modifier.weight(1f)) {
                                Option(icons.Dns,p.name,p.host,p.id==vm?.server?.id) {
                                    if(vm?.canChangeServer!=false) fleet.select(p)
                                }
                            }
                            Action(icons.DeleteOutline,"Eliminar "+p.name,Muted,enabled=vm?.canChangeServer!=false) {remove=p}
                        }
                    }
                }
                Button(onClick={adding=true},enabled=vm?.canChangeServer!=false,modifier=Modifier.fillMaxWidth().height(52.dp)) {
                    Icon(icons.Add,null)
                    Text("Añadir servidor",Modifier.padding(start=8.dp))
                }
                Section("Vincular otro móvil")
                Text("En el otro Android, instala Pi Mobile y añade el perfil del mismo servidor. Genera un código nuevo para cada móvil.",
                    color=Muted,fontSize=14.sp,lineHeight=20.sp)
                Group {CodeBlock("Código de un solo uso","~/.local/bin/pi-mobile pair",Mint)}
            }
        }
    }
    remove?.let {profile->
        AlertDialog(onDismissRequest={remove=null},containerColor=Surface,
            title={Text("¿Eliminar "+profile.name+"?")},
            text={Text("Se borrará el perfil de este móvil. Los datos del servidor y los demás dispositivos se conservan.")},
            dismissButton={TextButton(onClick={remove=null}){Text("Cancelar")}},
            confirmButton={TextButton(onClick={remove=null;fleet.remove(profile)}){Text("Eliminar",color=Red)}})
    }
}
