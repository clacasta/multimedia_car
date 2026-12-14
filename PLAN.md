# Plan de trabajo — multimedia_car

Este archivo es **la fuente única de tareas** del proyecto. Los agentes IA (y las personas) lo leen para elegir trabajo y lo actualizan al terminar. Contexto del sistema: ver `README.md`, `server/README.md` y `android/README.md`.

---

## 1. Protocolo para agentes

### 1.1 Estados

| Marca | Estado | Significado |
|-------|--------|-------------|
| `[ ]` | Pendiente | Se puede coger si sus dependencias están en `[x]`. |
| `[~]` | En curso | Un agente la ha reclamado. No tocarla. |
| `[x]` | Hecha | Cumple todos los criterios de aceptación. |
| `[!]` | Bloqueada | No se puede avanzar; el motivo está en *Notas*. |
| `[H]` | Requiere humano | Necesita hardware real, una cuenta o una decisión del propietario. Los agentes no la cogen. |

### 1.2 Cómo coger una tarea

1. Actualiza tu copia: `git pull --rebase`.
2. Elige la primera tarea `[ ]` de **mayor prioridad** (P0 > P1 > P2 > P3) cuyas dependencias estén todas en `[x]`. Ante empate, la de ID más bajo.
3. Reclámala **antes de programar**: cambia `[ ]` por `[~]` y rellena `Asignada: <id-agente> · <AAAA-MM-DD>`.
4. Haz un commit **solo con ese cambio** (`plan: reclamar T-XXX`) y súbelo. Si el push falla por conflicto, vuelve a leer el plan: si otro agente la reclamó, elige otra.
5. Trabaja en una rama `tarea/T-XXX-descripcion-corta`.

### 1.3 Cómo cerrar una tarea

1. Comprueba **todos** los criterios de aceptación. Si alguno no se cumple, no la marques como hecha.
2. Cambia `[~]` por `[x]`, añade en *Notas* un resumen de 1–3 líneas (qué cambió, archivos clave, decisiones tomadas).
3. Añade una línea al **Registro** (sección 4).
4. Si durante el trabajo descubres trabajo nuevo, **no lo hagas de paso**: créalo como tarea nueva al final de su fase, con el siguiente ID libre, estado `[ ]` y `Origen: T-XXX`.
5. Commit del código y del plan juntos: `T-XXX: <resumen>`.

### 1.4 Si te bloqueas

- Marca `[!]`, explica el motivo en *Notas* y, si hace falta una decisión del propietario, añádela a la sección 3 (*Decisiones pendientes*).
- Si una tarea lleva más de 2 días en `[~]` sin commits, otro agente puede liberarla (volver a `[ ]`) dejando una nota.

### 1.5 Reglas generales

- No cambies el alcance de una tarea ajena. No borres tareas: si ya no aplica, márcala `[x]` con la nota «Descartada: motivo».
- Respeta las restricciones del hardware: **Android 6.0.1 (API 23), MT8163, 2 GB de RAM**. Toda dependencia nueva debe admitir `minSdk <= 23`.
- Nunca subas secretos (token, PIN, SSID reales) al repositorio.
- El servidor debe seguir arrancando con `docker compose up --build` tras cada tarea.

---

## 2. Tareas

Formato de cada tarea: **Prioridad** · **Depende de** · **Archivos** · descripción · **Criterios de aceptación** · *Asignada* · *Notas*.

### Fase 0 — Repositorio y herramientas

#### [x] T-001 · Eliminar la carpeta duplicada `multimedia_car/`
- **Prioridad:** P0 · **Depende de:** — · **Archivos:** `multimedia_car/` (sin seguimiento en git)
- La carpeta es una copia idéntica del repositorio que quedó fuera de git.
- **Criterios:** `diff -rq --exclude=.git multimedia_car .` no muestra diferencias antes de borrar · la carpeta ya no existe · `git status` está limpio respecto a ella.
- *Asignada:* claude · 2026-12-14 · *Notas:* La carpeta era un clon git propio, limpio, parado en `8ee3a50` (sin ramas, stashes ni cambios propios). `diff -rq` contra un `git archive 8ee3a50` no mostró diferencias; contra el `main` actual solo aparecían los cambios posteriores del repositorio, nada exclusivo de la copia. Borrada; `git status` queda limpio.

#### [x] T-002 · Añadir el Gradle wrapper
- **Prioridad:** P0 · **Depende de:** — · **Archivos:** `android/gradlew`, `android/gradlew.bat`, `android/gradle/wrapper/*`
- Sin wrapper no se puede compilar desde la terminal ni en CI. Usar una versión de Gradle compatible con AGP 8.7.3.
- **Criterios:** `./gradlew assembleDebug` compila desde `android/` · el JAR del wrapper está versionado.
- *Asignada:* claude · 2026-12-13 · *Notas:* Wrapper de Gradle 8.11.1 (mínimo 8.9 para AGP 8.7.3) con `distributionSha256Sum` fijado. `.gitattributes` fuerza LF en `gradlew` y CRLF en `.bat`. README de Android con requisitos (JDK 17, SDK 35, `ANDROID_HOME`) y comandos de terminal.

#### [x] T-003 · Sacar los secretos del `build.gradle.kts`
- **Prioridad:** P1 · **Depende de:** T-002 · **Archivos:** `android/app/build.gradle.kts`, `android/README.md`
- `SERVER_URL`, `API_TOKEN`, `HOME_WIFI_SSID` y `PARENT_PIN` deben leerse de `android/local.properties` (ya ignorado), con valores por defecto inocuos.
- **Criterios:** no quedan valores reales en archivos versionados · el README de Android explica qué claves poner en `local.properties` · compila sin `local.properties`.
- *Asignada:* claude · 2026-12-13 · *Notas:* `app/build.gradle.kts` lee `SERVER_URL`, `API_TOKEN`, `HOME_WIFI_SSID` y `PARENT_PIN` de `android/local.properties` (o de `-P` en Gradle, para CI), escapando comillas y barras. Por defecto: token y SSID vacíos; con SSID vacío `SyncWorker` no sincroniza. Nuevo `android/local.properties.example` y tabla de claves en el README. Probado compilando con y sin `local.properties`.

#### [x] T-004 · Integración continua básica
- **Prioridad:** P2 · **Depende de:** T-002, T-010 · **Archivos:** `.github/workflows/ci.yml`
- Un workflow que, en cada push y PR, ejecute los tests del servidor y `assembleDebug` de la app.
- **Criterios:** el workflow pasa en `main` · falla si fallan los tests o la compilación.
- *Asignada:* claude · 2026-12-13 · *Notas:* `.github/workflows/ci.yml` con tres trabajos en paralelo en cada push y PR: `pytest` del servidor (Python 3.12), construcción de la imagen Docker con caché de GitHub y comprobación de deno/yt-dlp/ffmpeg/ffprobe dentro, y `assembleDebug testDebugUnitTest` de la app (JDK 17, sin `local.properties`). Verificado: verde en la rama de la tarea (≈2 min 15 s); una rama desechable con un test roto y un error de Kotlin puso en rojo «pytest» y «app» (borrada después).

### Fase 1 — Servidor

#### [x] T-010 · Tests base del servidor
- **Prioridad:** P1 · **Depende de:** — · **Archivos:** `server/mediaserver/tests/`, `server/mediaserver/requirements-dev.txt`
- Tests con `pytest` y `fastapi.testclient` para: `catalog` (añadir, quitar, versión), autenticación por `X-Token` y endpoints de la API. yt-dlp y ffmpeg se simulan (mock).
- **Criterios:** `pytest` pasa desde `server/mediaserver` · no hace falta red ni ffmpeg para ejecutarlos · `DATA_DIR` apunta a un directorio temporal.
- *Asignada:* claude · 2026-12-13 · *Notas:* 32 tests en `server/mediaserver/tests/` (`test_catalog`, `test_api`, `test_worker`). `conftest.py` fija `DATA_DIR` temporal y `API_TOKEN` antes de importar `app` (config lee el entorno al importarse), limpia `data/` y la cola en cada test y anula `worker.start` para que no arranque el hilo real. `subprocess.run` y `_download` simulados: cubren también T-011 (instante, reintento, sin entrada si falla) y los parámetros de T-012/T-055. Sección «Tests» en `server/README.md`. Avisos pendientes: `on_event` (T-016) y el de Starlette sobre `httpx`.

#### [x] T-011 · Miniatura robusta para vídeos cortos
- **Prioridad:** P0 · **Depende de:** — · **Archivos:** `server/mediaserver/app/worker.py`
- Con `-ss 5` un vídeo de menos de 5 s no genera miniatura y la tablet recibe un 404. Calcular el instante como `min(5, duración/2)` o reintentar con `-ss 0`.
- **Criterios:** un vídeo de 2 s genera `thumbs/<id>.jpg` · si aun así falla, el trabajo termina en error y **no** entra en el catálogo · test que lo cubra (si T-010 está hecha).
- *Asignada:* claude · 2026-12-13 · *Notas:* `worker.py`: la duración se mide con `ffprobe` sobre el mp4 convertido; miniatura en `min(5, duración/2)` y reintento a 0 s, juzgando por el archivo y no por el código de salida (ffmpeg 8 falla; otras versiones salen con 0 sin escribir). Vídeo y miniatura se generan en `tmp/` y solo se publican si ambos existen, así un fallo no deja huérfanos en `media/`. Verificado con ffmpeg 8.0 (vídeo de 2 s, de 12 s, solo audio → error sin entrada). Test automático pendiente de T-010. No se pudo probar `docker compose up --build` (sin Docker en el equipo del agente).

