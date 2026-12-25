package dev.pimobile

import android.app.Application
import android.net.Uri
import android.util.LruCache
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import okhttp3.*
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import javax.net.ssl.SSLException

fun JSONObject.str(key:String) = if (isNull(key)) "" else optString(key)
fun JSONObject.objects(key:String) = optJSONArray(key).let { a ->
    List(a?.length() ?: 0) { a!!.getJSONObject(it) }
}
fun JSONObject.strings(key:String) = optJSONArray(key).let { a ->
    List(a?.length() ?: 0) { a!!.getString(it) }
}

class Chat(app: Application,val server:ServerProfile=ServerProfile.initial) : AndroidViewModel(app) {
    private val vault = Vault(app,server.id)
    private val client by lazy { pinnedClient(server.cert) }
    private var latestCompletionCursor by mutableStateOf("")
    val completionAlertsAvailable get() = CompletionNotifications.validCursor(latestCompletionCursor)
    var completionAlerts by mutableStateOf(vault.prefs.getBoolean(CompletionNotifications.PREF,false))
        private set
    private var completedChatTarget:Pair<String,String>?=null
    fun changeCompletionAlerts(enabled:Boolean) {
        if (enabled && !completionAlertsAvailable) return
        CompletionNotifications.enable(vault,latestCompletionCursor.takeIf {enabled})
        completionAlerts=enabled
        CompletionNotifications.schedule(getApplication())
        if(enabled) refreshCompletions()
    }
    private fun refreshCompletions() {
        if (completionAlerts && server.cert.isNotBlank()) viewModelScope.launch {
            CompletionNotifications.refresh(getApplication(),server,client)
        }
    }
    internal fun openCompleted(project:String, id:String) {
        if (ready && current==id) { sheet=""; pickServer=false; return }
        if (ready) open(project,id) else if (paired) completedChatTarget=project to id
    }
    var pickServer by mutableStateOf(false)
    var voiceAvailable by mutableStateOf(true)
    internal var voiceStream by mutableStateOf(false)
    internal var voicePreview by mutableStateOf("")
    internal var speech: SpeechPipe? = null
        private set
    internal fun sendVoicePacket(msg: JSONObject): Boolean {
        val ws = socket ?: return false
        if (!ready || msg.str("session") != current || (ws.queueSize() > 200000 && msg.str("op") != "cancel")) return false
        return ws.send(msg.toString())
    }
    var callAgentAvailable by mutableStateOf(false)
    var chatImagesAvailable by mutableStateOf(false)
        private set
    val modelAcceptsImages get() = "image" in state.optJSONObject("model")?.strings("input").orEmpty()
    internal var attachments by mutableStateOf(emptyList<DraftImage>())
        private set
    var preparingImages by mutableStateOf(false)
        private set
    private val savedAttachments = LruCache<String,List<DraftImage>>(6)
    var chatFilesAvailable by mutableStateOf(false)
        private set
    internal var files by mutableStateOf(emptyList<DraftFile>())
        private set
    var uploadingFiles by mutableStateOf(false)
        private set
    private var fileUpload:Job? = null
    private val savedFiles = mutableMapOf<String,List<DraftFile>>()
    var deleteSessionsAvailable by mutableStateOf(false)
        private set
    private var deleteRequest by mutableStateOf("")
    val deletingSession get() = deleteRequest.isNotEmpty()
    var showCallButton by mutableStateOf(vault.prefs.getBoolean("showCallButton",true))
        private set
    fun displayCallButton(visible: Boolean) {
        showCallButton = visible
        vault.prefs.edit().putBoolean("showCallButton",visible).apply()
    }
    var piVersion by mutableStateOf("")
    var usage by mutableStateOf(JSONObject())
    var fetchingUsage by mutableStateOf(false)
    var workspace by mutableStateOf(ProjectBrowser(this))
        private set
    val picker=ProjectPicker(this)
    var projectPaths by mutableStateOf(JSONObject())
    var projectPathsReady by mutableStateOf(false)
    val canChangeServer get() = call == null && !recording && !transcribing && !sending && !starting && !saving &&
        !preparingImages && !uploadingFiles && !deletingSession
    private var token = vault.read()
    private var socket: WebSocket? = null
    private var retry: Job? = null
    private var delayMs = 1000L
    private var pending = ""
    private val drafts = mutableMapOf<String,String>()
    var paired by mutableStateOf(token != null)
    var connection by mutableStateOf("")
    var ready by mutableStateOf(false)
    var projects by mutableStateOf(emptyList<String>())
    var sessions by mutableStateOf(emptyList<JSONObject>())
    var state by mutableStateOf(JSONObject())
    var rows = mutableStateListOf<JSONObject>()
    var models by mutableStateOf(emptyList<JSONObject>())
    var commands by mutableStateOf(emptyList<JSONObject>())
    var questions by mutableStateOf(emptyList<JSONObject>())
    var branches by mutableStateOf(emptyList<JSONObject>())
    var tree by mutableStateOf(emptyList<JSONObject>())
    var stats by mutableStateOf(JSONObject())
    var more by mutableStateOf(false)
    var loadingOlder by mutableStateOf(false)
    var draft by mutableStateOf("")
    var mode by mutableStateOf("steer")
    var sheet by mutableStateOf("")
    var path by mutableStateOf(listOf<String>())
    var providers by mutableStateOf(emptyList<JSONObject>())
    var preferences by mutableStateOf(emptyList<JSONObject>())
    var nativeCommands by mutableStateOf(emptyList<JSONObject>())
    var selected by mutableStateOf(JSONObject())
    var oauth by mutableStateOf(JSONObject())
    var manageError by mutableStateOf("")
    var saving by mutableStateOf(false)
    var changedSettings by mutableStateOf(false)
    var starting by mutableStateOf(false)
    var nativeDraft = ""
    var terminalFrame by mutableStateOf<JSONObject?>(null)
    var terminalConnection by mutableIntStateOf(0)
    private var terminalFrames=false
    var dialog by mutableStateOf("")
    var notice by mutableStateOf("")
    var sending by mutableStateOf(false)
    var precise by mutableStateOf(vault.prefs.getBoolean("precise",false))
    fun voiceQuality(high:Boolean) {
        precise=high
        vault.prefs.edit().putBoolean("precise",high).apply()
    }
    var recording by mutableStateOf(false)
    var transcribing by mutableStateOf(false)
    var seconds by mutableIntStateOf(0)
    var levels = mutableStateListOf<Float>()
    private var recorder: Recorder? = null
    var call by mutableStateOf<VoiceCall?>(null)
        private set
    // The existing bridge doesn't tag binary replies. Keep ownership until the reply
    // arrives, even after hang-up. It must never enter a draft or another call.
    private var audioOwner by mutableStateOf<VoiceCall?>(null)
    val current get() = state.str("id")
    val project get() = state.str("project")
    val busy get() = state.optBoolean("active")
    val model get() = state.optJSONObject("model")?.str("name").orEmpty().ifBlank {
        state.optJSONObject("model")?.str("id") ?: "Modelo de Pi"
    }

