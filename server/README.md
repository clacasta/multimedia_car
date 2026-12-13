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
| POST | `/api/requests` | `{ "url": "...", "category": "Dibujos" }` |
| GET | `/api/jobs` | Estado de las descargas |
| DELETE | `/api/items/{id}` | Quita un vídeo del catálogo |
| GET | `/media/{id}.mp4`, `/thumbs/{id}.jpg` | Archivos para la tablet |

Todas las rutas `/api` piden la cabecera `X-Token`.

## Datos

Todo se guarda en `server/data/` (catálogo, vídeos y miniaturas), montado como volumen.

## Tests

No necesitan red ni ffmpeg (yt-dlp y ffmpeg se simulan) y usan un `DATA_DIR` temporal:

```bash
cd server/mediaserver
pip install -r requirements-dev.txt
pytest
```