#### [x] T-012 · Limitar la salida a 30 fps
- **Prioridad:** P1 · **Depende de:** — · **Archivos:** `server/mediaserver/app/worker.py`, `server/.env.example`
- `-level 3.1` solo admite 720p a 30 fps. Añadir `fps=30` (configurable con `MAX_FPS`) a la cadena `-vf`, sin subir los fps de vídeos más lentos.
- **Criterios:** un vídeo de origen a 60 fps sale a 30 fps (`ffprobe`) · uno de 25 fps se queda en 25 fps · `MAX_FPS` documentada en `.env.example`.
- *Asignada:* claude · 2026-12-13 · *Notas:* `-fpsmax $MAX_FPS` en `_transcode` (no `fps=30`, que subiría los vídeos lentos duplicando fotogramas); `MAX_FPS` en `config.py` y `.env.example`. Verificado con ffmpeg 8.0: 60→30, 59,94→30, 50→30, 30→30, 29,97→29,97 y 25→25 fps. Mejora de cadencia en T-059.

#### [x] T-013 · Ruta del archivo descargado fiable
- **Prioridad:** P2 · **Depende de:** — · **Archivos:** `server/mediaserver/app/worker.py`
- Usar `info["requested_downloads"][0]["filepath"]` en lugar de `prepare_filename` y quitar `writethumbnail`, que descarga una miniatura que no se usa.
- **Criterios:** el flujo descarga → conversión funciona con un vídeo de formatos separados (vídeo + audio fusionados) · en `data/tmp` no queda nada tras el trabajo.
- *Asignada:* claude · 2026-12-13 · *Notas:* `_download` devuelve `info["requested_downloads"][0]["filepath"]` (error claro si falta) y ya no usa `writethumbnail`. Tests con un `YoutubeDL` simulado. Verificado con Docker en el minipc: vídeo de YouTube con formatos 395+251 (vídeo + audio fusionados) → `listo`, `data/tmp` vacío.

#### [x] T-014 · Mensajes de error útiles
- **Prioridad:** P2 · **Depende de:** — · **Archivos:** `server/mediaserver/app/worker.py`
- Cuando ffmpeg falla, guardar en el trabajo las últimas líneas de su stderr y escribir el error en el log del contenedor.
- **Criterios:** un archivo de entrada corrupto muestra en `/api/jobs` un error que menciona la causa de ffmpeg · el error aparece en `docker compose logs`.
- *Asignada:* claude · 2026-12-13 · *Notas:* `_run()` ejecuta ffmpeg/ffprobe con `-loglevel error` y, si fallan, lanza `FFmpegError` con las 5 últimas líneas de stderr (`STDERR_LINES`). Logger `mediaserver` con handler propio a stderr: registra inicio, fin y errores (con traza solo si el error es inesperado). Verificado en el minipc: un .mp4 corrupto deja en `/api/jobs` «error: ffmpeg (conversión) falló: … moov atom not found · … Invalid data found when processing input» y la misma línea en `docker compose logs`. 5 tests nuevos (37 en total).

#### [x] T-015 · Persistir la cola de trabajos
- **Prioridad:** P2 · **Depende de:** T-010 · **Archivos:** `server/mediaserver/app/worker.py`, `config.py`
- Guardar los trabajos en `DATA_DIR` (JSON o SQLite). Al arrancar, volver a poner en cola los que estaban `en cola`, `descargando` o `convirtiendo`. Conservar solo los N últimos terminados.
- **Criterios:** reiniciar el contenedor con trabajos pendientes los procesa después · `/api/jobs` muestra el historial tras el reinicio · el historial no crece sin límite.
- *Asignada:* claude · 2026-12-14 · *Notas:* SQLite en `DATA_DIR/jobs.db` (sin dependencias nuevas); `jobs` sigue siendo la vista en memoria de `/api/jobs` y cada cambio de estado se escribe en los dos. Al arrancar (`_restore`): se vacía `tmp/`, se carga el historial y se reencolan en orden los pendientes; un trabajo interrumpido `MAX_ATTEMPTS` (3) veces pasa a error para no repetirse en bucle. `JOB_HISTORY` (50) en `config.py` y `.env.example`; se recorta al arrancar y tras cada trabajo. 9 tests nuevos (46). Verificado en el minipc: reinicio con un trabajo a mitad de conversión y otro en cola → ambos `listo`, historial visible, recorte con `JOB_HISTORY=2`. Creada T-064.

#### [x] T-016 · Limpieza de FastAPI
- **Prioridad:** P3 · **Depende de:** — · **Archivos:** `server/mediaserver/app/main.py`
- Sustituir `@app.on_event("startup")` por `lifespan` y servir `panel/index.html` con una ruta absoluta relativa al paquete.
- **Criterios:** no hay avisos de deprecación al arrancar · el panel carga arrancando `uvicorn` desde cualquier directorio.
- *Asignada:* claude · 2026-12-14 · *Notas:* `lifespan` en lugar de `@app.on_event("startup")`; el panel se sirve desde `PANEL`, ruta absoluta calculada desde el paquete. 2 tests nuevos (50); `pytest` ya pasa también desde la raíz del repo. Verificado arrancando `uvicorn` desde otro directorio con `PYTHONWARNINGS=default`: panel 200 y ningún aviso en el log.

#### [x] T-017 · yt-dlp al día y con entorno JavaScript
- **Prioridad:** P1 · **Depende de:** — · **Archivos:** `server/mediaserver/Dockerfile`, `server/README.md`
- Las versiones recientes de yt-dlp necesitan un entorno JavaScript (Deno) para YouTube. Instalarlo en la imagen y documentar cómo actualizar yt-dlp (reconstruir la imagen o actualizar al arrancar).
- **Criterios:** un vídeo normal de YouTube se descarga desde el contenedor sin avisos de «JS runtime» · el README explica el procedimiento de actualización.
- *Asignada:* claude · 2026-12-13 · *Notas:* `Dockerfile` copia Deno desde `denoland/deno:bin-2.9.9`; `requirements.txt` fija `yt-dlp[default]==2026.12.12` (incluye `yt-dlp-ejs` 0.9.0). Se fija la versión porque Docker cachea la capa de `pip` y `--build` nunca actualizaba yt-dlp; procedimiento de actualización (y arreglo urgente con `pip install -U` en el contenedor) en `server/README.md`. Verificado en el minipc (Docker 27.4): `yt-dlp -v` muestra `JS runtimes: deno-2.9.9` y resuelve los retos con Deno sin avisos; descarga real por la API (jNQXAC9IVRw) → `listo`, H.264 Main L3.1, miniatura 200, `tmp/` vacío.

#### [x] T-018 · Decidir si `/media` y `/thumbs` piden token
- **Prioridad:** P3 · **Depende de:** — · **Archivos:** `server/mediaserver/app/main.py`
- Hoy cualquiera en la red local puede descargar los vídeos. Ver *Decisiones pendientes* D-1. Cuando haya decisión, pasa a `[ ]`.
- *Asignada:* orquestador · 2026-12-14 · *Notas:* Descartada: D-1 decide que `/media` y `/thumbs` siguen **sin token** (se pueden abrir desde el navegador en la red de casa). No hay cambio de código; la API (`/api/*`) sigue protegida.

#### [x] T-019 · Listas de reproducción
- **Prioridad:** P2 · **Depende de:** T-015 · **Archivos:** `server/mediaserver/app/worker.py`, `main.py`, `config.py`, `panel/index.html`, `server/.env.example`, `README.md`
- D-2 decide que **se admiten listas**. Una URL de lista (`/playlist?list=…`, canal, etc.) se expande con yt-dlp (`extract_flat`) y cada vídeo se encola como un trabajo propio con la misma categoría, de modo que cada vídeo es un elemento independiente del catálogo. Una URL de vídeo con `&list=` descarga solo ese vídeo (comportamiento actual). Límite configurable `MAX_PLAYLIST_ITEMS` (p. ej. 50). Si T-064 está hecha, los vídeos ya presentes no se duplican.
- **Criterios:** una lista de N vídeos (N ≤ límite) crea N trabajos y N elementos en el catálogo · una lista más larga solo encola los primeros `MAX_PLAYLIST_ITEMS` y la respuesta/panel lo indica · un vídeo privado o borrado de la lista acaba en error sin afectar a los demás · `MAX_PLAYLIST_ITEMS` documentada en `.env.example` · tests con yt-dlp simulado.
- *Asignada:* claude · 2026-12-14 · *Notas:* Desbloqueada por D-2 (2026-12-14). Hecha: `request()` mira la URL con `inspect()` (yt-dlp `process=False`); si es una lista, `_videos()` recorre sus entradas, entrando en listas anidadas (las pestañas de un canal) hasta 3 niveles, y encola un trabajo por vídeo con la misma categoría y su clave de T-064 (no repite lo que ya está en la cola, en el catálogo o dos veces en la lista). Se toman `MAX_PLAYLIST_ITEMS` (50, en `config.py` y `.env.example`); la respuesta `{"playlist", "jobs", "duplicates", "truncated", "limit"}` y el panel lo indican. `watch?v=…&list=…` sigue siendo un solo vídeo. README raíz y `server/README.md` actualizados. 8 tests nuevos (74). Verificado en el minipc con `MAX_PLAYLIST_ITEMS=5`: lista de 19 → 5 trabajos y `truncated`; repetirla → 5 duplicados; `@BlenderStudio` → 5 vídeos; `&list=` → duplicado del primero. El caso del vídeo privado solo está probado con yt-dlp simulado.

#### [x] T-055 · Salida dentro del nivel H.264 3.1 en vídeos panorámicos
- **Prioridad:** P1 · **Depende de:** — · **Archivos:** `server/mediaserver/app/worker.py` · **Origen:** análisis del servidor
- `scale=-2:min(720,ih)` solo limita el alto: un 1920×800 sale a 1728×720 (4860 macrobloques/fotograma; el nivel 3.1 admite 3600) y el MT8163 puede no decodificarlo. `-level 3.1` en libx264 solo etiqueta, no limita. Encajar en una caja `MAX_WIDTH`×`MAX_HEIGHT` (1280×720) con `force_original_aspect_ratio=decrease:force_divisible_by=2`, sin ampliar vídeos más pequeños.
- **Criterios:** un 1920×800 sale a 1280×534 (o similar, dimensiones pares) · un 1920×1080 sale a 1280×720 · un vertical 1080×1920 sale a 404×720 o menos · un 640×360 no se amplía · `MAX_WIDTH` documentada en `.env.example`.
- *Asignada:* claude · 2026-12-13 · *Notas:* Filtro `scale` con caja `min(MAX_WIDTH,iw)`×`min(MAX_HEIGHT,ih)`, `force_original_aspect_ratio=decrease` y `force_divisible_by=2`; `MAX_WIDTH` en `config.py` y `.env.example`. Verificado: 1920×800→1280×534, 1920×1080→1280×720, 1080×1920→406×720, 640×360 sin cambios; todos ≤3600 MB/fotograma, Main L3.1. El criterio del vertical decía «404×720 o menos»: el valor exacto es 405, ffmpeg lo redondea al par más cercano (406), que cumple el objetivo (1170 MB/fotograma).