    init { if (paired) connect() }

    fun connect(code:String = "") {
        endCall()
        stopRecording(false)
        transcribing = false
        voiceStream = false
        audioOwner = null
        retry?.cancel()
        fileUpload?.cancel()
        deleteRequest = ""
        socket?.cancel()
        socket = null
        ready = false
        terminalFrame=null
        connection = "Conectando…"
        if (server.cert.isEmpty()) { connection = "Falta el certificado del servidor"; return }
        val url = "wss://" + server.host + "/v1"
        socket = client.newWebSocket(Request.Builder().url(url).build(), object: WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val auth = JSONObject().put("type","auth").put("deviceName",android.os.Build.MODEL)
                if (code.isBlank()) auth.put("token", token) else auth.put("code",code)
                webSocket.send(auth.toString())
            }
            override fun onMessage(webSocket: WebSocket, text:String) {
                val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                viewModelScope.launch {
                    if (webSocket === socket) receive(msg)
                }
            }
            override fun onClosing(webSocket: WebSocket, code:Int, reason:String) {
                webSocket.close(1000,null)
                disconnected(webSocket,code)
            }
            override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?) {
                disconnected(webSocket,if(t is SSLException) 4004 else 0)
            }
        })
    }

    private fun disconnected(ws:WebSocket,code:Int) {
        viewModelScope.launch {
            if (ws !== socket) return@launch
            endCall()
            stopRecording(false)
            audioOwner = null
            socket = null
            ready = false
            sending = false
            fileUpload?.cancel()
            if (deletingSession) {
                deleteRequest = ""
                manageError = "Se perdió la conexión. Revisa el historial antes de volver a borrar."
            }
            starting = false
            saving = false
            if(dialog=="oauth") { dialog=""; oauth=JSONObject(); notice="Se interrumpió el acceso al proveedor" }
            loadingOlder = false
            transcribing = false
            fetchingUsage=false
            workspace.disconnect()
            picker.disconnect()
            if (code == 4003) {
                forget()
                connection = "Código incorrecto, caducado o acceso revocado"
            } else if (code == 4004) connection = "No se pudo verificar el certificado"
            else if (!paired) connection = "Servidor inaccesible. Comprueba Tailscale."
            else {
                connection = "Sin conexión · Reintentando…"
                retry = viewModelScope.launch {
                    delay(delayMs)
                    delayMs = (delayMs*2).coerceAtMost(30000)
                    connect()
                }
            }
        }
    }

    internal fun restoreDraft(id:String,text:String,images:List<DraftImage>) {
        drafts[id]=text
        if (images.isNotEmpty()) savedAttachments.put(id,images)
    }

    internal fun attachImages(session:String, uris:List<Uri>, temporary:File?=null) {
        val room = MaxChatImages - attachments.size
        if (session.isBlank() || session != current || !ready || !chatImagesAvailable || !modelAcceptsImages ||
            !canChangeServer || state.optBoolean("native") || state.optBoolean("terminalLocked") || uris.isEmpty() || room <= 0) {
            temporary?.delete()
            return
        }
        val ws = socket
        val resolver = getApplication<Application>().contentResolver
        preparingImages = true
        viewModelScope.launch {
            try {
                val images = withContext(Dispatchers.IO) {
                    uris.take(room).mapNotNull { uri -> runCatching { prepareChatImage(resolver,uri) }.getOrNull() }
                }
                if (socket !== ws || !ready || current != session) return@launch
                attachments = attachments + images
                if (images.size < minOf(room, uris.size)) notice = "No se pudieron adjuntar todas las imágenes (máximo 24 MiB por archivo de origen)"
                else if (uris.size > room) notice = "Puedes adjuntar hasta tres imágenes por mensaje"
            } finally { preparingImages = false }
        }.invokeOnCompletion { temporary?.delete() }
    }
    internal fun attachFiles(session:String,uris:List<Uri>) {
        val ws = socket ?: return
        val key = token ?: return
        val room = MaxChatFiles - files.size
        if (session.isBlank() || session != current || !ready || !chatFilesAvailable || !canChangeServer || room <= 0 ||
            state.optBoolean("native") || state.optBoolean("terminalLocked") || uris.isEmpty()) return
        val resolver = getApplication<Application>().contentResolver
        uploadingFiles = true
        fileUpload = viewModelScope.launch {
            try {
                var error = ""
                for (uri in uris.take(room)) {
                    try {
                        val file = uploadChatFile(client,server.host,key,session,resolver,uri)
                        if (ws !== socket || !ready || session != current) return@launch
                        files = files + file
                    } catch (e:CancellationException) { throw e }
                    catch (e:Exception) {
                        error = if (e is UploadError) e.message.orEmpty() else "No se pudo subir el archivo"
                    }
                }
                if (ws === socket && session == current) {
                    if (error.isNotEmpty()) notice = error
                    else if (uris.size > room) notice = "Puedes adjuntar hasta tres archivos por mensaje"
                }
            } finally { uploadingFiles = false }
        }
    }
    internal fun removeFile(file:DraftFile) {
        if (!sending && !uploadingFiles) files = files - file
    }
    internal fun removeImage(image:DraftImage) {
        if (!sending && !preparingImages) attachments = attachments - image
    }
    internal suspend fun loadImage(path:String):ChatImageResult {
        val key = token ?: return ChatImageResult()
        if (!privateImagePath.matches(path)) return ChatImageResult()
        val request = Request.Builder().url("https://${server.host}$path").header("Authorization","Bearer $key").build()
        return downloadChatImage(client,request)
    }

    fun forget() {
        endCall()
        audioOwner = null
        retry?.cancel()
        socket?.close(1000,null)
        socket = null
        vault.clear()
        completionAlerts=false
        latestCompletionCursor=""
        completedChatTarget=null
        CompletionNotifications.schedule(getApplication())
        picker.disconnect()
        projects=emptyList()
        projectPaths=JSONObject()
        projectPathsReady=false
        workspace=ProjectBrowser(this)
        usage=JSONObject()
        token = null
        paired = false
        ready = false
        state = JSONObject()
        terminalFrame=null
        nativeDraft=""
        rows.clear()
        sessions = emptyList()
        questions = emptyList()
        providers = emptyList()
        preferences = emptyList()
        oauth = JSONObject()
        selected = JSONObject()
        path = emptyList()
        models = emptyList()
        drafts.clear()
        savedAttachments.evictAll()
        attachments = emptyList()
        fileUpload?.cancel()
        savedFiles.clear()
        files = emptyList()
        chatImagesAvailable = false
        chatFilesAvailable = false
        deleteSessionsAvailable = false
        deleteRequest = ""
        draft = ""
        sheet = ""
        dialog = ""
        connection = ""
        stopRecording(false)
    }

    fun send(type:String, vararg fields:Pair<String,Any>) {
        val msg = JSONObject().put("type",type).put("session",current)
        fields.forEach { (k,v) -> msg.put(k,v) }
        if (socket?.send(msg.toString()) != true) {
            notice = "Sin conexión con el servidor"
            if(type=="workspace") workspace.disconnect()
            if(type=="project_dir") picker.disconnect()
            if(type=="delete_session") { deleteRequest=""; manageError=notice }
            sending = false
        }
    }
    fun open(project:String, id:String="") {
        if (call != null || audioOwner != null || recording || transcribing || sending || uploadingFiles || deletingSession) {
            notice = "Termina la llamada o espera a que termine el envío"
            return
        }
        sheet = ""
        dialog = ""
        ready = false
        connection = "Abriendo Pi…"
        send("open","project" to project,"id" to id)
    }
    internal fun canDelete(item:JSONObject) = ready && canChangeServer && audioOwner == null && deleteSessionsAvailable &&
        (if (item.str("id") == current) !busy else !item.optBoolean("active"))

    internal fun deleteSession(item:JSONObject) {
        if (!canDelete(item)) return
        manageError = ""
        deleteRequest = UUID.randomUUID().toString()
        send("delete_session","project" to item.str("project"),"id" to item.str("id"),"request" to deleteRequest)
    }

    fun submit() {
        if (call != null || !ready || sending || preparingImages || uploadingFiles || deletingSession ||
            (draft.isBlank() && attachments.isEmpty() && files.isEmpty())) return
        val message = draft.trim()
        if (attachments.isNotEmpty() && (!chatImagesAvailable || !modelAcceptsImages)) {
            notice = "Selecciona un modelo que admita imágenes o quita las imágenes adjuntas"
            return
        }
        if (files.isNotEmpty() && !chatFilesAvailable) {
            notice = "El servidor no admite archivos adjuntos. Quítalos para continuar."
            return
        }
        if ((attachments.isNotEmpty() || files.isNotEmpty()) && (message.startsWith("!") || message.startsWith("/"))) {
            notice = "Envía el comando y los adjuntos por separado"
            return
        }
        if (message.startsWith("!")) { dialog = "shell"; return }
        if (message.startsWith("/")) {
            val cmd = message.substringBefore(" ")
            val arg = message.substringAfter(" ", "").trim()
            when (cmd) {
                "/new" -> { draft = ""; open(project); return }
                "/project" -> { draft="";pickFolder(arg.ifBlank {"~"});return }
                "/model" -> { draft = ""; show("models"); return }
                "/resume" -> { draft = ""; show("chats"); return }
                "/settings" -> { draft = ""; show("settings"); return }
                "/usage" -> {draft="";show("usage");return}
                "/git","/ide","/files" -> {draft="";show(if(cmd=="/git") "git" else "files");return}
                "/thinking" -> {
                    if(arg.isBlank()) show("thinking")
                    else if(arg in state.strings("levels")) send("set_thinking_level","level" to arg)
                    else { notice="Nivel no disponible para este modelo"; return }
                    draft=""
                    return
                }
                "/session" -> { draft = ""; show("stats"); return }
                "/compact" -> {
                    if (arg.isBlank()) dialog = "compact" else send("compact","instructions" to arg)
                    draft = ""
                    return
                }
                "/fork" -> { draft = ""; show("fork"); return }
                "/tree" -> { draft = ""; show("tree"); return }
                "/clone" -> { draft = ""; send("clone"); return }
                "/name" -> {
                    if (arg.isBlank()) dialog = "name" else send("set_session_name","name" to arg)
                    draft = ""
                    return
                }
                "/export" -> { draft = ""; send("export_html"); return }
                "/help" -> { draft = ""; show("commands"); return }
                "/login","/logout" -> { draft = ""; show("providers");return }
                "/reload" -> { draft=""; reloadPi();return }
                "/bug","/scoped-models","/trust","/import","/share","/hotkeys","/changelog","/quit" -> {
                    if (native(message)) draft=""
                    return
                }
                "/copy" -> {
                    val content=rows.lastOrNull { it.str("role")=="assistant" && it.str("text").isNotBlank() }?.str("text")
                    if(content!=null) {
                        getApplication<Application>().getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText("Pi",content))
                        notice="Respuesta copiada"
                    } else notice="No hay respuesta para copiar"
                    draft=""
                    return
                }
            }
        }
        pending = UUID.randomUUID().toString()
        sending = true
        val fields = buildList<Pair<String,Any>> {
            add("message" to message)
            add("mode" to mode)
            add("request" to pending)
            if (attachments.isNotEmpty()) add("images" to JSONArray(attachments.map(DraftImage::rpcContent)))
            if (files.isNotEmpty()) add("files" to JSONArray(files.map(DraftFile::id)))
        }
        send("prompt", *fields.toTypedArray())
    }
    fun pickFolder(location:String="~") {
        if(!canChangeServer) {
            sheet=""
            notice="Espera a que termine el envío o la grabación"
            return
        }
        show("newProject")
        picker.start(location)
    }
    fun show(page:String) {
        if (call != null) return
        path = if(sheet.isEmpty()) emptyList() else path+sheet
        manageError=""
        if(page=="git" || page=="files") {
            sheet="workspace"
            workspace.switch(if(page=="git") "Cambios" else "Archivos")
            return
        }
        sheet = page
        when (page) {
            "chats" -> send("list")
            "models" -> send("get_available_models")
            "fork" -> send("get_fork_messages")
            "tree" -> send("get_tree")
            "stats" -> send("get_session_stats")
            "usage" -> refreshUsage()
            "providers","preferences","native" -> send("admin")
        }
    }
    fun refreshUsage() {
        if(!ready || fetchingUsage) return
        fetchingUsage=true
        usage=JSONObject()
        send("provider_usage")
    }
    fun previous() {
        sheet=path.lastOrNull().orEmpty()
        path=path.dropLast(1)
        manageError=""
    }
    fun edit(item:JSONObject,kind:String) {
        selected=item
        manageError=""
        dialog=kind
    }
    fun manage(type:String,vararg fields:Pair<String,Any>) {
        if(!ready || saving) return
        manageError=""
        saving=true
        send(type,*fields)
    }
    fun native(initial:String="",shell:Boolean=false):Boolean {
        if (!canSwitch()) return false
        if(!terminalFrames) {
            sheet=""
            notice="Actualiza el servicio Pi Mobile del servidor para usar la terminal"
            return false
        }
        nativeDraft=initial
        notice=""
        terminalFrame=null
        sheet=""
        starting=true
        send("terminal_open","kind" to if(shell) "shell" else "pi")
        return true
    }
    private fun canSwitch():Boolean {
        if(!ready || busy || !canChangeServer) {
            sheet=""
            notice="Espera a que termine el turno o la grabación"
            return false
        }
        return true
    }
    fun reloadPi() {
        if(!canSwitch()) return
        sheet=""
        starting=true
        send("reload_pi")
    }
    fun older() {
        loadingOlder = true
        send("older","before" to rows.first().str("id"))
    }
    private fun updateProjects(msg:JSONObject) {
        projects=msg.strings("projects")
        projectPathsReady=msg.has("projectPaths")
        projectPaths=msg.optJSONObject("projectPaths")?:JSONObject()
    }
    private fun receive(msg:JSONObject) {
        when (msg.str("type")) {
            "welcome" -> {
                terminalFrames=msg.optBoolean("terminalFrames")
                voiceAvailable=msg.optBoolean("voice",true)
                voiceStream=msg.optBoolean("voiceStream")
                callAgentAvailable=msg.optBoolean("callAgent")
                chatImagesAvailable=msg.optBoolean("chatImages")
                chatFilesAvailable=msg.optBoolean("chatFiles")
                deleteSessionsAvailable=msg.optBoolean("deleteSessions")
                if (msg.has("token")) {
                    token = msg.str("token")
                    if (runCatching { vault.save(token!!) }.isFailure) {
                        forget()
                        connection = "No se pudo guardar la clave en Android"
                        return
                    }
                }
                paired = true
                latestCompletionCursor=msg.str("completionCursor")
                if(completionAlertsAvailable) refreshCompletions()
                updateProjects(msg)
                if(projects.isEmpty()) {
                    ready=true
                    connection="En línea"
                    sheet=""
                    pickFolder()
                    return
                }
                completedChatTarget?.let {(project,id)->
                    completedChatTarget=null
                    if(project in projects) { open(project,id); return }
                }
                val last = vault.prefs.getString("project","")
                val p = projects.firstOrNull { it == last } ?: projects.first()
                open(p,if (p == last) vault.prefs.getString("session","").orEmpty() else "")
            }
            "completions_changed" -> {
                latestCompletionCursor=msg.str("cursor")
                refreshCompletions()
            }
            "missing" -> open(msg.str("project"))
            "projects" -> updateProjects(msg)
            "project_dir" -> picker.receive(msg)
            "snapshot" -> {
                endCall()
                if(starting || state.optBoolean("native")) {
                    changedSettings=false
                    models=emptyList()
                }
                starting=false
                terminalFrame=null
                terminalConnection++
                val next = msg.getJSONObject("state")
                if (current != next.str("id")) {
                    stopRecording(false)
                    transcribing = false
                    if(project!=next.str("project")) workspace=ProjectBrowser(this)
                    drafts[current] = draft
                    draft = drafts[next.str("id")].orEmpty()
                    if (attachments.isNotEmpty()) savedAttachments.put(current,attachments)
                    attachments = savedAttachments.remove(next.str("id")).orEmpty()
                    fileUpload?.cancel()
                    if (files.isNotEmpty() && current.isNotBlank()) savedFiles[current] = files
                    files = savedFiles.remove(next.str("id")).orEmpty()
                    stats = JSONObject()
                    branches = emptyList()
                    tree = emptyList()
                }
                state = next
                next.optJSONObject("stats")?.let {stats=it}
                vault.prefs.edit().putString("project",project).putString("session",current).apply()
                questions = msg.objects("questions")
                commands = msg.objects("commands")
                rows.clear()
                rows.addAll(msg.objects("rows"))
                more = msg.optBoolean("more")
                ready = true
                loadingOlder = false
                connection = "En línea"
                delayMs = 1000
                completedChatTarget?.let {(project,id)->
                    completedChatTarget=null
                    if(project in projects && current!=id) open(project,id)
                }
            }
            "older" -> {
                rows.addAll(0,msg.objects("rows"))
                more = msg.optBoolean("more")
                loadingOlder = false
            }
            "state" -> {
                val next = msg.getJSONObject("state")
                if (current != next.str("id")) {
                    stopRecording(false)
                    transcribing = false
                }
                if (current != next.str("id") || next.optBoolean("native") || next.optBoolean("terminalLocked") || next.optBoolean("bash")) endCall()
                state = next
                state.optJSONObject("stats")?.let {stats=it}
                if(state.optBoolean("native")) starting=false
                questions = msg.objects("questions")
            }
            "terminal_frame" -> if(state.optBoolean("native")) terminalFrame=msg
            "admin" -> {
                piVersion=msg.str("version")
                providers=msg.objects("providers")
                preferences=msg.objects("preferences")
                nativeCommands=msg.objects("commands")
                if (msg.str("action")!="admin") {
                    saving=false
                    dialog=""
                    oauth=JSONObject()
                    changedSettings=true
                    manageError=""
                }
            }
            "oauth" -> {
                saving=false
                val next=JSONObject(oauth.toString())
                if(msg.has("url")) next.remove("options")
                msg.keys().forEach { k -> next.put(k,msg.get(k)) }
                oauth=next
            }
            "patch" -> for (row in msg.objects("rows")) {
                val i = rows.indexOfLast { it.str("id") == row.str("id") }
                call?.update(row, rows.getOrNull(i))
                if (i < 0) rows.add(row) else rows[i] = row
            }
            "prompt" -> if (msg.str("request") == pending) {
                sending = false
                draft = ""
                attachments = emptyList()
                files = emptyList()
            }
            "list" -> sessions = msg.objects("sessions")
            "session_deleted" -> {
                val id = msg.str("id")
                if (id.isBlank()) return
                if (msg.str("request") == deleteRequest) deleteRequest = ""
                sessions = sessions.filterNot { it.str("id") == id }
                drafts.remove(id)
                savedAttachments.remove(id)
                savedFiles.remove(id)
                if (current == id) {
                    val fallback = project
                    draft = ""
                    attachments = emptyList()
                    files = emptyList()
                    state = JSONObject()
                    rows.clear()
                    questions = emptyList()
                    stats = JSONObject()
                    workspace = ProjectBrowser(this)
                    branches = emptyList()
                    tree = emptyList()
                    more = false
                    vault.prefs.edit().remove("session").apply()
                    open(fallback)
                }
            }
            "get_available_models" -> models = msg.objects("models")
            "get_session_stats" -> stats = msg.getJSONObject("stats")
            "provider_usage" -> {fetchingUsage=false;usage=msg}
            "workspace" -> if(msg.str("session")==current) workspace.receive(msg)
            "clear_queue" -> {
                val recovered=msg.strings("messages")
                if(recovered.isNotEmpty()) draft=(listOf(draft)+recovered).filter {it.isNotBlank()}.joinToString("\n")
                notice="Mensajes recuperados en el borrador · "+recovered.size
                sheet=""
            }
            "get_fork_messages" -> branches = msg.objects("messages")
            "get_tree" -> tree = msg.objects("entries")
            "export_html" -> notice = "HTML guardado en " + msg.str("path")
            "call_prepare", "call_filter" -> if (msg.str("session") == current) call?.decision(msg)
            "voice_result" -> speech?.receive(msg)
            "transcript" -> {
                if (audioOwner != null) finishCallAudio(msg.str("text"))
                else if (transcribing && speech == null) {
                    transcribing = false
                    draft = (draft + " " + msg.str("text")).trim()
                }
            }
            "draft" -> draft = msg.str("text")
            "notice" -> notice = msg.str("text")
            "error" -> {
                if (msg.str("action") == "voice_stream") { speech?.receive(msg); return }
                starting=false
                if(msg.str("action") in listOf("admin","provider_key","provider_logout","provider_add","preference","oauth_begin","oauth_answer")) {
                    saving=false
                    manageError=msg.str("error")
                    if(dialog=="oauth") { dialog="";oauth=JSONObject() }
                    return
                }
                when (msg.str("action")) {
                    "delete_session" -> {
                        if (deleteRequest.isNotEmpty() && msg.str("request") == deleteRequest) {
                            deleteRequest = ""
                            if (sheet == "chats") manageError = msg.str("error") else notice = msg.str("error")
                        }
                        return
                    }
                    "project_dir" -> {picker.receive(msg);return}
                    "workspace" -> {workspace.receive(msg);return}
                    "provider_usage" -> {fetchingUsage=false;usage=JSONObject().put("error",msg.str("error")); return}
                    "call_prepare", "call_filter" -> { call?.decision(msg); return }
                    "audio" -> {
                        if (audioOwner != null) {
                            if (audioOwner !== call || msg.str("error").startsWith("No se ha detectado voz")) {
                                finishCallAudio("")
                                return
                            }
                            audioOwner = null
                            endCall()
                        } else transcribing = false
                    }
                    "older" -> loadingOlder = false
                    "prompt" -> if (msg.str("request") == pending) sending = false
                    "open" -> {
                        if(current.isBlank() && msg.has("lockedProject")) open(msg.str("lockedProject"))
                        else {ready=current.isNotBlank(); connection=if(ready) "En línea" else "Error al abrir Pi"}
                    }
                }
                notice = msg.str("error")
            }
        }
    }

    fun startCall() {
        if (!VoiceService.begin(this) { startCall(AndroidCallAudio(getApplication())) })
            notice = "No se pudo iniciar el servicio de voz"
    }
    internal fun startCall(audio: CallAudio) {
        if (!ready || !voiceAvailable || !callAgentAvailable || !showCallButton || !canChangeServer ||
            current.isBlank() || sheet.isNotEmpty() || dialog.isNotEmpty() ||
            state.optBoolean("native") || state.optBoolean("terminalLocked") || state.optBoolean("bash")) return
        if (audioOwner != null) { notice = "Espera al final del último audio"; return }
        val agent = VoiceCall(this, audio)
        call = agent
        speech = if (voiceStream) SpeechPipe(this, agent) else null
        agent.start(viewModelScope)
    }
    internal fun callAudio(agent: VoiceCall, pcm: ByteArray): Boolean {
        if (call !== agent || audioOwner != null || !ready) return false
        send("voice_mode", "precise" to false)
        if (socket?.send(pcm.toByteString()) != true) return false
        audioOwner = agent
        return true
    }
    private fun finishCallAudio(text: String) {
        val agent = audioOwner
        audioOwner = null
        if (agent === call) agent?.transcript(text)
    }
    fun endCall() {
        val agent = call ?: return
        speech?.close()
        speech = null
        call = null
        agent.close()
        VoiceService.finish(this)
    }
    fun record() {
        if (!VoiceService.begin(this) { recordWithService() })
            notice = "No se pudo iniciar el servicio de voz"
    }
    private fun recordWithService() {
        if (!ready || call != null || recorder != null || transcribing || uploadingFiles || deletingSession) return
        if (audioOwner != null) { notice = "Espera al final del último audio"; return }
        val high = precise
        val pipe = if (voiceStream && !high) SpeechPipe(this, null) else null
        val mic = Recorder(streaming = pipe != null)
        speech = pipe
        recorder = mic
        recording = true
        seconds = 0
        levels.clear()
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    mic.record { time, peak, packet ->
                        viewModelScope.launch {
                            if (mic === recorder) {
                                pipe?.append(packet)
                                seconds = time
                                if (levels.size >= 32) levels.removeAt(0)
                                levels.add(peak)
                            }
                        }
                    }
                }
            }
            if (mic !== recorder) return@launch
            recorder = null
            recording = false
            VoiceService.finish(this@Chat)
            val data = result.getOrNull()
            if (data == null || mic.byteCount < 8000) {
                pipe?.close()
                speech = null
                notice = if (data == null) "No se pudo usar el micrófono" else "Grabación demasiado corta"
            } else if (pipe != null) {
                transcribing = true
                pipe.append(byteArrayOf(), final = true)
            } else {
                send("voice_mode","precise" to high)
                if (socket?.send(data.toByteString()) == true) transcribing = true
                else notice = "No se ha podido transmitir el audio"
            }
        }
    }
    fun stopRecording(keep:Boolean) {
        recorder?.stop()
        if (!keep) {
            recorder = null
            recording = false
            if (call == null) {
                VoiceService.finish(this)
                if (speech != null) transcribing = false
                speech?.close()
                speech = null
            }
        }
    }
    fun deactivate() {
        endCall()
        audioOwner = null
        retry?.cancel()
        viewModelScope.cancel()
        stopRecording(false)
        socket?.cancel()
        socket = null
    }
    override fun onCleared() = deactivate()
}
