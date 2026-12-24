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

private fun formattedTime(ms:Long):String=DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(Date(ms))
private fun price(value:Double,unit:String):String="%,.4f %s".format(value,unit)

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
            if(!account.isNull("balance")) {
                Column(Modifier.fillMaxWidth().background(DarkMint,RoundedCornerShape(22.dp)).padding(20.dp)) {
                    Text("Saldo de la cuenta",color=Ink,fontSize=14.sp)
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
            account.objects("windows").forEach {window->
                val used=window.getDouble("used").toFloat().coerceIn(0f,100f)
                val period=window.optLong("seconds")
                Section(when {
                    period<=0 -> "Cuota"
                    period%86400L==0L -> "Cuota de "+period/86400+" días"
                    period%3600L==0L -> "Cuota de "+period/3600+" h"
                    else -> "Cuota de "+period/60+" min"
                })
                Group {
                    Metric("Disponible","%.1f %%".format(100f-used))
                    LinearProgressIndicator(progress={1f-used/100f},modifier=Modifier.fillMaxWidth().padding(horizontal=16.dp,vertical=8.dp),
                        color=Mint,trackColor=Raised)
                    if(window.optLong("resets")>0) Metric("Se renueva",formattedTime(window.getLong("resets")*1000L))
                }
            }
            if(account.str("note").isNotBlank()) Text(account.str("note"),color=Muted,fontSize=14.sp,lineHeight=19.sp,
                modifier=Modifier.padding(horizontal=7.dp,vertical=12.dp))
            Section("Este proveedor en la sesión")
            Group {
                Metric("Respuestas de Pi",local.str("responses"))
                Metric("Tokens con caché","%,d".format(local.optLong("tokens")))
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