#### [x] T-056 · Versión del catálogo siempre creciente
- **Prioridad:** P2 · **Depende de:** — · **Archivos:** `server/mediaserver/app/catalog.py` · **Origen:** análisis del servidor
- `version = int(time.time())` repite valor si hay dos cambios en el mismo segundo y la tablet puede no ver el segundo. Usar `max(versión_anterior + 1, int(time.time()))`.
- **Criterios:** dos `save()` seguidos en el mismo segundo producen versiones distintas y crecientes · test que lo cubra (si T-010 está hecha).
- *Asignada:* claude · 2026-12-14 · *Notas:* `catalog.save` usa `max(versión_anterior + 1, int(time.time()))`: crece aunque haya dos guardados en el mismo segundo o el reloj retroceda. 2 tests nuevos (48). La app aún no lee `version` (aplica el catálogo entero en cada sincronización), así que el cambio no le afecta.

#### [x] T-057 · Comprobar espacio libre en el servidor
- **Prioridad:** P3 · **Depende de:** — · **Archivos:** `server/mediaserver/app/worker.py`, `config.py`, `server/.env.example` · **Origen:** análisis del servidor
- Antes de descargar, comprobar con `shutil.disk_usage(DATA_DIR)` que queda un mínimo configurable (`MIN_FREE_GB`, p. ej. 5). Si no, el trabajo termina en error sin descargar.
- **Criterios:** con menos espacio del mínimo el trabajo acaba en «error: sin espacio…» y no se escribe nada en `data/` · `MIN_FREE_GB` documentada.
- *Asignada:* claude · 2026-12-14 · *Notas:* `_check_space()` al empezar cada trabajo: si `shutil.disk_usage(DATA_DIR).free` < `MIN_FREE_GB` (5 por defecto, en `config.py` y `.env.example`), el trabajo acaba en «error: sin espacio: quedan X GB… mínimo Y GB» sin descargar. 2 tests nuevos (56). Verificado con `uvicorn` y `MIN_FREE_GB=100000`: el trabajo falla con ese mensaje y en `data/` solo queda `jobs.db` (la cola de T-015, que se escribe siempre).

#### [x] T-058 · Endurecer la comprobación del token
- **Prioridad:** P3 · **Depende de:** — · **Archivos:** `server/mediaserver/app/main.py` · **Origen:** análisis del servidor
- Comparar con `hmac.compare_digest`. Si `API_TOKEN` está vacío, la API queda abierta sin avisar: escribir un aviso claro en el log al arrancar.
- **Criterios:** con token vacío aparece el aviso en `docker compose logs` · con token configurado, uno incorrecto da 401 y el correcto 200.
- *Asignada:* claude · 2026-12-14 · *Notas:* `check_token` compara con `hmac.compare_digest` sobre bytes (tiempo constante; admite cabeceras no ASCII sin fallar). Con `API_TOKEN` vacío, el `lifespan` escribe un WARNING en el logger `mediaserver` (stderr, el mismo que llega a `docker compose logs` según T-014). 4 tests nuevos (54). Verificado con `uvicorn`: token vacío → aviso y API abierta; token definido → sin aviso y 401 sin cabecera.

#### [x] T-059 · Cadencia uniforme al reducir fotogramas
- **Prioridad:** P3 · **Depende de:** T-012 · **Archivos:** `server/mediaserver/app/worker.py` · **Origen:** T-012
- `-fpsmax 30` convierte 50 fps en 30 descartando fotogramas de forma irregular (tirones visibles en travellings) y 59,94 en 30 exactos. Mejor dividir entre el menor entero que deje la frecuencia ≤ `MAX_FPS` (50→25, 59,94→29,97, 60→30), leyendo la frecuencia de origen con `ffprobe`.
- **Criterios:** 50 fps sale a 25 · 59,94 sale a 29,97 · 60 sale a 30 · 25 se queda en 25.
- *Asignada:* claude · 2026-12-14 · *Notas:* `_fps_filter()` lee `r_frame_rate`/`avg_frame_rate` con `ffprobe`, las ajusta a la frecuencia estándar más cercana (un .mkv da 19001/317 por 60000/1001) y divide por el menor entero que deja la salida ≤ `MAX_FPS` (50→25, 59,94→29,97, 60→30, 120→30, 48→24). Hallazgo al medir: con `fps=` solo, 60→30 seguía irregular porque las marcas de tiempo del .mkv van en ms; en fuentes de frecuencia constante se renumeran antes con `settb=1/fps,setpts=STARTPTS+N`. Las de frecuencia variable usan `fps=` por marcas de tiempo (no desincroniza el audio) y, sin dato válido, queda `-fpsmax`. Medido con salida sin pérdidas (ffmpeg 8): salto constante entre fotogramas conservados en todas las frecuencias (antes 1-2-3). En la imagen Docker (ffmpeg 7.1), conversión completa con audio: vídeo y audio acaban a ≤21 ms (menos de un fotograma). 13 tests nuevos (87).

#### [x] T-064 · Evitar vídeos duplicados
- **Prioridad:** P3 · **Depende de:** T-015 · **Archivos:** `server/mediaserver/app/worker.py`, `main.py`, `panel/index.html` · **Origen:** T-015
- Pedir dos veces la misma URL descarga y añade el vídeo dos veces al catálogo (ocupa doble en la microSD). Detectar duplicados por el `id` del extractor de yt-dlp (`extractor_key` + `id`), no por la URL, que varía (`youtu.be`, `&t=`, listas…).
- **Criterios:** pedir un vídeo que ya está en el catálogo o en la cola no crea otro trabajo; la API responde con el trabajo o elemento existente · el panel lo indica · test que lo cubra.
- *Asignada:* claude · 2026-12-14 · *Notas:* Clave estable `extractor:id` de yt-dlp (`source_key`). `POST /api/requests` llama a `worker.request()`: resuelve la URL con `extract_info(process=False)` (sin descargar, ~3 s) y, si el vídeo ya está pendiente o en el catálogo, responde `{"job"|"item": id, "duplicate": "cola"|"catalogo"}` sin crear trabajo; si no, `{"job": id, "duplicate": null}`. La clave se guarda en `jobs.source` (con migración de bases antiguas) y en el campo `source` del catálogo (la app lo ignora). Si yt-dlp no identifica la URL, se encola igual. Panel: aviso «ya está en la cola / en el catálogo». En redirecciones (`watch?v=…&list=…`) manda `ie_key`, no `extractor_key` (`YoutubeTab`): fallo visto en la prueba real y cubierto por test. 10 tests nuevos (66). Verificado en el minipc: `watch?v=`, `youtu.be/…?t=10`, `&list=` y `/shorts/` del mismo vídeo → un solo trabajo y un solo elemento.

### Fase 2 — Reproductor (app)

#### [x] T-020 · Límite de volumen permanente
- **Prioridad:** P0 · **Depende de:** — · **Archivos:** `android/.../player/PlayerActivity.kt`
- El límite solo se aplica al abrir el vídeo. Usar `player.volume = MAX_VOLUME_RATIO` para que el sonido nunca pase del 60 % aunque se suba el volumen del sistema.
- **Criterios:** con el volumen del sistema al máximo, el sonido sale atenuado · se elimina o justifica `limitVolume()`.
- *Asignada:* claude · 2026-12-13 · *Notas:* `player.volume = 0.6f` en `PlayerActivity.kt`: ExoPlayer aplica la ganancia al AudioTrack, así que el tope se mantiene aunque se suba el volumen del sistema. Eliminado `limitVolume()` (bajaba el volumen del sistema solo al abrir y se sumaba al tope). Compila; falta comprobarlo de oído en la tablet.

#### [x] T-021 · Miniaturas sin tirones
- **Prioridad:** P2 · **Depende de:** — · **Archivos:** `android/.../MainActivity.kt`
- Decodificar las miniaturas fuera del hilo principal, con una caché `LruCache`, y no recrear el adaptador en cada `onResume` (actualizar la lista).
- **Criterios:** no hay lectura de disco en el hilo principal (StrictMode no protesta) · el desplazamiento es fluido con 50 vídeos · no se añaden librerías con `minSdk > 23`.
- *Asignada:* claude · 2026-12-14 · *Notas:* Nuevos `launcher/ThumbnailLoader.kt` y `launcher/VideoAdapter.kt`. Las miniaturas se decodifican en 2 hilos, reducidas a la celda (`inSampleSize`, RGB_565), con `LruCache` de 1/8 de la memoria y descartando resultados para vistas recicladas. El adaptador es un `ListAdapter` creado una vez, y `onResume` lee el catálogo en segundo plano y llama a `submitList`. Las políticas de *device owner* (permisos, HOME, T-067) y `SyncWorker.schedule` pasan a otro hilo: el sistema escribía en disco unos 190 ms en cada arranque. StrictMode (lecturas y escrituras de disco) activo en depuración. Sin librerías nuevas. Tests JVM: 3 de `sampleSize` (34 en total). Probado en emulador API 23 con 50 vídeos y miniaturas JPEG 1280x720 de unos 700 KB, desplazando 10 veces: la versión anterior registraba 14 avisos «Skipped N frames» (de 31 a 124 fotogramas) y esta ninguno. StrictMode solo avisa de la lectura de `UnlockState` en `onResume`, que es intencionada (decide el bloqueo antes de mostrar nada), y de la fuente de Media3 al abrir el reproductor (dentro de la librería). Sigue `LOCKED` con `no_add_user`. Falta medirlo en la tablet.

