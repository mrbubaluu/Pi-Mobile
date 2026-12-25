# AGENTS.md — Pi Mobile

## Qué es y por dónde empezar

Pi Mobile es un cliente Android para manejar **Pi Coding Agent en un servidor Linux**. La APK no ejecuta Pi ni aloja los proyectos: presenta el chat, las herramientas y el historial, y da acceso a archivos, Git, proveedores, terminal y voz. Cada servidor tiene sus propios proyectos, sesiones y credenciales. La app admite varios perfiles, con un servidor activo a la vez.

```text
Android (Kotlin/Compose, OkHttp) → WSS con certificado fijado por Tailscale → puente Node.js
  ├─ Pi RPC por stdin/stdout → chat, herramientas, sesiones y extensiones
  ├─ SDK de Pi → proveedores, OAuth y ajustes; cuotas bajo demanda
  ├─ Git y filesystem → explorador, diffs y selector de proyectos
  ├─ node-pty + xterm headless → Pi interactivo o Bash
  └─ Python local → dictado; llama.cpp/Qwen local → filtro de llamada opcional
```

Lee primero el apartado pertinente del [README.md](README.md), no toda la documentación para cada tarea. Es el manual de uso, instalación, seguridad, actualización y diagnóstico. Para voz en directo, [docs/voz/llamada.md](docs/voz/llamada.md) describe el flujo, la privacidad y las pruebas manuales. `docs/capturas/` contiene ejemplos de UI; `docs/voz/*.log` son mediciones históricas, no logs del servicio activo.

**Stack:** Android `dev.pimobile`, min API 26, target/compile 35, Kotlin 2.1.20, AGP 8.9.2, Gradle 8.13, Java 17 como destino; Compose Material 3, ViewModel/coroutines, `JSONObject`, OkHttp y Markwon. El puente usa Node.js ≥22.19, módulos `.mjs`, `ws` y `node:test`, sin paso de compilación JS. La integración probada es Pi **1.11.0** (`@earendil-works/pi-coding-agent` instalado con npm); algunos imports del SDK dependen de la distribución. Para versiones, verifica `app/build.gradle`, `build.gradle` y `server/package.json`: la versión de la APK se declara con `versionName` y `versionCode`, y es independiente de la versión del paquete Node y de la de Pi.

## Mapa por tarea

Las rutas Kotlin de la tabla son relativas a `app/src/main/java/dev/pimobile/`; las del puente, a `server/`.

| Área | Android | Puente |
| --- | --- | --- |
| Entrada, perfiles, vínculo | `MainActivity.kt`, `Servers.kt` (`Fleet`, `ServerProfile`), `Connection.kt` (TLS y `Vault`) | `main.mjs` (WSS y enrutado), `auth.mjs` (códigos, tokens y revocación) |
| Chat, sesión, cola y extensiones | `Chat.kt` (ViewModel y protocolo), `Conversation.kt` (compositor y cabecera), `Panel.kt` (menús), `Dialogs.kt` (confirmaciones y UI de extensiones) | `main.mjs` (registro/selección), `catalog.mjs` (sesiones guardadas), `session.mjs` (estado y acciones), `rpc.mjs` (JSON por líneas con Pi), `timeline.mjs` (filas de chat) |
| Render y copia | `Messages.kt` (filas, streaming, Markwon final, autoscroll), `ChatLinks.kt` (enlaces HTTP(S) y gestos), `CopySelection.kt`; `Controls.kt` y `MainActivity.kt` para componentes y estilo compartidos | `timeline.mjs` (normalización de eventos, texto y salida de herramientas) |
| Imágenes del chat | `ChatImages.kt` (preparación y vistas previas), `Conversation.kt` (adjuntos) | `images.mjs` (validación y caché), `main.mjs` (vistas previas autenticadas), `session.mjs` (envío de adjuntos) |
| Proyectos, archivos y Git | `ProjectPicker.kt`/`ProjectPickerScreen.kt` (elegir o crear directorios); `ProjectBrowser.kt`/`ProjectScreen.kt` (archivos y Git), `DirectoryTree.kt` (árbol común), `SourceViewer.kt` (código/diffs) | `projects.mjs` (`project_dir`, configuración persistente); `session.mjs` (`workspace`), `files.mjs` y `git.mjs` |
| Proveedores y uso | `Manage.kt` (claves, OAuth, ajustes), `Usage.kt` (contexto, coste y cuotas) | `admin.mjs` (SDK y catálogo de comandos nativos), `preferences.mjs`, `usage.mjs`; `session.mjs` expone métricas RPC y `provider_usage` |
| Terminal | `NativeScreen.kt` (teclado, comandos y controles), `TerminalView.kt` (View nativa, celdas y selección) | `session.mjs` (traspaso RPC/PTY), `terminal.mjs` (PTY, xterm, frames y titularidad) |
| Dictado y llamada | `Recorder.kt` (dictado), `VoiceCall.kt` (estado y envíos), `VoiceDetector.kt`/`SpeechVad.kt` (pausas y Silero), `SpeechPipe.kt` (streaming), `CallAudio.kt`/`CallRoute.kt`/`CallPlayback.kt`/`PlaybackReference.kt` (captura, eco y TTS), `CallNarrator.kt` (lectura incremental), `CallControls.kt`, `CallAvatar*.kt` (capa visual, editor y galería en el móvil) | `voice.mjs` (worker y transcripción), `voice.py`/`nemotron.py` (motores), `call-agent.mjs` (inferencia local y validación) |

