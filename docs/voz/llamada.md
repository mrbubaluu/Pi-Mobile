# Pi Mobile 0.9.0 · Llamada con Pi

[Volver al proyecto](../../README.md) · [Instalación completa](../../README.md#instalar-en-otro-servidor) · [Controles de llamada](../../README.md#modo-llamada)

La llamada permite hablar con el modelo del chat actual mientras trabaja. El teléfono sigue mostrando la conversación y los cambios. **Las peticiones aceptadas se envían sin revisión manual**. Si quieres revisar lo que entendió el transcriptor antes de enviarlo, usa el botón del micrófono del chat en lugar del teléfono.

**La llamada es opcional y viene desactivada en instalaciones nuevas.** La instalación normal conserva el dictado manual sin descargar Qwen ni llama.cpp. Si no activas el intermediario, no aparecen el botón del teléfono ni su ajuste en Android. Puedes usar una misma APK con servidores con y sin llamadas.

## Actualizar el puente y la llamada

1. Espera al final de las tareas y cierra las terminales antes de reiniciar el puente. Reiniciarlo interrumpe los procesos de Pi que administra. Conserva la configuración y la firma de Android en `~/.config/pi-mobile/`.
2. En un clon limpio del servidor, ejecuta desde la raíz:

   ```bash
   git pull --ff-only origin main
   scripts/install.sh --server-only --with-call
   systemctl --user is-active pi-mobile.service
   ```

   El instalador conserva la vinculación y los proyectos existentes. Instala el reconocimiento de voz, Qwen y llama.cpp y reinicia el puente. Si **ya se han copiado** los archivos actualizados al servicio y están instalados los modelos, basta con `systemctl --user restart pi-mobile.service`. Reiniciar por sí solo no copia el código del repositorio.
3. Instala la APK 0.9.0 sobre la anterior **con la misma firma**. Concede acceso al micrófono. En los ajustes de síntesis de voz de Android descarga una voz de español que funcione sin conexión. Prueba el altavoz a volumen moderado y compara con auriculares.
4. Activa Tailscale en ambos dispositivos y abre el chat con el modelo que quieras usar. Pulsa el teléfono junto al micrófono y confirma **Iniciar llamada**. El primer arranque de Qwen tarda varios segundos. No necesitas una clave de API para el intermediario; el modelo principal sigue usando su proveedor habitual.

El instalador de llamada está preparado para Linux x86_64. Reserva unos 1,2 GB de disco para Qwen y llama.cpp, además del espacio para Nemotron (~720 MiB) y Whisper Turbo. En otras arquitecturas el instalador omite el modelo de llamada. Con `--no-voice` no se habilita ni el dictado ni la llamada. Actualiza cada servidor por separado.

## Activar o desactivar solo la llamada

Si ya tienes el puente 0.9.0 con dictado, no hace falta reinstalar Python, Nemotron ni el servidor. Para migrar desde Parakeet actualiza primero el puente completo. Ejecuta **solo una** de las dos alternativas desde la raíz del proyecto cuando no haya trabajos activos.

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
| Con el altavoz al 25 %, 50 % y 75 %, deja leer una respuesta sin hablar. | No debería interrumpirse ni aparecer una petición nueva. Repite con auriculares y al cambiar de ruta. |
| Di «No cambies el background y revisa el backend sin hacer commit». | El parcial cambia mientras hablas. Tras la pausa se conserva el texto final completo, sin resúmenes de Qwen. Comprueba los términos y las negaciones. |
| Mientras Pi responde, di «¿Qué tal vas?». | La lectura debe cortarse mientras hablas, sin reanudar el mismo mensaje. Se usa el modo de cola seleccionado. **Redirigir ⇄** permite cambiar entre intervenir durante el turno y esperar a que termine. |
| Di «Pi, silencio» y espera a ver **En silencio · Micrófono activo**. Di una frase inocua. | No se añade al chat ni al borrador. Pi puede seguir trabajando y la lectura sigue activa. |
| Di «Pi, escucha» como frase independiente. Espera el cambio de indicador antes de volver a hablar. | Vuelven a admitirse peticiones. La orden de reactivación no se envía al chat. |
| Di «Pi, deja de leer». | Se corta la lectura actual. Para desactivar también la siguiente, usa el altavoz. |
| Abre la paleta y elige otro avatar. | Aparece sobre el chat sin cerrar la llamada, deja desplazarlo y cambia de tamaño al hablar. **Solo chat** retira el avatar y la sombra. |
| Importa un GIF desde **Opciones de Pi → Dictado local → Avatar de llamada** antes de llamar. | Se reproduce en la vista previa y en la llamada al aplicarlo. La copia se queda en Android. |
| Cuelga o sal de la app. | Se liberan el micrófono y la lectura. El trabajo en curso de Pi no se cancela. Para pararlo, usa el cuadrado. |

**Para dejar de captar audio, cuelga.** La llamada continúa en segundo plano y con la pantalla bloqueada; la notificación persistente permite colgar o silenciar. Concede el permiso de notificaciones para ver los controles en el panel. Android puede detener la llamada si destruye la actividad o el proceso, y no se reinicia automáticamente. En silencio el motor local del servidor sigue transcribiendo para reconocer la reactivación. La voz de otra persona también podría activar la llamada. El filtro no identifica al hablante y no garantiza que descarte toda conversación de fondo. Los comandos de autorización de extensiones requieren la pantalla.

## Qué procesa cada componente

```text
Micrófono Android → Silero y pausa → WSS → Nemotron Streaming en CPU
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

- **Entrada.** Silero procesa bloques de 32 ms a 16 kHz en Android. Guarda hasta 320 ms previos y cierra tras 480–640 ms de pausa o 1024 ms si detecta un conector final. Sin VAD neuronal se usan energía y 768 ms de pausa. Un minuto sin pausa cancela la frase completa. La llamada usa siempre el motor rápido.
- **Transporte.** El puente anuncia `voiceStream`. Cada `voice_stream` contiene sesión, UUID, índice y operación: `data` con PCM16LE en base64, `finish` o `cancel`. Los `voice_result` provisionales solo se muestran; nunca se envían a Pi. Solo hay una transcripción simultánea, con límite de 60 s por frase, 120 s por dictado y cola acotada. Los clientes anteriores conservan el binario de frase completa. En dictado rápido ya se transmiten paquetes antes de pulsar ✓; descartar invalida el resultado, no retira lo ya transmitido al servidor privado.
- **Silencio.** `VoiceCall.kt` procesa primero los controles. Durante el silencio descarta las demás frases antes de enviarlas a Qwen. La app invalida el audio y las decisiones pendientes al silenciar y descarta las respuestas tardías al colgar. No retira peticiones que ya recibió Pi.
- **Intermediario.** `server/call-agent.mjs` inicia [Qwen3-1.7B Q4_K_M](https://huggingface.co/unsloth/Qwen3-1.7B-GGUF) con [llama.cpp](https://github.com/ggml-org/llama.cpp/releases/tag/b13689), tres hilos y 2048 tokens de contexto. Usa un socket Unix privado, sin puerto TCP adicional. Comparte el proceso, no el historial de los chats. Al cabo de cinco minutos sin usar el intermediario se libera. `scripts/call-agent.sh` fija las versiones y verifica las descargas por SHA-256.
- **Decisión.** Los mensajes `call_prepare` y `call_filter` se correlacionan por petición y sesión. Qwen recibe una sola transcripción, no el repositorio ni las credenciales de Pi. La gramática solo admite tres etiquetas. `ENVIAR` autoriza la transcripción íntegra sin reescribirla, `IGNORAR` no genera mensaje y `DUDAR` pide repetir. Se bloquean comandos de consola, atajos y autorizaciones. Una respuesta truncada o inválida requiere aclaración. Si el LLM se cae no hay reenvío automático del texto original.
- **Contexto real.** Solo el resultado aceptado se envía como `prompt` con `steer` o `followUp`. Ese texto sí entra en el historial y puede salir al proveedor del modelo. El intermediario no abre otra sesión de programación ni ejecuta herramientas.
- **Salida.** `CallNarrator.kt` lee las frases nuevas y anuncia operaciones completadas. Evita recitar el historial, el razonamiento, bloques de código y salidas de herramientas. `CallAudio.kt` solicita una voz española sin conexión y cancelación de eco cuando el dispositivo la soporta. La ruta de comunicación solicita AEC y supresión de ruido; el aviso de filtrado limitado indica que no se pudo verificar AEC o Silero. En Android 11 o posterior con síntesis PCM compatible se reproduce mediante `AudioTrack`. Se compara el micrófono con una referencia circular de hasta 400 ms de PCM reproducido para ignorar eco residual muy correlacionado. La lectura se atenúa a los 96 ms de voz fuerte. Tras 192 ms sostenidos se detiene la lectura sin abortar Pi. Son umbrales, no tiempos acústicos medidos. Con un motor incompatible o Android anterior se usa la reproducción del TTS, sin atenuación. Sin Silero se conserva la interrupción tras transcribir. El eco residual depende del teléfono: no hay un segundo cancelador WebRTC.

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

## Prueba aislada de STT incremental

El motor `server/nemotron.py` utiliza [Nemotron 3.5 ASR Streaming 0.6B](https://huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b) con la [conversión ONNX INT8 de Soniqo](https://huggingface.co/soniqo/Nemotron-3.5-ASR-Streaming-Multilingual-0.6B-ONNX-INT8). Usa bloques de 320 ms, cachés acústicas y de decodificación por intervención, y detección automática de idioma. La conversión advierte de pérdida de precisión en inglés frente a FP16; hay que comprobar por separado términos técnicos, negaciones y cambios de idioma.

Desde la raíz, con el entorno del dictado, Linux con systemd de usuario y cgroup v2, y muestras **públicas** PCM s16le mono a 16 kHz, sin cabecera, hasta 60 s por archivo:

```bash
# Pruebas sin pesos, sin red y sin acceso al servicio
~/.config/pi-mobile/voice/bin/python -B server/test/test_nemotron.py
# Elegir un directorio de caché privado fuera del repositorio
bash scripts/nemotron.sh "$HOME/.cache/pi-mobile/nemotron-test" corto.pcm largo.pcm
```

Si aún no hay pesos en el directorio indicado, descarga unos 720 MiB de pesos y metadatos de una revisión fija y verifica SHA-256. Para evitar una segunda copia en disco, también puedes indicar `"$HOME/.config/pi-mobile/nemotron"` si ya está instalado; en ese caso **no borres ese directorio**. No sube audio. Se puede borrar el directorio de pruebas separado al terminar. El proceso de inferencia se ejecuta sin red IP, con dos hilos, cuota del 180 % de un núcleo, `Nice=10`, máximo de 1350 MiB y sin swap. **Es un proceso adicional** al servicio: reservar margen antes de probar; si se supera el límite la prueba puede terminar sin resultado. El instalador no lo ejecuta ni carga un segundo modelo.

El banco simula paquetes de 80 ms en tiempo real. `rtf` es el tiempo de cálculo dividido por la duración del audio; `tail_ms` mide desde el final programado del audio hasta obtener el texto definitivo, incluido cualquier retraso acumulado. `peak_MiB` es el máximo RSS del proceso hasta ese punto. No incluye Android, red, espera para detectar silencio, Qwen ni Pi. `--text` imprime los resultados para revisar solo con muestras públicas. Una latencia baja no descarta omisiones. Comparar las mismas grabaciones aisladas y concatenadas antes de considerar un cambio de motor.

### Resultado inicial en Intel N100

Prueba exploratoria con los tres primeros clips de [FLEURS en_us, validation](https://huggingface.co/datasets/google/fleurs) y [FLEURS es_419, test](https://huggingface.co/datasets/mteb/fleurs), numerados desde 0. Dos hilos; misma cuota para ambos motores. La referencia Parakeet procesa de golpe tras recibir el último paquete; no se ha extrapolado a duraciones que no se midieron.

| Muestra | Parakeet tras recibir la frase | Nemotron tras el último paquete programado |
| --- | ---: | ---: |
| EN0 · 6,54 s | 912 ms | 195 ms |
| ES0 · 12,84 s | 1807 ms | 274 ms |
| EN1 · 16,38 s | 2308 ms | 251 ms |
| ES0 + EN0 + ES2 + EN1 + EN2 · 53,40 s | sin dato | 171 ms |

Nemotron dio RTF 0,43–0,45 y pico RSS de 918 MiB en la serie. La **copia aislada** de Parakeet llegó a 1289 MiB RSS y el límite de memoria detuvo la prueba en el cuarto clip. Nemotron usa más tiempo de cálculo por segundo que Parakeet en los tres clips comunes, pero lo reparte durante el habla. En la concatenación omitió fragmentos enteros entre cambios bruscos de volumen e idioma. Igualando previamente cada clip a un pico de 20000/32768 se recuperó buena parte del texto (128 ms de espera, 933 MiB RSS), todavía con errores. Esa normalización usa el clip completo, no es una solución en directo. No se ha demostrado mejor precisión en español con términos ingleses dentro de la misma frase ni se ha probado con el altavoz.

Después de añadir nivelado acotado por bloque, la misma concatenación sin preprocesar pasó por Node y Python a velocidad real con paquetes de 64 ms, 110 resultados provisionales y ~130 ms hasta el final. Se recuperaron los cinco tramos, con errores de palabras. El proceso de prueba tenía un tope de 1350 MiB sin swap. Es una muestra de laboratorio, no mide el tiempo total de la llamada, ni garantiza precisión en código mixto.

## Validación

```bash
npm ci --prefix server
npm test --prefix server
./gradlew testDebugUnitTest
# Inferencia real con el modelo instalado; no envía peticiones a Pi:
PI_TEST_CALL_HOME="$HOME/.config/pi-mobile" node --test server/test/call-agent.test.mjs
```

Las pruebas de Android simulan el micrófono, la síntesis y la comunicación para verificar los controles, el borrador y la anulación de resultados tardíos. No sustituyen la prueba acústica en el teléfono. En un Intel N100 de cuatro núcleos, Qwen ocupó aproximadamente 1,4 GB de RAM y tardó unos 7 s en prepararse y 0,6–2 s en procesar frases cortas con el modelo cargado. Estos tiempos no incluyen el dictado, la red ni la respuesta del modelo principal.
