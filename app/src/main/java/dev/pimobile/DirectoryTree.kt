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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.util.UUID

data class TreeNode(val name:String,val path:String,val directory:Boolean)
fun nodes(result:JSONObject,system:Boolean,hidden:Boolean):List<TreeNode> {
    if(!system) return result.objects("items").map {TreeNode(it.str("name"),it.str("path"),it.optBoolean("dir"))}
    val prefix=result.str("path").trimEnd('/')+"/"
    return result.strings("folders").filter {hidden || !it.startsWith('.')}.map {TreeNode(it,prefix+it,true)}
}

// Fetch one level on demand. A disclosure arrow never changes the selected folder.
class DirectoryTree(private val vm:Chat,private val system:Boolean) {
    val expanded=mutableStateMapOf<String,List<TreeNode>>()
    var waiting by mutableStateOf("")
        private set
    var error by mutableStateOf("")
        private set
    private var request=""
    private var hidden=false
    val loading get()=waiting.isNotEmpty()
    fun reset() {
        expanded.clear()
        waiting=""
        error=""
        request=""
    }
    fun toggle(path:String,showHidden:Boolean) {
        if(loading || !vm.ready) return
        error=""
        if(expanded.remove(path)!=null) return
        waiting=path
        hidden=showHidden
        request=UUID.randomUUID().toString()
        vm.send(if(system) "project_dir" else "workspace","op" to if(system) "browse" else "list",
            "path" to path,"hidden" to showHidden,"request" to request)
    }
    fun receive(msg:JSONObject):Boolean {
        if(!loading || request!=msg.str("request")) return false
        val result=msg.optJSONObject("result")
        if(result==null) error=msg.str("error")
        else {
            expanded[waiting]=nodes(result,system,hidden)
            if(result.optBoolean("truncated") || result.optBoolean("shortened")) error="Listado parcial. Entra en la carpeta para explorarla."
        }
        waiting=""
        request=""
        return true
    }
}

private data class VisibleNode(val item:TreeNode,val guides:List<Boolean>,val last:Boolean,val empty:Boolean=false)
private fun visible(nodes:List<TreeNode>,tree:DirectoryTree):List<VisibleNode> = buildList {
    fun visit(list:List<TreeNode>,guides:List<Boolean>) {
        list.forEachIndexed {index,node->
            val last=index==list.lastIndex
            add(VisibleNode(node,guides,last))
            tree.expanded[node.path]?.let {children->
                if(children.isEmpty()) add(VisibleNode(node,guides+!last,true,true))
                else visit(children,guides+!last)
            }
        }
    }
    visit(nodes,emptyList())
}

private fun Modifier.branchLines(row:VisibleNode,edge:Color):Modifier=drawBehind {
    val step=16.dp.toPx()
    val stroke=1.dp.toPx()
    val guides=row.guides.takeLast(6)
    for((i,continues) in guides.withIndex()) {
        val x=8.dp.toPx()+i*step
        if(continues) drawLine(edge,Offset(x,0f),Offset(x,size.height),stroke)
    }
    val start=8.dp.toPx()+guides.size*step
    drawLine(edge,Offset(start,0f),Offset(start,if(row.last) center.y else size.height),stroke)
    val arm=if(row.item.directory) 10.dp else 48.dp
    drawLine(edge,Offset(start,center.y),Offset(start+arm.toPx(),center.y),stroke)
}

fun LazyListScope.directoryRows(
    tree:DirectoryTree,roots:List<TreeNode>,hidden:Boolean,enabled:Boolean,onOpen:(TreeNode)->Unit
) {
    val rows=visible(roots,tree)
    items(rows,key={if(it.empty) "empty:"+it.item.path else "node:"+it.item.path}) {row->
        val node=row.item
        val expanded=tree.expanded.containsKey(node.path)
        Row(Modifier.fillMaxWidth().branchLines(row,Edge).padding(start=(19+16*row.guides.size.coerceAtMost(6)).dp),
            verticalAlignment=Alignment.CenterVertically) {
            if(row.empty) {
                Text("Carpeta vacía o sin elementos visibles",color=Muted,fontSize=13.sp,lineHeight=17.sp,
                    modifier=Modifier.padding(vertical=10.dp,horizontal=8.dp))
            } else {
                if(node.directory) {
                    if(tree.waiting==node.path) Box(Modifier.size(48.dp),contentAlignment=Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(16.dp),strokeWidth=2.dp,color=Mint)
                    } else Action(if(expanded) icons.ExpandMore else icons.ChevronRight,
                        (if(expanded) "Contraer " else "Desplegar ")+node.name,
                        if(expanded) Mint else Muted,enabled=enabled && !tree.loading){tree.toggle(node.path,hidden)}
                }
                Row(Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                    .clickable(enabled=enabled && !tree.loading){onOpen(node)}
                    .heightIn(min=48.dp).padding(start=if(node.directory) 0.dp else 48.dp,top=9.dp,bottom=9.dp,end=4.dp),
                    verticalAlignment=Alignment.CenterVertically) {
                    Icon(if(!node.directory) icons.Description else if(expanded) icons.FolderOpen else icons.Folder,
                        contentDescription=null,tint=if(node.directory) Mint else Muted,modifier=Modifier.size(21.dp))
                    Text(node.name,color=Ink,fontSize=15.sp,lineHeight=19.sp,fontWeight=if(node.directory) FontWeight.Medium else FontWeight.Normal,
                        maxLines=3,overflow=TextOverflow.Ellipsis,modifier=Modifier.weight(1f).padding(start=10.dp))
                }
            }
        }
    }
}
