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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.activity.viewModels
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import android.content.Intent
import android.os.Bundle
import androidx.compose.ui.text.style.TextAlign

import androidx.core.view.WindowCompat

val icons = Icons.Rounded

class MainActivity : ComponentActivity() {
    private val fleet: Fleet by viewModels()
    private val visibleChat: () -> Chat? = {fleet.chat}
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        CompletionNotifications.schedule(this)
        if(savedInstanceState==null) openCompleted(intent)
        enableEdgeToEdge(statusBarStyle=SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle=SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            val settings=rememberAppThemeSettings()
            val dark=settings.mode.isDark(isSystemInDarkTheme())
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars=!dark
                    isAppearanceLightNavigationBars=!dark
                }
            }
            PiTheme(dark, settings) {
                val vm=fleet.chat
                val underStatusBar=vm!=null && vm.paired && !vm.pickServer && vm.sheet.isEmpty() &&
                    !vm.state.optBoolean("native") && vm.dialog !in listOf("provider","preference","oauth")
                val insets=if(underStatusBar) WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal+WindowInsetsSides.Bottom)
                    else WindowInsets.safeDrawing
                Box(Modifier.fillMaxSize().background(Bg).windowInsetsPadding(insets)) {
                    FleetScreen(fleet)
                }
            }
        }
    }
    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openCompleted(intent)
    }
    private fun openCompleted(intent:Intent) {
        if(intent.action!=CompletionNotifications.ACTION_OPEN) return
        val uri=intent.data ?: return
        val parts=uri.pathSegments
        if(uri.scheme=="pimobile" && uri.authority=="completed" && parts.size==3 &&
            parts[2].matches(Regex("[a-f0-9-]{36}"))) fleet.openCompleted(parts[0],parts[1],parts[2])
    }
    override fun onStart() {
        super.onStart()
        CompletionNotifications.visibleChat=visibleChat
    }
    override fun onStop() {
        super.onStop()
        if(CompletionNotifications.visibleChat===visibleChat) CompletionNotifications.visibleChat=null
        if (!isChangingConfigurations) fleet.chat?.let {
            it.endCall()
            it.stopRecording(false)
        }
    }
}

@Composable
fun Brand(size:Int = 62) {
    val mint=Mint
    val lavender=Lavender
    Box(Modifier.size((size * 2.4f).dp),contentAlignment=Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.width / 2
            drawCircle(Brush.radialGradient(listOf(mint.copy(.14f),Color.Transparent)))
            for (scale in listOf(.69f,.91f)) drawCircle(mint.copy(.15f),r*scale,style=Stroke(1.dp.toPx()))
            drawCircle(mint,3.dp.toPx(), Offset(r*.18f,r*.61f))
            drawCircle(lavender,3.5.dp.toPx(),Offset(r*1.63f,r*1.28f))
            drawCircle(mint.copy(.75f),2.dp.toPx(),Offset(r*1.42f,r*.19f))
        }
        PiMark(Modifier.size(size.dp), "Pi")
    }
}

private val piGlyph by lazy {
    PathParser().parsePathString("M21,39Q25,30 36,30H73 M40,31L36,55Q35,63 29,68 M61,31L56,56Q54,70 68,65").toPath()
}

/** In-app mark follows the accent; the Android launcher icon keeps its original colors. */
@Composable
internal fun PiMark(modifier: Modifier, description: String? = null) {
    val accent = Mint
    val glyph = if (accent == PiColors.secondary) Color(0xFF102D25) else MaterialTheme.colorScheme.onSecondary
    Canvas(if (description == null) modifier else modifier.semantics { contentDescription = description }) {
        scale(size.width / 96f, size.height / 96f, Offset.Zero) {
            drawRoundRect(accent, Offset(1f, 1f), Size(94f, 94f), CornerRadius(25f))
            drawPath(piGlyph, glyph, style = Stroke(8.5f, cap = StrokeCap.Round))
        }
    }
}

@Composable
fun Action(icon: ImageVector, label:String, tint:Color=Ink, enabled:Boolean=true, click:()->Unit) {
    IconButton(onClick=click,enabled=enabled) {
        Icon(icon,label,tint=if (enabled) tint else Muted.copy(.4f),modifier=Modifier.size(23.dp))
    }
}

@Composable
fun Modifier.bubble(fill:Color=Surface) = this.clip(CircleShape).background(fill,CircleShape).border(1.dp,Edge,CircleShape)

@Composable
fun BubbleButton(icon:ImageVector,label:String,enabled:Boolean=true,click:()->Unit) {
    Box(Modifier.bubble()){ Action(icon,label,enabled=enabled,click=click) }
}

