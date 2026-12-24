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
import androidx.compose.ui.platform.LocalUriHandler
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import java.text.NumberFormat
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.progressSemantics

private val spanish=Locale.forLanguageTag("es-ES")
private fun formattedTime(ms:Long):String=DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT,spanish).format(Date(ms))
private fun price(value:Double,unit:String):String=compactNumber(value,4)+" "+unit

@Composable
private fun Metric(label:String,value:String) {
    Row(Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=12.dp),verticalAlignment=Alignment.CenterVertically) {
        Text(label,Modifier.weight(1f).padding(end=10.dp),fontSize=14.sp,color=Muted)
        Text(value,fontWeight=FontWeight.Medium,color=Ink,fontSize=15.sp)
    }
}

@Composable
fun ProviderUsage(vm:Chat) {
    val result=vm.usage
    val current=vm.state.optJSONObject("model")
    val provider=current?.str("provider").orEmpty()
    val account=result.optJSONObject("account")
    val local=result.optJSONObject("local")
    val browser=LocalUriHandler.current
    Intro(icons.Insights,provider.ifBlank {"Sin proveedor"},vm.model)
    if(vm.fetchingUsage) {
        LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical=16.dp),color=Mint,trackColor=Raised)
        Text("Consultando el uso…",color=Muted)
        return
    }
    when {
        result.has("error") -> Text(result.str("error"),color=Red)
        account==null || local==null || result.str("provider")!=provider -> Text("Actualiza para consultar el proveedor actual.",color=Muted)
        else -> {
            val windows=account.objects("windows")
            if(windows.isNotEmpty()) {
                Section("Límites de la suscripción")
                Group {
                    windows.forEachIndexed {index,window->
                        if(index>0) HorizontalDivider(Modifier.padding(horizontal=18.dp),color=Edge)
                        QuotaWindow(window)
                    }
                }
                Spacer(Modifier.height(14.dp))
            }
            if(!account.isNull("balance")) {
                Column(Modifier.fillMaxWidth().background(DarkMint,RoundedCornerShape(22.dp)).padding(20.dp)) {
                    Text(if(windows.isNotEmpty()) "Saldo de créditos" else "Saldo de la cuenta",color=Ink,fontSize=14.sp)
                    Text(price(account.getDouble("balance"),account.str("unit")),color=Mint,
                        fontSize=28.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.padding(top=6.dp))
                }
            }
            val keyMetrics=listOf("keyRemaining" to "Límite restante","keyLimit" to "Límite de gasto",
                "daily" to "Hoy","weekly" to "Esta semana","monthly" to "Este mes","spent" to "Gasto total")
                .filter { !account.isNull(it.first) }
            if(keyMetrics.isNotEmpty()) {
                Section("Uso de la clave")
                Group {keyMetrics.forEach {(id,title)->Metric(title,price(account.getDouble(id),"USD"))}}
            }
            if(account.str("note").isNotBlank()) Text(account.str("note"),color=Muted,fontSize=14.sp,lineHeight=19.sp,
                modifier=Modifier.padding(horizontal=7.dp,vertical=12.dp))
            Section("Este proveedor en la sesión")
            Group {
                Metric("Respuestas de Pi",local.str("responses"))
                Metric("Tokens con caché",NumberFormat.getIntegerInstance(spanish).format(local.optLong("tokens")))
                Metric("Coste estimado",price(local.optDouble("cost",0.0),"USD"))
            }
            Text("Incluye las ramas del chat. La estimación de Pi puede diferir del importe facturado.",
                color=Muted,fontSize=13.sp,lineHeight=18.sp,modifier=Modifier.padding(10.dp))
            Text("Consultado el "+formattedTime(result.optLong("at")),color=Muted,fontSize=13.sp,
                modifier=Modifier.padding(start=10.dp,bottom=12.dp))
        }
    }
    Button(onClick={vm.refreshUsage()},enabled=vm.ready,modifier=Modifier.fillMaxWidth().height(52.dp)) {
        Icon(icons.Refresh,null)
        Text("Actualizar",modifier=Modifier.padding(start=10.dp))
    }
    val link=when(provider) {
        "openrouter" -> "https://openrouter.ai/settings/credits"
        "openai-codex" -> "https://chatgpt.com/codex/settings/usage"
        "openai" -> "https://platform.openai.com/usage"
        "anthropic" -> "https://console.anthropic.com/settings/usage"
        "deepseek" -> "https://platform.deepseek.com/usage"
        else -> ""
    }
    if(link.isNotBlank()) Option(icons.OpenInNew,"Abrir panel del proveedor") {
        runCatching {browser.openUri(link)}.onFailure {vm.notice="No se pudo abrir el navegador";vm.sheet=""}
    }
    Option(icons.PieChartOutline,"Uso total de la sesión","Todos los modelos y herramientas") {vm.show("stats")}
}

