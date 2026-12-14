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
| POST | `/api/requests` | `{ "url": "...", "category": "Dibujos" }` · ver abajo |
| GET | `/api/jobs` | Estado de las descargas |
| DELETE | `/api/items/{id}` | Quita un vídeo del catálogo |
| POST | `/api/device` | La tablet informa tras sincronizar (ver abajo) |
| GET | `/api/device` | Último informe de la tablet, o `null` |
| GET | `/media/{id}.mp4`, `/thumbs/{id}.jpg` | Archivos para la tablet |

Todas las rutas `/api` piden la cabecera `X-Token`.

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

Todo se guarda en `server/data/` (catálogo, vídeos y miniaturas), montado como volumen.

## Tests

No necesitan red ni ffmpeg (yt-dlp y ffmpeg se simulan) y usan un `DATA_DIR` temporal:

```bash
cd server/mediaserver
pip install -r requirements-dev.txt
pytest
```
