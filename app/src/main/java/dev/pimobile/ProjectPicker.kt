package dev.pimobile

import androidx.compose.runtime.*
import org.json.JSONObject
import java.util.UUID

// Folder navigation is independent from the IDE rooted at the active Pi session.
class ProjectPicker(private val vm:Chat) {
    val tree=DirectoryTree(vm,true)
    var folder by mutableStateOf(JSONObject())
    var filter by mutableStateOf("")
    var hidden by mutableStateOf(false)
    var form by mutableStateOf("")
    var input by mutableStateOf("")
    var error by mutableStateOf("")
    var loading by mutableStateOf(false)
    private var request=""
    private var action=""
    private var rememberPath=false
    private val visited=mutableListOf<String>()
    private var createdDirectory=false
    val path get()=folder.str("path")
    val existing get()=vm.projects.firstOrNull {vm.projectPaths.str(it)==path}
    val writing get()=loading && action!="browse"
    val canChoose get()=vm.ready && !loading && !tree.loading && path.isNotBlank()

    fun start(location:String) {
        tree.reset()
        visited.clear()
        folder=JSONObject()
        hidden=false
        filter=""
        form=""
        input=""
        error=""
        createdDirectory=false
        if(!vm.projectPathsReady) {
            error="Actualiza el servicio Pi Mobile de este servidor para elegir carpetas."
            return
        }
        browse(location)
    }
    fun browse(location:String,remember:Boolean=true) {
        if(loading || tree.loading) return
        rememberPath=remember
        send("browse",location)
    }
    fun edit(which:String) {
        if(loading) return
        error=""
        form=which
        input=when(which) {
            "register"->folder.str("name").take(80)
            "jump"->path.ifBlank {"~"}
            else->""
        }
    }
    fun submit() {
        if(form=="jump") browse(input.trim()) else send(form,path)
    }
    private fun send(op:String,location:String) {
        if(loading || !vm.ready) return
        error=""
        loading=true
        action=op
        request=UUID.randomUUID().toString()
        vm.send("project_dir","request" to request,"op" to op,"path" to location,
            "stamp" to folder.str("stamp"),"name" to input.trim())
    }
    fun receive(msg:JSONObject) {
        if(tree.receive(msg)) return
        if(!loading || request!=msg.str("request")) return
        loading=false
        if(msg.has("error")) {
            error=msg.str("error")
            return
        }
        val result=msg.getJSONObject("result")
        if(action=="register") {
            form=""
            vm.open(result.str("project"))
            return
        }
        if(action=="mkdir") createdDirectory=true
        if(path.isNotBlank() && result.str("path")!=path) {
            if(rememberPath || action=="mkdir") visited.add(path)
            else if(visited.isNotEmpty()) visited.removeAt(visited.lastIndex)
        }
        tree.reset()
        folder=result
        filter=""
        input=""
        form=""
        error=""
    }
    fun disconnect() {
        tree.reset()
        if(loading) error=if(writing) "Se perdió la conexión. Comprueba los cambios antes de repetir la acción."
            else "Se interrumpió la consulta. Actualiza el listado."
        loading=false
        request=""
    }
    fun back() {
        if(writing || tree.loading) return
        when {
            form.isNotBlank() && !loading->edit("")
            filter.isNotBlank() && !loading->filter=""
            visited.isNotEmpty() && !loading && vm.ready->browse(visited.last(),false)
            else->close()
        }
    }
    fun close() {
        if(writing) return
        disconnect()
        if(vm.current.isBlank()) {vm.pickServer=true;return}
        vm.previous()
        if(createdDirectory && vm.sheet=="workspace") vm.workspace.refresh()
    }
}