private fun compactNumber(number:Double,digits:Int):String=NumberFormat.getNumberInstance(spanish).run {
    maximumFractionDigits=digits
    isGroupingUsed=false
    format(number)
}

internal fun sessionCents(stats:JSONObject):String {
    val cents=stats.optDouble("cost")*100
    return when {
        !cents.isFinite()->"—"
        cents>0 && cents<0.01->"<0,01 ¢"
        else->compactNumber(cents,2)+" ¢"
    }
}

internal fun contextPercent(context:JSONObject?):String {
    val used=context?.optDouble("percent")?:Double.NaN
    if(!used.isFinite()) return "—"
    if(used>0 && used<0.1) return "<0,1 %"
    return compactNumber(used,1)+" %"
}

@Composable
fun SessionMeter(vm:Chat) {
    val context=vm.stats.optJSONObject("contextUsage")
    val used=context?.optDouble("percent")?.takeIf {it.isFinite()}?.toFloat()
    val color=when {
        used==null->Muted
        used>=90f->Red
        used>=75f->Color(0xFFFFCF85)
        else->Mint
    }
    val percent=contextPercent(context)
    val cost=sessionCents(vm.stats)
    val mode=when(vm.state.str("billing")) {
        "api"->"API"
        "subscription"->"Sub"
        else->"Pi"
    }
    Row(Modifier.fillMaxWidth().clip(CircleShape)
        .semantics {contentDescription="Contexto $percent. Coste estimado de la sesión $cost. Ver uso de la sesión"}
        .clickable(enabled=vm.ready){vm.show("stats")}.padding(vertical=4.dp),
        verticalAlignment=Alignment.CenterVertically) {
        CircularProgressIndicator(progress={(used?:0f).coerceIn(0f,100f)/100f},modifier=Modifier.size(13.dp),
            color=color,trackColor=Muted.copy(.4f),strokeWidth=2.dp)
        Text(percent,Modifier.padding(start=5.dp),fontSize=12.sp,lineHeight=16.sp,color=color,maxLines=1)
        Text("  ·  $mode ≈ $cost",fontSize=12.sp,lineHeight=16.sp,color=Ink,maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}

@Composable
private fun QuotaWindow(window:JSONObject) {
    val seconds=window.optLong("seconds")
    val title=when {
        seconds==604800L->"Límite semanal"
        seconds==86400L->"Límite diario"
        seconds<=0->"Cuota disponible"
        seconds%86400L==0L->"Límite de "+seconds/86400+" días"
        seconds%3600L==0L->"Límite de "+seconds/3600+" horas"
        else->"Límite de "+seconds/60+" min"
    }
    val remaining=(100.0-window.getDouble("used")).coerceIn(0.0,100.0)
    val label=compactNumber(remaining,1)+" %"
    val tone=when {
        remaining<=10->Red
        remaining<=25->Color(0xFFFFCF85)
        else->Mint
    }
    Column(Modifier.fillMaxWidth().padding(horizontal=18.dp,vertical=18.dp)) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text(title,Modifier.weight(1f),fontWeight=FontWeight.Medium,color=Ink,fontSize=16.sp)
            Text(label,color=tone,fontWeight=FontWeight.SemiBold,fontSize=19.sp)
        }
        val value=remaining.toFloat()/100f
        Box(Modifier.fillMaxWidth().padding(vertical=12.dp).height(11.dp).clip(CircleShape)
            .background(Color(0xFF393939)).progressSemantics(value)) {
            if(value>0) Box(Modifier.fillMaxHeight().fillMaxWidth(value).background(tone,CircleShape))
        }
        val reset=window.optLong("resets")
        Text(if(reset>0) "Disponible · Se renueva el "+formattedTime(reset*1000L) else "Disponible",
            color=Muted,fontSize=13.sp,lineHeight=18.sp)
    }
}
