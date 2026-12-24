package dev.pimobile

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk=[34],qualifiers="w392dp-h832dp-xhdpi")
class ChatTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun screen(name:String) {
        val file=File("build/screens/"+name+".png")
        file.parentFile?.mkdirs()
        ui.runOnIdle {
            val root = ui.activity.window.decorView
            val bitmap = Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()
        }
    }

    private fun render(vm:Chat) {
        ui.setContent {
            MaterialTheme(colorScheme=PiColors) {
                Box(Modifier.fillMaxSize().background(Bg)) {
                    if(vm.paired) Conversation(vm) else Pairing(vm)
                }
            }
        }
    }

    @Test fun pairingAndChat() {
        val vm = Chat(ApplicationProvider.getApplicationContext())
        render(vm)
        ui.onNodeWithText("Vincular dispositivo").assertIsNotEnabled()
        screen("pairing")
        ui.onNode(hasSetTextAction()).performTextInput("12345678")
        ui.onNodeWithText("Vincular dispositivo").assertIsEnabled()
        ui.runOnIdle {
            vm.state = JSONObject("""{"project":"workbench","id":"session","model":{"name":"Amazon: Nova 2 Lite"}}""")
            vm.paired=true
            vm.ready=true
        }
        ui.onNodeWithText("Explorar el proyecto").assertExists()
        screen("chat")
        ui.onNodeWithText("Revisar cambios").performClick()
        ui.onNodeWithContentDescription("Enviar").assertIsEnabled()
        ui.runOnIdle {
            vm.draft=""
            vm.rows.add(JSONObject("""{"id":"1","role":"user","text":"¿Qué ha cambiado en este proyecto?"}"""))
            vm.rows.add(JSONObject("""{"id":"tool:2","role":"tool","text":" M app/build.gradle\n M README.md","args":"{\"command\":\"git status --short\"}","title":"bash"}"""))
            vm.rows.add(JSONObject("""{"id":"3","role":"assistant","text":"Hay cambios en **dos archivos**.\n\n- La configuración de Gradle\n- La guía de instalación\n\n¿Quieres que revise el diff?"}"""))
        }
        ui.onNodeWithText("Bash").performClick()
        ui.onNodeWithText("Salida").assertIsDisplayed()
        screen("tools")
        ui.onNodeWithContentDescription("Opciones de Pi").performClick()
        screen("settings")
        ui.runOnIdle {
            vm.providers=listOf(
                JSONObject("""{"id":"openai","name":"OpenAI","api":true,"stored":true}"""),
                JSONObject("""{"id":"anthropic","name":"Anthropic","api":true,"oauth":true}"""),
                JSONObject("""{"id":"google","name":"Google","api":true}""")
            )
            vm.nativeCommands=listOf("settings","model","login","hotkeys","tree").map { JSONObject().put("name",it) }
        }
        ui.onNodeWithText("Proveedores").performClick()
        screen("providers")
        ui.onNodeWithText("Añadir proveedor personalizado").performClick()
        ui.onNodeWithText("Nuevo proveedor").assertExists()
        screen("provider")
        ui.onNodeWithText("Guardar").assertIsNotEnabled()
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("ollama-local")
        ui.onAllNodes(hasSetTextAction())[1].performTextInput("http://localhost:11434/v1")
        ui.onAllNodes(hasSetTextAction())[3].performTextInput("qwen3")
        ui.onNodeWithText("Guardar").assertIsEnabled()
        ui.onNodeWithText("Protocolo de la API").performScrollTo().performClick()
        ui.onNodeWithText("Anthropic · Messages").performScrollTo().performClick()
        ui.onNodeWithText("Cancelar").performClick()
        ui.onNodeWithContentDescription("Volver").performClick()
        ui.onNodeWithText("Modo nativo").performClick()
        ui.onNodeWithText("Abrir Pi en esta sesión").assertIsDisplayed()
        ui.onNodeWithText("Abrir terminal Bash").assertIsDisplayed()
        screen("terminal")
        ui.onNodeWithContentDescription("Volver").performClick()
        ui.onNodeWithText("Ajustes de Pi").assertIsDisplayed()
    }

    @Test @Config(qualifiers="w320dp-h596dp-xhdpi")
    fun smallScreenSettings() {
        val vm=Chat(ApplicationProvider.getApplicationContext())
        vm.paired=true
        vm.ready=true
        vm.state=JSONObject("""{"project":"workbench","id":"session","model":{"name":"Modelo con un nombre largo de ejemplo"}}""")
        vm.preferences=listOf(
            JSONObject("""{"group":"Modelo y mensajes","label":"Modelo predeterminado","id":"defaultModel","kind":"text"}"""),
            JSONObject("""{"group":"Modelo y mensajes","label":"Ocultar razonamiento","id":"hideThinkingBlock","kind":"switch","value":false}"""),
            JSONObject("""{"group":"Contexto y ramas","label":"Filtro del árbol","id":"treeFilterMode","kind":"choice","options":["default","no-tools","user-only"],"value":"default"}""")
        )
        render(vm)
        fun centered(title:String) {
            val bounds=ui.onNodeWithText(title,useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
            val center=ui.onRoot().fetchSemanticsNode().boundsInRoot.center.x
            check(kotlin.math.abs(bounds.center.x-center)<3f) {title}
        }
        centered("Pi")
        ui.onNodeWithContentDescription("Opciones de Pi").performClick()
        centered("Opciones de Pi")
        ui.onNodeWithText("Ajustes de Pi").performClick()
        centered("Ajustes de Pi")
        screen("preferences")
        ui.onNodeWithText("Filtro del árbol").performScrollTo().performClick()
        ui.onNodeWithText("Sin herramientas").performClick()
        ui.onNodeWithText("Guardar").assertIsEnabled()
        ui.onNodeWithText("Cancelar").performClick()
        ui.onNodeWithContentDescription("Volver").performClick()
        ui.onNodeWithText("Proveedores").performClick()
        ui.onNodeWithText("Añadir proveedor personalizado").performClick()
        centered("Nuevo proveedor")
        ui.onNodeWithText("Admite razonamiento").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Cancelar").assertIsDisplayed()
        ui.onNodeWithText("Guardar").assertIsDisplayed()
    }

    @Test fun nativeViewRendersRealFrameAndAcceptsKeys() {
        val vm=Chat(ApplicationProvider.getApplicationContext())
        val frame=JSONObject(javaClass.getResourceAsStream("/pi-settings.json")!!.bufferedReader().readText())
        val wire=mutableListOf<JSONObject>()
        val fake=object:okhttp3.WebSocket {
            override fun request()=okhttp3.Request.Builder().url("https://localhost").build()
            override fun queueSize()=0L
            override fun send(text:String):Boolean { wire.add(JSONObject(text));return true }
            override fun send(bytes:okio.ByteString)=false
            override fun close(code:Int,reason:String?)=true
            override fun cancel(){}
        }
        Chat::class.java.getDeclaredField("socket").apply { isAccessible=true; set(vm,fake) }
        vm.paired=true
        vm.ready=true
        vm.state=JSONObject("""{"project":"lab","id":"session","native":true,"terminalKind":"pi"}""")
        render(vm)
        ui.runOnIdle {
            check(wire.any { it.str("type")=="terminal_attach" && it.optBoolean("frames") })
            vm.terminalFrame=frame
        }
        fun terminal(root:android.view.View):TerminalView? {
            if(root is TerminalView) return root
            if(root is android.view.ViewGroup) for(i in 0 until root.childCount)
                terminal(root.getChildAt(i))?.let { return it }
            return null
        }
        screen("pi-tui")
        ui.onNodeWithText("Esc").performClick()
        ui.runOnIdle {
            val view=checkNotNull(terminal(ui.activity.window.decorView))
            check(view.contentDescription.contains("Auto-compact"))
            val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val pixels=IntArray(bitmap.width*bitmap.height)
            bitmap.getPixels(pixels,0,bitmap.width,0,0,bitmap.width,bitmap.height)
            check(pixels.count { it!=0 }>2000)
            bitmap.recycle()
            val connection=view.onCreateInputConnection(android.view.inputmethod.EditorInfo())
            connection.commitText("mañana",1)
            connection.deleteSurroundingText(1,0)
            connection.performEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_SEND)
            check(wire.filter {it.str("type")=="terminal_write"}.map {it.str("data")}==
                listOf("\u001b","mañana","\u007f","\r"))
            vm.terminalConnection++
        }
        ui.runOnIdle { check(wire.count {it.str("type")=="terminal_attach"}==2) }
        ui.onNodeWithContentDescription("Preparar línea").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("/model")
        ui.onNodeWithContentDescription("Intro").performClick()
        ui.runOnIdle {check(wire.last().str("data")=="/model\r")}
    }

    // Optional integration against an explicitly supplied, disposable test device.
    @Test fun livePty() {
        val path=System.getenv("PI_TEST_ACCESS_FILE")
        org.junit.Assume.assumeTrue(!path.isNullOrBlank())
        val vm=Chat(ApplicationProvider.getApplicationContext())
        Chat::class.java.getDeclaredField("token").apply { isAccessible=true; set(vm,File(path!!).readText()) }
        fun waitFor(condition:()->Boolean) {
            val until=System.currentTimeMillis()+18000
            while(!condition()) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                ui.mainClock.advanceTimeBy(48)
                check(System.currentTimeMillis()<until) {"Timeout. "+vm.connection+" "+vm.notice+" kind="+vm.state.str("terminalKind")+" frame="+vm.terminalFrame?.length()}
                Thread.sleep(35)
            }
            ui.waitForIdle()
        }
        fun content()=vm.terminalFrame?.let(::terminalText).orEmpty()
        fun terminal(root:android.view.View):TerminalView? {
            if(root is TerminalView) return root
            if(root is android.view.ViewGroup) for(i in 0 until root.childCount)
                terminal(root.getChildAt(i))?.let { return it }
            return null
        }
        fun type(text:String) {
            ui.runOnIdle {
                val view=checkNotNull(terminal(ui.activity.window.decorView))
                check(view.contentDescription.isNotBlank())
                view.onCreateInputConnection(android.view.inputmethod.EditorInfo()).commitText(text,1)
            }
            ui.onNodeWithContentDescription("Intro").performClick()
        }
        render(vm)
        try {
            ui.runOnIdle { vm.connect() }
            waitFor {vm.ready}
            val session=vm.current
            ui.onNodeWithContentDescription("Terminal").performClick()
            ui.onNodeWithText("Abrir Pi en esta sesión").performClick()
            waitFor {content().length>40}
            type("/settings")
            waitFor {content().contains("Auto-compact")}
            screen("live-pi")
            ui.onNodeWithText("Esc").performClick()
            waitFor {!content().contains("Auto-compact")}
            ui.onNodeWithContentDescription("Volver al chat").performClick()
            ui.onNodeWithText("Volver al chat").performClick()
            waitFor {vm.ready && !vm.state.optBoolean("native")}
            check(vm.current==session)
            ui.onNodeWithContentDescription("Terminal").performClick()
            ui.onNodeWithText("Abrir terminal Bash").performClick()
            waitFor {vm.state.str("terminalKind")=="shell" && content().isNotBlank()}
            type(" printf 'móvil_%d\\n' $((100+23))")
            waitFor {content().contains("móvil_123")}
            ui.runOnIdle { vm.connect() }
            waitFor {vm.ready && content().contains("móvil_123")}
            screen("live-bash")
            type(" exit")
            waitFor {vm.ready && !vm.state.optBoolean("native")}
            check(vm.current==session)
        } finally {
            if(vm.state.optBoolean("native")) vm.send("terminal_close")
            vm.forget()
        }
    }
}
