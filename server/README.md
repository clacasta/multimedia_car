# Servidor de multimedia_car

Descarga vídeos con `yt-dlp`, los convierte con `ffmpeg` a H.264 + AAC (720p como máximo) y publica un catálogo JSON que la tablet sincroniza.

## Puesta en marcha (VM o LXC en Proxmox con Docker)

```bash
cd server
cp .env.example .env   # cambia API_TOKEN
docker compose up -d --build
```

Panel de padres: `http://<ip-del-servidor>:8080/`

## API

| Método | Ruta | Uso |
|---|---|---|
| GET | `/api/catalog` | Catálogo que descarga la tablet |
| POST | `/api/requests` | `{ "url": "...", "category": "Dibujos", "profiles": ["<id>"] }` · ver abajo |
| GET | `/api/jobs` | Estado de las descargas |
| DELETE | `/api/items/{id}` | Quita un vídeo del catálogo |
| POST | `/api/device` | La tablet informa tras sincronizar (ver abajo) |
| GET | `/api/device` | Último informe de la tablet, o `null` |
| GET · POST | `/api/profiles` | Lista los perfiles · crea uno: `{"name": "Lucía"}` |
| PATCH · DELETE | `/api/profiles/{id}` | Renombra (`{"name": ...}`) · borra el perfil |
| PUT · DELETE | `/api/profiles/{id}/photo` | Sube la foto (cuerpo = la imagen tal cual) · la quita |
| POST | `/api/stats` | La tablet envía sesiones de visionado (ver abajo) |
| GET | `/api/stats?week=AAAA-Www` | Resumen semanal de uso (por defecto, la semana actual) |
| PUT | `/api/items/{id}/profiles` | `{"profiles": ["<id>", ...]}`: perfiles que ven el vídeo |
| GET | `/media/{id}.mp4`, `/thumbs/{id}.jpg`, `/profiles/{id}.jpg` | Archivos para la tablet |

Todas las rutas `/api` piden la cabecera `X-Token`; los archivos no (decisión D-1).

`POST /api/requests` admite un vídeo, una lista o un canal:

- **Vídeo:** `{"job": "<id>", "duplicate": null}`. Si ya estaba en la cola o en el catálogo no se crea otro trabajo: `{"job": "<id>", "duplicate": "cola"}` o `{"item": "<id>", "duplicate": "catalogo"}`. Los duplicados se detectan por el vídeo (extractor + id de yt-dlp), no por la URL: `youtu.be/…`, `watch?v=…&t=…` o `/shorts/…` del mismo vídeo cuentan como uno.
- **Lista o canal:** un trabajo por vídeo, con la misma categoría: `{"playlist": "<título>", "jobs": [...], "duplicates": n, "truncated": bool, "limit": 50}`. Solo se toman los `MAX_PLAYLIST_ITEMS` primeros (`truncated` lo indica). Una URL de vídeo con `&list=` descarga solo ese vídeo.

`POST /api/device` (T-052; lo envía la app en T-068) guarda en `data/device.json` el último informe de la tablet, que sustituye al anterior. Contrato fijo:

```json
{"free_bytes": 3000000000, "total_bytes": 32000000000, "items": ["<id>", "..."],
 "last_sync": "2026-12-14T18:30:00+01:00", "result": "completa|parcial|error|sin_wifi_casa",
 "app_version": "0.1.0"}
```

Responde `{"ok": true}`; 422 si falta un campo o no es válido (bytes negativos, fecha que no es ISO-8601, `result` desconocido). El panel muestra el espacio libre, los vídeos y la última sincronización, y avisa si los vídeos del catálogo que la tablet aún no tiene ocupan más que su espacio libre.

### Perfiles por niño (T-051)

Contrato del catálogo (lo usa la app en T-069; no cambiarlo sin actualizar ambas tareas):

```json
{"version": 1797229545,
 "profiles": [{"id": "c9e435fa", "name": "Lucía", "photo": "/profiles/c9e435fa.jpg"},
              {"id": "58020746", "name": "Pablo", "photo": null}],
 "items": [{"id": "...", "title": "...", "profiles": ["c9e435fa"]},
           {"id": "...", "title": "...", "profiles": []}]}
```

- Un elemento con `profiles` vacío **o sin ese campo** lo ven todos los perfiles; si no, solo los perfiles listados.
- Un catálogo antiguo sin `profiles` se carga sin error (lista vacía).
- Todo cambio de perfiles (crear, renombrar, foto, borrar, asignar) sube `version`.
- Borrar un perfil lo quita de todos los vídeos y borra su foto: no quedan ids huérfanos.
- La foto se recorta al centro y se guarda como JPG cuadrado de 256×256 en `data/profiles/<id>.jpg`. Admite cualquier imagen que lea ffmpeg (JPG, PNG, WebP…) de hasta 10 MB; si no es una imagen responde 422 y, si es mayor, 413. Al cambiarla la ruta no cambia: la tablet sabe que debe volver a descargarla porque sube `version`.
- `POST /api/requests` admite `profiles` (opcional). Con una lista o un canal, todos sus vídeos heredan esos perfiles. Si se borra un perfil mientras se descarga un vídeo, el vídeo entra en el catálogo sin ese perfil.
- Un id de perfil que no existe en `POST /api/requests` o `PUT /api/items/{id}/profiles` da 422: `{"detail": "...", "unknown": ["<id>"]}`.
- Nombre: de 1 a 40 caracteres y no solo espacios (422 si no).

