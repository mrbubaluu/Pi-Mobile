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

@Composable
fun Dialogs(vm:Chat) {
    val kind = vm.dialog
    val question = when(kind) {
        "shell" -> "¿Ejecutar en el servidor?"
        "forget" -> "¿Desvincular el móvil?"
        "name" -> "Nombre de la conversación"
        else -> "Compactar contexto"
    }
    var value by remember(kind) {mutableStateOf(if(kind=="name") vm.state.str("name") else "")}
    val close = {vm.dialog=""}
    val command = vm.draft.trim().removePrefix("!").removePrefix("!").trim()
    AlertDialog(containerColor=Surface,titleContentColor=Ink,textContentColor=Muted,
        onDismissRequest=close,title={Text(question,fontSize=20.sp,fontWeight=FontWeight.SemiBold)}, text={
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when(kind) {
                    "forget" -> Text("Necesitarás otro código para volver a entrar. Las conversaciones se conservan en Pi.")
                    "shell" -> {
                        Text("Se ejecutará con tu usuario en "+vm.project+".")
                        Spacer(Modifier.height(10.dp))
                        Text(command,color=Mint,fontFamily=FontFamily.Monospace)
                    }
                    else -> Field("",value,multi=kind!="name",
                        placeholder=if(kind=="name") "Nombre" else "Instrucciones opcionales") {
                        if (it.length <= if(kind=="name") 100 else 4000) value=it
                    }
                }
            }
        },
        dismissButton={TextButton(onClick=close){Text("Cancelar")}},
        confirmButton={Button(onClick={
            when(kind) {
                "name" -> vm.send("set_session_name","name" to value.trim())
                "shell" -> {
                    vm.send("bash","command" to command,"exclude" to vm.draft.trim().startsWith("!!"))
                    vm.draft=""
                }
                "forget" -> vm.forget()
                else -> vm.send("compact","instructions" to value)
            }
            close()
        }, enabled=(kind!="name" || value.isNotBlank()) && (kind!="shell" || command.isNotBlank())) {
            Text(when(kind) {"shell"->"Ejecutar";"forget"->"Desvincular";"name"->"Guardar";else->"Compactar"})
        }}
    )
}

@Composable
fun Extension(vm:Chat,q:JSONObject) {
    val id=q.str("id")
    var input by remember { mutableStateOf(q.str("prefill")) }
    val confirm = q.str("method") == "confirm"
    val select = q.str("method") == "select"
    val dismiss = { vm.send("extension_ui_response","id" to id,"cancelled" to true) }
    AlertDialog(containerColor=Surface,titleContentColor=Ink,textContentColor=Muted,
        onDismissRequest=dismiss,title={Text(q.str("title"),fontSize=20.sp,fontWeight=FontWeight.SemiBold)},text={
        Column(Modifier.verticalScroll(rememberScrollState())) {
            when {
                confirm -> Text(q.str("message"))
                select -> q.strings("options").forEach { option ->
                    Option(icons.ChevronRight,option){vm.send("extension_ui_response","id" to id,"value" to option)}
                }
                else -> Field("",input,multi=q.str("method")=="editor",placeholder=q.str("placeholder")){input=it}
            }
        }
    },confirmButton={
        if(!select) Button(onClick={
            if(confirm) vm.send("extension_ui_response","id" to id,"confirmed" to true)
            else vm.send("extension_ui_response","id" to id,"value" to input)
        }) {Text(if(confirm) "Confirmar" else "Enviar")}
    },dismissButton={TextButton(onClick=dismiss) {Text("Cancelar")}})
}