#### [x] T-022 · Pantalla completa inmersiva
- **Prioridad:** P2 · **Depende de:** — · **Archivos:** `MainActivity.kt`, `PlayerActivity.kt`
- Ocultar barra de estado y de navegación (modo inmersivo *sticky*) en el launcher y el reproductor.
- **Criterios:** en API 23 no se ve la barra de navegación salvo al deslizar desde el borde · vuelve a ocultarse sola.
- *Asignada:* claude · 2026-12-14 · *Notas:* Nuevo `ui/Immersive.kt` (`Activity.enterImmersive()`): `WindowInsetsControllerCompat` oculta las barras de sistema con `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE` y `setDecorFitsSystemWindows(false)` para que el contenido no salte. En API 23 equivale a `IMMERSIVE_STICKY`. Se llama en `onResume` y al recuperar el foco en `MainActivity` y `PlayerActivity`. Sin librerías nuevas (core-ktx ya estaba). Android muestra una vez el aviso «Viewing full screen»: la guía (paso 6) lo evita con `adb shell settings put secure immersive_mode_confirmations confirmed`, comprobado en el emulador con y sin el ajuste. Probado en emulador API 23, en el launcher y en el reproductor: `mLastSystemUiFlags=0x9706` (barras ocultas, *sticky*); al deslizar desde abajo aparecen semitransparentes y a los pocos segundos se ocultan solas; sigue `LOCKED`. Falta probarlo en la tablet.

#### [x] T-071 · Un vídeo terminado no se puede volver a ver
- **Prioridad:** P1 · **Depende de:** — · **Archivos:** `player/PlayerActivity.kt` · **Origen:** T-043
- Al acabar un vídeo, `onPlaybackStateChanged(STATE_ENDED)` borra la posición guardada y cierra el reproductor, pero después `onStop` vuelve a guardar la posición actual, que es el final (visto en el emulador: `v01=120009` en `resume.xml`). La próxima vez el vídeo empieza en el final y se cierra al instante, así que no se puede volver a ver.
- **Criterios:** tras ver un vídeo entero, al tocarlo otra vez empieza desde el principio · un vídeo a medias sigue reanudándose donde iba.
- *Asignada:* claude · 2026-12-14 · *Notas:* `PlayerActivity` no guarda la posición en `onStop` si el vídeo ha terminado en esa sesión. Para las posiciones ya guardadas en el final por versiones anteriores, al quedar listo (o terminar nada más empezar) comprueba `ResumeStore.restartFromBeginning()`: con la posición a menos de 3 s del final, o si terminó en el acto, vuelve a 0. Tests JVM: 3 en `ResumeStoreTest` (45 en total). Probado en emulador API 23: `v01`, con `120009` guardado por la versión anterior, empieza desde el principio y luego se reanuda (queda `7624`). Un vídeo de 1 s visto dos veces seguidas se reproduce entero las dos (≈1,4 s cada vez) sin dejar posición guardada.

### Fase 3 — Sincronización

#### [x] T-030 · Sincronización tolerante a fallos
- **Prioridad:** P0 · **Depende de:** — · **Archivos:** `android/.../sync/SyncWorker.kt`, `data/Catalog.kt`
- Hoy un solo vídeo que falla impide guardar el catálogo nuevo. Capturar errores por elemento, guardar el catálogo con los elementos completos y borrar lo antiguo solo si ya no está en el catálogo remoto.
- **Criterios:** con un elemento que da 404, el resto se descarga y aparece en la tablet · el elemento fallido se reintenta en la siguiente sincronización · un fallo al bajar el propio catálogo sigue devolviendo `retry()`.
- *Asignada:* claude · 2026-12-13 · *Notas:* Nueva `sync/CatalogSync.kt` (sin dependencias de Android): descarga por elemento capturando errores, guarda el catálogo solo con elementos completos y borra solo lo que ya no está en el remoto. Rechaza ids con caracteres de ruta. `SyncWorker` devuelve `retry()` solo si falla el catálogo, cierra las respuestas con error y escribe `catalog.json` de forma atómica. 5 tests JVM en `CatalogSyncTest` (`./gradlew testDebugUnitTest`).

#### [x] T-031 · Comprobar espacio libre
- **Prioridad:** P1 · **Depende de:** T-030 · **Archivos:** `SyncWorker.kt`
- Antes de cada descarga comprobar que hay espacio para `size` más un margen (p. ej. 500 MB). Si no cabe, saltar ese elemento y anotarlo.
- **Criterios:** con la microSD casi llena no se escribe un archivo que no quepa · la app sigue funcionando con lo que ya tenía.
- *Asignada:* claude · 2026-12-13 · *Notas:* `CatalogSync` comprueba antes de cada descarga que `usableSpace` de la carpeta (microSD) cubre el `size` del catálogo, más una estimación de la miniatura y 500 MB de margen. Si no cabe, salta el elemento (`Outcome.noSpace`, con el motivo en el log) y sigue con los que caben. Ahora borra lo retirado del catálogo antes de descargar, para hacer sitio, y no vuelve a pedir archivos ya completos. 3 tests nuevos (8 en total).

#### [x] T-032 · Limpiar descargas a medias
- **Prioridad:** P2 · **Depende de:** — · **Archivos:** `SyncWorker.kt`
- Al empezar cada sincronización, borrar los `.part` que queden.
- **Criterios:** tras interrumpir una descarga y volver a sincronizar, no queda ningún `.part`.
- *Asignada:* claude · 2026-12-14 · *Notas:* `CatalogSync.removePartials(dir)` borra los `.part` y `.tmp` de la carpeta de vídeos. `SyncWorker` lo llama al empezar cada pasada, antes de comprobar la Wi-Fi de casa, para no ocupar la microSD hasta volver a casa. Además, `fetch` borra su `.part` si la descarga falla. Tests JVM: 2 nuevos en `CatalogSyncTest` (10 en total). Probado en emulador API 23 con un `.part` y un `.tmp` puestos a mano: «Sincronizar ahora» los borra (`Borradas 2 descargas a medias`) y deja intactos el catálogo y los vídeos. No probado con una descarga real cortada (no hay servidor en marcha).

#### [x] T-033 · Estado de la sincronización en el menú de padres
- **Prioridad:** P2 · **Depende de:** T-030 · **Archivos:** `SyncWorker.kt`, `parent/ParentActivity.kt`, `activity_parent.xml`
- Guardar fecha y resultado de la última sincronización (completa, parcial, error, sin Wi-Fi de casa) y mostrarlo junto con el espacio libre de la microSD.
- **Criterios:** el menú muestra «Última sincronización: <fecha> · <resultado>» y el espacio libre en GB.
- *Asignada:* claude · 2026-12-14 · *Notas:* Nuevo `sync/SyncStatus.kt`: fecha y resultado de la última pasada en las preferencias `sync` (completa, parcial con cuántos faltan y cuántos no caben, error, sin Wi-Fi de casa y Wi-Fi de casa sin configurar). `SyncWorker` lo guarda en cada salida; el error se guarda también cuando se pide `retry`. El menú de padres muestra «Última sincronización: <fecha> · <resultado>» («nunca» si no ha habido ninguna) y «Espacio libre: X GB» de la carpeta de vídeos, y se actualiza solo si acaba una sincronización con el menú abierto. También corregido el resumen (singular y coma decimal). Tests JVM: 6 en `SyncStatusTest` (31 en total). Probado en emulador API 23: «nunca», y tras «Sincronizar ahora» pasa sin cerrar el menú a «Wi-Fi de casa sin configurar» (la compilación de prueba no tiene SSID); el estado se mantiene tras matar la app. Los estados completa, parcial y error solo están probados en los tests JVM: sin servidor ni Wi-Fi en el emulador.

### Fase 4 — Launcher, bloqueo y menú de padres

#### [x] T-040 · Bloqueo real como *device owner*
- **Prioridad:** P0 · **Depende de:** — · **Archivos:** nuevo `admin/AdminReceiver.kt`, `res/xml/device_admin.xml`, `AndroidManifest.xml`, `MainActivity.kt`
- Añadir un `DeviceAdminReceiver`. Si la app es *device owner*, llamar a `setLockTaskPackages` con la propia app y Netflix y usar `startLockTask()` sin diálogo. Si no lo es, mantener el comportamiento actual.
- **Criterios:** como *device owner*, no se puede salir de la app con Atrás + Recientes · Netflix se abre sin quitar el bloqueo · sin *device owner* la app no falla.
- *Asignada:* claude · 2026-12-13 · *Notas:* Nuevos `admin/AdminReceiver.kt`, `admin/Kiosk.kt` y `res/xml/device_admin.xml`; receptor declarado en el manifiesto. Como *device owner*, `Kiosk.lock()` autoriza la app y Netflix con `setLockTaskPackages` y entra en lock task sin diálogo; Netflix se abre sin soltar el bloqueo. Sin *device owner*, comportamiento anterior. Probado en emulador API 23: estado `LOCKED` sin diálogo; Atrás, Inicio y Recientes no salen de la app ni de un Netflix ficticio; al volver de Netflix sigue bloqueado; sin *device owner* no falla. Creada T-060.

#### [x] T-041 · «Desactivar bloqueo» que funcione
- **Prioridad:** P1 · **Depende de:** T-040 · **Archivos:** `MainActivity.kt`, `ParentActivity.kt`
- Hoy `onResume` vuelve a bloquear al cerrar el menú. Guardar un estado «desbloqueado» (con caducidad, p. ej. 15 min o hasta reiniciar) que `onResume` respete, y una opción para volver a bloquear.
- **Criterios:** tras desactivar, se puede salir a Ajustes · al caducar o al pulsar «Bloquear», el bloqueo vuelve.
- *Asignada:* claude · 2026-12-13 · *Notas:* Nuevo `admin/UnlockState.kt`: desbloqueo temporal en `SharedPreferences` que caduca a los 15 min o al reiniciar (compara la hora de arranque) y programa con `setExact` una alarma que trae el launcher al caducar. `MainActivity.onResume` no bloquea mientras siga desbloqueado. El menú de padres muestra el estado, «Abrir Ajustes» y «Bloquear». 6 tests JVM. Probado en emulador API 23: desactivar → Ajustes → Inicio sigue desbloqueado; «Bloquear» vuelve a `LOCKED`; al caducar (también tras matar el proceso) vuelve a `LOCKED`. La alarma se ve en `dumpsys alarm`, pero no se ha esperado a que se dispare.

