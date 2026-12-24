package dev.pimobile

import androidx.compose.runtime.*
import org.json.JSONObject
import java.util.UUID

class ProjectBrowser(private val vm:Chat) {
    val tree=DirectoryTree(vm,false)
    var tab by mutableStateOf("Archivos")
    var dir by mutableStateOf("")
    var hidden by mutableStateOf(false)
    var query by mutableStateOf("")
    var filter by mutableStateOf("")
    var folder by mutableStateOf(JSONObject())
    var repo by mutableStateOf("")
    var status by mutableStateOf(JSONObject())
    var history by mutableStateOf(JSONObject())
    var recent by mutableStateOf(emptyList<String>())
    var detail by mutableStateOf(JSONObject())
    var error by mutableStateOf("")
    var hint by mutableStateOf("")
    var message by mutableStateOf("")
    var loading by mutableStateOf(false)
    var writing by mutableStateOf(false)
    private var request=""
    private var operation=""
    private var search=""
    private var findPath=""
    private var previousDetail:JSONObject?=null
    val filePath get()=detail.str("path")
    val gitPath get()=detail.optJSONObject("file")?.str("path").orEmpty()
    val inRepo get()=if(repo=="." || repo.isBlank()) "" else repo+"/"
    val hasDetail get()=detail.length()>0

    private fun fetch(op:String,vararg fields:Pair<String,Any>) {
        if(loading) return
        hint=""
        error=""
        if(!vm.ready) {error="Espera a que se restablezca la conexión.";return}
        request=UUID.randomUUID().toString()
        operation=op
        loading=true
        writing=op in setOf("stage","unstage","commit")
        vm.send("workspace","request" to request,"op" to op,"repo" to repo,*fields)
    }

    fun disconnect() {
        tree.reset()
        if(loading) error=if(writing) "Conexión perdida. Actualiza Git antes de repetir la acción." else "Se interrumpió la consulta. Pulsa Actualizar."
        loading=false
        writing=false
        request=""
        findPath=""
    }

    fun switch(next:String) {
        if(loading) return
        detail=JSONObject()
        previousDetail=null
        tab=next
        filter=""
        findPath=""
        refresh()
    }
    fun refresh() {
        if(loading) return
        when {
            filePath.isNotEmpty()->read(filePath)
            gitPath.isNotEmpty()->diff(gitPath,detail.str("area"))
            detail.has("id")->showCommit(detail.str("id"))
            tab=="Archivos"->list(dir,search)
            else->fetch("status")
        }
    }
    fun list(path:String,term:String="") {
        if(loading) return
        tree.reset()
        query=term
        search=term
        detail=JSONObject()
        folder=JSONObject()
        fetch("list","path" to path,"query" to term,"hidden" to hidden)
    }
    fun read(path:String) = fetch("read","path" to path)
    fun diff(file:String,area:String) = fetch("diff","file" to file,"area" to area)
    fun log(skip:Int) = fetch("history","skip" to skip)
    fun showCommit(id:String) = fetch("show","id" to id,"skip" to history.optInt("skip"))
    fun selectRepo(id:String) {
        if(loading) return
        if(repo!=id) {
            repo=id
            status=JSONObject()
            history=JSONObject()
            message=""
        }
        switch("Cambios")
    }
    fun compareFile() {
        if(loading) return
        findPath=filePath
        fetch("status","forFile" to findPath)
    }
    fun stage() {
        val area=detail.str("area")
        fetch(if(area=="index") "unstage" else "stage","area" to area,"file" to gitPath,
            "confirm" to true,"version" to detail.str("version"),"revision" to detail.str("revision"))
    }
    fun commit() = fetch("commit","confirm" to true,"version" to status.str("version"),"message" to message.trim())

    fun receive(msg:JSONObject) {
        if(tree.receive(msg)) return
        if(!loading || request!=msg.str("request")) return
        loading=false
        writing=false
        if(msg.has("error")) {
            error=msg.str("error")
            findPath=""
            return
        }
        val result=msg.getJSONObject("result")
        if((operation=="read" && gitPath.isNotEmpty()) || (operation=="diff" && filePath.isNotEmpty())) {
            previousDetail=if(previousDetail==null) detail else null
        }
        when(operation) {
            "list"->{folder=result;dir=result.str("path")}
            "read"->{
                detail=result
                val path=result.str("path")
                recent=(listOf(path)+recent.filterNot {it==path}).take(6)
            }
            "show","diff"->detail=result
            "history"->{history=result;repo=result.str("repo")}
            else->{
                if(repo!=result.str("repo")) {history=JSONObject();message=""}
                status=result
                repo=result.str("repo")
                if(findPath.isNotEmpty()) {
                    val file=result.objects("files").find {inRepo+it.str("path")==findPath}
                    findPath=""
                    if(file==null) hint="No hay cambios visibles en Git para este archivo."
                    else diff(file.str("path"),if(file.has("work")) "work" else "index")
                    return
                }
                if(result.has("done")) {
                    detail=JSONObject()
                    previousDetail=null
                    tab="Cambios"
                    filter=""
                    hint=result.str("done")
                    if(operation=="commit") message=""
                } else if(tab=="Historial" && result.has("branch")) {
                    log(history.optInt("skip"))
                }
            }
        }
    }
    fun back() {
        if(writing) return
        error=""
        hint=""
        when {
            loading->vm.previous()
            hasDetail->{detail=previousDetail?:JSONObject();previousDetail=null}
            tab=="Archivos" && search.isNotBlank()->list(dir)
            tab=="Archivos" && dir.isNotEmpty()->list(dir.substringBeforeLast('/',""))
            else->vm.previous()
        }
    }
    fun review() {
        val focus=when {
            filePath.isNotEmpty()->"el archivo "+filePath
            gitPath.isNotEmpty()->"los cambios de Git en "+inRepo+gitPath
            detail.has("id")->"el commit "+detail.str("id")+" en "+repo
            else->"los cambios de Git en "+repo
        }
        vm.draft=listOf(vm.draft,"Revisa "+focus+" y señala posibles problemas. No modifiques archivos.").filter {it.isNotBlank()}.joinToString("\n")
        vm.sheet=""
    }
}