### Estadísticas de uso (T-053)

`POST /api/stats` (lo envía la app en T-070). Contrato fijo:

```json
{"sessions": [{"id": "uuid generado en la tablet", "item_id": "abc123", "profile_id": "c9e435fa",
               "started_at": "2026-12-14T18:30:00+01:00", "seconds": 600}]}
```

- Responde `{"accepted": ["<id>", ...]}`: las sesiones guardadas ahora y las que ya estaban. La tablet borra solo esas.
- Es idempotente por `id`: reenviar un lote (p. ej. si se cortó la respuesta) no duplica nada, y una sesión repetida conserva los datos de la primera vez.
- `profile_id` puede ser `null` o un perfil que ya no existe: se guarda igual. `seconds` ≥ 0. Si `started_at` no lleva zona, se entiende en la del contenedor.
- 422 si el cuerpo no cumple el contrato (y entonces no se guarda nada del lote).
- Se guardan en `data/stats.db` (SQLite).

`GET /api/stats?week=2026-W50` (semana ISO; sin `week`, la actual; 422 si no existe):

```json
{"week": "2026-W50", "start": "2026-12-07", "end": "2026-12-13",
 "prev": "2026-W49", "next": "2026-W51", "timezone": "Europe/Madrid",
 "minutes": 61.5,
 "days": [{"date": "2026-12-07", "minutes": 20.0}, "… 7 días, de lunes a domingo"],
 "items": [{"id": "abc123", "title": "Vídeo de prueba", "minutes": 31.5},
           {"id": "borrado", "title": null, "minutes": 30.0}],
 "profiles": [{"id": "c9e435fa", "name": "Lucía", "minutes": 30.0},
              {"id": null, "name": null, "minutes": 30.0}]}
```

- Minutos con un decimal. `items` y `profiles`, de más a menos minutos.
- Un vídeo ya borrado del catálogo sale con `title: null` (el panel muestra su id). `profiles` con `id: null` son las sesiones sin perfil, y `name: null` un perfil que no existe.
- Días y semanas se cuentan en la zona `TZ` del contenedor (en `.env`, p. ej. `TZ=Europe/Madrid`; sin ella, UTC), con los cambios de hora.
- Una sesión se reparte suponiendo que se vio seguida desde `started_at`. Si cruza la medianoche, cada día cuenta su parte, y lo mismo entre semanas: una sesión que empieza el domingo a las 23:50 y dura 20 minutos suma 10 minutos a cada semana.

## yt-dlp: mantenerlo al día

YouTube cambia a menudo y una versión antigua de yt-dlp acaba fallando («Sign in to confirm…», formatos que faltan, avisos de *JS runtime*). La imagen trae:

- `yt-dlp[default]` con versión **fijada** en `mediaserver/requirements.txt` (incluye `yt-dlp-ejs`).
- **Deno** (`/usr/local/bin/deno`), el entorno JavaScript que yt-dlp usa para YouTube, con versión fijada en `ARG DENO_IMAGE` del `Dockerfile`.

La versión está fijada porque Docker reutiliza la capa del `pip install` mientras `requirements.txt` no cambie: sin fijarla, `docker compose up --build` **nunca** actualizaría yt-dlp.

**Actualizar (procedimiento normal):**

1. Mira la última versión en <https://pypi.org/project/yt-dlp/> (o `pip index versions yt-dlp`).
2. Cambia `yt-dlp[default]==AAAA.MM.DD` en `mediaserver/requirements.txt`.
3. Si las notas de la versión piden un Deno más nuevo, cambia también `denoland/deno:bin-X.Y.Z` en `mediaserver/Dockerfile` (etiquetas en <https://hub.docker.com/r/denoland/deno/tags>).
4. Reconstruye: `docker compose up -d --build --pull always` (`--pull` actualiza además la imagen base de Python).
5. Comprueba que yt-dlp ve Deno: `docker compose exec mediaserver yt-dlp -v --simulate <url-de-youtube> 2>&1 | grep -i "js runtimes"` debe mostrar `deno-…`.

**Arreglo urgente sin tocar el repositorio** (se pierde al reconstruir la imagen):

```bash
docker compose exec mediaserver pip install -U "yt-dlp[default]"
docker compose restart mediaserver
```

## Datos

Todo se guarda en `server/data/` (catálogo, vídeos, miniaturas, fotos de perfil y estadísticas), montado como volumen.

## Tests

No necesitan red ni ffmpeg (yt-dlp y ffmpeg se simulan) y usan un `DATA_DIR` temporal:

```bash
cd server/mediaserver
pip install -r requirements-dev.txt
pytest
```
