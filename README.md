# Pi Mobile

**0.9.0 · Android 8 o posterior · Pi Coding Agent 1.11.0 · Node.js 22.23.1**

Controla Pi en tus servidores desde un chat de Android. Puedes dictar en español, [activar la llamada opcional con un LLM local](docs/voz/llamada.md), seguir herramientas mientras se ejecutan, revisar el código y los cambios de Git, consultar el consumo del proveedor o abrir una terminal real. Una misma APK admite varios servidores de Tailscale y cada servidor puede autorizar varios móviles por separado.

<p>
  <img src="docs/capturas/chat.png" width="23%" alt="Chat de Pi Mobile">
  <img src="docs/capturas/git.png" width="23%" alt="Índice y cambios en Git">
  <img src="docs/capturas/code.png" width="23%" alt="Visor de código">
  <img src="docs/capturas/usage.png" width="23%" alt="Saldo de ejemplo del proveedor">
</p>

[Primer uso](#primer-uso) · [Crear un proyecto](#crear-un-proyecto) · [Segundo servidor](#instalar-en-otro-servidor) · [Dispositivos](#servidores-y-dispositivos) · [Git](#git) · [Explorador](#explorador-de-archivos) · [Créditos](#uso-y-créditos) · [Terminal](#modo-nativo) · [Llamada](#modo-llamada) · [Dictado](#dictado-local) · [Compilar](#compilar-la-apk) · [Diagnóstico](#diagnóstico) · [Pendientes](TODO.md)

## Primer uso

1. Activa Tailscale en el móvil y en el servidor. Instala `out/Pi-Mobile.apk` desde una fuente de confianza. Si vienes de una versión anterior, instala la actualización encima de la versión anterior para conservar la vinculación. La firma de la APK debe ser la misma.
2. Si el servidor ya está en el selector, selecciónalo. Para uno nuevo sigue [la instalación](#instalar-en-otro-servidor). Elige **Cambiar o añadir servidor** en la pantalla de vinculación o **Opciones de Pi → Servidores** desde el chat.
3. En el servidor ejecuta `~/.local/bin/pi-mobile pair`. Escribe el código de ocho dígitos en Android y pulsa **Vincular dispositivo**. Si ya tenías una sesión válida, entrarás directamente.
4. Escoge un proyecto desde **Conversaciones → Cambiar proyecto** o crea uno con **Nuevo proyecto**. Prueba «Dime en qué carpeta estás y qué archivos hay. No cambies nada». Toca cada herramienta para ver argumentos y resultados.
5. Con el micrófono, graba hasta dos minutos. Al confirmar la grabación aparecerá el texto transcrito en el borrador. Revísalo y envíalo con la flecha.
6. Si activaste `--with-call` en el servidor, toca el teléfono junto al micrófono para hablar sin pulsar en cada turno. Lee el aviso y pulsa **Iniciar llamada**. Prueba «Pi, silencio» y después «Pi, escucha».

El menú **+** y **Opciones de Pi** dan acceso al explorador, Git y las dos terminales. Los atajos `/project`, `/git`, `/ide`, `/files` y `/usage` abren las pantallas del móvil sin consumir una petición de inferencia.

Los mensajes se desplazan por detrás de la cabecera y del cuadro de escritura flotante. Toca la flecha hacia abajo para volver al último mensaje. Si escribes varias líneas, la flecha y el espacio al final del chat se ajustan a la altura del borrador.

### Imágenes en el chat

- Con el cuadro de escritura vacío, toca el botón circular de imagen a la derecha del campo. Si ya hay texto, encontrarás las mismas opciones en el botón **+** de la izquierda. Usa **Hacer foto** para abrir la cámara o **Adjuntar imágenes** para abrir la galería. Puedes añadir hasta tres imágenes. Puedes quitarlas antes de enviar o mandarlas sin texto. La app reduce cada imagen a un máximo de 1600 píxeles por lado y la convierte a JPEG (hasta 800 KiB). El modelo activo debe admitir imágenes: Pi las envía como contenido visual a la API del proveedor, no como enlaces. Las imágenes enviadas pueden quedar en el historial de Pi. Si retiras mensajes de la cola para recuperarlos en el borrador, Pi solo devuelve el texto.
- Para una imagen con URL, pídele a Pi que la devuelva como `![Descripción](https://ejemplo.com/imagen.png)`. El chat también reconoce enlaces HTTPS directos a JPG, PNG, WebP o GIF. Toca **Ver imagen de…** para cargar la vista previa: el móvil se conecta a ese sitio solo al tocar y no le envía el token de Pi Mobile. La caducidad de estos enlaces depende del sitio de origen.
- Para ver una imagen que Pi haya creado en el servidor, pídele que abra el archivo con la herramienta `read`. La imagen aparece en el chat sin publicarla en Internet. Las vistas previas de adjuntos y herramientas se sirven por el mismo puente TLS de Tailscale y requieren un móvil vinculado. Los enlaces privados caducan a los **5 minutos** (o antes si se llena la caché o se reinicia el puente); esto no borra el archivo ni el historial de Pi.

### Archivos e historial

- En **+ → Adjuntar archivos**, elige hasta tres archivos por mensaje, de hasta **20 MiB** cada uno. Se suben al servidor en cuanto los seleccionas. Puedes quitarlos del borrador antes de enviar. Al enviar (con o sin texto), Pi recibe las rutas absolutas; puede usar sus herramientas para abrir los archivos. No se envían como contenido visual ni hace falta un modelo que admita imágenes.
- El puente guarda estos archivos de forma privada en `uploads/` dentro de `PI_MOBILE_HOME` (por defecto, `~/.config/pi-mobile/`), con un límite global de **512 MiB**. Los limpia a los **7 días**, incluso si no llegaste a enviar el mensaje. Las rutas permanecen en el historial, pero pasado ese plazo pueden dejar de funcionar. Pídele a Pi que copie al proyecto los archivos que quieras conservar.
- En **Conversaciones → Recientes**, toca la papelera junto a un chat y confirma **Eliminar**. Esto borra el historial de Pi para ese chat del servidor, no los archivos del proyecto ni sus adjuntos. Si es el chat que tienes abierto, se abre uno nuevo en el mismo proyecto. No puedes eliminar un chat mientras haya un turno en curso o esté abierto en otro móvil. Cierra también cualquier Pi de escritorio que esté usando esa conversación antes de borrarla.

Para habilitar el envío de archivos y el borrado del historial, actualiza tanto la APK como el puente.

### Arquitectura

```text
Android (Kotlin y Jetpack Compose)
  │  WebSocket con TLS y certificado fijado · Tailscale · TCP 8787
  ▼
Puente Node.js de cada servidor Linux
  ├─ Pi RPC → conversación, herramientas y sesiones de Pi
  ├─ Pi SDK → proveedores, autenticación y preferencias
  ├─ Consultas de cuota → proveedor activo, a petición del usuario
  ├─ node-pty y xterm → Pi interactivo o Bash
  ├─ Git y sistema de archivos → proyecto abierto
  ├─ Python opcional → Nemotron Streaming o Whisper Turbo en CPU
  └─ Llamada opcional → Qwen3 local por socket Unix privado de llama.cpp
```

El móvil se conecta al puente de un servidor a la vez. Cada servidor conserva sus proyectos, sus credenciales de Pi y el historial de sus sesiones. El chat y las terminales funcionan sin una conexión SSH abierta.

## Instalar en otro servidor

### 1. Preparar el equipo

Utiliza Linux con systemd de usuario y una cuenta normal. Instala [Tailscale](https://tailscale.com/download/linux), incorpora el equipo a tu red y permite desde tus móviles el puerto TCP 8787 de ese servidor. Mantén el puerto sin publicar en Internet. El instalador usa la IPv4 de `tailscale0`. El perfil de Android admite direcciones de `100.64.0.0/10`.

Necesitas Git, Bash, Node.js 22.19 o posterior, npm, OpenSSL, Python 3, make, g++ y las cabeceras de Node para compilar `node-pty`. Para el dictado usa Python 3.10 o posterior e instala además `python3-venv` y curl. En Debian o Ubuntu puedes preparar los paquetes del sistema así, con Node.js y npm ya instalados y actualizados.

```bash
sudo apt install git openssl ca-certificates build-essential python3 python3-venv curl
node --version
npm --version
tailscale ip -4
systemctl --user status
```

Instala Pi con npm bajo el mismo usuario que ejecutará el servicio. Si tienes Pi 1.11.0 instalado con npm, conserva esa instalación. La gestión de proveedores importa los módulos de la distribución npm.

```bash
npm install --global --prefix "$HOME/.local" @earendil-works/pi-coding-agent@1.11.0
export PATH="$HOME/.local/bin:$PATH"
pi --version
mkdir -p "$HOME/workbench"
cd "$HOME/workbench"
pi
```

En Pi usa `/login` y `/model` para preparar la cuenta, comprueba los avisos de confianza y sal con `/quit`. También puedes gestionar los proveedores desde la app. Cada servidor usa sus propias credenciales.

### 2. Copiar el repositorio

Puedes usar un clon de Git, el ZIP de fuentes o un fichero `.bundle` con el historial. Para crear y enviar el bundle desde el primer equipo, ejecuta esto en la raíz del proyecto. Sustituye el destino de ejemplo por el usuario y el nombre de Tailscale del segundo equipo. El envío con `scp` solo se utiliza para copiar el archivo.

```bash
mkdir -p out
git bundle create out/Pi-Mobile.bundle --all
scp out/Pi-Mobile.bundle usuario@servidor-dos:Pi-Mobile.bundle
```

En el segundo equipo ejecuta lo siguiente.

```bash
git clone -b main "$HOME/Pi-Mobile.bundle" "$HOME/pi-mobile"
cd "$HOME/pi-mobile"
```

Si utilizas el ZIP, descomprímelo y entra en `pi-mobile/`. Si el programa de extracción pierde los permisos, ejecuta `chmod +x scripts/*.sh gradlew`.

### 3. Instalar el puente

La variante ligera permite probar la conexión sin descargar modelos de voz. No necesita Android Studio, Android SDK, Java ni la clave de firma del primer equipo.

```bash
scripts/install.sh --server-only --no-voice "$HOME/workbench"
systemctl --user status pi-mobile.service --no-pager
~/.local/bin/pi-mobile profile
~/.local/bin/pi-mobile pair
```

**La llamada es opcional.** Elige una variante por servidor. La instalación normal con dictado no descarga Qwen ni llama.cpp. El instalador reinicia el puente: espera a que terminen las tareas y cierra las terminales antes de ejecutarlo.

| Funciones | Instalación en Linux |
| --- | --- |
| Chat y herramientas sin voz | `scripts/install.sh --server-only --no-voice "$HOME/workbench"` |
| Chat y dictado local (predeterminado) | `scripts/install.sh --server-only "$HOME/workbench"` |
| Chat, dictado y llamada con Qwen | `scripts/install.sh --server-only --with-call "$HOME/workbench"` |

Al actualizar sin indicar `--with-call` ni `--no-call` se conserva la activación previa. Para desactivar la llamada sin borrar el modelo, usa `scripts/install.sh --server-only --no-call`. Para cambiar solo la llamada en un puente 0.7.0 ya instalado, consulta la [guía de activación y desactivación](docs/voz/llamada.md#activar-o-desactivar-solo-la-llamada).

En la primera instalación puedes pasar varias carpetas existentes con rutas absolutas y nombres finales distintos. Sin argumentos se crea `~/workbench`. Para añadir un proyecto después usa [Nuevo proyecto](#crear-un-proyecto) desde Android. Si prefieres configurarlo manualmente, edita únicamente el objeto `projects` de `~/.config/pi-mobile/config.json` y reinicia el servicio. Por ejemplo, este fragmento representa dos carpetas.

```json
{
  "projects": {
    "Web": "/srv/proyectos/web",
    "Android": "/srv/proyectos/android"
  }
}
```

Conserva el resto de campos de ese archivo. Una segunda ejecución del instalador conserva la configuración existente. Si necesitas que el servicio de usuario arranque sin iniciar sesión, comprueba `loginctl show-user "$USER" -p Linger` y, si procede en tu equipo, activa `sudo loginctl enable-linger "$USER"`.

### 4. Importar el servidor en el móvil

1. Copia completa la línea que imprime `pi-mobile profile` desde un canal de confianza. Contiene `pimobile-v1|IP:puerto|certificadoDERbase64`, con el certificado **público** del servidor.
2. En **Servidores → Añadir servidor**, escribe un nombre, pega el perfil y toca **Guardar y conectar**. Android comprueba la IP, la vigencia, la firma y el nombre alternativo del certificado. Rechaza perfiles duplicados.
3. Introduce el código recién generado con `pi-mobile pair`. Prueba un chat y abre el explorador para comprobar que estás en la carpeta correcta. Puedes volver al servidor anterior desde el mismo selector.

## Servidores y dispositivos

<p>
  <img src="docs/capturas/servers.png" width="25%" alt="Servidores de muestra">
  <img src="docs/capturas/provider.png" width="25%" alt="Formulario de proveedor personalizado">
  <img src="docs/capturas/diff.png" width="25%" alt="Vista de diferencias de Git">
</p>

- **Otro móvil en el mismo servidor.** Instala la misma APK. Si falta el perfil, impórtalo. Genera un `pair` nuevo por móvil. Cada código sustituye al código pendiente, funciona una vez, dura diez minutos y admite cinco intentos. Los dispositivos ya vinculados siguen autorizados.
- **Otra máquina en el mismo móvil.** Cada perfil guarda por separado su token cifrado, proyecto, última sesión y opción de dictado. Al cambiar, el móvil cierra el socket anterior y abre el del servidor elegido. El borrador activo se conserva en memoria mientras la app siga viva.
- **Pérdida del móvil.** Ejecuta `devices` en cada servidor y localiza el identificador de 12 caracteres junto al modelo y la fecha. Revoca ese identificador. Se desconectan sus conexiones activas y se cierra su terminal.
- **Eliminar un perfil o desvincular.** Borra el acceso de ese Android. Para anular el permiso en el servidor usa `revoke`. Para sustituir un certificado en la misma IP y puerto, elimina el perfil local, importa el nuevo y vuelve a vincular.

```bash
~/.local/bin/pi-mobile devices
# Sustituye el identificador por el que devuelva devices.
~/.local/bin/pi-mobile revoke 0123456789ab
# Solo en caso de querer anular todos los dispositivos y el código pendiente.
~/.local/bin/pi-mobile revoke --all
```

## Crear un proyecto

<p>
  <img src="docs/capturas/new-project.png" width="27%" alt="Selector de carpetas del servidor">
  <img src="docs/capturas/file-tree.png" width="27%" alt="Árbol de archivos del proyecto">
  <img src="docs/capturas/floating.png" width="27%" alt="Mensajes bajo la cabecera y el compositor flotantes">
</p>

1. Abre **Conversaciones → Nuevo proyecto**, pulsa **+ → Nuevo proyecto** o escribe `/project`. Aparece la carpeta personal del usuario del servidor seleccionado. Puedes comenzar en otra ubicación escribiendo, por ejemplo, `/project /srv/proyectos`.
2. Pulsa la flecha de una carpeta para desplegar sus subcarpetas sin cambiar la selección. Toca el **nombre** para entrar. Las líneas verticales y las sangrías indican los niveles del árbol. La ruta de arriba indica la ubicación elegida.
3. Para empezar desde cero pulsa **Nueva carpeta**, escribe un nombre y toca **Crear y entrar**. Repite el paso si necesitas crear varios niveles. Si ya existe la carpeta, entra en ella directamente.
4. Pulsa **Usar esta carpeta**, revisa el nombre del proyecto y toca **Guardar y abrir**. Se abrirá un nuevo chat en ese directorio. Si ya estaba registrado, verás **Abrir** con su nombre.

Crear una carpeta la guarda inmediatamente en disco, incluso si luego cierras el selector. Registrar el proyecto guarda su nombre y su ruta en la configuración del servidor, actualiza los móviles conectados y conserva el resto de los proyectos. El servicio sigue en marcha. El nombre del proyecto puede ser distinto al de la carpeta. El registro deja intactos los archivos existentes y no inicializa un repositorio Git.

### Navegar por el servidor

- La casa lleva a la carpeta personal y la carpeta con estrella al proyecto activo. El ojo alterna los directorios ocultos. **Carpeta superior** sube un nivel. Pulsa `/` en la ruta para volver a la raíz del sistema.
- Toca el lápiz o la ruta del servidor para escribir una ruta absoluta o una que empiece por `~/`. El filtro busca nombres entre las carpetas del nivel actual. La flecha superior izquierda vuelve a la ubicación anterior.
- El selector solo lista directorios y respeta los permisos del usuario de Linux. En carpetas sin permiso de escritura puedes navegar, pero no aparece **Nueva carpeta**. Se omiten enlaces simbólicos, directorios virtuales como `/proc`, `/sys` y `/dev`, y rutas protegidas como `.ssh`, `.config`, `.pi` y `.git`. En ubicaciones con más de 2500 subdirectorios usa la ruta directa.
- Las carpetas nuevas se crean con permisos privados del usuario del servicio. Los demás móviles vinculados usan esa misma cuenta. Verifica el servidor y la ubicación antes de guardar. La app impide reemplazar un archivo o proyecto existente y comprueba que la carpeta seleccionada siga siendo la misma antes de escribir.
- Si quieres usar como proyecto una subcarpeta del explorador de archivos, entra en ella y toca el icono de carpeta con el signo **+**. Podrás guardarla o crear otra dentro.

## Git

Pulsa **+ → Git** o escribe `/git`. La vista usa el repositorio del proyecto. Si la carpeta contiene varios repositorios directos, toca el nombre para elegir uno. Los cambios se consultan en el servidor, sin enviar archivos al proveedor.

| Pestaña | Qué muestra |
| --- | --- |
| Cambios | Rama, HEAD, rama de seguimiento, commits por delante y por detrás, conflictos, archivos preparados, pendientes y sin seguimiento. Los totales de líneas corresponden a los archivos que Git incluye en cada diff. |
| Historial | Commits de la rama actual en páginas de 40. Puedes filtrar por autor, texto o identificador y tocar un commit para ver su información y parche. |
| Ramas | Ramas locales, referencias remotas, etiquetas, nombres de remotos y stash. Las referencias son las del último fetch realizado en el servidor. |
| Archivos | Árbol del proyecto, búsqueda por nombre y visor de código. |

Toca un archivo para comparar sus cambios con el índice o con HEAD. Una línea verde es una adición y una roja es una eliminación. Si un archivo aparece en los dos grupos puedes revisar las dos versiones por separado. Desde el diff puedes abrir el archivo de trabajo o preparar una petición para Pi.

**Preparar archivo** añade el archivo completo al índice. **Retirar del índice** conserva la copia en disco. Revisa todo lo preparado antes de pulsar **Crear commit**. La confirmación enumera los archivos, incluidos los que haya preparado otro proceso. El commit se guarda localmente con la identidad y los hooks del servidor. Configura `git config user.name` y `git config user.email` en el repositorio si faltan. Para publicar, cambiar de rama o resolver conflictos puedes abrir Bash.

Si cambia el índice o el contenido de texto revisado, actualiza el diff antes de confirmar. Evita editar desde otro proceso durante esas operaciones. Los conflictos, operaciones Git en curso, vistas truncadas y algunos archivos especiales requieren la terminal. La vista muestra hasta 800 archivos, 300 referencias, 40 entradas de stash y 150 000 caracteres por parche. Selecciona un proyecto más específico si el repositorio es muy grande.

## Explorador de archivos

En **+ → Explorador de archivos**, `/ide` o `/files`, pulsa las flechas para expandir varias ramas del árbol a la vez. Toca el nombre de una carpeta para entrar o el de un archivo para abrirlo. Usa la ruta de arriba para volver a cualquiera de sus niveles. El icono del ojo muestra archivos ocultos. Escribe un nombre y pulsa la lupa para buscar en las subcarpetas. La búsqueda omite carpetas de dependencias y compilación frecuentes. El visor conserva accesos a los seis archivos recientes del proyecto.

- El visor de solo lectura ofrece numeración, resaltado básico de sintaxis, ajuste de línea, tamaño de texto, copia y búsqueda. Con `:42` en la búsqueda puedes saltar a la línea 42 de un archivo.
- **Ver cambios de Git** abre el diff si lo hay. **Revisar con Pi** añade la ruta a un borrador de chat que puedes editar antes de enviar.
- La vista previa muestra los primeros 256 KiB de texto UTF-8. Recorta líneas muy largas en pantalla. Los binarios muestran sus datos básicos. Se omiten enlaces simbólicos, `.git` y varias rutas típicas de credenciales. La búsqueda y las listas tienen límites para proteger la memoria del móvil.

## Copiar texto y código

<p>
  <img src="docs/capturas/snippets.png" width="30%" alt="Bloques de código y texto con copia individual y contador de sesión">
  <img src="docs/capturas/subscription.png" width="30%" alt="Ejemplo de cuotas de cinco horas y semanal">
</p>

- **Respuestas de Pi.** El chat interpreta Markdown, incluidas las tablas, mientras Pi escribe. El formato puede cambiar al completarse un enlace, una tabla o una marca de énfasis. Los bloques de código, texto delimitado y citas tienen su propio botón **Copiar**. Se copia el contenido del bloque, sin los delimitadores Markdown ni la explicación. El icono en la cabecera de la respuesta copia el mensaje completo. El texto normal se puede seleccionar con una pulsación larga para copiarlo. Toca un enlace Markdown o una URL `http://` o `https://` en texto plano para abrirlo.
- **Fragmentos.** Toca el icono de selección de un bloque o la acción **Seleccionar texto** en el visor de archivos y diffs. Arrastra los extremos sobre el fragmento y toca **Copiar selección**. La opción **Copiar todo** sigue disponible.
- **Bash y Pi interactivo.** Mantén pulsada una palabra para seleccionarla o pulsa el icono de copia de la cabecera. La vista congela el contenido visible para que puedas ajustar la selección aunque sigan llegando datos. La copia une las líneas que continuaban por falta de ancho y conserva los saltos reales. Evita copiar credenciales al portapapeles.

## Uso y créditos

En el chat, debajo del proyecto, el anillo indica qué porcentaje de la ventana de contexto del modelo se está utilizando. Toca el indicador para abrir el desglose de tokens y coste. Los datos se actualizan desde `get_session_stats` de Pi al abrir el chat, al recibir mensajes, al cambiar de modelo y tras compactar el contexto. Si Pi aún no puede calcular el porcentaje, se muestra una raya hasta la siguiente medición.

**API** y **Sub** indican el tipo de acceso que se ha podido identificar para el modelo activo. Si no se conoce, se muestra **Pi**. La cifra con `≈` es el coste estimado de la sesión completa en céntimos de dólar, con los distintos modelos y el historial compactado que Pi haya contabilizado. Por ejemplo, 0,0725 USD aparecen como 7,25 ¢. En una suscripción, la estimación puede diferir del importe cobrado y del consumo de la cuota.

En **Opciones de Pi → Uso y créditos** o con `/usage`, consulta el proveedor del modelo activo. **Actualizar** realiza una nueva consulta. Cuando el proveedor facilita límites por periodo, cada barra indica el porcentaje que queda disponible y la fecha local de renovación. Por ejemplo, ChatGPT puede devolver una ventana de cinco horas y otra semanal. Los resultados incluyen la hora de consulta. La app muestra por separado los datos de cuenta y el coste estimado de la sesión.

| Proveedor | Datos que se muestran cuando la cuenta los facilita |
| --- | --- |
| OpenAI Codex con OAuth | Porcentaje disponible por periodo, próxima renovación y créditos si la cuenta devuelve un saldo. Usa la [consulta de uso del cliente de Codex](https://github.com/openai/codex/blob/main/codex-rs/backend-client/src/client/rate_limit_resets.rs). Es una interfaz interna y puede cambiar. |
| OpenRouter | [Uso y límites de la clave](https://openrouter.ai/docs/api_reference/limits), gasto diario, semanal, mensual y total. El [saldo global](https://openrouter.ai/docs/api/api-reference/credits/get-credits) solo aparece si la credencial lo permite. |
| DeepSeek | [Saldo de la cuenta](https://api-docs.deepseek.com/api/get-user-balance) en la moneda devuelta por el proveedor. |
| Otros proveedores, URL personalizada o consulta rechazada | Métricas que Pi haya registrado para el proveedor en esta sesión. El enlace al panel de la cuenta se ofrece cuando está configurado. |

El puente solicita los datos de cuota a direcciones fijas del proveedor usando la autenticación de Pi. No envía el chat en esa consulta. Las cifras locales suman las entradas de uso y respuestas de ese proveedor en todas las ramas de la sesión, incluidos los tokens de caché. No representan la facturación de toda la cuenta. Las suscripciones y los modelos sin tarifa registrada pueden mostrar un coste estimado de cero. Para revisar el contexto de la conversación usa **Uso y coste**.

## Qué se puede hacer

| Control | Función |
| --- | --- |
| Nombre del modelo | Seleccionar entre los modelos de Pi y ajustar el razonamiento si el proveedor lo permite. |
| Menú | Buscar por nombre o proyecto, reanudar una sesión de Pi o empezar otra en una carpeta configurada. |
| Avisos de chat terminado | Si se activan, Android avisa cuando Pi acaba un turno en otro chat o mientras la app no está visible. El aviso muestra un extracto de la respuesta y abre la conversación. |
| Tarjetas del chat | Ver Markdown mientras Pi escribe, razonamiento que Pi exponga, argumentos, cambios, salida parcial, errores y resultado. Abrir enlaces y copiar respuestas y salidas. Al final del chat se siguen los mensajes nuevos; al subir para leer el historial, la vista se queda donde está. |
| Cuadrado de parada | Interrumpir el turno, el reintento o el comando en ejecución. |
| Redirigir o poner en cola | Cambiar el rumbo durante el turno o esperar a que el agente termine. Las colas se pueden entregar juntas o mensaje a mensaje. |
| Terminal en la cabecera | Entrar en la TUI de Pi o abrir Bash en la carpeta del proyecto. |
| Botón + | Comandos de extensiones, plantillas y habilidades que Pi anuncie en RPC. `!comando` ejecuta Bash con confirmación y añade la salida al contexto. `!!comando` la excluye. |
| Ajustes | Renombrar, consultar uso y coste, compactar contexto, ver el árbol, bifurcar desde una pregunta, duplicar una rama, exportar HTML al servidor, configurar reintentos y desconectar. |
| Extensiones | Confirmación, selección, preguntas de texto, editor, avisos, estado y widgets de texto. |
| Voz | PCM mono a 16 kHz, máximo 120 s. Nemotron en directo en CPU o Whisper Turbo en español. La grabación se procesa en memoria. Solo se envía al proveedor lo que confirmes como mensaje. |

## Gestión desde el móvil

En **Opciones de Pi → Proveedores** aparecen los proveedores del registro real de Pi. Elige uno para guardar una clave, iniciar OAuth si está disponible o quitar la credencial. La app solo recibe el estado de configuración y las indicaciones del flujo de acceso. Las claves ya guardadas en el servidor no se devuelven al teléfono. El acceso por OAuth necesita el navegador y la red del propio proveedor. Si el proveedor redirige a localhost en el móvil, copia y pega la URL completa en la app. Las credenciales de entorno o de modelos definidos fuera de Pi se administran en su origen.

**Añadir proveedor personalizado** permite registrar un identificador nuevo, URL base, formato de API, modelos y clave opcional. Para Ollama en el servidor, usa por ejemplo `ollama-local`, `http://localhost:11434/v1`, `openai-completions` y el identificador de un modelo que ya tengas descargado. Las claves se escriben en el almacén de autenticación de Pi. La definición de modelos se añade a `models.json` sin sustituir proveedores existentes. Guardar una clave no comprueba su validez ni consume una petición de inferencia.

**Opciones de Pi → Tema** permite elegir entre Claro, Oscuro y Predeterminado del sistema, cambiar el color de acento (el turquesa que resalta iconos, enlaces y textos) y elegir el avatar o GIF de llamada. Puedes elegir un color predefinido o abrir **Color personalizado (RGB)** y ajustar los canales rojo, verde y azul de 0 a 255. Se guarda el RGB elegido; si hace falta para que el texto se lea, la app ajusta el brillo del acento según el tema. Los cambios se aplican en el móvil, para todos los perfiles, sin recargar Pi. La terminal conserva los colores que envía Pi o Bash.

**Opciones de Pi → Ajustes de Pi** incluye 77 campos globales de modelo, razonamiento, red, reintentos, confianza, interfaz, terminal, imágenes, recursos, contexto y herramientas. Cada cambio modifica únicamente el campo elegido con el bloqueo de archivos de Pi. Los ajustes de terminal afectan a la interfaz de Pi, que conserva su propio tema. Pulsa **Recargar Pi** al terminar para aplicar los cambios al chat. Las demás sesiones activas se pueden recargar de forma independiente. Los modelos y niveles de razonamiento ya guardados en una sesión pueden prevalecer sobre los valores por defecto.

## Modo nativo

Pulsa el icono de terminal junto a los ajustes o entra desde **+ → Modo nativo** o **Opciones de Pi → Modo nativo** cuando haya terminado el turno. Pulsa **Abrir Pi en esta sesión** o selecciona uno de los 24 comandos del Pi 1.11.0 instalado. Si seleccionas un comando, se prepara en el campo inferior. Compruébalo y pulsa Intro para enviarlo. La lista se lee del Pi instalado. Incluye la navegación interactiva de `/tree`, `/scoped-models`, `/trust`, `/hotkeys`, `/reload`, `/import` y las funciones de las extensiones. `/share` puede publicar la sesión fuera de tu servidor.

**Abrir terminal Bash** inicia `/bin/bash -i` en la carpeta del proyecto. Puedes ejecutar varios comandos, cambiar de directorio o usar programas interactivos. La salida se mantiene fuera del chat. Tu usuario del servidor ejecuta cada orden. Comprueba los comandos antes de pulsar Intro.

### Usar sudo

El instalador configura `PI_MOBILE_USER_SHELL=1` en la unidad de usuario. Para la terminal Bash, el puente solicita a [systemd-run](https://manpages.debian.org/trixie/systemd/systemd-run.1.en.html) una unidad temporal con pseudoterminal y el usuario habitual del servidor. Se necesita un gestor systemd de usuario en funcionamiento y el ejecutable `/usr/bin/systemd-run`. Al cerrar Bash se libera la unidad. El puente, el agente Pi y las órdenes del chat siguen bajo `NoNewPrivileges=true`.

En **Modo nativo → Abrir terminal Bash**, puedes probar `sudo -v` si la cuenta está autorizada en el servidor. Usa **Teclado directo** para escribir la contraseña cuando la pida la terminal y pulsa Intro. Es habitual que no se dibujen los caracteres. No escribas la contraseña en el chat ni en **Preparar línea**. Para invalidar la autorización de sudo al terminar, usa `sudo -k`.

La actualización mantiene la política de sudo del equipo. Las cuentas sin autorización continúan sin ella. Un dispositivo vinculado tiene acceso a una terminal como tu usuario. Si lo pierdes, revoca su acceso en cada servidor. Para restaurar el modo restringido de Bash, configura `PI_MOBILE_USER_SHELL=0` en la unidad, ejecuta `systemctl --user daemon-reload` y reinicia el puente cuando no queden trabajos abiertos.


La app conecta ambas terminales por el mismo WebSocket con TLS sobre Tailscale. El servidor crea una pseudoterminal con node-pty. xterm procesa los códigos ANSI y envía la pantalla visible, el cursor y los colores. Una vista Android dibuja el resultado sin depender de un WebView. Al abrir el teclado o cambiar el tamaño de letra se ajustan las filas y columnas. Si la pantalla inicial no llega, pulsa **Reconectar**.

- Toca la pantalla o **Teclado directo** para enviar cada pulsación. Desliza la fila de teclas para ver Esc, flechas, Tab y combinaciones con Ctrl.
- Pulsa el icono de edición de abajo a la izquierda para preparar una línea antes de enviarla. Los comandos elegidos desde la lista de Pi ya aparecen en este campo. Evita introducir secretos en la línea visible. Para claves de API utiliza el formulario de proveedores.
- Desliza el contenido verticalmente para consultar hasta 300 líneas anteriores. La flecha inferior vuelve al final. El botón de copiar abre la selección de la pantalla visible y los botones − y + ajustan el texto.
- Usa `exit` en Bash, `/quit` en Pi o la flecha de volver para cerrar y reabrir el chat de origen. La flecha pide confirmación porque cerrar la terminal puede interrumpir procesos. Si desde Pi has abierto otro chat, selecciónalo después en el historial.

Cada sesión admite una terminal a la vez, reservada al dispositivo que la abrió. El proceso RPC de esa sesión se detiene antes de iniciar la terminal. La reconexión del mismo dispositivo recupera la pantalla hasta 30 minutos después de perder la conexión. El modo de texto no implementa protocolos de imágenes ni sincronización automática del portapapeles. Algunos atajos dependen del teclado de Android.

## Modo llamada

[Guía de instalación, privacidad, diagnóstico y pruebas](docs/voz/llamada.md). El botón solo aparece si el servidor tiene voz y la llamada activada. Puedes ocultarlo en ese móvil desde **Opciones de Pi → Dictado local → Mostrar botón de llamada** sin afectar a los demás móviles ni al dictado.

<img src="docs/capturas/call.png" width="260" alt="Llamada en silencio con Pi trabajando en el chat actual">

El botón del **teléfono** abre una llamada en el chat actual, también si Pi ya está trabajando. **No hay revisión antes de enviar**: habla en frases y deja una pausa de aproximadamente un segundo. Qwen clasifica la transcripción definitiva sin reescribirla antes de enviar la petición al modelo elegido en ese chat sin tocar tu borrador. Durante un turno, toca **Redirigir ⇄** para alternar entre dar indicaciones ahora y ponerlas en cola. Las solicitudes de autorización se resuelven en pantalla, no por voz. La burbuja de la llamada muestra qué está activo: el micrófono, la transcripción local, Qwen, el modelo del chat o la voz de Pi.

El **avatar de llamada** respira sobre el chat. La sombra es más intensa alrededor del avatar y se desvanece hacia fuera, sin impedir que desplaces o uses el chat. El avatar se agranda con tu voz, pulsa con los mensajes nuevos y la lectura de Pi, y se reduce en silencio. Toca la **paleta** en la cabecera para elegir Órbita azul, Nube, Pi Bot, Brasa o **Solo chat** (sin avatar ni sombreado). Pulsa ✓ para aplicar la elección.

Con **Importar GIF** puedes añadir hasta 12 GIF de hasta 8 MB y 1024 píxeles por lado. Tras elegir el archivo, arrástralo y ajusta el zoom en la vista previa circular. Pulsa **Guardar GIF** para añadirlo a la galería y ✓ para usarlo en la llamada. El recorte conserva la animación y se guarda solo en el móvil, sin modificar el GIF original.

En **Administrar avatares**, dentro de **Personalizados**, puedes eliminar GIF antiguos de la galería sin borrar los archivos originales. Si eliminas el que está en uso, se vuelve a **Órbita azul**. El selector de Android puede cubrir la app sin cerrar la llamada; para importar antes de llamar, ve a **Opciones de Pi → Tema → Avatar de llamada**.

| Control | Efecto |
| --- | --- |
| «Pi, silencio» o botón de micrófono | Descarta el audio pendiente y deja de enviar mensajes al agente. Comprueba que aparezca **En silencio**. No retira mensajes ya enviados. |
| «Pi, escucha» o botón de micrófono | Reactiva los envíos. Di la orden sola y espera a que cambie el indicador antes de continuar. |
| «Pi, deja de leer» | Interrumpe la lectura actual sin parar a Pi. El botón de altavoz desactiva o reactiva la lectura de las siguientes respuestas. |
| Cuadrado | Interrumpe el trabajo de Pi, no la llamada. |
| Teléfono rojo o Atrás | Cierra el micrófono y la lectura. Pi sigue trabajando. |

**Silencio no apaga el micrófono.** El detector del móvil sigue enviando fragmentos de voz por el canal cifrado al transcriptor local de tu servidor. Android comprueba la orden de reactivación y descarta el resto sin enviarlo a Qwen, al chat, al borrador ni al proveedor del modelo. No distingue quién habla. Para una conversación privada, cuelga. La llamada continúa al dejar la app o bloquear el móvil mediante un servicio de primer plano. La notificación permite volver al chat, silenciar o colgar; concede el permiso de notificaciones para verla en la barra y el panel. Si lo deniegas, Android muestra el servicio en el gestor de aplicaciones activas. La llamada termina al colgar, cambiar de sesión o perder la conexión; Android también puede detenerla si destruye la actividad o el proceso. No se reinicia automáticamente.

**Hablar mientras Pi lee** baja el volumen de la lectura al detectar voz sostenida y corta la narración local sin esperar al servidor. No aborta la ejecución: usa el cuadrado para detener el trabajo. El altavoz usa la ruta de comunicación y la cancelación de eco del dispositivo cuando está disponible. [Pruebas acústicas y de rendimiento](docs/voz/llamada.md#primera-prueba-sin-modificar-archivos).

`VoiceCall` coordina cada llamada en Android. Detecta actividad con Silero en bloques de 32 ms y usa siempre el [motor rápido](#dictado-local) del servidor. Si pasa un minuto sin pausa descarta esa frase y pide repetirla. Si el transcriptor se satura, la llamada se corta con un aviso.

El puente arranca **Qwen3-1.7B Q4_K_M** en CPU al iniciar la llamada. El modelo recibe cada frase por separado, sin historial, credenciales ni herramientas de Pi. Solo puede responder **ENVIAR**, **IGNORAR** o **DUDAR**. Si autoriza una petición, se conserva íntegra la transcripción final, incluidas las muletillas, negaciones y correcciones. No puede recuperar palabras que omitió el transcriptor. Si la frase es dudosa, la app pide repetirla. Si falla el LLM, no se reenvía la transcripción en bruto. El filtro **puede equivocarse** y no sustituye al silencio ni a la revisión manual del dictado. Los envíos aceptados tienen los mismos permisos que los del chat.

`scripts/call-agent.sh` instala en `~/.config/pi-mobile/call/` [llama.cpp b13689](https://github.com/ggml-org/llama.cpp/releases/tag/b13689) para Linux x86_64 y [Qwen3-1.7B cuantizado por Unsloth](https://huggingface.co/unsloth/Qwen3-1.7B-GGUF) (Apache 2.0). Verifica las descargas por SHA-256. El proceso usa un socket Unix privado, sin puerto de red, y se cierra tras cinco minutos de inactividad. En el Intel N100 usó unos 1,4 GB de RAM; en pruebas con frases cortas tardó unos 7 s en prepararse y entre 0,6 y 2 s por petición una vez caliente, además de la pausa y el dictado. Las cifras dependen de la carga y de la longitud de la frase.

La lectura utiliza una voz **de español sin conexión** del motor de síntesis de Android. Si no está instalada, la llamada permite seguir dictando y muestra un aviso. Descarga los datos de voz en los ajustes de síntesis de voz del móvil. La app lee frases nuevas y anuncia operaciones como los cambios en archivos, sin recitar el historial, el razonamiento o la salida de terminal. Para evitar que el micrófono recoja las respuestas, usa auriculares. El filtrado de eco depende del dispositivo.

## Dictado local

El dictado iniciado en el chat sigue grabando si bloqueas el teléfono o sales de la app. La notificación permite terminar la grabación; la transcripción se incorpora al borrador, sin enviarse automáticamente. El límite sigue siendo de 120 segundos. Si Android detiene la aplicación o se pierde la conexión, la grabación puede interrumpirse.

**Opciones de Pi → Dictado local** permite cambiar entre dos motores. El modo rápido usa **Nemotron 3.5 ASR Streaming 0.6B INT8** con detección automática de idioma. La llamada y el dictado rápido envían audio mientras hablas y muestran resultados provisionales. Solo el texto final del dictado se añade al borrador; descartar no lo modifica. El modelo ocupa aproximadamente 1 GiB en las pruebas del N100. Para el modo de mayor precisión en español se descarga de RAM el motor rápido antes de cargar Whisper large-v3-turbo INT8 bajo demanda. La siguiente petición rápida vuelve a cargar Nemotron. Puede tardar más que la duración del audio. No se usa un servicio remoto de transcripción ni se guardan las grabaciones. Las descargas de pesos solo ocurren durante la instalación.

[Mediciones de Nemotron en el N100 y prueba reproducible](docs/voz/llamada.md#prueba-aislada-de-stt-incremental). Los resultados siguientes son **históricos**, de antes de la migración. Se compararon los tres motores con los primeros 20 identificadores distintos de la partición de desarrollo de [FLEURS es_419 de Google](https://huggingface.co/datasets/google/fleurs). Fueron 212,16 segundos de voz leída y 449 palabras en un Intel N100 con tres hilos. Cada tiempo total incluye la primera inferencia y excluye la carga inicial de los pesos. El servidor ejecutaba otras tareas en paralelo, por lo que las cifras de tiempo son orientativas.

| Motor local | Errores de palabra | WER | Tiempo total | Mediana por clip |
| --- | ---: | ---: | ---: | ---: |
| Whisper small | 35 | 7,80 % | 67,42 s | 3,33 s |
| Parakeet v3 | 17 | 3,79 % | 42,21 s | 1,86 s |
| Whisper Turbo | 14 | 3,12 % | 357,63 s | 18,17 s |

La tasa de error cuenta sustituciones, omisiones e inserciones y normaliza mayúsculas y puntuación. Es una muestra pequeña de español latinoamericano leído. No determina el mejor motor para todos los acentos, ruido o términos técnicos. Para repetir la comparación, prepara `dev.tsv` y la carpeta de audios `dev/` de esa partición, enlaza las carpetas `parakeet` y `turbo` del directorio privado, instala ffmpeg y ejecuta `scripts/benchmark.py` con un entorno de comparación independiente (`onnx-asr==0.13.0` para Parakeet) y el argumento `parakeet`, `small` o `turbo`.

El instalador descarga [Nemotron 3.5 ASR](https://huggingface.co/nvidia/nemotron-3.5-asr-streaming-0.6b) con la [conversión ONNX INT8 de Soniqo](https://huggingface.co/soniqo/Nemotron-3.5-ASR-Streaming-Multilingual-0.6B-ONNX-INT8). Para la comparativa histórica se utilizó [NVIDIA Parakeet TDT 0.6B v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) en su [exportación ONNX INT8 de istupakov](https://huggingface.co/istupakov/parakeet-tdt-0.6b-v3-onnx) bajo [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). [Whisper Turbo de OpenAI](https://huggingface.co/openai/whisper-large-v3-turbo) se usa con la [conversión de Mobius Labs](https://huggingface.co/mobiuslabsgmbh/faster-whisper-large-v3-turbo). Los pesos STT no se incluyen en la APK ni en el ZIP de código. Gradle descarga [Silero VAD](https://github.com/snakers4/silero-vad) (MIT, ~1,2 MiB, SHA-256 fijado) para incluirlo en la APK junto con ONNX Runtime. No hay descarga de modelos desde el móvil.

## Qué sucede al perder conexión

Cada chat abierto tiene su propio proceso `pi --mode rpc --session-id …`. El cliente se vuelve a conectar y pide una instantánea con el turno, los mensajes recientes y las preguntas pendientes. El servidor mantiene hasta seis procesos simultáneos. Libera sesiones sin cliente tras 30 minutos de inactividad o antes si se necesitan plazas. Los trabajos activos continúan al bloquear el móvil mientras el puente siga funcionando. Android puede suspender la conexión en segundo plano. Los turnos en curso no sobreviven a un reinicio del propio servidor o servicio. Si pierdes conexión al enviar, revisa el historial antes de repetir una orden.

Las sesiones guardadas por la terminal se pueden reanudar si pertenecen a los proyectos configurados. Evita abrir el mismo archivo de sesión para escribir desde dos procesos de Pi a la vez. El móvil controla los procesos que lanza el puente. No se conecta al proceso interactivo de una consola ya abierta. El chat ofrece historial paginado de 80 entradas por página como máximo. Las vistas de texto de más de 32 000 caracteres se recortan. La sesión original sigue en el servidor.

## Administración y seguridad

**Cualquier móvil vinculado puede ejecutar comandos con tu cuenta.** Configura el servicio con un usuario de confianza y limita qué dispositivos pueden acceder al puerto por Tailscale. El listado de proyectos determina las carpetas iniciales, no aísla los procesos del resto de tus archivos. Revisa las extensiones y permisos de confianza en Pi. Los proveedores reciben las solicitudes del chat cuando envías un mensaje. Un diff o un archivo de código puede contener secretos incluso con el filtrado de nombres habituales.

La conexión usa `wss://IP_DE_TAILSCALE:8787/v1`. El servidor comprueba que la dirección pertenezca a `tailscale0` o a loopback para las pruebas. Android fija el certificado público y cifra el token de cada perfil con Android Keystore. El puente guarda hashes de los tokens. Protege la carpeta privada y no compartas códigos de vinculación. La terminal hereda los permisos del servicio. El chat solicita confirmación para `!` y `!!`. En Bash cada Intro ejecuta la orden.

| Ruta en Linux | Contenido |
| --- | --- |
| `~/.local/share/pi-mobile/server/` | Copia ejecutable del servidor y dependencias de Node. |
| `~/.local/bin/pi-mobile` | Herramientas de perfiles, vinculación y revocación. |
| `~/.config/systemd/user/pi-mobile.service` | Unidad de usuario y rutas de Pi y Node. |
| `~/.config/pi-mobile/config.json` | Host, puerto, ejecutable de Pi, agente, Python y mapa de proyectos. |
| `~/.config/pi-mobile/` | Certificado, clave TLS, dispositivos, modelos de voz y, en el equipo de compilación, firma de Android. |
| `~/.pi/agent/` | Configuración, proveedores, credenciales y sesiones de Pi. |

```bash
systemctl --user status pi-mobile.service
journalctl --user -u pi-mobile.service -n 50 --no-pager
systemctl --user restart pi-mobile.service
# Para detenerlo y quitar el inicio automático
systemctl --user disable --now pi-mobile.service
```

### Actualizar Pi o el puente

1. Comprueba `node --version`, `command -v pi` y `pi --version`. La versión probada es **Pi 1.11.0**. El servicio usa la ruta de `pi` del archivo `config.json`. Si has movido el binario, actualízala.
2. Guarda una copia privada de la configuración y de la firma. Aplica la nueva versión del código al directorio del proyecto. Si has recibido otro bundle, puedes comparar el contenido con `git fetch /ruta/Pi-Mobile.bundle main` y `git log --oneline HEAD..FETCH_HEAD` antes de integrar con `git merge --ff-only FETCH_HEAD`.
3. Cierra las terminales y espera al final de las tareas. Ejecuta el instalador con las mismas opciones que usaste inicialmente. Conservará proyectos, certificados y dispositivos. Si usas un equipo sin voz, recuerda `--no-voice`.
4. Actualiza la APK cuando el servicio esté en línea. Conserva `signing.p12` y `signing-password` para poder seguir instalando actualizaciones sobre la misma app.

Pi Mobile 0.9.0 requiere **actualizar puente y APK** para el reconocimiento en directo y el filtro sin reformulación. Desde una terminal externa al puente, cuando esté libre, ejecuta `scripts/install.sh --server-only` si ya tenías llamada, o añade `--with-call` para activarla. El instalador conserva la vinculación y no borra los modelos antiguos; Parakeet y Whisper small dejan de instalarse y cargarse. Los clientes anteriores conservan el envío de frases completas. Un puente antiguo sigue aplicando su filtro y no ofrece parciales.

Pi Mobile 0.8.5 renderiza Markdown, incluidas las tablas, mientras Pi escribe la respuesta. Solo requiere actualizar la APK.

Pi Mobile 0.8.4 suaviza la sombra radial del nombre del modelo en la cabecera del chat. Solo requiere actualizar la APK.

Pi Mobile 0.8.3 añade un selector RGB para personalizar el color de acento y mejora el contraste de la cabecera del chat. Solo requiere actualizar la APK.

Pi Mobile 0.8.2 ajusta la sombra del avatar de llamada: se concentra alrededor del avatar y se desvanece hacia fuera. Solo requiere actualizar la APK.

Pi Mobile 0.8.1 añade [avatares reactivos y GIF personalizados](#modo-llamada). Si la llamada ya funciona, basta con actualizar la APK; no hace falta reiniciar el puente.

Pi Mobile 0.8.0 añade [imágenes en el chat](#imágenes-en-el-chat). Actualiza tanto la APK como el puente.

Pi Mobile 0.7.1 corrige los enlaces del chat y el seguimiento de mensajes, añade el indicador de llamada y permite recibir notificaciones de turnos terminados. Actualiza la APK con la misma firma. Para los avisos, actualiza también el puente con el instalador, conservando tus opciones de voz.

Pi Mobile 0.7.0 añade la llamada opcional. Para usarla, actualiza también el puente con `scripts/install.sh --server-only --with-call` en un servidor con voz. Un puente anterior conserva el dictado manual, pero no puede filtrar llamadas.

Pi Mobile 0.6.0 incorporó selección de texto, copia por bloque, métricas de sesión y Bash en una unidad de usuario. La versión 0.5.0 incorporó la creación de proyectos. Actualiza el puente y su unidad de systemd en cada equipo con el instalador para activar todas las funciones.

Desde la versión 0.4.0, Pi Mobile adapta el registro de modelos, OAuth, las respuestas de herramientas y la cola a Pi 1.11.0. El chat espera el evento `agent_settled` para dar un turno por terminado. Los niveles de razonamiento proceden del modelo activo. Los comandos nativos se obtienen del Pi instalado. Las integraciones están descritas en la documentación de [RPC](https://docs.earendil.com/pi/latest/rpc), [eventos JSON](https://docs.earendil.com/pi/latest/json) y [ajustes](https://docs.earendil.com/pi/latest/settings). Si cambias de versión, repite las pruebas. Algunos módulos internos del paquete npm pueden cambiar.

### Avisos de chats terminados

En **Opciones de Pi → Conversación**, activa **Avisar cuando termine un chat** para cada servidor que quieras seguir. En Android 13 o posterior, concede el permiso de notificaciones. Solo se avisa al terminar el turno completo, no por cada herramienta ni mientras estás viendo ese mismo chat. En la pantalla bloqueada el aviso usa una vista pública sin el extracto, según los ajustes del dispositivo.

Con el puente conectado, el aviso llega al momento. Si Android cierra el proceso, intenta recuperarlo en segundo plano mediante Tailscale, sin Google ni otros servicios externos. La comprobación periódica es de 15 minutos como mínimo y Android puede retrasarla; tras **Forzar detención**, no vuelve a ejecutarse hasta abrir la app. El puente guarda hasta 128 avisos recientes (recuperables durante 24 horas). Los servidores vinculados que no están seleccionados se consultan en segundo plano.

## Compilar la APK

El proyecto incluye el wrapper de Gradle. Se necesita JDK 17 o 21 con `keytool` y Android SDK 35 con Build Tools 35.0.0. Configura `JAVA_HOME` y `ANDROID_HOME`. Para crear el primer servidor con el material de firma y compilar en el mismo equipo, ejecuta desde la raíz del proyecto lo siguiente.

```bash
scripts/install.sh "$HOME/workbench"
scripts/build-apk.sh
(cd out && sha256sum -c SHA256SUMS)
```

Para compilar la release actual, verificar su firma y publicarla en Tailscale con un enlace nuevo de 24 horas, ejecuta `scripts/release-apk.sh`. La herramienta sustituye la descarga anterior solo después de compilar y verificar correctamente la APK.

Si el servicio ya existe y falta la firma, `scripts/configure.sh` genera lo necesario sin reiniciar el puente. Para reconstruir una actualización desde otro entorno de compilación, configura `PI_MOBILE_HOME` con la carpeta que contenga `client.properties` y la misma firma personal. Mantén fuera de Git las claves privadas, la contraseña, los archivos de autenticación y las configuraciones de equipos reales. El perfil incorporado en la APK contiene únicamente dirección y certificado público.

`scripts/release-apk.sh` compila y verifica la APK, reemplaza la descarga anterior y muestra un enlace de Tailscale comprobado por HTTP. `scripts/share-apk.sh` permite publicar manualmente una APK ya compilada. Ambos sirven únicamente la APK firmada por HTTP dentro de Tailscale durante 24 horas en el puerto TCP 8788. Para detener la descarga usa `systemctl --user stop pi-mobile-download.service`. El puente sigue funcionando en 8787.

## Desarrollo y pruebas

| Directorio | Responsabilidad |
| --- | --- |
| `app/src/main/java/dev/pimobile/` | Chat, configuración, selector de servidores, bóveda, terminal, explorador, Git, dictado y llamada. |
| `app/src/test/` | Navegación, formularios, perfiles, terminal, lector de código y pruebas con Robolectric. |
| `server/` | WebSocket, sesiones RPC, administración, uso, PTY, Git, archivos y transcripción. |
| `server/test/` | Proveedor local de prueba, credenciales temporales, repositorios desechables y pruebas de integración. |
| `scripts/` | Instalación, firma, distribución de la APK, modelos y comparativa de dictado. |
| `docs/` | Capturas con datos de ejemplo y mediciones de voz. |

```bash
npm ci --prefix server
npm test --prefix server
./gradlew testDebugUnitTest
# Inferencia local real opcional, solo frases de prueba y sin enviar nada a Pi:
PI_TEST_CALL_HOME="$HOME/.config/pi-mobile" node --test server/test/call-agent.test.mjs
```

Las pruebas de directorios crean proyectos en carpetas temporales y comprueban persistencia tras reinicio, permisos de creación, duplicados, rutas obsoletas, enlaces y sincronización de clientes. La integración del servidor inicia Pi real con un proveedor SSE local, configuración temporal y certificado efímero. Prueba las herramientas, la cola, reconexión, proveedores, preferencias, árbol, bifurcación, terminal, revocación, cuotas, acceso a archivos y operaciones Git. Las pruebas ordinarias no necesitan credenciales de un proveedor. Android genera capturas en `app/build/screens`.

El ensayo opcional `livePty` se omite si falta `PI_TEST_ACCESS_FILE`. Requiere un archivo temporal que contenga un token de dispositivo desechable del servidor incorporado en la compilación. Consulta el uso real del proveedor y abre Pi y Bash. Con `PI_TEST_PROJECT` también abre un repositorio con README e historial. Revoca el token de prueba y elimina el archivo después del ensayo. Evita publicar capturas o informes de sesiones reales.

### Generar una copia portátil

```bash
mkdir -p out
git bundle create out/Pi-Mobile.bundle --all
git bundle verify out/Pi-Mobile.bundle
git archive --format=zip --prefix=pi-mobile/ -o out/Pi-Mobile-fuentes.zip HEAD
```

El bundle conserva las referencias y el historial de Git. El ZIP contiene una instantánea del código. Los dos excluyen los archivos privados de instalación, la APK firmada, las dependencias descargadas y los pesos de voz.

## Diagnóstico

| Síntoma | Comprobación |
| --- | --- |
| El móvil no conecta | Comprueba Tailscale en ambos dispositivos, `tailscale ip -4`, `ss -ltn`, las reglas de acceso y el estado del servicio. El navegador no es un cliente de `/v1`. |
| Certificado incorrecto | Confirma la IP del servidor, el reloj del móvil y la procedencia del perfil. Si cambia el certificado, vuelve a importar el perfil desde un canal fiable. |
| Código rechazado | Genera otro con `pair` en la máquina seleccionada. No reutilices el de otro teléfono. |
| Pi no arranca o falta el registro de proveedores | Comprueba que la instalación npm y el binario de `config.json` corresponden a Pi 1.11.0 y que el proyecto existe. Consulta el diario de systemd. |
| La terminal no recibe pantalla | Actualiza ambos extremos. Espera al final del turno, pulsa **Reconectar** o comprueba si la terminal la está utilizando otro dispositivo. |
| Falta el micrófono | Un servidor instalado con `--no-voice` oculta el botón. Para usarlo instala el puente con voz y concede el permiso de micrófono a Android. |
| Falta el teléfono | La llamada no se activa con el dictado. Consulta la [guía de llamada](docs/voz/llamada.md) y comprueba el interruptor de Android. |
| Git aparece vacío | Comprueba la carpeta del chat y `git status` en ella. Si el repositorio está a mayor profundidad, elige su carpeta desde **Nuevo proyecto**. |
| No aparece un saldo | Comprueba el proveedor activo, sus permisos y su panel de cuenta. Para una URL personalizada solo se muestran datos locales. |
| Un cambio de ajustes no se aplica | Recarga Pi en el chat. La selección de modelo de una sesión existente puede prevalecer sobre el valor por defecto. |
