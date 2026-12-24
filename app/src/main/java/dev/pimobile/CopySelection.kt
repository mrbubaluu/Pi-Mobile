package dev.pimobile

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

internal data class CopySource(val text:String,val selection:TextRange=TextRange.Zero)

// A frozen, read-only snapshot keeps selection handles stable as new frames arrive.
@Composable
internal fun CopySelection(source:CopySource,close:()->Unit) {
    val clipboard=LocalClipboardManager.current
    var value by remember(source) {mutableStateOf(TextFieldValue(source.text,source.selection))}
    val range=value.selection
    fun copy(text:String) {
        clipboard.setText(AnnotatedString(text))
        close()
    }
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Box(Modifier.fillMaxSize().background(Bg).safeDrawingPadding()) {
            Page("Seleccionar texto",close) {
                Text("Mantén pulsado y arrastra los extremos para ajustar la selección.",
                    color=Muted,fontSize=14.sp,lineHeight=19.sp,modifier=Modifier.padding(bottom=12.dp))
                BasicTextField(value,{value=it},readOnly=true,
                    modifier=Modifier.fillMaxWidth().weight(1f).background(Surface,RoundedCornerShape(18.dp)).padding(14.dp),
                    textStyle=TextStyle(color=Ink,fontSize=14.sp,lineHeight=20.sp,fontFamily=FontFamily.Monospace))
                TextButton(onClick={copy(value.text)},enabled=value.text.isNotEmpty(),
                    modifier=Modifier.fillMaxWidth().height(50.dp)){Text("Copiar todo",color=Mint)}
                Button(enabled=!range.collapsed,modifier=Modifier.fillMaxWidth().padding(bottom=12.dp).height(52.dp),
                    onClick={copy(value.text.substring(range.min,range.max))}) {
                    Icon(icons.ContentCopy,null)
                    Text("Copiar selección",Modifier.padding(start=10.dp))
                }
            }
        }
    }
}
