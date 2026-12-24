package dev.pimobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun CallConfirmation(vm: Chat, dismiss: () -> Unit, accept: () -> Unit) {
    AlertDialog(onDismissRequest=dismiss, containerColor=Surface,
        title={ Text("Llamar a Pi") },
        text={ Text("Qwen local filtra y reformula cada frase. Las peticiones se envían a ${vm.model} en este chat sin revisión previa.\n\n" +
            "Di «Pi, silencio» para pausar los envíos y «Pi, escucha» para volver. Incluso en silencio, el micrófono sigue activo y ${vm.server.name} transcribe localmente para detectar la orden.\n\n" +
            "Usa auriculares para evitar eco. Al salir de la app se corta la llamada, no el trabajo de Pi.") },
        confirmButton={ Button(onClick=accept) { Text("Iniciar llamada") } },
        dismissButton={ TextButton(onClick=dismiss) { Text("Cancelar") } })
}

@Composable
fun CallHeader(vm: Chat) {
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(vm.call) { while (true) { delay(1000); seconds++ } }
    Row(Modifier.fillMaxWidth().padding(12.dp).bubble().padding(horizontal=16.dp,vertical=9.dp),
        verticalAlignment=Alignment.CenterVertically) {
        Icon(icons.Call, null, tint=Mint)
        Column(Modifier.weight(1f).padding(horizontal=12.dp)) {
            Text("${vm.server.name} · ${vm.project}",color=Ink,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
            Text(vm.model,color=Muted,fontSize=13.sp,maxLines=1,overflow=TextOverflow.Ellipsis)
        }
        Text("%d:%02d".format(seconds/60,seconds%60),color=Mint)
    }
}

@Composable
fun CallControls(vm: Chat, call: VoiceCall) {
    BackHandler { vm.endCall() }
    val view = LocalView.current
    DisposableEffect(view) {
        val original = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = original }
    }
    val color = if (call.muted) Red else Mint
    val status = when {
        call.muted -> "En silencio · Micrófono activo"
        call.hearing -> "Te escucho…"
        call.processing -> "Transcribiendo…"
        call.preparing -> "Preparando Qwen local…"
        call.filtering -> "Qwen · Interpretando…"
        call.speaking -> "Pi está hablando"
        else -> "Escuchando"
    }
    Column(Modifier.padding(12.dp).fillMaxWidth().background(Surface,RoundedCornerShape(28.dp)).padding(12.dp),
        horizontalAlignment=Alignment.CenterHorizontally) {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.size(28.dp),contentAlignment=Alignment.Center) {
                Box(Modifier.size((10+18*call.level).dp).background(color.copy(.3f),CircleShape))
                Box(Modifier.size(8.dp).background(color,CircleShape))
            }
            Text(status,color=color,fontWeight=FontWeight.Medium)
        }
        Text(if (call.muted) "Di «Pi, escucha» para volver" else "Di «Pi, silencio» para pausar los envíos",
            color=Muted,fontSize=13.sp)
        if (call.voiceMissing) Text("Sin lectura. Instala una voz de español sin conexión en Android.",
            color=Red,fontSize=13.sp,modifier=Modifier.padding(6.dp))
        Row(Modifier.fillMaxWidth().padding(top=8.dp), horizontalArrangement=Arrangement.SpaceEvenly,
            verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.bubble(if (call.muted) DarkMint else Raised)) {
                Action(if (call.muted) icons.MicOff else icons.Mic,
                    if (call.muted) "Reactivar envíos" else "Silenciar envíos",color) { call.setMuted(!call.muted) }
            }
            Action(if (call.reading) icons.VolumeUp else icons.VolumeOff,
                if (call.reading) "Desactivar lectura" else "Activar lectura",enabled=!call.voiceMissing) { call.toggleReading() }
            if (vm.busy) Action(icons.Stop,"Interrumpir a Pi") { vm.send(if (vm.state.str("retry").isBlank()) "abort" else "abort_retry") }
            FilledIconButton(onClick=vm::endCall,modifier=Modifier.size(52.dp),
                colors=IconButtonDefaults.filledIconButtonColors(containerColor=Red,contentColor=Bg)) {
                Icon(icons.CallEnd,"Colgar")
            }
        }
    }
}
