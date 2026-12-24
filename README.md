# Pi Mobile 0.3.0

Cliente Android en castellano para controlar [Pi Coding Agent](https://docs.earendil.com/pi/latest/cli-integration) en un servidor personal. La interfaz está escrita en Kotlin y Jetpack Compose. El puente usa Node.js, WebSocket sobre TLS y el [protocolo RPC de Pi](https://docs.earendil.com/pi/latest/rpc-commands). Probado con Pi 0.80.3 y Node 22.23.1.

## Actualizar desde la versión anterior

Instala la APK encima de la existente sin desinstalar. Se mantienen el certificado, la firma y la vinculación. La terminal de la versión 0.3 necesita el puente actualizado. El servidor mantiene la compatibilidad con el cliente anterior. Actualiza el servicio primero si estás instalando el proyecto por tu cuenta.

## Primer uso en este servidor

1. Activa Tailscale en Android 8 o posterior. Instala `out/Pi-Mobile.apk` desde una fuente de confianza. Puedes comprobar su SHA-256 en `out/SHA256SUMS`.
2. En la terminal del servidor, ejecuta `~/.local/bin/pi-mobile pair`. Introduce los ocho dígitos en la app. Cada código sustituye al anterior, dura diez minutos y admite cinco intentos.
3. Pulsa **Vincular dispositivo**. Se abrirá un chat en el primer proyecto configurado, actualmente **workbench**. El icono de menú abre las conversaciones y el selector de carpetas. Pi conserva los mensajes en su formato de sesión habitual.
4. Prueba «Dime en qué carpeta estás y qué archivos hay. No cambies nada». Pulsa las tarjetas de herramientas para desplegar argumentos y salida. Al pulsar el micrófono, Android solicita permiso. El botón de verificación envía la grabación al servidor para transcribirla. Revisa el borrador y toca la flecha para enviarlo a Pi.

## Qué se puede hacer

| Control | Función |
| --- | --- |
| Nombre del modelo | Seleccionar entre los modelos de Pi y ajustar el razonamiento si el proveedor lo permite. |
| Menú | Buscar por nombre o proyecto, reanudar una sesión de Pi o empezar otra en una carpeta configurada. |
| Tarjetas del chat | Ver texto incremental, Markdown al terminar, razonamiento que Pi exponga, argumentos, cambios, salida parcial, errores y resultado. Copiar respuestas y salidas. |
| Cuadrado de parada | Interrumpir el turno, el reintento o el comando en ejecución. |
| Redirigir o poner en cola | Cambiar el rumbo durante el turno o esperar a que el agente termine. Las colas se pueden entregar juntas o mensaje a mensaje. |
| Terminal en la cabecera | Entrar en la TUI de Pi o abrir Bash en la carpeta del proyecto. |
| Botón + | Comandos de extensiones, plantillas y habilidades que Pi anuncie en RPC. `!comando` ejecuta Bash con confirmación y añade la salida al contexto. `!!comando` la excluye. |
| Ajustes | Renombrar, consultar uso y coste, compactar contexto, ver el árbol, bifurcar desde una pregunta, duplicar una rama, exportar HTML al servidor, configurar reintentos y desconectar. |
| Extensiones | Confirmación, selección, preguntas de texto, editor, avisos, estado y widgets de texto. |
| Voz | PCM mono a 16 kHz, máximo 120 s. Parakeet v3 en CPU o Whisper Turbo en español. La grabación se procesa en memoria. Solo se envía al proveedor lo que confirmes como mensaje. |

## Gestión desde el móvil

En **Opciones de Pi → Proveedores** aparecen los proveedores del registro real de Pi. Elige uno para guardar una clave, iniciar OAuth si está disponible o quitar la credencial. La app solo recibe el estado de configuración y las indicaciones del flujo de acceso. Las claves ya guardadas en el servidor no se devuelven al teléfono. El acceso por OAuth necesita el navegador y la red del propio proveedor. Si el proveedor redirige a localhost en el móvil, copia y pega la URL completa en la app. Las credenciales de entorno o de modelos definidos fuera de Pi se administran en su origen.

**Añadir proveedor personalizado** permite registrar un identificador nuevo, URL base, formato de API, modelos y clave opcional. Para Ollama en el servidor, usa por ejemplo `ollama-local`, `http://localhost:11434/v1`, `openai-completions` y el identificador de un modelo que ya tengas descargado. Las claves se escriben en el almacén de autenticación de Pi. La definición de modelos se añade a `models.json` sin sustituir proveedores existentes. Guardar una clave no comprueba su validez ni consume una petición de inferencia.

**Opciones de Pi → Ajustes de Pi** incluye 57 campos globales de modelo, razonamiento, red, reintentos, confianza, interfaz, terminal, imágenes, recursos, contexto y herramientas. Cada cambio modifica únicamente el campo elegido con el bloqueo de archivos de Pi. Los ajustes de terminal afectan a la interfaz de Pi, que conserva su propio tema. Pulsa **Recargar Pi** al terminar para aplicar los cambios al chat. Las demás sesiones activas se pueden recargar de forma independiente. Los modelos y niveles de razonamiento ya guardados en una sesión pueden prevalecer sobre los valores por defecto.

## Modo nativo

Pulsa el icono de terminal junto a los ajustes o entra desde **+ → Modo nativo** o **Opciones de Pi → Modo nativo** cuando haya terminado el turno. Pulsa **Abrir Pi en esta sesión** o selecciona uno de los 22 comandos del Pi 0.80.3 instalado. Si seleccionas un comando, se prepara en el campo inferior. Compruébalo y pulsa Intro para enviarlo. La lista se lee del Pi instalado. Incluye la navegación interactiva de `/tree`, `/scoped-models`, `/trust`, `/hotkeys`, `/reload`, `/import` y las funciones de las extensiones. `/share` puede publicar la sesión fuera de tu servidor.

**Abrir terminal Bash** inicia `/bin/bash -i` sin Pi en la carpeta del proyecto. Puedes ejecutar varios comandos, cambiar de directorio o usar programas interactivos. La salida de esta terminal queda fuera del chat. Tu usuario del servidor ejecuta cada orden directamente con los permisos del servicio. Comprueba los comandos antes de pulsar Intro. El servicio tiene `NoNewPrivileges=true` y la shell puede tener un entorno distinto al de tu sesión SSH.

La app conecta ambas terminales por el mismo WebSocket con TLS sobre Tailscale. El servidor crea una pseudoterminal con node-pty. xterm procesa los códigos ANSI y envía la pantalla visible, el cursor y los colores. Una vista Android dibuja el resultado sin depender de un WebView. Al abrir el teclado o cambiar el tamaño de letra se ajustan las filas y columnas. Si la pantalla inicial no llega, pulsa **Reconectar**.

- Toca la pantalla o **Teclado directo** para enviar cada pulsación. Desliza la fila de teclas para ver Esc, flechas, Tab y combinaciones con Ctrl.
- Pulsa el icono de edición de abajo a la izquierda para preparar una línea antes de enviarla. Los comandos elegidos desde la lista de Pi ya aparecen en este campo. Evita introducir secretos en la línea visible. Para claves de API utiliza el formulario de proveedores.
- Desliza el contenido verticalmente para consultar hasta 300 líneas anteriores. La flecha inferior vuelve al final. El botón de copiar toma la pantalla visible y los botones − y + ajustan el texto.
- Usa `exit` en Bash, `/quit` en Pi o la flecha de volver para cerrar y reabrir el chat de origen. La flecha pide confirmación porque cerrar la terminal puede interrumpir procesos. Si desde Pi has abierto otro chat, selecciónalo después en el historial.

Cada sesión admite una terminal a la vez. El proceso RPC de esa sesión se detiene antes de iniciar la terminal. La reconexión del mismo dispositivo recupera la pantalla hasta 30 minutos después de perder la conexión. El modo de texto no implementa protocolos de imágenes ni sincronización automática del portapapeles. Algunos atajos dependen del teclado de Android.

## Dictado local

**Opciones de Pi → Dictado local** permite cambiar entre dos motores. El modo rápido carga Parakeet TDT 0.6B v3 INT8 al arrancar el servicio y detecta el idioma automáticamente. Mantiene cerca de 1 GB de memoria en este servidor y reutiliza el modelo entre grabaciones. Si no puede cargarse, usa Whisper small local. El modo de mayor precisión usa Whisper large-v3-turbo INT8 con idioma español y carga el modelo al solicitarlo. Puede tardar más que la duración del audio. No se usa un servicio remoto de transcripción ni se guardan las grabaciones. Las descargas de pesos solo ocurren durante la instalación.

Se compararon los tres motores con los primeros 20 identificadores distintos de la partición de desarrollo de [FLEURS es_419 de Google](https://huggingface.co/datasets/google/fleurs). Fueron 212,16 segundos de voz leída y 449 palabras en un Intel N100 con tres hilos. Cada tiempo total incluye la primera inferencia y excluye la carga inicial de los pesos. El servidor ejecutaba otras tareas en paralelo, por lo que las cifras de tiempo son orientativas.

| Motor local | Errores de palabra | WER | Tiempo total | Mediana por clip |
| --- | ---: | ---: | ---: | ---: |
| Whisper small | 35 | 7,80 % | 67,42 s | 3,33 s |
| Parakeet v3 | 17 | 3,79 % | 42,21 s | 1,86 s |
| Whisper Turbo | 14 | 3,12 % | 357,63 s | 18,17 s |

La tasa de error cuenta sustituciones, omisiones e inserciones y normaliza mayúsculas y puntuación. Es una muestra pequeña de español latinoamericano leído. No determina el mejor motor para todos los acentos, ruido o términos técnicos. Para repetir la comparación, prepara `dev.tsv` y la carpeta de audios `dev/` de esa partición, enlaza las carpetas `parakeet` y `turbo` del directorio privado, instala ffmpeg y ejecuta `scripts/benchmark.py` con el Python del entorno de voz y el argumento `parakeet`, `small` o `turbo`.

Se utiliza [NVIDIA Parakeet TDT 0.6B v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) en su [exportación ONNX INT8 de istupakov](https://huggingface.co/istupakov/parakeet-tdt-0.6b-v3-onnx) bajo [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). [Whisper Turbo de OpenAI](https://huggingface.co/openai/whisper-large-v3-turbo) se usa con la [conversión de Mobius Labs](https://huggingface.co/mobiuslabsgmbh/faster-whisper-large-v3-turbo). Los pesos no se incluyen en la APK ni en el ZIP de código.

## Qué sucede al perder conexión

Cada chat abierto tiene su propio proceso `pi --mode rpc --session-id …`. El cliente se vuelve a conectar y pide una instantánea con el turno, los mensajes recientes y las preguntas pendientes. El servidor mantiene hasta seis procesos simultáneos. Libera sesiones sin cliente tras 30 minutos de inactividad o antes si se necesitan plazas. Los trabajos activos continúan al bloquear el móvil mientras el puente siga funcionando. Android puede suspender la conexión en segundo plano. Los turnos en curso no sobreviven a un reinicio del propio servidor o servicio. Si pierdes conexión al enviar, revisa el historial antes de repetir una orden.

Las sesiones guardadas por la terminal se pueden reanudar si pertenecen a los proyectos configurados. Evita abrir el mismo archivo de sesión para escribir desde dos procesos de Pi a la vez. El móvil controla los procesos que lanza el puente. No se conecta al proceso interactivo de una consola ya abierta. El chat ofrece historial paginado de 80 entradas por página como máximo. Las vistas de texto de más de 32 000 caracteres se recortan. La sesión original sigue en el servidor.

## Administración y seguridad

El proceso se instala para tu usuario con systemd. En este servidor escucha en `wss://<IP_TAILSCALE>:8787/v1`. Requiere la dirección de la interfaz `tailscale0` o loopback para pruebas. No necesita publicar el puerto en el router. Limita la conectividad al dispositivo autorizado mediante las reglas de acceso de tu red Tailscale. El APK incorpora la IP y el certificado público. Android verifica el certificado y la IP y guarda el token de sesión cifrado con una clave de Android Keystore. El puente conserva hashes de los tokens en el servidor. No compartas códigos de vinculación ni la carpeta privada de configuración.

**Un dispositivo vinculado puede ejecutar comandos con tu cuenta.** La lista de proyectos limita las carpetas iniciales y las sesiones visibles. Las herramientas de Pi tienen los permisos de tu usuario, incluido el acceso a otros archivos. Pi respeta las decisiones de confianza de la cuenta y se inicia con `--offline` para evitar peticiones de inicio. Antes de confiar en un proyecto, revisa sus recursos y extensiones. El proveedor configurado recibe los prompts al usar el chat. La confirmación de comandos del chat se aplica a `!` y `!!`. En la terminal Bash, Intro ejecuta la orden directamente.

```bash
systemctl --user status pi-mobile.service
journalctl --user -u pi-mobile.service -n 50
~/.local/bin/pi-mobile pair
~/.local/bin/pi-mobile revoke
systemctl --user disable --now pi-mobile.service
```

**Revocar** invalida todos los dispositivos, códigos y conexiones. Desvincular desde el móvil borra el acceso local. Si pierdes el móvil, revoca desde el servidor. El servicio se instala en `~/.local/share/pi-mobile/server`. La configuración reside en `~/.config/pi-mobile/config.json`. Modifica `projects` con nombres y rutas absolutas y reinicia el servicio con `systemctl --user restart pi-mobile.service` cuando no haya trabajos activos. Protege y respalda `signing.p12` y `signing-password` para poder actualizar la misma aplicación. Si cambia la IP o el certificado, genera un certificado con la IP correcta, actualiza el perfil y recompila.

## Construcción y actualización

Servidor Linux con systemd de usuario, Tailscale, Node.js 22, npm, Pi autenticado, OpenSSL, Python 3 con venv, curl, g++, make y cabeceras de Node para node-pty, JDK 17 o 21 y Android SDK 35 con Build Tools 35.0.0. El primer arranque del instalador descarga los pesos de Parakeet y Whisper y crea un entorno de Python privado. Usa rutas absolutas para los proyectos iniciales. Si la configuración ya existe, se conserva. El instalador reinicia el servicio.

```bash
scripts/install.sh "$HOME/workbench" "$HOME/otro-proyecto"
scripts/build-apk.sh
scripts/share-apk.sh
```

El último paso es opcional. Publica únicamente el APK firmado durante 24 horas por HTTP sobre Tailscale en el puerto 8788. Para detenerlo antes usa `systemctl --user stop pi-mobile-download.service`. El enlace no proporciona acceso a Pi. No se incluyen claves privadas en la APK ni en el código fuente. En otro equipo de compilación basta con el archivo público `client.properties` y tu propia firma. Define `ANDROID_HOME` y `JAVA_HOME` para Gradle. En este espacio se puede cargar el entorno ya preparado con `source .build/env`.

## Pruebas

```bash
npm ci --prefix server
npm test --prefix server
./gradlew testDebugUnitTest
```

La integración ejecuta el binario real de Pi con un directorio temporal, un proveedor local de prueba y un certificado efímero. Comprueba autenticación, eventos, lectura de archivo, cola, reconexión, persistencia, árbol, bifurcación, clonado, preferencias, alta y baja de credenciales de prueba, entrada a la TUI, cambio de tamaño, comandos en Bash, historial, recuperación de la pantalla después de reconectar y aislamiento entre dispositivos. Robolectric prueba la interfaz de Compose y genera capturas en `app/build/screens` con mensajes de ejemplo. Las pruebas no consumen créditos del proveedor.