## Contratos que no conviene romper

- **Transporte.** `Chat.connect`/`receive`/`send` y `server/main.mjs` son los dos extremos de `wss://IP:8787/v1`. Primero `auth` con código o token → `welcome` con proyectos y capacidades (`voice`, `voiceStream`, `callAgent`, `terminalFrames`, `chatImages`); después `open` por proyecto/ID → `snapshot`. Las acciones de sesión llevan `session`; operaciones asíncronas como `workspace`, `project_dir` y `call_filter` correlacionan `request`. Comprueba ambos extremos al cambiar mensajes/campos y descarta respuestas obsoletas al cambiar socket, perfil, sesión o pantalla.
- **Chat y reconexión.** `snapshot` reconstruye estado, filas recientes y preguntas; `state` actualiza el estado; `patch` reemplaza filas por ID, no concatena el texto en Android; `older` pagina hacia atrás. `timeline.mjs` reconstruye deltas indexados y aplica resultados finales. Un turno termina en `agent_settled`, no en `agent_end`. `prompt` usa `steer` o `followUp`. El puente conserva hasta seis sesiones en memoria y libera las inactivas sin cliente tras 30 min o por falta de plazas. Una pérdida de red no cancela el turno; un reinicio del puente sí. No reenvíes a ciegas una petición cuyo envío pudo llegar. Conserva los borradores y la posición del lector al actualizar el chat.
- **Proyectos y Git.** `project_dir` elige carpetas del servidor y puede registrar otra raíz; `workspace` inspecciona el proyecto del chat. El explorador es de solo lectura (preview UTF-8 hasta 256 KiB); `git.mjs` distingue índice, disco y HEAD. Preparar/retirar del índice o hacer commit exige revisar el estado/versión y las confirmaciones; no elimina cambios de trabajo ni publica commits. Mantén las validaciones de rutas, enlaces, credenciales, carreras y tamaños en el servidor, no solo en UI. Un proyecto define el directorio inicial de Pi, **no** un sandbox.
- **Proveedores.** Las claves guardadas no vuelven al móvil. OAuth no pasa por el chat. Los ajustes globales se guardan mediante el SDK de Pi y se aplican al recargar; una selección guardada en la sesión puede prevalecer. No mezcles coste/contexto de `get_session_stats` con cuotas de cuenta de `provider_usage`: las cuotas salen de endpoints conocidos, bajo demanda, con métricas locales como alternativa.
- **Terminal.** Pi RPC se detiene antes de abrir Pi interactivo o Bash en esa sesión y se restaura al cerrar. No abras dos escritores sobre el mismo historial. El PTY pertenece al dispositivo que lo abrió y puede recuperarse al reconectar; otros clientes no reciben control ni frames. `terminal_frame` contiene pantalla/cursor/colores de xterm; no hay WebView. Bash interactivo no añade salida al chat. Es distinto de `!`/`!!` en el compositor, que requieren confirmación y usan RPC (`!!` excluye la salida del contexto).
- **Voz.** Con `voiceStream` se envía PCM16 mono a 16 kHz en `voice_stream` (base64) y vuelve `voice_result` por sesión y petición. Solo el final se usa; los parciales son visuales. El binario completo → `transcript` queda para compatibilidad y Turbo. El dictado manual (máx. 120 s) deja un borrador revisable; Nemotron Streaming INT8 es el motor rápido y Whisper Turbo el modo preciso en español. No se cargan simultáneamente. La llamada usa el rápido: Android segmenta, interpreta silencio/reactivación y filtra eco; `call_prepare`/`call_filter` usan Qwen3-1.7B por socket Unix privado, sin historial ni herramientas. Solo una decisión válida envía `prompt` al chat activo, sin tocar el borrador; si falla el filtro, nunca reenvíes el original. Silenciar invalida el trabajo pendiente, **no apaga el micrófono**: aún transcribe localmente para reactivarse. Colgar, salir, cambiar de sesión o perder conexión libera la captura/lectura e invalida resultados tardíos sin abortar el trabajo de Pi. La síntesis es española y sin conexión, y lee solo contenido nuevo pertinente. Las autorizaciones de extensiones se resuelven en pantalla.