@Composable
fun Pairing(vm: Chat) {
    var code by remember { mutableStateOf("") }
    val waiting = vm.connection == "Conectando…"
    val focus = LocalFocusManager.current
    val link = {
        focus.clearFocus()
        if (code.length==8 && !waiting) vm.connect(code)
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal=28.dp,vertical=22.dp),
        horizontalAlignment=Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.weight(1f))
        Brand(68)
        Spacer(Modifier.height(14.dp))
        Text("Conecta con Pi", fontSize=32.sp,fontWeight=FontWeight.Bold,color=Ink,letterSpacing=(-1).sp)
        Spacer(Modifier.height(9.dp))
        Text("Activa Tailscale en el móvil y vincula tu servidor con un código de un solo uso.",
            textAlign=TextAlign.Center, color=Muted,fontSize=16.sp,lineHeight=23.sp, modifier=Modifier.widthIn(max=360.dp))
        Spacer(Modifier.height(26.dp))
        Column(Modifier.widthIn(max=420.dp).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Surface).clickable{vm.pickServer=true}.padding(16.dp),
                verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.size(42.dp).background(Mint.copy(.1f),CircleShape),contentAlignment=Alignment.Center) {
                    Icon(icons.Dns,null,tint=Mint)
                }
                Column(Modifier.padding(start=13.dp).weight(1f)) {
                    Text(vm.server.name,color=Ink,fontWeight=FontWeight.Medium,fontSize=16.sp)
                    Text(vm.server.host,color=Muted,fontSize=13.sp,fontFamily=FontFamily.Monospace)
                }
                Icon(icons.Lock,null,tint=Muted,modifier=Modifier.size(18.dp))
            }
            Spacer(Modifier.height(26.dp))
            Text("Código de vinculación",color=Ink,fontWeight=FontWeight.Medium,fontSize=15.sp)
            Spacer(Modifier.height(10.dp))
            BasicTextField(
                value=code,onValueChange={code=it.filter { c -> c in '0'..'9' }.take(8)},
                modifier=Modifier.fillMaxWidth().height(62.dp).background(Surface,RoundedCornerShape(17.dp))
                    .border(1.dp,if(code.isEmpty()) Edge else Mint,RoundedCornerShape(17.dp)),
                textStyle=TextStyle(color=Ink,fontSize=24.sp,fontFamily=FontFamily.Monospace,
                    letterSpacing=10.sp,textAlign=TextAlign.Center),
                singleLine=true,cursorBrush=SolidColor(Mint),
                keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.NumberPassword, imeAction=ImeAction.Done),
                keyboardActions=KeyboardActions(onDone={link()}),
                decorationBox={field -> Box(contentAlignment=Alignment.Center) {
                    if (code.isEmpty()) Text("• • • •   • • • •",color=Muted.copy(.62f),fontSize=24.sp)
                    field()
                }}
            )
            if (vm.connection.isNotBlank() && !waiting) {
                Text(vm.connection,color=Red,fontSize=14.sp,modifier=Modifier.padding(top=10.dp))
            }
            Spacer(Modifier.height(16.dp))
            Button(onClick=link, enabled=code.length==8 && !waiting,
                modifier=Modifier.fillMaxWidth().height(54.dp),shape=RoundedCornerShape(18.dp),
                colors=ButtonDefaults.buttonColors(disabledContainerColor=Raised,disabledContentColor=Muted)) {
                if (waiting) CircularProgressIndicator(color=DarkMint,modifier=Modifier.size(20.dp))
                else {
                    Text("Vincular dispositivo",fontSize=16.sp,fontWeight=FontWeight.SemiBold)
                    Spacer(Modifier.width(10.dp))
                    Icon(icons.ArrowForward,null,modifier=Modifier.size(20.dp))
                }
            }
        }
        TextButton(onClick={vm.pickServer=true},modifier=Modifier.padding(top=10.dp)) {
            Icon(icons.Dns,null,tint=Mint,modifier=Modifier.size(19.dp))
            Text("Cambiar o añadir servidor",color=Mint,modifier=Modifier.padding(start=9.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text("Para obtener el código, ejecuta en el servidor",color=Muted,fontSize=13.sp,textAlign=TextAlign.Center)
        val clipboard = LocalClipboardManager.current
        Row(Modifier.clip(CircleShape).clickable {clipboard.setText(AnnotatedString("~/.local/bin/pi-mobile pair"))}.padding(9.dp),
            verticalAlignment=Alignment.CenterVertically) {
            Text("~/.local/bin/pi-mobile pair",fontFamily=FontFamily.Monospace,color=Mint,fontSize=13.sp)
            Spacer(Modifier.width(8.dp))
            Icon(icons.ContentCopy,"Copiar orden",tint=Mint,modifier=Modifier.size(15.dp))
        }
        Spacer(Modifier.weight(1.3f))
    }
}