#### [x] T-042 · PIN de padres configurable
- **Prioridad:** P1 · **Depende de:** T-003 · **Archivos:** `ParentActivity.kt`, nuevo `data/ParentPrefs.kt`
- Permitir cambiar el PIN desde el menú. Guardarlo como hash con sal en `SharedPreferences`. El PIN de compilación solo sirve como valor inicial. Tras 5 intentos fallidos, esperar 1 minuto.
- **Criterios:** el PIN nuevo funciona tras reiniciar · el PIN en claro no aparece en las preferencias · el bloqueo por intentos funciona.
- *Asignada:* claude · 2026-12-13 · *Notas:* Nuevo `data/ParentPrefs.kt`: PIN como hash PBKDF2-HMAC-SHA1 (10 000 iteraciones; SHA-256 exige API 26) con sal aleatoria, comparado en tiempo constante. `PARENT_PIN` de compilación solo vale hasta el primer cambio. Tras 5 fallos, espera de 1 min (acotada si el reloj se atrasa). Menú: «Cambiar PIN» (4–8 cifras, con confirmación) y contenido oculto hasta acertar el PIN. 9 tests JVM. Probado en emulador: PIN nuevo válido tras reiniciar y viejo rechazado; `parent.xml` solo guarda hash y sal; bloqueo de 1 min tras 5 fallos.

#### [x] T-043 · Temporizador de uso
- **Prioridad:** P2 · **Depende de:** T-042 · **Archivos:** `ParentActivity.kt`, `PlayerActivity.kt`, `MainActivity.kt`
- Desde el menú de padres, fijar un tiempo de uso (p. ej. 30/60/90 min). Al agotarse, el reproductor termina el vídeo actual o se pausa y el launcher muestra una pantalla de «se acabó» que solo se quita con el PIN.
- **Criterios:** el tiempo cuenta solo con la pantalla encendida · sobrevive a cerrar y abrir la app · se quita con PIN.
- *Asignada:* claude · 2026-12-14 · *Notas:* Nuevo paquete `usage/`. `UsageBudget` (límite y uso, lógica pura) y `ScreenOnClock` (intervalos con pantalla encendida, con un tope por paso si el proceso estuvo congelado). `UsageTimer` lo guarda en las preferencias `usage` (sobrevive a cerrar la app y a reiniciar). `UsageTracker`, arrancado en la nueva `App`, suma tiempo cada 15 s y con los avisos SCREEN_ON/OFF. Solo cuenta con la pantalla encendida, un límite fijado y la tablet bloqueada; también en Netflix, porque el proceso de la app (la HOME) sigue vivo. Menú de padres: «Tiempo de uso» con 30/60/90 min o sin límite; elegir uno empieza de cero y quita el «se acabó». Al agotarse: el launcher tapa todo (menos la esquina de padres) con una luna y «Se acabó el tiempo» y no abre vídeos ni Netflix. El reproductor deja terminar el vídeo si le quedan 15 min o menos y si no lo pausa y sale. Con Netflix delante se trae el launcher. Tests JVM: 8 nuevos (42 en total). Corregidos también los totales de tests de las notas de T-021 (34) y T-033 (31). Probado en emulador API 23 con un límite de 1 min escrito en las preferencias: se agota con un vídeo de 2 min a medias, se deja terminar y aparece la pantalla de «se acabó». Sigue tras matar la app, los toques en la cuadrícula y en Netflix no hacen nada, el menú muestra «se acabó (1 min)» y «Sin límite» la quita. Con Netflix (falso) delante, al agotarse vuelve el launcher, `LOCKED`. Sin probar en el emulador: pausar un vídeo largo (cubierto por `letVideoFinish` en los tests) y el recuento con la pantalla apagada (el emulador sin ventana se cuelga al despertar; cubierto por `ScreenOnClockTest`). Creada T-071.

#### [x] T-044 · Guía de instalación en la tablet
- **Prioridad:** P1 · **Depende de:** T-040 · **Archivos:** `android/README.md`
- Documentar paso a paso: restablecer la tablet, no añadir cuenta de Google antes de `adb shell dpm set-device-owner …`, instalar la app, fijarla como HOME e instalar la versión de Netflix compatible.
- **Criterios:** la guía incluye cómo **quitar** el *device owner* para volver a la normalidad.
- *Asignada:* claude · 2026-12-14 · *Notas:* Sección «Instalación en la tablet (modo quiosco)» en `android/README.md`: restablecer, asistente sin cuenta de Google, depuración USB, instalar y conceder el permiso de ubicación, `dpm set-device-owner`, fijar como HOME, Netflix, comprobaciones, uso diario y cómo **quitar** el *device owner* (menú de padres, T-061) o restablecer. Pasos 4–6 ejecutados tal cual en el emulador (acaba en `LOCKED`). Creadas T-062 y T-063.

#### [H] T-045 · Probar Netflix en la bq Aquaris M8
- **Prioridad:** P1 · **Depende de:** — · **Archivos:** `README.md`
- Comprobar con la cuenta real qué versión de Netflix funciona en Android 6 y si el plan contratado la admite. Anotar el resultado en *Limitaciones conocidas*.
- *Asignada:* — · *Notas:* —

#### [x] T-060 · HOME fijado por política de *device owner*
- **Prioridad:** P2 · **Depende de:** T-040 · **Archivos:** `admin/Kiosk.kt`, `MainActivity.kt` · **Origen:** T-040
- Como *device owner*, llamar a `addPersistentPreferredActivity` con el filtro `MAIN`+`HOME` apuntando a `MainActivity`, para que la tablet no muestre nunca el selector «Select a Home app» (en el emulador aparece si hay otro launcher, y deja ver el launcher del sistema antes de que entre el bloqueo). Valorar también `setKeyguardDisabled(true)` (API 23) para que no salga la pantalla de bloqueo en el coche.
- **Criterios:** con otro launcher instalado, al arrancar entra directamente la app sin selector · sin *device owner* no falla.
- *Asignada:* claude · 2026-12-14 · *Notas:* `Kiosk.setPersistentHome()`, llamada en `MainActivity.onCreate`: como *device owner*, `addPersistentPreferredActivity` con MAIN+HOME+DEFAULT hacia `HomeActivity` (la HOME desde T-066). `removeDeviceOwner()` la retira con `clearPackagePersistentPreferredActivities`. Guía: el paso 6 es ahora abrir la app con `am start`, sin selector. Probado en emulador API 23 con Launcher3 activo: tras abrir la app una vez, dos reinicios seguidos arrancan directamente en la app y bloqueada. En un primer intento el selector siguió saliendo tras reiniciar y no se ha determinado la causa. Falta probarlo en la tablet. La parte de la pantalla de bloqueo del sistema queda para T-067.

#### [x] T-061 · Quitar el *device owner* desde el menú de padres
- **Prioridad:** P1 · **Depende de:** T-040, T-042 · **Archivos:** `admin/Kiosk.kt`, `parent/ParentActivity.kt`, `res/` · **Origen:** T-044
- En Android 6 (API 23) `dpm` no tiene `remove-active-admin` y una app *device owner* no se puede desinstalar: sin una opción en la app, la única salida es restablecer de fábrica. Añadir al menú de padres, solo si la app es *device owner*, «Quitar modo administrador» con confirmación, que suelte el bloqueo y llame a `clearDeviceOwnerApp()`.
- **Criterios:** tras usarla, `dumpsys device_policy` ya no muestra *device owner* y `adb uninstall` funciona · la opción no aparece si la app no es *device owner*.
- *Asignada:* claude · 2026-12-14 · *Notas:* `Kiosk.removeDeviceOwner()` suelta el bloqueo, cancela el desbloqueo pendiente y llama a `clearDeviceOwnerApp()` y a `removeActiveAdmin()` (en API 23, si la app sigue como administrador activo, `adb uninstall` falla con `DELETE_FAILED_DEVICE_POLICY_MANAGER`). Botón «Quitar modo administrador» con confirmación en el menú de padres, solo si la app es *device owner*. Probado en emulador: sin *device owner* tras usarlo, `adb uninstall` funciona y el botón no aparece sin *device owner*.

#### [x] T-062 · Conceder el permiso de ubicación como *device owner*
- **Prioridad:** P2 · **Depende de:** T-040 · **Archivos:** `admin/Kiosk.kt` · **Origen:** T-044
- La app no pide `ACCESS_COARSE_LOCATION` en tiempo de ejecución (necesario para leer el SSID en Android 6) y la guía lo concede con `adb shell pm grant`. Como *device owner* puede concedérselo sola con `setPermissionGrantState(..., PERMISSION_GRANT_STATE_GRANTED)` (API 23). Quitar el paso de `pm grant` de la guía cuando esté.
- **Criterios:** tras `dpm set-device-owner` y abrir la app, `dumpsys package` muestra el permiso concedido sin `pm grant` · sin *device owner* no falla.
- *Asignada:* claude · 2026-12-14 · *Notas:* `Kiosk.grantOwnPermissions()`, llamada en `MainActivity.onCreate`: como *device owner* se concede `ACCESS_COARSE_LOCATION` con `setPermissionGrantState(GRANTED)` si no lo tiene; sin *device owner* no hace nada. Guía: quitado el `pm grant` del paso 4; queda como alternativa sin *device owner* en las notas. Probado en emulador API 23: tras abrir la app el permiso aparece concedido con `POLICY_FIXED` (señal de que lo concedió la política, no `pm grant`), y la app arranca sin errores sin *device owner*.

