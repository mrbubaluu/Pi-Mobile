# Pi Mobile 0.7.0 · Llamada con Pi

[Volver al proyecto](../../README.md) · [Instalación completa](../../README.md#instalar-en-otro-servidor) · [Controles de llamada](../../README.md#modo-llamada)

La llamada permite hablar con el modelo del chat actual mientras trabaja. El teléfono sigue mostrando la conversación y los cambios. **Las peticiones aceptadas se envían sin revisión manual**. Si quieres revisar lo que entendió el transcriptor antes de enviarlo, usa el botón del micrófono del chat en lugar del teléfono.

**La llamada es opcional y viene desactivada en instalaciones nuevas.** La instalación normal conserva el dictado manual sin descargar Qwen ni llama.cpp. Si no activas el intermediario, no aparecen el botón del teléfono ni su ajuste en Android. Puedes usar una misma APK con servidores con y sin llamadas.

## Actualizar desde 0.6.0 con llamada

1. Espera al final de las tareas y cierra las terminales antes de reiniciar el puente. Reiniciarlo interrumpe los procesos de Pi que administra. Conserva la configuración y la firma de Android en `~/.config/pi-mobile/`.
2. En un clon limpio del servidor, ejecuta desde la raíz:

   ```bash
   git pull --ff-only origin main
   scripts/install.sh --server-only --with-call
   systemctl --user is-active pi-mobile.service
   ```

   El instalador conserva la vinculación y los proyectos existentes. Instala el reconocimiento de voz, Qwen y llama.cpp y reinicia el puente. Si **ya se han copiado** los archivos actualizados al servicio y están instalados los modelos, basta con `systemctl --user restart pi-mobile.service`. Reiniciar por sí solo no copia el código del repositorio.
3. Instala la APK 0.7.0 sobre la anterior **con la misma firma**. Concede acceso al micrófono. En los ajustes de síntesis de voz de Android descarga una voz de español que funcione sin conexión. Prueba primero con auriculares.
4. Activa Tailscale en ambos dispositivos y abre el chat con el modelo que quieras usar. Pulsa el teléfono junto al micrófono y confirma **Iniciar llamada**. El primer arranque de Qwen tarda varios segundos. No necesitas una clave de API para el intermediario; el modelo principal sigue usando su proveedor habitual.

El instalador de llamada está preparado para Linux x86_64. Reserva unos 1,2 GB de disco para Qwen y llama.cpp, además del espacio para Parakeet y Whisper. En otras arquitecturas el instalador omite el modelo de llamada. Con `--no-voice` no se habilita ni el dictado ni la llamada. Actualiza cada servidor por separado.

## Activar o desactivar solo la llamada

Si ya tienes el puente 0.7.0 con dictado, no hace falta reinstalar Python, Parakeet ni el servidor. Ejecuta **solo una** de las dos alternativas desde la raíz del proyecto cuando no haya trabajos activos.

**Activar** (descarga y verifica el modelo si falta):

```bash
scripts/call-agent.sh && systemctl --user restart pi-mobile.service
```

**Desactivar** (conserva los archivos para poder reactivar sin descargarlos):

```bash
scripts/call-agent.sh --disable && systemctl --user restart pi-mobile.service
```

El puente consulta `~/.config/pi-mobile/call/enabled` al arrancar. La presencia de los pesos por sí sola no activa el modo. Una actualización normal mantiene la elección y no descarga Qwen. El instalador completo acepta `--with-call` para instalar y activar o `--no-call` para desactivar. `--no-voice` impide usar la llamada incluso si el marcador existe; no se puede combinar con `--with-call`. Para recuperar espacio tras desactivar y reiniciar, puedes eliminar únicamente la carpeta `~/.config/pi-mobile/call/`, no el directorio de configuración que la contiene.

**Solo en este móvil:** en **Opciones de Pi → Dictado local** desmarca **Mostrar botón de llamada**. El ajuste se guarda por servidor y no cambia la instalación ni los demás móviles.

## Primera prueba sin modificar archivos

| Prueba | Resultado esperado |
| --- | --- |
| Di «Oye, a ver, dime en qué proyecto estamos, sin modificar nada» y haz una pausa. | Aparece una petición en el chat actual. El borrador anterior se conserva. |
| Mientras Pi responde, di «¿Qué tal vas?». | Se usa el modo de cola seleccionado. **Redirigir ⇄** permite cambiar entre intervenir durante el turno y esperar a que termine. |
| Di «Pi, silencio» y espera a ver **En silencio · Micrófono activo**. Di una frase inocua. | No se añade al chat ni al borrador. Pi puede seguir trabajando y la lectura sigue activa. |
| Di «Pi, escucha» como frase independiente. Espera el cambio de indicador antes de volver a hablar. | Vuelven a admitirse peticiones. La orden de reactivación no se envía al chat. |
| Di «Pi, deja de leer». | Se corta la lectura actual. Para desactivar también la siguiente, usa el altavoz. |
| Abre la paleta y elige otro avatar. | Aparece sobre el chat sin cerrar la llamada, deja desplazarlo y cambia de tamaño al hablar. **Solo chat** retira el avatar y la sombra. |
| Importa un GIF desde **Opciones de Pi → Dictado local → Avatar de llamada** antes de llamar. | Se reproduce en la vista previa y en la llamada al aplicarlo. La copia se queda en Android. |
| Cuelga o sal de la app. | Se liberan el micrófono y la lectura. El trabajo en curso de Pi no se cancela. Para pararlo, usa el cuadrado. |

**Para dejar de captar audio, cuelga.** En silencio el motor local del servidor sigue transcribiendo para reconocer la reactivación. La voz de otra persona también podría activar la llamada. El filtro no identifica al hablante y no garantiza que descarte toda conversación de fondo. Los comandos de autorización de extensiones requieren la pantalla.

## Qué procesa cada componente

```text
Micrófono Android → detección de voz y pausa → WSS → Parakeet / Whisper local
                                                        ↓ texto
Controles en Android ← silencio, reactivación, eco ← transcripción
                         ↓ solo frases admitidas
                 Qwen3 local por socket Unix
                 ├─ ignorar: sin mensaje a Pi
                 ├─ aclarar: pedir que se repita
                 └─ enviar: mensaje validado → sesión RPC y modelo elegidos
                                                     ↓ cambios del chat
                                      narración → síntesis local Android
```

- **Entrada.** `VoiceDetector.kt` analiza audio mono de 16 kHz en bloques de 40 ms. Tras unos 920 ms de pausa termina la frase. No es dictado palabra por palabra. Si hay un minuto sin pausa, se descarta la frase para no enviar una instrucción parcial. La llamada usa el motor rápido aunque el dictado manual esté en modo preciso.
- **Silencio.** `VoiceCall.kt` procesa primero los controles. Durante el silencio descarta las demás frases antes de enviarlas a Qwen. La app invalida el audio y las decisiones pendientes al silenciar y descarta las respuestas tardías al colgar. No retira peticiones que ya recibió Pi.
- **Intermediario.** `server/call-agent.mjs` inicia [Qwen3-1.7B Q4_K_M](https://huggingface.co/unsloth/Qwen3-1.7B-GGUF) con [llama.cpp](https://github.com/ggml-org/llama.cpp/releases/tag/b13689), tres hilos y 2048 tokens de contexto. Usa un socket Unix privado, sin puerto TCP adicional. Comparte el proceso, no el historial de los chats. Al cabo de cinco minutos sin usar el intermediario se libera. `scripts/call-agent.sh` fija las versiones y verifica las descargas por SHA-256.
- **Decisión.** Los mensajes `call_prepare` y `call_filter` se correlacionan por petición y sesión. Qwen recibe una sola transcripción, no el repositorio ni las credenciales de Pi. Puede limpiar muletillas y aplicar rectificaciones. Por ejemplo, «Pon el fondo verde, perdón, amarillo» puede quedar en «Pon el fondo amarillo». Se comprueban palabras añadidas, negaciones, cifras y rutas. Una respuesta truncada o inválida requiere aclaración. Si el LLM se cae no hay reenvío automático del texto original.
- **Contexto real.** Solo el resultado aceptado se envía como `prompt` con `steer` o `followUp`. Ese texto sí entra en el historial y puede salir al proveedor del modelo. El intermediario no abre otra sesión de programación ni ejecuta herramientas.
- **Salida.** `CallNarrator.kt` lee las frases nuevas y anuncia operaciones completadas. Evita recitar el historial, el razonamiento, bloques de código y salidas de herramientas. `CallAudio.kt` solicita una voz española sin conexión y cancelación de eco cuando el dispositivo la soporta. El reconocimiento y la lectura dependen del ruido, el dispositivo y la voz instalada.

## Diagnóstico

| Síntoma | Qué comprobar |
| --- | --- |
| No aparece el teléfono | El puente debe tener voz habilitada. Comprueba también que no estés en la terminal o grabando una nota. |
| No aparece el teléfono | Comprueba que actualizaste el puente, no solo la APK. Comprueba el marcador y los dos archivos de abajo, reinicia el puente cuando esté libre y revisa **Mostrar botón de llamada**. |
| Se corta la llamada o no hay lectura | Comprueba permisos, conexión y voz sin conexión. Si otro teléfono está transcribiendo o el intermediario está ocupado, espera y vuelve a llamar. |
| Se envía una frase demasiado pronto | Una pausa corta delimita el turno. Para instrucciones largas o delicadas usa el dictado con revisión. |
| Se oye la propia respuesta como entrada | Baja el volumen, usa auriculares o desactiva la lectura. No confíes en la cancelación de eco para proteger conversaciones privadas. |
| La app no descarga la nueva APK | La distribución temporal carga el archivo al arrancar: recompilar no actualiza la copia que está sirviendo. Renueva el enlace como se explica abajo. |

```bash
base="$HOME/.config/pi-mobile/call"
test -f "$base/enabled" && echo 'Llamada activada en disco'
test -x "$base/llama-b13689/llama-server" && echo 'llama.cpp disponible'
test -s "$base/Qwen3-1.7B-Q4_K_M.gguf" && echo 'Pesos presentes'
systemctl --user status pi-mobile.service --no-pager
journalctl --user -u pi-mobile.service -n 40 --no-pager
```

## Compilar y renovar la descarga privada

En el equipo con la clave de firma, sigue los [requisitos de compilación](../../README.md#compilar-la-apk). Para reemplazar una descarga existente:

```bash
scripts/build-apk.sh
(cd out && sha256sum -c SHA256SUMS)
if systemctl --user is-active --quiet pi-mobile-download.service; then
  systemctl --user stop pi-mobile-download.service
fi
scripts/share-apk.sh
```

El último comando muestra la URL privada válida durante 24 horas. La descarga necesita Tailscale y acceso al puerto 8788. **No es el servicio del chat**, que usa 8787. Para comprobar los bytes servidos desde el propio servidor, ejecuta:

```bash
url="http://$(tailscale ip -4 | head -1):8788/Pi-Mobile.apk"
curl --noproxy '*' -fsS --retry 4 --retry-connrefused "$url" | cmp - out/Pi-Mobile.apk
```

No publiques en GitHub la URL privada, la APK personalizada, la firma, los tokens, las grabaciones ni los pesos. El repositorio incluye el código y los instaladores para reproducir la versión.

## Validación

```bash
npm ci --prefix server
npm test --prefix server
./gradlew testDebugUnitTest
# Inferencia real con el modelo instalado; no envía peticiones a Pi:
PI_TEST_CALL_HOME="$HOME/.config/pi-mobile" node --test server/test/call-agent.test.mjs
```

Las pruebas de Android simulan el micrófono, la síntesis y la comunicación para verificar los controles, el borrador y la anulación de resultados tardíos. No sustituyen la prueba acústica en el teléfono. En un Intel N100 de cuatro núcleos, Qwen ocupó aproximadamente 1,4 GB de RAM y tardó unos 7 s en prepararse y 0,6–2 s en procesar frases cortas con el modelo cargado. Estos tiempos no incluyen el dictado, la red ni la respuesta del modelo principal.
