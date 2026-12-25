package dev.pimobile

import android.graphics.Bitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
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

    @Test fun animatedMenuNavigationPreservesSearchAndDraft() {
        val vm=Chat(ApplicationProvider.getApplicationContext())
        vm.paired=true
        vm.ready=true
        vm.state=JSONObject("""{"project":"lab","id":"session"}""")
        vm.draft="Borrador sin enviar"
        render(vm)
        ui.onNodeWithContentDescription("Conversaciones").performClick()
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("búsqueda")
        ui.runOnIdle { vm.show("settings") }
        ui.onNodeWithText("Opciones de Pi").assertIsDisplayed()
        ui.onNodeWithContentDescription("Volver").performClick()
        ui.onNodeWithText("búsqueda").assertExists()
        ui.onNodeWithContentDescription("Volver").performClick()
        ui.onNodeWithText("Borrador sin enviar").assertExists()
    }

    @Test fun imageDraftSendsVisualContentAndSurvivesRejection() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = Chat(context, ServerProfile("images","Estudio","100.72.10.11:8787",""))
        val wire = collectWire(vm)
        fun receive(data:JSONObject) {
            Chat::class.java.getDeclaredMethod("receive",JSONObject::class.java).apply { isAccessible=true; invoke(vm,data) }
        }
        receive(JSONObject("""{"type":"welcome","projects":[],"chatImages":true}"""))
        vm.sheet=""
        vm.state=JSONObject("""{"project":"lab","id":"session","model":{"name":"Visión","input":["text","image"]}}""")
        val uri = android.net.Uri.parse("content://example/image")
        val png = java.io.ByteArrayOutputStream()
        Bitmap.createBitmap(16,12,Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.CYAN)
            compress(Bitmap.CompressFormat.PNG,100,png)
            recycle()
        }
        org.robolectric.Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { png.toByteArray().inputStream() }
        check(prepareChatImage(context.contentResolver,uri).jpeg.isNotEmpty())
        render(vm)
        ui.onNodeWithContentDescription("Adjuntar imágenes").assertIsDisplayed().assertIsEnabled()
        ui.onNodeWithText("Adjuntar imágenes").assertDoesNotExist()
        ui.runOnIdle { vm.draft="Describe la captura" }
        ui.onNodeWithContentDescription("Adjuntar imágenes").assertDoesNotExist()
        ui.onNodeWithText("Adjuntar imágenes").assertDoesNotExist()
        ui.onNodeWithContentDescription("Acciones").performClick()
        ui.onNodeWithText("Adjuntar imágenes").assertIsDisplayed().assertIsEnabled()
        ui.onNodeWithText("Hacer foto").assertIsDisplayed().assertIsEnabled()
        ui.onNodeWithText("Acciones y comandos").performClick()
        ui.onNodeWithContentDescription("Volver").performClick()
        ui.runOnIdle { check(vm.draft=="Describe la captura"); vm.draft="" }
        ui.onNodeWithContentDescription("Adjuntar imágenes").assertIsDisplayed()
        ui.runOnIdle { vm.attachImages("other",listOf(uri)); check(!vm.preparingImages) }
        ui.runOnIdle { vm.attachImages("session",listOf(uri)); check(vm.preparingImages || vm.attachments.isNotEmpty()) }
        ui.waitUntil(5000) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            !vm.preparingImages
        }
        ui.runOnIdle { check(vm.attachments.size == 1) { vm.notice } }
        ui.onNodeWithContentDescription("Imagen adjunta").assertIsDisplayed()
        ui.onNodeWithContentDescription("Enviar").assertIsEnabled().performClick()
        ui.runOnIdle {
            val sent = wire.last()
            check(sent.str("type")=="prompt" && sent.str("message").isEmpty())
            val image = sent.objects("images").single()
            check(image.str("type")=="image" && image.str("mimeType")=="image/jpeg" && image.str("data").startsWith("/9j/"))
            receive(JSONObject().put("type","error").put("action","prompt").put("request",sent.str("request")))
            check(!vm.sending && vm.attachments.size==1)
        }
        ui.onNodeWithContentDescription("Enviar").performClick()
        ui.runOnIdle {
            receive(JSONObject().put("type","prompt").put("request",wire.last().str("request")))
            check(vm.attachments.isEmpty())
        }
    }

    @Test fun historyDeletionRequiresConfirmationAndWaitsForServer() {
        val vm = Chat(ApplicationProvider.getApplicationContext(), ServerProfile("delete","Estudio","100.72.10.11:8787",""))
        val wire = collectWire(vm)
        fun receive(data:JSONObject) {
            Chat::class.java.getDeclaredMethod("receive",JSONObject::class.java).apply { isAccessible=true; invoke(vm,data) }
        }
        receive(JSONObject("""{"type":"welcome","projects":[],"deleteSessions":true,"chatFiles":true}"""))
        vm.state=JSONObject("""{"project":"lab","id":"current"}""")
        vm.sheet=""
        render(vm)
        ui.onNodeWithContentDescription("Acciones").performClick()
        ui.onNodeWithText("Adjuntar archivos").assertIsDisplayed().assertIsEnabled()
        ui.onNodeWithText("Acciones y comandos").performClick()
        ui.runOnIdle {
            vm.show("chats")
            receive(JSONObject("""{"type":"list","sessions":[{"project":"lab","id":"saved","title":"Para borrar"}]}"""))
        }
        val delete = ui.onNodeWithContentDescription("Eliminar conversación: Para borrar")
        delete.performClick()
        ui.onNodeWithText("Cancelar").performClick()
        ui.runOnIdle { check(wire.last().str("type") == "list") }
        delete.performClick()
        ui.onNodeWithText("Eliminar").performClick()
        ui.onNodeWithText("Para borrar").assertIsDisplayed()
        ui.runOnIdle {
            val sent = wire.last()
            check(sent.str("type") == "delete_session" && sent.str("id") == "saved" && sent.str("project") == "lab")
            receive(JSONObject().put("type","session_deleted").put("id","saved").put("request",sent.str("request")))
        }
        ui.onNodeWithText("Para borrar").assertDoesNotExist()
    }

    @Test fun imageLinksUseHttpsAndIgnoreCode() {
        val renderer = io.noties.markwon.Markwon.create(ApplicationProvider.getApplicationContext())
        val links = imageLinks(renderer.parse("""
            ![Imagen](https://cdn.example/signed?key=123#fragment)
            [Dibujo](https://images.example/dibujo.WEBP?version=2)
            Discord: https://example.org/imagen.jpg.
            ![No](http://insecure.example/file.png)
            ![No](https://user:secret@credentials.example/file.png)
            `https://code.example/file.png`
            [Página](https://html.example/index.html)
        """.trimIndent()))
        check(links.map { it.url.toString() } == listOf(
            "https://cdn.example/signed?key=123","https://images.example/dibujo.WEBP?version=2","https://example.org/imagen.jpg"
        ))
    }

    @Test fun imageDownloadDecodesOnlySupportedResponses() {
        val png = android.util.Base64.decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAwAAAAICAIAAABChommAAAAEUlEQVR4nGMIaNhAEDGMKgIAIgWQAWA5IBkAAAAASUVORK5CYII=",
            android.util.Base64.DEFAULT
        )
        val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val kind = request.url.encodedPath
            val mime = if (kind == "/html") "text/html" else "image/png"
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(if (kind == "/expired") 404 else 200).message("Test").body(png.toResponseBody(mime.toMediaType())).build()
        }.build()
        kotlinx.coroutines.runBlocking {
            suspend fun get(path:String) = downloadChatImage(client,okhttp3.Request.Builder().url("https://example.test/$path").build())
            check(get("image").bitmap?.width == 12)
            check(get("expired").expired)
            check(get("html").bitmap == null)
        }
    }

    @Test fun fileUploadStreamsBytesAndReturnsReference() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val uri = android.net.Uri.parse("content://example/document")
        val payload = byteArrayOf(42,0,-1)
        org.robolectric.Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { payload.inputStream() }
        val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            check(request.method == "POST" && request.url.encodedPath == "/v1/uploads/session")
            check(request.url.queryParameter("name") == "archivo" && request.header("Authorization") == "Bearer token")
            val bytes = okio.Buffer()
            check(request.body!!.isOneShot())
            request.body!!.writeTo(bytes)
            check(bytes.readByteArray().contentEquals(payload))
            okhttp3.Response.Builder().request(request).protocol(okhttp3.Protocol.HTTP_1_1).code(201).message("Test")
                .body("""{"id":"reference","name":"archivo"}""".toResponseBody()).build()
        }.build()
        kotlinx.coroutines.runBlocking {
            check(uploadChatFile(client,"example.test","token","session",context.contentResolver,uri) == DraftFile("reference","archivo"))
        }
    }

    @Test fun cameraWritesToPrivateContentUri() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val photo = ChatCamera.create(context)
        try {
            val uri = ChatCamera.uri(context,photo)
            check(uri.scheme == "content" && ChatCamera.find(context,photo.name) == photo)
            context.contentResolver.openOutputStream(uri)!!.use { it.write(42) }
            check(photo.readBytes().contentEquals(byteArrayOf(42)))
            check(ChatCamera.find(context,"../other.jpg") == null)
        } finally { photo.delete() }
    }

    @Test fun callWhilePiWorks() {
        val vm = Chat(ApplicationProvider.getApplicationContext(), ServerProfile("demo","Estudio","100.72.10.11:8787",""))
        vm.state = JSONObject("""{"project":"workbench","id":"session","model":{"name":"Modelo de ejemplo"},"active":true,"streaming":true}""")
        vm.paired=true
        vm.ready=true
        vm.callAgentAvailable=true
        val wire=collectWire(vm)
        vm.rows.add(JSONObject("""{"id":"1","role":"user","text":"Cambia el título y comprueba que las pruebas siguen pasando."}"""))
        vm.rows.add(JSONObject("""{"id":"2","role":"assistant","text":"He actualizado el título. Voy a ejecutar las pruebas."}"""))
        render(vm)
        ui.onNodeWithContentDescription("Llamar a Pi").performClick()
        ui.onNodeWithText("Iniciar llamada").assertIsDisplayed()
        ui.onNodeWithText("Cancelar").performClick()
        ui.runOnIdle { vm.startCall(FakeCallAudio()) }
        ui.onNodeWithContentDescription("Grabar audio").assertDoesNotExist()
        ui.onNodeWithText("Qwen local").assertIsDisplayed()
        ui.runOnIdle { vm.call!!.decision(JSONObject().put("type","call_prepare")
            .put("request",wire.last { it.str("type")=="call_prepare" }.str("request"))) }
        ui.onNodeWithText("Está respondiendo · Micrófono activo").assertIsDisplayed()
        ui.onNodeWithContentDescription("Silenciar envíos").performClick()
        ui.onNodeWithText("En silencio · Micrófono activo").assertIsDisplayed()
        ui.onNodeWithText("Micrófono").assertIsDisplayed()
        screen("call")
        ui.onNodeWithContentDescription("Reactivar envíos").performClick()
        ui.onNodeWithContentDescription("Colgar").performClick()
        ui.onNodeWithContentDescription("Interrumpir").assertIsDisplayed()
        ui.onNodeWithContentDescription("Opciones de Pi").performClick()
        ui.onNodeWithText("Mostrar botón de llamada").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Volver").performClick()
        ui.onNodeWithContentDescription("Llamar a Pi").assertDoesNotExist()
        ui.runOnIdle {
            check(!Chat(ApplicationProvider.getApplicationContext(),vm.server).showCallButton)
            vm.displayCallButton(true)
            vm.callAgentAvailable=false
        }
        ui.onNodeWithContentDescription("Grabar audio").assertIsDisplayed()
        ui.onNodeWithContentDescription("Llamar a Pi").assertDoesNotExist()
        ui.runOnIdle { vm.voiceAvailable=false }
        ui.onNodeWithContentDescription("Llamar a Pi").assertDoesNotExist()
    }

    @Test fun callAvatarShadowFadesAwayFromAvatarCenter() {
        val vm = Chat(ApplicationProvider.getApplicationContext(), ServerProfile("avatar-shadow", "Estudio", "localhost", ""))
        val call = VoiceCall(vm, FakeCallAudio())
        ui.setContent {
            MaterialTheme(colorScheme=PiColors) {
                Box(Modifier.fillMaxSize().background(Color.White)) {
                    CallAvatarLayer(vm, call, CallAvatarPresets.first(), 60.dp, 200.dp, Modifier.matchParentSize())
                }
            }
        }
        val center = ui.onNodeWithContentDescription("Avatar de llamada: Órbita azul").fetchSemanticsNode().boundsInRoot.center
        ui.runOnIdle {
            val root = ui.activity.window.decorView
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            try {
                root.draw(Canvas(bitmap))
                fun brightness(dx: Float, dy: Float) = android.graphics.Color.red(bitmap.getPixel(
                    (center.x + root.width * dx).toInt(), (center.y + root.width * dy).toInt()))
                val near = brightness(.27f, 0f)
                val mid = brightness(.39f, 0f)
                val far = brightness(0f, -.58f)
                check(near < 125 && mid > near + 30 && far > mid + 40)
                check(kotlin.math.abs(brightness(0f, -.27f) - brightness(0f, .27f)) <= 3)
            } finally { bitmap.recycle() }
        }
    }

    @Test fun callAvatarKeepsChatScrollableAndPresetsDoNotChangeTheCall() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = Chat(context, ServerProfile("avatars","Estudio","100.72.10.11:8787",""))
        vm.paired = true
        vm.ready = true
        vm.callAgentAvailable = true
        vm.state = JSONObject("""{"project":"lab","id":"session","model":{"name":"Pi"}}""")
        val wire = collectWire(vm)
        repeat(24) { vm.rows.add(JSONObject().put("id", "row$it").put("role", "user").put("text", "Mensaje $it")) }
        render(vm)
        val audio = FakeCallAudio()
        val call = ui.runOnIdle { vm.startCall(audio); vm.call!! }
        val orbit = ui.onNodeWithContentDescription("Avatar de llamada: Órbita azul")
        val idleWidth = orbit.assertIsDisplayed().fetchSemanticsNode().boundsInRoot.width
        ui.runOnIdle { repeat(5) { audio.frame(ShortArray(VoiceDetector.SAMPLES) { 3500 }) } }
        ui.onNodeWithText("Te escucho…").assertIsDisplayed()
        check(orbit.fetchSemanticsNode().boundsInRoot.width > idleWidth)
        ui.onNodeWithContentDescription("Silenciar envíos").performClick()
        check(orbit.fetchSemanticsNode().boundsInRoot.width < idleWidth)
        ui.onNodeWithContentDescription("Reactivar envíos").performClick()
        orbit.performTouchInput { swipeDown() }
        ui.onNodeWithContentDescription("Último mensaje").assertIsDisplayed()
        ui.onNodeWithContentDescription("Colgar").assertIsDisplayed()

        val edit = ui.onNodeWithContentDescription("Personalizar avatar")
        edit.performClick()
        ui.onNodeWithText("Nube").performClick()
        ui.onNodeWithContentDescription("Cerrar editor de avatar").performClick()
        orbit.assertIsDisplayed()
        edit.performClick()
        ui.onNodeWithText("Nube").performClick()
        ui.onNodeWithContentDescription("Aplicar avatar").performClick()
        ui.onNodeWithContentDescription("Avatar de llamada: Nube").assertIsDisplayed()
        ui.runOnIdle {
            check(vm.call === call && wire.single().str("type") == "call_prepare")
            check(CallAvatarLibrary(context).selected.name == "Nube")
        }
        edit.performClick()
        ui.onNodeWithText("Solo chat").performClick()
        ui.onNodeWithContentDescription("Aplicar avatar").performClick()
        ui.onNodeWithContentDescription("Avatar de llamada", substring = true).assertDoesNotExist()
        ui.onNodeWithContentDescription("Silenciar envíos").assertIsDisplayed()
        ui.onNodeWithContentDescription("Colgar").performClick()
        ui.onNodeWithContentDescription("Personalizar avatar").assertDoesNotExist()
    }

    @Test fun cropAndManageImportedCallAvatar() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = Chat(context, ServerProfile("avatar-picker","Estudio","100.72.10.11:8787",""))
        vm.paired = true
        vm.ready = true
        vm.callAgentAvailable = true
        vm.state = JSONObject("""{"project":"lab","id":"session","model":{"name":"Pi"}}""")
        val wire = collectWire(vm)
        val uri = android.net.Uri.parse("content://example.test/avatar")
        val resolver = org.robolectric.Shadows.shadowOf(context.contentResolver)
        resolver.registerInputStreamSupplier(uri) { avatarGifFixture().inputStream() }
        render(vm)
        ui.onNodeWithContentDescription("Opciones de Pi").performClick()
        ui.onNodeWithText("Tema").performScrollTo().performClick()
        ui.onNodeWithText("Avatar de llamada").performScrollTo().performClick()
        ui.onNodeWithText("Importar GIF").assertIsDisplayed().performClick()
        ui.runOnIdle {
            val activity = org.robolectric.Shadows.shadowOf(ui.activity)
            val pick = activity.nextStartedActivityForResult.intent
            check(pick.action == android.content.Intent.ACTION_OPEN_DOCUMENT)
            check(pick.getStringArrayExtra(android.content.Intent.EXTRA_MIME_TYPES).orEmpty().contentEquals(arrayOf("image/gif")))
            activity.receiveResult(pick, android.app.Activity.RESULT_OK, android.content.Intent().setData(uri))
        }
        ui.waitUntil(5000) {
            ui.runOnUiThread { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle() }
            ui.onAllNodesWithText("Recorte circular").fetchSemanticsNodes().isNotEmpty()
        }
        val preview = ui.onNodeWithContentDescription("Vista previa del recorte circular").assertIsDisplayed()
            .fetchSemanticsNode().boundsInWindow
        ui.runOnIdle {
            val root = checkNotNull(org.robolectric.shadows.ShadowDialog.getLatestDialog()?.window?.decorView)
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            try {
                root.draw(Canvas(bitmap))
                fun pixel(fraction: Float) = bitmap.getPixel((preview.left + preview.width * fraction).toInt(),
                    (preview.top + preview.height * fraction).toInt())
                // The fixture has solid-color frames: the GIF fills the circle, but not its corners.
                check(pixel(.2f) == pixel(.5f) && pixel(.05f) != pixel(.5f))
            } finally { bitmap.recycle() }
            check(CallAvatarLibrary(context).gifs.isEmpty())
        }
        ui.onNodeWithContentDescription("Zoom del GIF").performSemanticsAction(SemanticsActions.SetProgress) { it(2f) }
        ui.onNodeWithText("Guardar GIF").performScrollTo().performClick()
        ui.onNodeWithContentDescription("Aplicar avatar").performClick()
        ui.onNodeWithContentDescription("Cerrar").performClick()
        ui.runOnIdle {
            val avatar = CallAvatarLibrary(context).selected
            check(wire.isEmpty() && avatar.gif?.isFile == true && avatar.crop?.zoom == 2f)
            vm.startCall(FakeCallAudio())
        }
        ui.onNodeWithContentDescription("Avatar de llamada: GIF personal").assertIsDisplayed()
        ui.onNodeWithContentDescription("Colgar").performClick()
        ui.onNodeWithContentDescription("Opciones de Pi").performClick()
        ui.onNodeWithText("Tema").performScrollTo().performClick()
        ui.onNodeWithText("Avatar de llamada").performScrollTo().performClick()
        ui.onNodeWithText("Administrar avatares").performScrollTo().performClick()
        ui.onNodeWithText("En uso").assertIsDisplayed()
        ui.onNodeWithContentDescription("Eliminar GIF personal").performClick()
        ui.onNodeWithText("Cancelar").performClick()
        ui.onNodeWithText("En uso").assertIsDisplayed()
        ui.onNodeWithContentDescription("Eliminar GIF personal").performClick()
        ui.onNodeWithText("Eliminar").performClick()
        ui.onNodeWithText("No quedan GIF personalizados.").assertIsDisplayed()
        ui.runOnIdle { check(CallAvatarLibrary(context).selected == CallAvatarPresets.first()) }
    }

    @Test fun themeChangesApplyImmediatelyAndPersist() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = Chat(context, ServerProfile("theme","Estudio","100.72.10.11:8787",""))
        vm.paired = true
        vm.ready = true
        val settings = AppThemeSettings(context)
        val wire = collectWire(vm)
        var background = Color.Unspecified
        var hint = Color.Unspecified
        var accent = Color.Unspecified
        var accentFill = Color.Unspecified
        ui.setContent {
            // Simulate a device whose system appearance is dark.
            PiTheme(settings.mode.isDark(systemDark=true),settings) {
                background = Bg
                hint = Muted
                accent = Mint
                accentFill = DarkMint
                Conversation(vm)
            }
        }
        ui.onNodeWithContentDescription("Opciones de Pi").performClick()
        ui.onNodeWithText("Tema").performClick()
        ui.onNodeWithText("Claro").performClick()
        ui.onNodeWithText("Azul").performScrollTo().performClick()
        ui.runOnIdle {
            check(background!=PiColors.background && accent==AccentColor.Blue.resolve(darkTheme=false))
            val stored = AppThemeSettings(context)
            check(stored.mode==ThemeMode.Light && stored.accent==AccentColor.Blue)
        }
        ui.onNodeWithText("Oscuro").performScrollTo().performClick()
        ui.runOnIdle {
            check(background==PiColors.background && accent==AccentColor.Blue.resolve(darkTheme=true))
            check(hint==PiColors.onSurfaceVariant && accentFill!=PiColors.secondaryContainer)
        }
        ui.onNodeWithText("Predeterminado del sistema").performScrollTo().performClick()
        ui.onNodeWithText("Turquesa · Predeterminado").performScrollTo().performClick()
        ui.runOnIdle { check(background==PiColors.background && accent==PiColors.secondary && wire.isEmpty()) }
    }

    @Test fun customRgbCanBeEditedCancelledAndSaved() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = Chat(context, ServerProfile("rgb","Estudio","100.72.10.11:8787",""))
        vm.paired = true
        vm.ready = true
        val settings = AppThemeSettings(context)
        var applied = Color.Unspecified
        ui.setContent {
            PiTheme(dark = true, settings = settings) {
                applied = Mint
                Conversation(vm)
            }
        }
        ui.onNodeWithContentDescription("Opciones de Pi").performClick()
        ui.onNodeWithText("Tema").performClick()
        val custom = ui.onNodeWithText("Color personalizado (RGB)")
        custom.performScrollTo().performClick()
        ui.onNodeWithContentDescription("Valor de Rojo").performTextReplacement("256")
        ui.onNodeWithText("Aplicar").assertIsNotEnabled()
        ui.onNodeWithText("Cancelar").performClick()
        ui.runOnIdle { check(applied == PiColors.secondary && settings.accent == AccentColor.Mint) }

        custom.performScrollTo().performClick()
        ui.onNodeWithContentDescription("Valor de Rojo").performTextReplacement("240")
        ui.onNodeWithContentDescription("Ajustar Verde").performSemanticsAction(SemanticsActions.SetProgress) { it(144f) }
        ui.onNodeWithContentDescription("Valor de Azul").performTextReplacement("200")
        val preview = ui.onNode(hasText("#F090C8") and hasAnyAncestor(isDialog()))
        preview.performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Aplicar").assertIsEnabled().performClick()
        ui.runOnIdle {
            val expected = RgbAccent(0xF090C8)
            check(applied == expected.color && AppThemeSettings(context).accent == expected)
        }
        custom.performScrollTo().performClick()
        preview.performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Cancelar").performClick()
        ui.onNodeWithText("Turquesa · Predeterminado").performScrollTo().performClick()
        ui.runOnIdle { check(applied == PiColors.secondary && AppThemeSettings(context).accent == AccentColor.Mint) }
    }

    @Test fun pairingAndChat() {
        val vm = Chat(ApplicationProvider.getApplicationContext(),
            ServerProfile("demo","Estudio","100.72.10.11:8787",""))
        render(vm)
        ui.onNodeWithText("Vincular dispositivo").assertIsNotEnabled()
        screen("pairing")
        ui.onNode(hasSetTextAction()).performTextInput("12345678")
        ui.onNodeWithText("Vincular dispositivo").assertIsEnabled()
        ui.runOnIdle {
            vm.state = JSONObject("""{"project":"workbench","id":"session","model":{"provider":"openrouter","name":"Amazon: Nova 2 Lite"}}""")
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
        ui.onNodeWithText("Uso y créditos").performClick()
        ui.runOnIdle {
            vm.fetchingUsage=false
            vm.usage=JSONObject("""{"provider":"openrouter","account":{"balance":12.5,"unit":"USD","keyLimit":10,"keyRemaining":8.4,"monthly":1.6},"local":{"responses":4,"tokens":12570,"cost":0.012},"at":1798100400000}""")
        }
        ui.onNodeWithText("Saldo de la cuenta").assertIsDisplayed()
        ui.onNodeWithText("Límite restante").assertIsDisplayed()
        screen("usage")
        ui.onNodeWithContentDescription("Volver").performClick()
        ui.runOnIdle {
            vm.providers=listOf(
                JSONObject("""{"id":"openai","name":"OpenAI","api":true,"stored":true}"""),
                JSONObject("""{"id":"anthropic","name":"Anthropic","api":true,"oauth":true}"""),
                JSONObject("""{"id":"google","name":"Google","api":true}""")
            )
            vm.nativeCommands=listOf("settings","model","login","hotkeys","tree").map { JSONObject().put("name",it) }
        }
        ui.onNodeWithText("Proveedores").performScrollTo().performClick()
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
        ui.onNodeWithText("Ajustes de Pi").performScrollTo().assertIsDisplayed()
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
        ui.onNodeWithText("Ajustes de Pi").performScrollTo().performClick()
        centered("Ajustes de Pi")
        screen("preferences")
        ui.onNodeWithText("Filtro del árbol").performScrollTo().performClick()
        ui.onNodeWithText("Sin herramientas").performClick()
        ui.onNodeWithText("Guardar").assertIsEnabled()
        ui.onNodeWithText("Cancelar").performClick()
        ui.onNodeWithContentDescription("Volver").performClick()
        ui.onNodeWithText("Proveedores").performScrollTo().performClick()
        ui.onNodeWithText("Añadir proveedor personalizado").performClick()
        centered("Nuevo proveedor")
        ui.onNodeWithText("Admite razonamiento").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Cancelar").assertIsDisplayed()
        ui.onNodeWithText("Guardar").assertIsDisplayed()
    }

    @Test fun multipleServerProfilesAreIsolated() {
        val app=ApplicationProvider.getApplicationContext<android.app.Application>()
        val store=app.getSharedPreferences("pi-servers",android.content.Context.MODE_PRIVATE)
        store.edit().putString("profiles","[]").commit()
        val ip="100.72.10.11"
        val cert=ProcessBuilder("openssl","req","-new","-x509","-newkey","ec","-pkeyopt","ec_paramgen_curve:prime256v1",
            "-nodes","-keyout","/dev/null","-outform","DER","-days","1","-subj","/CN=test","-addext","subjectAltName=IP:"+ip)
            .start().inputStream.readBytes()
        val profile="pimobile-v1|"+ip+":8787|"+java.util.Base64.getEncoder().encodeToString(cert)
        val f=Fleet(app)
        check(runCatching {f.add("Web",profile.replace(ip,"8.8.8.8"))}.isFailure)
        check(runCatching {f.add("Otro",profile.replace(ip,"100.72.10.12"))}.isFailure)
        f.add("Estudio",profile)
        val first=f.profiles.single()
        f.chat!!.voiceQuality(true)
        check(runCatching {f.add("Duplicado",profile)}.isFailure)
        f.add("Portátil",profile.replace(":8787|",":9797|"))
        check(!f.chat!!.precise)
        check(Fleet(app).chat?.server?.name=="Portátil")
        f.select(first)
        check(f.chat!!.precise)
        ui.setContent {MaterialTheme(colorScheme=PiColors) {FleetScreen(f)}}
        ui.onNodeWithText("Cambiar o añadir servidor").performClick()
        ui.onNodeWithText("Portátil").assertIsDisplayed()
        screen("servers")
        ui.onNodeWithText("Portátil").performClick()
        ui.onNodeWithText(ip+":9797").assertIsDisplayed()
        ui.runOnIdle {f.remove(f.chat!!.server)}
        check(f.profiles.single()==first && f.chat!!.precise)
        ui.runOnIdle {f.remove(first)}
        ui.onNodeWithText("Añadir servidor").assertIsDisplayed()
        store.edit().clear().commit()
    }

    private fun collectWire(vm:Chat):List<JSONObject> {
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
        return wire
    }

    @Test fun folderTreeAndProjectCreation() {
        val vm=Chat(ApplicationProvider.getApplicationContext(),ServerProfile("demo","Estudio","100.72.10.11:8787",""))
        val wire=collectWire(vm)
        vm.paired=true
        vm.ready=true
        vm.projectPathsReady=true
        vm.projects=listOf("Móvil")
        vm.projectPaths=JSONObject().put("Móvil","/home/demo/Proyectos/Móvil")
        vm.state=JSONObject("""{"project":"Móvil","id":"session"}""")
        render(vm)
        fun answer(json:String) {
            ui.runOnIdle {
                val sent=wire.last()
                val reply=JSONObject().put("request",sent.str("request")).put("result",JSONObject(json))
                if(sent.str("type")=="project_dir") vm.picker.receive(reply) else vm.workspace.receive(reply)
            }
        }
        ui.onNodeWithContentDescription("Conversaciones").performClick()
        ui.onNodeWithText("Nuevo proyecto").performClick()
        check(wire.last().str("path")=="~")
        answer("""{"path":"/home/demo","name":"demo","stamp":"1","writable":true,"parent":"/home","folders":["Documentos","Proyectos","Recursos",".local"]}""")
        ui.onNodeWithText(".local").assertDoesNotExist()
        ui.onNodeWithContentDescription("Desplegar Proyectos").performClick()
        answer("""{"path":"/home/demo/Proyectos","folders":["Android","Móvil","Web"]}""")
        ui.onNodeWithText("Android").assertIsDisplayed()
        check(vm.picker.path=="/home/demo")
        screen("new-project")
        ui.onNodeWithContentDescription("Contraer Proyectos").performClick()
        ui.onNodeWithText("Android").assertDoesNotExist()
        ui.onNodeWithText("Proyectos").performClick()
        answer("""{"path":"/home/demo/Proyectos","name":"Proyectos","stamp":"2","writable":true,"parent":"/home/demo","folders":["Android","Móvil","Web"]}""")
        ui.onNodeWithText("Nueva carpeta").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("../web")
        ui.onNodeWithText("Crear y entrar").assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextReplacement("Mi tienda")
        ui.onNodeWithText("Crear y entrar").performClick()
        check(wire.last().str("op")=="mkdir" && wire.last().str("stamp")=="2")
        answer("""{"path":"/home/demo/Proyectos/Mi tienda","name":"Mi tienda","stamp":"3","writable":true,"parent":"/home/demo/Proyectos","folders":[]}""")
        ui.onNodeWithText("Usar esta carpeta").performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement("Tienda")
        ui.onNodeWithText("Guardar y abrir").performClick()
        check(wire.last().str("op")=="register" && wire.last().str("name")=="Tienda")
        answer("""{"project":"Tienda","created":true}""")
        check(wire.last().str("type")=="open" && wire.last().str("project")=="Tienda")
        ui.runOnIdle {vm.ready=true;vm.show("files")}
        answer("""{"path":"","items":[{"name":"app","path":"app","dir":true},{"name":"server","path":"server","dir":true},{"name":"README.md","path":"README.md","dir":false}]}""")
        ui.onNodeWithContentDescription("Desplegar app").performClick()
        answer("""{"path":"app","items":[{"name":"src","path":"app/src","dir":true},{"name":"build.gradle","path":"app/build.gradle","dir":false}]}""")
        ui.onNodeWithContentDescription("Desplegar src").performClick()
        answer("""{"path":"app/src","items":[{"name":"main","path":"app/src/main","dir":true},{"name":"test","path":"app/src/test","dir":true}]}""")
        screen("file-tree")
        ui.onNodeWithText("build.gradle").performClick()
        check(wire.last().str("path")=="app/build.gradle" && wire.last().str("op")=="read")
    }

    @Test fun modelHeaderShadowFadesRadiallyWithoutABox() {
        val vm=Chat(ApplicationProvider.getApplicationContext())
        vm.paired=true
        vm.ready=true
        vm.state=JSONObject("""{"id":"header","model":{"name":"GPT-6 Luna"},"active":true}""")
        ui.setContent {
            MaterialTheme(colorScheme=PiColors) {
                // Isolate the radial shadow from the list fade with a contrasting background and no messages.
                Box(Modifier.fillMaxSize().background(Color.White)) { Conversation(vm) }
            }
        }
        val title=ui.onNodeWithText("GPT-6 Luna").fetchSemanticsNode().boundsInRoot
        ui.runOnIdle {
            val root=ui.activity.window.decorView
            val bitmap=Bitmap.createBitmap(root.width,root.height,Bitmap.Config.ARGB_8888)
            try {
                root.draw(Canvas(bitmap))
                fun brightness(dx:Float,dy:Float)=android.graphics.Color.red(bitmap.getPixel(
                    (title.center.x+title.width*dx).toInt(),(title.center.y+title.height*dy).toInt()))
                val near=brightness(.28f,0f)
                val edge=brightness(.47f,0f)
                val below=brightness(.10f,.66f)
                val outside=brightness(.10f,1.05f)
                check(near < edge-50 && edge > 180)
                check(below < outside-40 && outside == 255)
            } finally { bitmap.recycle() }
        }
    }

    @Test fun chatScrollsUnderFloatingControls() {
        val vm=Chat(ApplicationProvider.getApplicationContext(),ServerProfile("demo","Estudio","100.72.10.11:8787",""))
        vm.paired=true
        vm.ready=true
        vm.state=JSONObject("""{"project":"Mi tienda","id":"scroll","model":{"name":"GPT-6 Luna"}}""")
        for(i in 0..15) {
            val text=when(i%3) {
                0->"He revisado los archivos de la tienda. El catálogo y el carrito ya comparten la misma lista de productos. También he actualizado el resumen de cada pedido."
                1->"Enséñame los cambios del catálogo."
                else->"Añadí una vista para comparar precios y una búsqueda por categorías. Puedes abrir el explorador y revisar el archivo del catálogo."
            }
            vm.rows.add(JSONObject().put("id","row"+i).put("role",if(i%3==1) "user" else "assistant").put("text",text))
        }
        render(vm)
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(4)
        ui.onNodeWithContentDescription("Último mensaje").assertIsDisplayed()
        val model = ui.onNodeWithText("GPT-6 Luna").assertIsDisplayed()
        screen("floating")
        val arrow=ui.onNodeWithContentDescription("Último mensaje").fetchSemanticsNode().boundsInRoot
        val editor=ui.onNode(hasSetTextAction()).fetchSemanticsNode().boundsInRoot
        check(arrow.bottom<editor.top)
        ui.runOnIdle {vm.draft="Primera línea\nSegunda línea\nTercera línea"}
        val raised=ui.onNodeWithContentDescription("Último mensaje").fetchSemanticsNode().boundsInRoot
        check(raised.top<arrow.top)
        ui.onNodeWithContentDescription("Último mensaje").performClick()
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Último mensaje").assertDoesNotExist()
        model.performClick()
        ui.onNodeWithText("Modelo").assertIsDisplayed()
        ui.onNodeWithContentDescription("Volver").performClick()
        ui.onNodeWithContentDescription("Conversaciones").performClick()
        ui.onNodeWithText("Nuevo proyecto").assertIsDisplayed()
    }

    @Test fun chatFollowsLatestUntilReadingHistory() {
        val vm=Chat(ApplicationProvider.getApplicationContext())
        vm.paired=true
        vm.ready=true
        vm.state=JSONObject("""{"project":"lab","id":"follow"}""")
        fun message(i:Int)=JSONObject().put("id","row$i").put("role","user").put("text","Mensaje $i")
        vm.rows.addAll((0..30).map(::message))
        render(vm)
        val list=ui.onNode(hasScrollToIndexAction())
        val down=ui.onNodeWithContentDescription("Último mensaje")
        ui.onNodeWithText("Mensaje 30").assertIsDisplayed()
        ui.runOnIdle { vm.rows.add(message(31)) }
        ui.onNodeWithText("Mensaje 31").assertIsDisplayed()
        down.assertDoesNotExist()

        list.performScrollToIndex(8)
        val anchor=ui.onNodeWithText("Mensaje 23")
        val before=anchor.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val reply=JSONObject().put("id","stream").put("role","assistant").put("running",true)
        fun updateReply(text:String)=JSONObject(reply.toString()).put("text",text)
        ui.runOnIdle { vm.rows.add(updateReply("Respuesta inicial")) }
        val longReply=(1..40).joinToString("\n") { "Línea de la respuesta $it" }
        ui.runOnIdle { vm.rows[vm.rows.lastIndex]=updateReply(longReply) }
        check(anchor.fetchSemanticsNode().boundsInRoot==before)
        down.assertIsDisplayed().performClick()
        down.assertDoesNotExist()
        fun replyBottom(expected:String)=ui.runOnIdle {
            val view=chatTexts().single { it.text.startsWith("Línea de la respuesta") }
            check(view.text.endsWith(expected))
            val location=IntArray(2)
            view.getLocationOnScreen(location)
            location[1]+view.height
        }
        val bottom=replyBottom("respuesta 40")
        val extended="$longReply\nContinúa la respuesta"
        ui.runOnIdle { vm.rows[vm.rows.lastIndex]=updateReply(extended) }
        ui.mainClock.advanceTimeBy(200)
        check(replyBottom("Continúa la respuesta")==bottom)
        down.assertDoesNotExist()
        ui.runOnIdle { vm.rows.add(message(32)) }
        ui.onNodeWithText("Mensaje 32").assertIsDisplayed()
        down.assertDoesNotExist()
    }

    private fun chatTexts():List<android.widget.TextView> {
        fun views(root:android.view.View):Sequence<android.widget.TextView> = sequence {
            if(root is android.widget.TextView) yield(root)
            if(root is android.view.ViewGroup) for(i in 0 until root.childCount) yieldAll(views(root.getChildAt(i)))
        }
        return views(ui.activity.window.decorView).toList()
    }

    @Test fun chatFormatsMarkdownBeforeReplyEnds() {
        val vm=Chat(ApplicationProvider.getApplicationContext())
        vm.paired=true
        vm.ready=true
        vm.state=JSONObject("""{"project":"lab","id":"markdown"}""")
        fun reply(text:String,running:Boolean=true)=JSONObject().put("id","reply").put("role","assistant")
            .put("running",running).put("text",text)
        vm.rows.add(reply("## Estado\n\n**Escuchando"))
        render(vm)
        ui.runOnIdle {
            check(chatTexts().any { it.text.startsWith("Estado") })
            vm.rows[0]=reply("## Estado\n\n**Escuchando**\n\n| A | B |\n|---|---|\n| 1 | 2 |\n\n```text\nSTT → Pi")
        }
        ui.mainClock.advanceTimeBy(200)
        ui.onNodeWithText("STT → Pi").assertExists()
        ui.runOnIdle {
            val text=chatTexts().single { it.text.startsWith("Estado") }.text as android.text.Spanned
            check(text.contains("Escuchando") && !text.contains("**"))
            check(text.getSpans(0,text.length,io.noties.markwon.ext.tables.TableRowSpan::class.java).size==2)
            vm.rows[0]=reply("**Listo**",false)
        }
        ui.runOnIdle { check(chatTexts().any { it.text.toString()=="Listo" }) }
    }

    @Test fun chatLinksOpenOnTapButNotOnLongPressOrDrag() {
        val vm=Chat(ApplicationProvider.getApplicationContext())
        vm.paired=true
        vm.ready=true
        vm.state=JSONObject("""{"project":"lab","id":"links"}""")
        vm.rows.add(JSONObject().put("id","user").put("role","user")
            .put("text","Prueba (http://100.72.10.11:8788/app.apk)."))
        vm.rows.add(JSONObject().put("id","reply").put("role","assistant")
            .put("text","[Descargar](https://example.org/real.apk) y seguir leyendo."))
        render(vm)
        ui.runOnIdle {
            val texts=chatTexts()
            val reply=texts.single {it.text.startsWith("Descargar")}
            val plain=texts.single {it.text.startsWith("Prueba")}
            val activity=org.robolectric.Shadows.shadowOf(ui.activity)
            fun touch(view:android.widget.TextView,offset:Int,hold:Long=0,drag:Boolean=false) {
                val layout=view.layout
                val x=view.totalPaddingLeft + (layout.getPrimaryHorizontal(offset)+layout.getPrimaryHorizontal(offset+1))/2
                val y=view.totalPaddingTop + layout.getLineBaseline(layout.getLineForOffset(offset))-2f
                val start=android.os.SystemClock.uptimeMillis()
                fun event(action:Int,time:Long,dx:Float=0f) {
                    android.view.MotionEvent.obtain(start,time,action,x+dx,y,0).also {
                        view.dispatchTouchEvent(it)
                        it.recycle()
                    }
                }
                event(android.view.MotionEvent.ACTION_DOWN,start)
                if(drag) event(android.view.MotionEvent.ACTION_MOVE,start+10,100f)
                if(hold>0) org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                    .idleFor(hold,java.util.concurrent.TimeUnit.MILLISECONDS)
                event(android.view.MotionEvent.ACTION_UP,start+20+hold)
            }
            check(reply.isTextSelectable && plain.isTextSelectable)
            touch(reply,2,drag=true)
            check(activity.nextStartedActivity==null)
            touch(reply,15)
            check(activity.nextStartedActivity==null)
            touch(reply,2)
            check(activity.nextStartedActivity.dataString=="https://example.org/real.apk")
            touch(plain,10)
            check(activity.nextStartedActivity.dataString=="http://100.72.10.11:8788/app.apk")
            touch(reply,2,hold=android.view.ViewConfiguration.getLongPressTimeout().toLong()+50)
            check(activity.nextStartedActivity==null)
            check(reply.hasSelection())
        }
    }

    @Test fun nativeViewRendersRealFrameAndAcceptsKeys() {
        val vm=Chat(ApplicationProvider.getApplicationContext())
        val frame=JSONObject(javaClass.getResourceAsStream("/pi-settings.json")!!.bufferedReader().readText())
        val wire=collectWire(vm)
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

    @Test fun fragmentsAndSessionMeter() {
        val vm=Chat(ApplicationProvider.getApplicationContext(),ServerProfile("demo","Estudio","100.72.10.11:8787",""))
        vm.paired=true
        vm.ready=true
        vm.state=JSONObject("""{"project":"Catálogo","id":"meter","billing":"subscription","model":{"provider":"openai-codex","name":"GPT-6 Luna"}}""")
        vm.stats=JSONObject("""{"tokens":{"input":8500,"output":405,"cacheRead":1000},"cost":0.0725,"contextUsage":{"percent":32.5,"contextWindow":100000,"tokens":32500}}""")
        val response="Para comprobar el proyecto ejecuta este comando.\n\n~~~bash\ngit status --short\n~~~\n\nPuedes guardar esta nota en el README.\n\n~~~text\nRevisar el catálogo y confirmar los cambios.\n~~~"
        vm.rows.add(JSONObject().put("id","a").put("role","assistant").put("text",response))
        render(vm)
        ui.onNodeWithText("32,5 %",useUnmergedTree=true).assertIsDisplayed()
        ui.onNodeWithText("7,25 ¢",substring=true,useUnmergedTree=true).assertIsDisplayed()
        screen("snippets")
        val clipboard=ui.activity.getSystemService(android.content.ClipboardManager::class.java)
        ui.onAllNodesWithText("Copiar")[0].performClick()
        ui.runOnIdle {check(clipboard.primaryClip!!.getItemAt(0).text.toString()=="git status --short")}
        ui.onAllNodesWithText("Copiar").onLast().performClick()
        ui.runOnIdle {check(clipboard.primaryClip!!.getItemAt(0).text.toString()=="Revisar el catálogo y confirmar los cambios.")}
        ui.onNodeWithContentDescription("Contexto",substring=true).performClick()
        ui.onNodeWithText("Ventana del modelo").assertIsDisplayed()
        ui.onNodeWithText("Uso y créditos").performScrollTo().performClick()
        ui.runOnIdle {
            vm.fetchingUsage=false
            vm.usage=JSONObject("""{"provider":"openai-codex","account":{"windows":[{"used":18,"seconds":18000,"resets":1798110000},{"used":55,"seconds":604800,"resets":1798600000}],"unit":"créditos","balance":0},"at":1798100400000,"local":{"cost":0.0725,"tokens":9905,"responses":3}}""")
        }
        ui.onNodeWithText("Límite de 5 horas").assertIsDisplayed()
        ui.onNodeWithText("82 %").assertIsDisplayed()
        ui.onNodeWithText("Límite semanal").assertIsDisplayed()
        ui.onNodeWithText("45 %").assertIsDisplayed()
        screen("subscription")
        check(contextPercent(JSONObject("""{"tokens":null,"contextWindow":12000,"percent":null}"""))=="—")
        check(sessionCents(JSONObject().put("cost",0.00001))=="<0,01 ¢")
        val markwon=io.noties.markwon.Markwon.create(ui.activity)
        val snippets=messageParts(markwon,"Intro\n\n    echo hola\n\n> Nota del día\n\n~~~kt\n  val x = 1\n~~~").filterIsInstance<MessagePart.Snippet>()
        check(snippets.map{it.text}==listOf("echo hola","Nota del día","  val x = 1"))
        val nested=messageParts(markwon,"1. Ejemplo\n\n   ~~~sh\n   git status\n   ~~~")
        check((nested.single() as MessagePart.Prose).nested.single().text=="git status")
    }

    @Test fun copySelectedTerminalText() {
        val data=JSONObject("""{"lines":[[[0,"git sta",1,0,0,7]],[[0,"tus archivo",1,0,0,11]],[[0,"otro",1,0,0,4]]],"wrapped":[1]}""")
        val source=terminalSource(data,1,1)
        check(source.text=="git status archivo\notro")
        check(source.text.substring(source.selection.start,source.selection.end)=="status")
        var dismissed=false
        ui.setContent {MaterialTheme(colorScheme=PiColors){CopySelection(source){dismissed=true}}}
        ui.onNodeWithText("Copiar selección").performClick()
        val clipboard=ui.activity.getSystemService(android.content.ClipboardManager::class.java)
        ui.runOnIdle {
            check(dismissed)
            check(clipboard.primaryClip!!.getItemAt(0).text.toString()=="status")
        }
    }

    @Test fun projectBrowser() {
        val vm=Chat(ApplicationProvider.getApplicationContext())
        vm.paired=true
        vm.ready=true
        vm.state=JSONObject("""{"project":"Estudio","id":"session"}""")
        render(vm)
        ui.onNodeWithContentDescription("Opciones de Pi").performClick()
        ui.onNodeWithText("Git").performClick()
        val b=vm.workspace
        ui.runOnIdle {
            b.loading=false
            b.error=""
            b.repo="."
            b.status=JSONObject("""{"branch":"main","head":"df61e492b","name":"Estudio","upstream":"origin/main","ahead":2,"behind":0,
                "files":[{"path":"app/src/Chat.kt","work":"M"},{"path":"README.md","index":"M"},{"path":"server/files.mjs","work":"?"}],
                "indexStats":{"added":12,"removed":2},"workStats":{"added":8,"removed":3}}""")
        }
        ui.onNodeWithText("Chat.kt").assertIsDisplayed()
        screen("git")
        ui.onNodeWithText("Chat.kt").performClick()
        ui.runOnIdle {
            b.loading=false
            b.error=""
            b.detail=JSONObject("""{"file":{"path":"app/src/Chat.kt"},"area":"work","canStage":true,"patch":"diff --git a/Chat.kt b/Chat.kt\n--- a/Chat.kt\n+++ b/Chat.kt\n@@ -12,4 +12,6 @@\n fun restore() {\n-    open(project)\n+    val id = currentSession()\n+    open(project, id)\n }"}""")
        }
        ui.onNodeWithText("Preparar archivo").performClick()
        ui.onNodeWithText("Cancelar").performClick()
        screen("diff")
        ui.onNodeWithContentDescription("Volver").performClick()
        ui.onNodeWithText("Archivos").performClick()
        ui.runOnIdle {
            b.loading=false
            b.error=""
            b.folder=JSONObject("""{"path":"","items":[{"name":"app","path":"app","dir":true},{"name":"server","path":"server","dir":true},{"name":"Chat.kt","path":"Chat.kt","dir":false}]}""")
        }
        ui.onNodeWithText("Chat.kt").performClick()
        ui.runOnIdle {
            b.loading=false
            b.error=""
            b.detail=JSONObject("""{"path":"Chat.kt","size":190,"modified":1798100400000,"text":"package dev.pimobile\n\n// Abrir el proyecto\nclass Chat {\n    val name = \"Estudio\"\n    fun restore() {\n        val id = currentSession()\n        open(project, id)\n    }\n}"}""")
        }
        ui.onNodeWithText("package dev.pimobile").assertIsDisplayed()
        screen("code")
        ui.onNodeWithContentDescription("Ajustar líneas").performClick()
        ui.onNodeWithContentDescription("Buscar en el archivo").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("restore")
        ui.onNodeWithText("1/1").assertIsDisplayed()
        ui.onNodeWithContentDescription("Revisar con Pi").performClick()
        check(vm.draft.contains("Chat.kt") && vm.sheet.isEmpty())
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
            check(vm.stats.has("tokens") && vm.stats.has("cost"))
            ui.onNodeWithContentDescription("Opciones de Pi").performClick()
            ui.onNodeWithText("Uso y créditos").performClick()
            waitFor {!vm.fetchingUsage && vm.usage.has("local")}
            check(vm.usage.has("account"))
            ui.onNodeWithContentDescription("Volver").performClick()
            ui.onNodeWithContentDescription("Volver").performClick()
            val testProject=System.getenv("PI_TEST_PROJECT")
            if(!testProject.isNullOrBlank()) {
                ui.runOnIdle {vm.open(testProject)}
                waitFor {vm.ready && vm.project==testProject}
                ui.runOnIdle {vm.pickFolder(vm.projectPaths.str(testProject))}
                waitFor {!vm.picker.loading && vm.picker.path.isNotEmpty()}
                check(vm.picker.existing==testProject)
                ui.onNodeWithContentDescription("Desplegar app").performClick()
                waitFor {!vm.picker.tree.loading && vm.picker.tree.expanded.isNotEmpty()}
                ui.onNodeWithContentDescription("Cerrar").performClick()
                ui.runOnIdle {vm.show("files")}
                val b=vm.workspace
                waitFor {!b.loading && b.folder.has("items")}
                check(b.folder.objects("items").any {it.str("name")=="README.md"})
                ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("README.md"))
                ui.onNodeWithText("README.md").performClick()
                waitFor {!b.loading && b.filePath=="README.md"}
                check(b.detail.str("text").contains("Pi Mobile"))
                ui.onNodeWithContentDescription("Volver").performClick()
                ui.onNodeWithText("Cambios").performClick()
                waitFor {!b.loading && b.status.has("branch")}
                ui.onNodeWithText("Historial").performClick()
                waitFor {!b.loading && b.history.has("commits")}
                val title=b.history.objects("commits").first().str("title")
                ui.onNodeWithText(title).performClick()
                waitFor {!b.loading && b.detail.has("patch")}
                check(b.detail.str("patch").contains("diff --git"))
                ui.onNodeWithContentDescription("Cerrar").performClick()
            }
            val session=vm.current
            ui.onNodeWithContentDescription("Terminal").performClick()
            ui.onNodeWithText("Abrir Pi en esta sesión").performClick()
            waitFor {content().length>40}
            // Pi paints the editor before it accepts commands.
            Thread.sleep(900)
            ui.waitForIdle()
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