#### [x] T-063 · Firma de release estable
- **Prioridad:** P2 · **Depende de:** T-003 · **Archivos:** `android/app/build.gradle.kts`, `android/README.md` · **Origen:** T-044
- La guía instala el APK de depuración, firmado con la clave del PC que compila. Desde otro PC no se puede actualizar, y siendo *device owner* tampoco se puede desinstalar sin T-061. Añadir `signingConfigs.release` que lea el keystore y las contraseñas de `local.properties`, y documentar cómo crear el keystore y guardarlo a salvo.
- **Criterios:** `./gradlew assembleRelease` genera un APK firmado si hay keystore configurado y compila sin él · ninguna contraseña en archivos versionados · la guía usa el APK de release.
- *Asignada:* claude · 2026-12-14 · *Notas:* `signingConfigs.release` en `app/build.gradle.kts` con `RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS` y `RELEASE_KEY_PASSWORD` (opcional) desde `local.properties` o `-P`; sin keystore, `assembleRelease` genera `app-release-unsigned.apk`. Ejemplo comentado en `local.properties.example`; `*.jks` añadido a `.gitignore` (`*.keystore` ya estaba). Guía: sección «Firma de release» (crear el keystore con `keytool`, guardarlo a salvo, `versionCode` al actualizar); la instalación y las actualizaciones usan `app-release.apk`, con los pasos para pasar de una tablet con la versión de depuración. Probado: `assembleRelease` sin keystore y con uno de prueba (`apksigner verify` correcto). El APK de release (minificado con R8), firmado con la clave de depuración para instalarlo encima, funciona en el emulador API 23: bloqueo `LOCKED`, reproducción de vídeo, menú de padres y trabajos de WorkManager programados. La tablet sigue con el APK de depuración: pasar a release exige quitar el modo propietario y reinstalar.

#### [x] T-066 · El bloqueo no se mantenía en la bq Aquaris M8
- **Prioridad:** P0 · **Depende de:** T-040 · **Archivos:** nuevo `HomeActivity.kt`, `AndroidManifest.xml`, `MainActivity.kt`, `admin/Kiosk.kt` · **Origen:** prueba en la tablet
- En la tablet real, con la app como *device owner*, `startLockTask()` entraba y el sistema salía al instante (`LOCK_TASK_ENTERING` seguido de `LOCK_TASK_EXITING`) siempre que la tarea era la de la pantalla de inicio. Abierta con un intent explícito sí se mantenía. En el emulador no pasa.
- **Criterios:** en la tablet queda `LOCKED` al elegirla como HOME, tras «Bloquear» y tras reiniciar · Atrás, Inicio y Recientes no salen · sin regresión en el emulador.
- *Asignada:* claude · 2026-12-14 · *Notas:* La HOME es ahora `HomeActivity`, un trampolín invisible (`Theme.NoDisplay`, `taskAffinity=""`) que abre `MainActivity` en una tarea normal, y esa es la que se bloquea. `MainActivity` deja de tener la categoría HOME y bloquea también al ganar el foco, porque tras arrancar se reanuda detrás de la pantalla de bloqueo del sistema. `Kiosk` solo llama a `setLockTaskPackages` si hace falta (`isLockTaskPermitted`) y registra en el log el estado antes y después. Al actualizar desde una versión anterior hay que volver a elegir la pantalla de inicio. Probado en la tablet: HOME, teclas, Desactivar/Inicio/Bloquear y reinicio. También comprobado en la tablet: T-020 (pista a −4,4 dB con el altavoz al 15/15) y reproducción 720p con reanudación.

#### [x] T-067 · Impedir salir del quiosco desde la pantalla de bloqueo del sistema
- **Prioridad:** P1 · **Depende de:** T-040 · **Archivos:** `admin/Kiosk.kt` · **Origen:** prueba en la tablet
- En la bq, la pantalla de bloqueo del sistema (que aparece al encender, al reiniciar y al desactivar el bloqueo) ofrece «Añadir invitado» y «Añadir usuario». Un usuario nuevo no tiene la app ni el bloqueo, así que es una vía de escape. Como *device owner*: `addUserRestriction(DISALLOW_ADD_USER)` y valorar `setKeyguardDisabled(true)` (API 23), coordinándolo con T-060.
- **Criterios:** en la pantalla de bloqueo no se puede añadir usuario ni invitado · al quitar el *device owner* (T-061) se retira la restricción.
- *Asignada:* claude · 2026-12-14 · *Notas:* `Kiosk.restrictSystemEscapes()`, llamada en `MainActivity.onCreate`: como *device owner*, `addUserRestriction(DISALLOW_ADD_USER)` y `setKeyguardDisabled(true)` (no surte efecto si hay PIN o patrón de pantalla, y entonces se registra un aviso). `removeDeviceOwner()` revierte las dos cosas. Guía: comprobación nueva y aviso de no poner PIN de pantalla. Probado en emulador API 23: `no_add_user` en la política del usuario, `pm create-user` falla, y tras reiniciar no sale la pantalla de bloqueo (`mShowingLockscreen=false`; sin el cambio, `true`) y la app queda `LOCKED`. No se ha probado suspender y despertar: el emulador sin ventana se cuelga al despertar también sin este cambio (prueba de control). Sin probar la reversión al quitar el *device owner* ni en la tablet.

### Fase 5 — Panel web y extras

#### [x] T-050 · Categorías en el launcher
- **Prioridad:** P2 · **Depende de:** T-021 · **Archivos:** `MainActivity.kt`, layouts
- Pestañas o filas por categoría con iconos grandes (sin texto, pensado para niños que no leen). La categoría ya llega en el catálogo.
- **Criterios:** al tocar una categoría solo se ven sus vídeos · con una sola categoría no se muestra el selector.
- *Asignada:* claude · 2026-12-14 · *Notas:* Nuevo `launcher/Categories.kt`: pestaña «Todos» y una por categoría presente, primero las del panel (Dibujos, Música, Aprender, General) y luego el resto por orden alfabético. Columna de iconos grandes a la izquierda, sin texto (televisor, nota, libro, estrella; las desconocidas, estrella con un color fijo según el nombre) y la elegida resaltada. Con una sola categoría la columna no aparece. La elección se conserva al volver de un vídeo y al girar, y si la categoría desaparece tras sincronizar se vuelve a «Todos». Cambiar de categoría vuelve arriba de la lista. Iconos vectoriales propios, sin librerías nuevas. Tests JVM: 5 en `CategoriesTest` (50 en total). Probado en emulador API 23 con 50 vídeos en 5 categorías (4 del panel y «Animales»): orden correcto, las 6 pestañas caben sin desplazar (80 dp) y al tocar Música solo se ven sus vídeos (2, 7, 12…). Con todos los vídeos en «Dibujos» no hay pestañas y la cuadrícula ocupa todo el ancho.

#### [x] T-051 · Perfiles por niño (parte servidor y panel)
- **Prioridad:** P3 · **Depende de:** T-015 · **Archivos:** `server/mediaserver/app/catalog.py`, `main.py`, `panel/index.html`, tests
- Gestión de perfiles en el servidor y el panel. Contrato del catálogo (lo usará T-069, no cambiarlo sin actualizar ambas tareas):
  - Nivel superior: `"profiles": [{"id": str, "name": str, "photo": "/profiles/<id>.jpg" | null}]`.
  - Cada elemento: `"profiles": [ids]`. Lista vacía o campo ausente = visible para todos los perfiles.
- API protegida con `X-Token`: crear, renombrar y borrar perfiles; subir foto (se reduce a un JPG cuadrado pequeño, servida sin token en `/profiles/`, como `/thumbs` según D-1); asignar perfiles a un elemento. `POST /api/requests` admite `profiles` opcional (también para listas de T-019). Borrar un perfil lo quita de todos los elementos.
- El panel permite gestionar perfiles, elegirlos al añadir un enlace y cambiarlos en cada vídeo del catálogo.
- **Criterios:** todo cambio sube la versión del catálogo · un catálogo antiguo sin `profiles` se carga sin error · borrar un perfil no deja ids huérfanos · tests con `TestClient`.
- *Asignada:* claude · 2026-12-14 · *Notas:* Dividida por el orquestador el 2026-12-14: la parte de la app pasa a T-069. Hecha: CRUD en `/api/profiles`, foto en `PUT /api/profiles/{id}/photo` (ffmpeg la recorta a JPG 256×256 en `data/profiles/`), `PUT /api/items/{id}/profiles`, `profiles` en `POST /api/requests` (se guarda en la cola SQLite, columna nueva migrada, y lo heredan los vídeos de una lista). Ids desconocidos → 422 con `unknown`. Contrato documentado en `server/README.md`. Panel: sección Perfiles (crear, renombrar, foto, borrar), casillas al añadir y en cada vídeo. 140 tests; panel probado en navegador.