## Validación sin tocar un servidor real

Ejecuta desde la raíz; acota a las pruebas del área cuando sea posible:

```bash
npm ci --prefix server
npm test --prefix server
./gradlew testDebugUnitTest
# Ejemplos focalizados:
node --test server/test/workspace.test.mjs
./gradlew testDebugUnitTest --tests dev.pimobile.VoiceCallTest
```

- **Node:** `bridge.test.mjs` usa Pi real en `PATH`, proveedor SSE en loopback, certificado efímero y agente temporal; necesita OpenSSL, Git y soporte para `node-pty` (compilador/cabeceras si npm compila). No necesita Tailscale ni credenciales reales. `projects.test.mjs` y `workspace.test.mjs` usan directorios/repos desechables. `call-agent.test.mjs` prueba la validación sin modelo; `PI_TEST_CALL_HOME` habilita inferencia real opcional sin enviar nada a Pi.
- **Android:** JDK 17 o 21 y SDK 35; `ChatTest.kt` usa Robolectric/Compose para UI y protocolo simulado, con capturas en `app/build/screens`; `VoiceCallTest.kt` simula captura/TTS/transporte. No hace falta firma personal para tests debug. No actives por defecto `PI_MOBILE_TEST_CODE` (`LiveTransportTest`) ni `PI_TEST_ACCESS_FILE`/`PI_TEST_PROJECT` (`livePty`): apuntan al servidor incorporado y pueden vincular un dispositivo, consultar cuotas o abrir terminales. Para voz, el ensayo acústico en dispositivo es complementario y requiere permiso de micrófono y una voz offline instalada.

## Instalación, distribución y trabajo seguro

- `scripts/configure.sh` prepara perfil público y material privado; `scripts/install.sh` **copia** el código a `~/.local/share/pi-mobile/server/`, instala dependencias y reinicia `pi-mobile.service` (systemd de usuario). Reiniciar no copia el checkout. `~/.local/bin/pi-mobile` delega en `scripts/launcher.sh` para `profile`, `pair`, `devices` y `revoke`. Para diagnosticar, consulta `systemctl --user status pi-mobile.service` y `journalctl --user -u pi-mobile.service`; no reinstales ni reinicies como parte de una prueba ordinaria.
- Instalación mínima del puente: `scripts/install.sh --server-only --no-voice` (sin SDK ni firma). Sin `--no-voice`, instala dictado mediante `nemotron.sh`/`turbo.sh` y Python; `benchmark-stream.py` mide audio incremental y `benchmark.py` reproduce comparativas históricas. `--with-call` instala/activa Qwen y llama.cpp (Linux x86_64, SHA-256 y marcador `call/enabled`); `--no-call` desactiva sin borrar pesos. La actualización normal conserva la opción de llamada; no descargues modelos para validar cambios no relacionados.
- `scripts/build-apk.sh` compila release, verifica con `apksigner` (Build Tools 35.0.0) y escribe `out/Pi-Mobile.apk` y `out/SHA256SUMS`. Gradle lee el perfil incorporado y la firma de `PI_MOBILE_HOME` (por defecto `~/.config/pi-mobile`); para actualizar una APK instalada hace falta la misma firma. `scripts/share-apk.sh` y `scripts/download.mjs` sirven temporalmente una copia de la APK por Tailscale (HTTP 8788, 24 h), separado del puente WSS 8787. Recompilar no actualiza una descarga que ya está activa.
- El perfil incorporado/importado contiene dirección y certificado **público**; el token vive cifrado en Android Keystore y el servidor guarda hashes. No debilites el pinning, la comprobación de IP ni la revocación para facilitar pruebas. El puente solo se liga a `tailscale0` o a `127.0.0.1` para pruebas. Un móvil vinculado puede ejecutar comandos como el usuario del servicio; no publiques el puerto. El puente/Pi mantienen `NoNewPrivileges`; Bash puede ejecutarse en una unidad temporal de usuario si `PI_MOBILE_USER_SHELL=1`, con los permisos/sudo existentes de esa cuenta.
- No vuelques ni versiones `~/.config/pi-mobile/`, `~/.pi/agent/`, claves TLS o de firma, credenciales, tokens, códigos, grabaciones, historiales, APK privadas ni pesos. No uses `.build/`, `.gradle/`, `app/build/`, `out/` ni `server/node_modules/` como fuentes del proyecto. Preserva cambios previos del usuario, usa texto visible en español como el resto de la UI y actualiza el apartado del README afectado si cambian el uso, requisitos o despliegue.