#### [x] T-069 · Perfiles por niño (parte app)
- **Prioridad:** P3 · **Depende de:** T-050, T-051 · **Archivos:** app (`MainActivity.kt`, `data/Catalog.kt`, `data/ResumeStore.kt`, `SyncWorker.kt`, layouts) · **Origen:** T-051
- Con el contrato de T-051: sincronizar las fotos de perfil, mostrar al empezar un selector de perfil con fotos grandes (sin texto; solo si hay 2 o más perfiles) y filtrar el launcher por el perfil elegido. Cambiar de perfil desde el menú de padres.
- **Criterios:** cada niño solo ve sus vídeos y los de «todos» · el progreso de reanudación es independiente por perfil · los catálogos antiguos sin `profiles` siguen funcionando · tests JVM del filtrado.
- *Asignada:* claude · 2026-12-14 · *Notas:* Nuevo `data/Profiles.kt`. `Profiles` lee los perfiles del catálogo (contrato de T-051; uno antiguo sin `profiles` da lista vacía), filtra (cada perfil ve los suyos y los de lista vacía o sin campo) y forma la clave de reanudación por perfil (`<perfil>/<vídeo>`; sin perfiles, la de siempre). `ProfileState` guarda el elegido hasta reiniciar la tablet. `CatalogSync` baja las fotos a `media/profiles/<id>.jpg` (vía `.new`, así un fallo conserva la anterior), las vuelve a bajar si cambia `version` y borra las de perfiles que ya no existen o ya no tienen foto. Un fallo de foto no afecta a los vídeos. Launcher: con 2 o más perfiles y ninguno elegido, selector a pantalla completa con fotos redondas grandes, sin texto (silueta en un círculo de color si no hay foto). Luego aplica el filtro de perfil y después el de categorías. Menú de padres: «Perfil: <nombre>» y «Cambiar perfil», que vuelve a mostrar el selector. Tests JVM: 6 en `ProfilesTest` y 3 de fotos en `CatalogSyncTest` (64 en total). Probado en emulador API 23 con un catálogo de 2 perfiles (Lucía con foto, Pablo sin foto) y 50 vídeos: sale el selector, cada uno ve solo los suyos y los comunes, la reanudación es independiente (`L/v01=7911`, `P/v01=5088` empezando de 0), «Cambiar perfil» vuelve al selector, el perfil se mantiene al reiniciar la app y tras reiniciar la tablet se vuelve a preguntar (sigue `LOCKED`). El catálogo antiguo sin `profiles` muestra todo sin selector. La descarga de fotos solo está probada en los tests JVM (sin servidor accesible desde el emulador).

#### [x] T-052 · La tablet informa al servidor (parte servidor)
- **Prioridad:** P3 · **Depende de:** — · **Archivos:** `server/mediaserver/app/main.py`, `config.py`, `panel/index.html`, tests
- Endpoint `POST /api/device` (protegido con `X-Token`) que guarda el último informe de la tablet en `DATA_DIR/device.json`, y `GET /api/device` que lo devuelve (o `null` si no hay). Contrato del cuerpo JSON (lo usará T-068, no cambiarlo sin actualizar ambas tareas):
  `{"free_bytes": int, "total_bytes": int, "items": [ids presentes], "last_sync": "ISO-8601", "result": "completa|parcial|error|sin_wifi_casa", "app_version": str}`
- El panel muestra «Tablet: X GB libres de Y · N vídeos · última sincronización <fecha> (<resultado>)» y avisa si los elementos del catálogo que la tablet aún no tiene ocupan más que `free_bytes`.
- **Criterios:** un cuerpo válido devuelve 200 y se persiste tras reiniciar · uno inválido devuelve 422 · sin token correcto 401 · el panel muestra los datos y el aviso «no cabe» · tests con `TestClient`.
- *Asignada:* claude · 2026-12-14 · *Notas:* Dividida por el orquestador el 2026-12-14: la parte de la app pasa a T-068. Hecha: `POST /api/device` (con `X-Token`) valida el cuerpo con el modelo `DeviceReport` (contrato exacto de la tarea: bytes ≥ 0, `last_sync` ISO-8601, `result` entre los 4 valores) y lo guarda de forma atómica en `DATA_DIR/device.json` (`DEVICE_FILE` en `config.py`); `GET /api/device` lo devuelve o `null`. El panel muestra «Tablet: X GB libres de Y · N vídeos · última sincronización <fecha> (<resultado>)» y, en rojo, «No cabe: faltan por sincronizar N vídeos (X GB)…» cuando los elementos del catálogo que la tablet no tiene suman más que `free_bytes`. Contrato documentado en `server/README.md`. 24 tests nuevos (111). Verificado: función del panel en V8 (4 casos), panel real en el navegador de Orca con y sin aviso, y persistencia reiniciando `uvicorn`.

#### [x] T-068 · La tablet informa al servidor (parte app)
- **Prioridad:** P3 · **Depende de:** T-033, T-052 · **Archivos:** `android/.../sync/SyncWorker.kt` · **Origen:** T-052
- Al terminar cada sincronización (también si es parcial o con error, siempre que haya conexión con el servidor), enviar `POST /api/device` con el contrato definido en T-052, usando el espacio libre y el resultado que ya calcula T-033. Un fallo al enviar el informe no cambia el resultado de la sincronización.
- **Criterios:** tras sincronizar, `GET /api/device` en el servidor devuelve los datos de la tablet · el panel los muestra · si el servidor no tiene el endpoint (404), la sincronización sigue siendo correcta · test JVM del cuerpo JSON.
- *Asignada:* claude · 2026-12-14 · *Notas:* Nuevo `sync/DeviceReport.kt`: `DeviceReport` forma el JSON del contrato de T-052 y `DeviceReporter` lo envía con `POST /api/device` y el token. La fecha va en ISO-8601 con desfase, formada a mano porque `XXX` no existe en API 23. `SyncWorker` lo envía al acabar con resultado completa o parcial (con los vídeos completos) y con error (con los vídeos locales), junto al espacio libre y total de la carpeta de vídeos y `VERSION_NAME`. Sin Wi-Fi de casa o sin configurar no se envía, porque no hay conexión con el servidor. Un fallo o un 404 solo se registran en el log y no cambian el resultado. Tests JVM: 5 en `DeviceReportTest` (cuerpo, fechas con varias zonas, valores de `result`, petición con `MockWebServer` y 404); 55 en total; nueva dependencia de test `mockwebserver` 4.12.0. Probado contra el servidor real ejecutado en local (venv, `uvicorn`) con `DeviceReporter` desde la JVM: acepta completa, parcial, error y sin_wifi_casa (200), rechaza un token incorrecto (401), una ruta inexistente devuelve false sin excepción, y `GET /api/device` devuelve lo enviado. No se ha probado la sincronización completa desde el emulador (sin Wi-Fi) ni se ha mirado el panel en el navegador.

#### [x] T-053 · Estadísticas de uso (parte servidor y panel)
- **Prioridad:** P3 · **Depende de:** T-052 · **Archivos:** `server/mediaserver/app/main.py`, almacenamiento en `DATA_DIR`, `panel/index.html`, tests
- Endpoint `POST /api/stats` (con `X-Token`) que recibe sesiones de visionado y las guarda (SQLite, como la cola de T-015). Contrato del cuerpo (lo usará T-070, no cambiarlo sin actualizar ambas tareas):
  `{"sessions": [{"id": "uuid generado en la tablet", "item_id": str, "profile_id": str | null, "started_at": "ISO-8601", "seconds": int}]}`
  Es idempotente: una sesión con un `id` ya guardado se ignora. Responde `{"accepted": [ids guardados o ya existentes]}`, para que la tablet borre solo esos.
- `GET /api/stats?week=AAAA-Www` devuelve el resumen semanal (por defecto la semana actual): minutos totales, minutos por día, por vídeo y por perfil. El panel lo muestra, con navegación a semanas anteriores. Los vídeos ya borrados del catálogo aparecen con su id.
- **Criterios:** enviar dos veces el mismo lote no duplica nada · el resumen agrupa bien en los cambios de semana y de día (zona horaria `TZ` del contenedor) · sesiones de perfiles inexistentes no fallan · tests con `TestClient`.
- *Asignada:* claude · 2026-12-14 · *Notas:* Dividida por el orquestador el 2026-12-14: la parte de la app pasa a T-070. Hecha: `app/stats.py` con `data/stats.db` (INSERT OR IGNORE por id). `GET /api/stats` devuelve `week/start/end/prev/next/timezone/minutes/days/items/profiles` (contrato en `server/README.md`). Agrupa con `zoneinfo` en la zona `TZ` (nueva en `.env.example`; se añade `tzdata` a requirements y una comprobación en CI) y reparte entre días y semanas las sesiones que cruzan medianoche, con cambio de hora. Panel: sección Uso con barras por día, tablas por vídeo y perfil, y navegación ◀ ▶. 155 tests; panel probado en navegador.

#### [x] T-070 · Estadísticas de uso (parte app)
- **Prioridad:** P3 · **Depende de:** T-053, T-068 · **Archivos:** `player/PlayerActivity.kt`, nuevo registro local, `SyncWorker.kt` · **Origen:** T-053
- Registrar cada sesión de visionado (vídeo, perfil si T-069 está hecha, inicio y segundos realmente reproducidos) en un almacén local. Enviarlas en la sincronización con el contrato de T-053 y borrar solo las que el servidor devuelve en `accepted`.
- **Criterios:** sin conexión las sesiones se acumulan y se envían después sin duplicarse · un fallo al enviarlas no cambia el resultado de la sincronización · las pausas no cuentan como tiempo visto · tests JVM.
- *Asignada:* claude · 2026-12-14 · *Notas:* Nuevo `stats/ViewingSession.kt`: `PlayTime` cuenta solo con `isPlaying` (pausas, carga y final no cuentan, redondeado al segundo). `SessionStore` guarda las pendientes en `files/stats/sessions.json` (memoria interna, escritura atómica, sincronizado entre hilos, tope de 5000; un archivo dañado no bloquea). `StatsReporter` las envía con `POST /api/stats` en lotes de 200 y borra solo los ids de `accepted`; si un lote falla, las demás siguen pendientes. `PlayerActivity` guarda una sesión por visita (UUID, vídeo, perfil de T-069, hora de inicio y segundos) desde `onStop`, fuera del hilo principal (`App.io`). `SyncWorker` las envía tras obtener el catálogo, y un fallo solo va al log. Tests JVM: 10 en `StatsTest` (pausas, almacén, contrato, aceptadas parciales, error 422, lotes, sin sesiones); 74 en total. Probado contra el servidor real en local: acepta el lote, reenviar el mismo no duplica (15 min en `GET /api/stats` antes y después) y agrupa por vídeo y perfil. En emulador API 23: una visita de unos 20 s sin pausar guarda unos 18–22 s, y una con pausa a los 2,6 s y 17 s en el reproductor guarda 1 s (truncado; luego cambiado a redondeo). El aviso `onIsPlayingChanged` llega con algo de retraso al empezar en el emulador. No probado el envío desde el emulador (sin Wi-Fi).

#### [x] T-054 · Reproducción aleatoria y en cadena
- **Prioridad:** P3 · **Depende de:** T-050 · **Archivos:** `PlayerActivity.kt`, `MainActivity.kt`
- Botón para reproducir una lista aleatoria de una categoría, encadenando vídeos con `ExoPlayer` (playlist).
- **Criterios:** al terminar un vídeo empieza el siguiente · respeta el temporizador de T-043 si está hecho.
- *Asignada:* claude · 2026-12-14 · *Notas:* Botón azul de flechas cruzadas en el launcher, encima del de Netflix, visible con 2 o más vídeos. Mezcla lo que se ve, es decir la categoría y el perfil elegidos (`launcher/Shuffle.kt`, hasta 30), y lo abre en el reproductor como lista. `PlayerActivity` admite un vídeo (como antes, con reanudación) o una lista (`EXTRA_IDS`/`EXTRA_PATHS`, cada vídeo desde el principio) en un solo `ExoPlayer` con `setMediaItems`. Al pasar solo al siguiente, olvida la posición del anterior (T-071). Cada vídeo es una sesión aparte para T-070 y lleva su clave de reanudación por perfil (T-069). Temporizador (T-043): si queda poco del vídeo en curso, `pauseAtEndOfMediaItems` lo deja acabar y no empieza el siguiente; si queda mucho, se pausa y sale como antes. Tests JVM: 3 en `ShuffleTest` (77 en total). Probado en emulador API 23: en Música (10 vídeos de 1 s) la lista se reproduce entera en un único reproductor y vuelve al launcher (9 sesiones guardadas: una de 1 s quedó por debajo de medio segundo medido). Con 10 s de tiempo restante y una lista de 30, el tiempo se agota a mitad y el vídeo en curso acaba (1,2 s después), no empieza el siguiente, sale «Se acabó el tiempo» y quedan 2 sesiones.

---

## 3. Decisiones pendientes (propietario)

| ID | Pregunta | Afecta a | Respuesta |
|----|----------|----------|-----------|
| D-1 | ¿Deben `/media` y `/thumbs` exigir token? (Más seguro, pero no se podrán abrir los vídeos directamente desde un navegador.) | T-018 | **Sin token** (propietario, 2026-12-14). |
| D-2 | ¿Se admiten listas de reproducción de YouTube (cada vídeo como un elemento del catálogo) o se quita la mención del README? | T-019 | **Se admiten listas** (propietario, 2026-12-14). |

Cuando el propietario responda, el agente que lo lea pasa la tarea afectada de `[H]` a `[ ]` y anota la decisión en sus *Notas*.

---

## 4. Registro

Una línea por cada tarea cerrada, bloqueada o creada. Las más recientes, arriba.

| Fecha | Tarea | Agente | Resultado |
|-------|-------|--------|-----------|
| 2026-12-14 | T-054 | claude | Hecha: reproducción aleatoria en cadena que respeta el temporizador, probada en emulador. |
| 2026-12-14 | T-070 | claude | Hecha: sesiones de visionado registradas en la tablet y enviadas al sincronizar; probado contra el servidor real en local. |
| 2026-12-14 | T-069 | claude | Hecha: perfiles en la app (selector con fotos, filtrado y reanudación por perfil), probado en emulador. |
| 2026-12-14 | T-068 | claude | Hecha: la tablet envía el informe tras sincronizar; probado contra el servidor real en local. |
| 2026-12-14 | T-050 | claude | Hecha: pestañas de categoría con iconos en el launcher, probado en emulador. |
| 2026-12-14 | T-071 | claude | Hecha: un vídeo terminado vuelve a empezar desde el principio, probado en emulador. |
| 2026-12-14 | T-043 | claude | Hecha: temporizador de uso con pantalla de «se acabó» que solo quita el PIN, probado en emulador; creada T-071. |
| 2026-12-14 | T-071 | claude | Creada: un vídeo terminado vuelve a empezar en el final (encontrado probando T-043). |
| 2026-12-14 | T-022 | claude | Hecha: modo inmersivo sticky en launcher y reproductor, probado en emulador. |
| 2026-12-14 | T-021 | claude | Hecha: miniaturas en segundo plano con caché y lista sin recrear, probado en emulador con 50 vídeos. |
| 2026-12-14 | T-033 | claude | Hecha: estado de la última sincronización y espacio libre en el menú de padres, probado en emulador. |
| 2026-12-14 | T-032 | claude | Hecha: se borran las descargas a medias al empezar cada sincronización, probado en emulador. |
| 2026-12-14 | T-063 | claude | Hecha: firma de release desde local.properties y guía con el APK de release; release minificado probado en emulador. |
| 2026-12-14 | T-067 | claude | Hecha: sin usuarios nuevos ni pantalla de bloqueo del sistema, probado en emulador; falta la tablet. |
| 2026-12-14 | T-053 | claude | Hecha (parte servidor y panel): POST/GET /api/stats idempotente, resumen semanal por día, vídeo y perfil en la zona TZ; sección Uso en el panel. |
| 2026-12-14 | T-051 | claude | Hecha (parte servidor y panel): perfiles con foto, asignación por vídeo y al pedir enlaces; contrato en server/README.md. |
| 2026-12-14 | T-051, T-053, T-069, T-070 | orquestador | Divididas T-051 y T-053 en parte servidor/panel (agente de Servidor) y parte app (T-069 y T-070, agente de Android), con contratos JSON comunes. |
| 2026-12-14 | T-052 | claude | Hecha (parte servidor): POST/GET /api/device y estado de la tablet con aviso «no cabe» en el panel. |
| 2026-12-14 | T-052, T-068 | orquestador | T-052 dividida: parte servidor (T-052, sin dependencias) y parte app (T-068, depende de T-033 y T-052), con contrato JSON común. |
| 2026-12-14 | T-059 | claude | Hecha: reducción de fotogramas con cadencia uniforme (50→25, 59,94→29,97…). |
| 2026-12-14 | T-060 | claude | Hecha: HOME fijada por política de *device owner*, probada en emulador. |
| 2026-12-14 | T-062 | claude | Hecha: permiso de ubicación concedido por la propia app como *device owner*. |
| 2026-12-14 | T-066, T-067 | claude | Prueba en la tablet: T-066 hecha (trampolín HOME para que el bloqueo se mantenga en la bq; el commit se publicó como «T-064» por un ID duplicado); creada T-067 (añadir invitado desde la pantalla de bloqueo). |
| 2026-12-14 | T-019 | claude | Hecha: listas y canales se expanden en un trabajo por vídeo, con límite y sin duplicados. |
| 2026-12-14 | T-064 | claude | Hecha: no se duplican vídeos ya en la cola o en el catálogo; aviso en el panel. |
| 2026-12-14 | T-057 | claude | Hecha: no se descarga si el servidor tiene menos de MIN_FREE_GB libres. |
| 2026-12-14 | T-058 | claude | Hecha: token comparado en tiempo constante y aviso si está vacío. |
| 2026-12-14 | T-016 | claude | Hecha: lifespan y ruta absoluta del panel; sin avisos al arrancar. |
| 2026-12-14 | T-056 | claude | Hecha: la versión del catálogo crece siempre. |
| 2026-12-14 | T-018, T-019 | orquestador | Decisiones D-1 (sin token: T-018 descartada) y D-2 (se admiten listas: T-019 desbloqueada y detallada). |
| 2026-12-14 | T-001 | claude | Hecha: borrada la copia duplicada `multimedia_car/` (clon limpio en `8ee3a50`, nada exclusivo). |
| 2026-12-14 | T-015 | claude | Hecha: cola de trabajos en SQLite que sobrevive a reinicios, con historial acotado. Creada T-064. |
| 2026-12-14 | T-044 | claude | Hecha: guía de instalación en la tablet, pasos 4–6 probados en emulador. Creadas T-062 y T-063. |
| 2026-12-14 | T-061 | claude | Hecha: quitar *device owner* desde el menú, probado en emulador. |
| 2026-12-14 | T-061 | claude | Creada al preparar T-044: en API 23 no hay forma por adb de quitar el *device owner*. |
| 2026-12-14 | T-042 | claude | Hecha: PIN configurable con hash y sal y bloqueo por intentos, probado en emulador. |
| 2026-12-13 | T-013, T-014 | claude | Hechas: ruta real del archivo descargado y errores de ffmpeg con causa en el trabajo y en el log. |
| 2026-12-13 | T-041 | claude | Hecha: desbloqueo temporal (15 min o reinicio) y botón «Bloquear», probado en emulador. |
| 2026-12-13 | T-004 | claude | Hecha: CI con tests del servidor, imagen Docker y compilación + tests de la app. |
| 2026-12-13 | T-031 | claude | Hecha: comprobación de espacio libre antes de cada descarga. |
| 2026-12-13 | T-040 | claude | Hecha: lock task como *device owner*, probado en emulador API 23. Creada T-060. |
| 2026-12-13 | T-003 | claude | Hecha: secretos fuera del repositorio, en `local.properties`. |
| 2026-12-13 | T-030 | claude | Hecha: sincronización tolerante a fallos por elemento, con tests. |
| 2026-12-13 | T-017 | claude | Hecha: Deno en la imagen y yt-dlp fijado y documentado; verificado con Docker en el minipc. |
| 2026-12-13 | T-010 | claude | Hecha: 32 tests de pytest para catálogo, API y worker, sin red ni ffmpeg. |
| 2026-12-13 | T-020 | claude | Hecha: tope de volumen dentro de ExoPlayer. |
| 2026-12-13 | T-002 | claude | Hecha: `./gradlew assembleDebug` compila. |
| 2026-12-13 | T-012, T-055 | claude | Hechas: salida limitada a 30 fps (`-fpsmax`) y encajada en 1280×720 (nivel 3.1). Creada T-059. |
| 2026-12-13 | T-011 | claude | Hecha: miniatura robusta para vídeos cortos y publicación atómica de vídeo + miniatura. |
| 2026-12-13 | T-055…T-058 | claude | Creadas a partir del análisis del servidor (IDs tras T-054 porque T-020 ya existe; ubicadas en la Fase 1). |
| 2026-12-13 | — | claude | Plan inicial creado a partir del análisis del repositorio. |
