"""Cola de trabajos: descarga con yt-dlp y convierte con ffmpeg a un formato
que el MT8163 de la bq Aquaris M8 decodifica por hardware (H.264 + AAC)."""
import itertools
import json
import logging
import math
import queue
import shutil
import sqlite3
import subprocess
import sys
import threading
import time
import uuid
from contextlib import closing
from fractions import Fraction
from pathlib import Path

import yt_dlp

from . import catalog
from .config import (DATA_DIR, JOB_HISTORY, JOBS_DB, MAX_FPS, MAX_PLAYLIST_ITEMS, MIN_FREE_GB, MAX_HEIGHT, MAX_WIDTH, MEDIA_DIR, THUMBS_DIR,
                     TMP_DIR, VIDEO_BITRATE)

# Logger propio con salida a stderr: así los errores aparecen en `docker compose logs`
# sin depender de cómo configure uvicorn el registro.
log = logging.getLogger("mediaserver")
if not log.handlers:
    _handler = logging.StreamHandler(sys.stderr)
    _handler.setFormatter(logging.Formatter("%(asctime)s %(levelname)s [%(name)s] %(message)s"))
    log.addHandler(_handler)
    log.setLevel(logging.INFO)
    log.propagate = False

# Líneas finales de stderr de ffmpeg que se guardan en el trabajo
STDERR_LINES = 5

# Estados de un trabajo sin terminar: al arrancar se vuelven a poner en cola
PENDING = ("en cola", "descargando", "convirtiendo")
# Un trabajo interrumpido (p. ej. el contenedor muere a mitad) se reintenta hasta
# este número de veces; luego se da por fallido para no repetirlo en bucle.
MAX_ATTEMPTS = 3

# `jobs` es la vista en memoria que sirve /api/jobs; SQLite (JOBS_DB) la conserva
# entre reinicios. Cada cambio de estado se escribe en los dos.
jobs: dict[str, dict] = {}
_queue: "queue.Queue[str]" = queue.Queue()
_db_lock = threading.Lock()


def _db() -> sqlite3.Connection:
    conn = sqlite3.connect(JOBS_DB, timeout=10)
    conn.execute(
        "CREATE TABLE IF NOT EXISTS jobs ("
        " id TEXT PRIMARY KEY, url TEXT NOT NULL, category TEXT NOT NULL,"
        " status TEXT NOT NULL, created REAL NOT NULL, attempts INTEGER NOT NULL DEFAULT 0,"
        " source TEXT, profiles TEXT)"
    )
    # Bases anteriores no tienen `source` (T-064) ni `profiles` (T-051, lista en JSON)
    columns = {row[1] for row in conn.execute("PRAGMA table_info(jobs)")}
    for column in ("source", "profiles"):
        if column not in columns:
            conn.execute(f"ALTER TABLE jobs ADD COLUMN {column} TEXT")
    return conn


def _sql(query: str, params: tuple = ()) -> list[tuple]:
    """Ejecuta una consulta en su propia conexión (se usa desde varios hilos)."""
    with _db_lock, closing(_db()) as conn, conn:
        return conn.execute(query, params).fetchall()


def _save(job: dict, source: str | None = None, profiles: list[str] | None = None) -> None:
    _sql(
        "INSERT INTO jobs (id, url, category, status, created, source, profiles)"
        " VALUES (?, ?, ?, ?, ?, ?, ?)"
        " ON CONFLICT(id) DO UPDATE SET status = excluded.status",
        (job["id"], job["url"], job["category"], job["status"], time.time(), source,
         json.dumps(profiles or [])),
    )


def _job_profiles(job_id: str) -> list[str]:
    """Perfiles pedidos para un trabajo (T-051); [] = visible para todos."""
    row = _sql("SELECT profiles FROM jobs WHERE id = ?", (job_id,))
    return json.loads(row[0][0]) if row and row[0][0] else []


def _set_status(job: dict, status: str) -> None:
    job["status"] = status
    _save(job)


def _prune() -> None:
    """Conserva solo los JOB_HISTORY trabajos terminados más recientes."""
    marks = ",".join("?" * len(PENDING))
    old = _sql(
        f"SELECT id FROM jobs WHERE status NOT IN ({marks})"
        " ORDER BY created DESC, rowid DESC LIMIT -1 OFFSET ?",
        (*PENDING, JOB_HISTORY),
    )
    for (job_id,) in old:
        _sql("DELETE FROM jobs WHERE id = ?", (job_id,))
        jobs.pop(job_id, None)


def _restore() -> None:
    """Carga el historial y vuelve a poner en cola lo que quedó sin terminar."""
    # Lo que haya en tmp/ es de trabajos interrumpidos: se repiten desde cero.
    for f in TMP_DIR.iterdir():
        if f.is_file():
            f.unlink(missing_ok=True)
    requeued = 0
    rows = _sql("SELECT id, url, category, status, attempts FROM jobs ORDER BY created, rowid")
    for job_id, url, category, status, attempts in rows:
        job = {"id": job_id, "url": url, "category": category, "status": status}
        jobs[job_id] = job
        if status not in PENDING:
            continue
        if attempts >= MAX_ATTEMPTS:
            _set_status(job, f"error: interrumpido {attempts} veces, no se reintenta")
            log.error("Trabajo %s (%s) descartado tras %d interrupciones", job_id, url, attempts)
            continue
        _set_status(job, "en cola")
        _queue.put(job_id)
        requeued += 1
    _prune()
    log.info("Cola restaurada: %d pendientes, %d en el historial", requeued, len(jobs))


def source_key(info: dict) -> str | None:
    """Clave estable de un vídeo: extractor + id de yt-dlp (p. ej. «Youtube:jNQXAC9IVRw»).

    No depende de la URL, que varía (youtu.be, &t=, &list=, shorts…)."""
    # En una redirección (`_type: url`, p. ej. watch?v=…&list=… con noplaylist),
    # extractor_key es quien la generó (YoutubeTab) e ie_key el del vídeo (Youtube).
    if info.get("_type") in ("url", "url_transparent"):
        ie = info.get("ie_key") or info.get("extractor_key")
    else:
        ie = info.get("extractor_key") or info.get("ie_key")
    vid = info.get("id")
    return f"{ie}:{vid}" if ie and vid else None


def inspect(url: str) -> dict | None:
    """Lo que yt-dlp sabe de `url` sin descargar nada (vídeo, redirección o lista con
    entradas perezosas). None si no puede (privado, red caída…): en ese caso el
    trabajo se encola igual y el error saldrá al procesarlo."""
    opts = {"noplaylist": True, "quiet": True, "no_warnings": True, "skip_download": True}
    try:
        with yt_dlp.YoutubeDL(opts) as ydl:
            return ydl.extract_info(url, download=False, process=False)
    except Exception as exc:  # noqa: BLE001
        log.warning("No se pudo identificar %s antes de encolar: %s", url, exc)
        return None


def _is_playlist_link(entry: dict) -> bool:
    """Entrada que apunta a otra lista (p. ej. una pestaña de un canal), no a un vídeo."""
    ie = entry.get("ie_key") or ""
    return entry.get("_type") in ("url", "url_transparent") and (ie.endswith("Tab") or "Playlist" in ie)


def _videos(playlist: dict, depth: int = 0):
    """Recorre las entradas de una lista, entrando en listas anidadas (un canal son
    sus pestañas Videos, Live, Shorts…). Genera las entradas de vídeo."""
    for entry in playlist.get("entries") or []:
        if not entry:
            continue
        if entry.get("_type") == "playlist" or _is_playlist_link(entry):
            if depth >= 3:
                continue
            sub = entry if entry.get("_type") == "playlist" else inspect(entry["url"])
            if sub and sub.get("_type") == "playlist":
                yield from _videos(sub, depth + 1)
            continue
        if entry.get("url") or entry.get("webpage_url"):
            yield entry


def find_duplicate(source: str | None) -> dict | None:
    """Trabajo pendiente o elemento del catálogo que ya corresponde a `source`."""
    if not source:
        return None
    marks = ",".join("?" * len(PENDING))
    row = _sql(f"SELECT id FROM jobs WHERE source = ? AND status IN ({marks})"
               " ORDER BY created LIMIT 1", (source, *PENDING))
    if row and row[0][0] in jobs:
        return {"job": row[0][0], "duplicate": "cola"}
    for item in catalog.load()["items"]:
        if item.get("source") == source:
            return {"item": item["id"], "duplicate": "catalogo"}
    return None


_enqueue_lock = threading.Lock()


def _request_playlist(url: str, category: str, info: dict, profiles: list[str]) -> dict:
    """Una lista o canal: un trabajo por vídeo (hasta MAX_PLAYLIST_ITEMS), sin duplicados."""
    entries = list(itertools.islice(_videos(info), MAX_PLAYLIST_ITEMS + 1))
    truncated = len(entries) > MAX_PLAYLIST_ITEMS
    queued, duplicates, seen = [], 0, set()
    with _enqueue_lock:
        for entry in entries[:MAX_PLAYLIST_ITEMS]:
            source = source_key(entry)
            if source and (source in seen or find_duplicate(source)):
                duplicates += 1
                continue
            seen.add(source)
            queued.append(enqueue(entry.get("url") or entry["webpage_url"], category, source, profiles))
    title = info.get("title") or url
    log.info("Lista «%s»: %d encolados, %d ya estaban%s", title, len(queued), duplicates,
             f", recortada a {MAX_PLAYLIST_ITEMS}" if truncated else "")
    return {"playlist": title, "jobs": queued, "duplicates": duplicates,
            "truncated": truncated, "limit": MAX_PLAYLIST_ITEMS}


def request(url: str, category: str, profiles: list[str] | None = None) -> dict:
    """Atiende una petición.

    - Vídeo: {"job": id, "duplicate": None}; si ya estaba en la cola o en el catálogo,
      no crea otro trabajo y devuelve {"job"|"item": id, "duplicate": "cola"|"catalogo"}.
    - Lista o canal: {"playlist": título, "jobs": [...], "duplicates": n,
      "truncated": bool, "limit": MAX_PLAYLIST_ITEMS}.

    `profiles` (T-051): perfiles que verán los vídeos ([] = todos). Lanza
    catalog.UnknownProfiles si alguno no existe. Un vídeo duplicado conserva sus perfiles.
    """
    profiles = catalog.check_profiles(profiles or [])
    info = inspect(url)
    if info and info.get("_type") == "playlist":
        return _request_playlist(url, category, info, profiles)
    source = source_key(info) if info else None
    with _enqueue_lock:  # dos peticiones iguales a la vez no deben colarse las dos
        dup = find_duplicate(source)
        if dup:
            log.info("Petición duplicada (%s): %s", source, url)
            return dup
        return {"job": enqueue(url, category, source, profiles), "duplicate": None}


def enqueue(url: str, category: str, source: str | None = None,
            profiles: list[str] | None = None) -> str:
    job_id = uuid.uuid4().hex[:12]
    job = {"id": job_id, "url": url, "category": category, "status": "en cola"}
    _save(job, source, profiles)
    jobs[job_id] = job
    _queue.put(job_id)
    return job_id


class NoSpaceError(RuntimeError):
    """No queda el espacio mínimo (MIN_FREE_GB) en el disco de datos."""


def _check_space() -> None:
    free_gb = shutil.disk_usage(DATA_DIR).free / 1e9
    if free_gb < MIN_FREE_GB:
        raise NoSpaceError(f"sin espacio: quedan {free_gb:.1f} GB libres en el servidor "
                           f"y el mínimo es {MIN_FREE_GB:g} GB (MIN_FREE_GB)")


def _download(job: dict) -> tuple[dict, str]:
    opts = {
        "outtmpl": str(TMP_DIR / f"{job['id']}.%(ext)s"),
        "format": f"bv*[height<={MAX_HEIGHT}]+ba/b[height<={MAX_HEIGHT}]/b",
        "merge_output_format": "mkv",
        "noplaylist": True,
        "quiet": True,
    }
    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info(job["url"], download=True)
    # Ruta final real (tras fusionar vídeo + audio). prepare_filename solo la deduce
    # de la plantilla y puede no coincidir con lo que hay en disco.
    downloads = info.get("requested_downloads") or []
    if not downloads or not downloads[0].get("filepath"):
        raise RuntimeError("yt-dlp no informó del archivo descargado")
    return info, downloads[0]["filepath"]


class FFmpegError(RuntimeError):
    """ffmpeg/ffprobe terminó con error; el mensaje lleva el final de su stderr."""


def _run(cmd: list[str], what: str) -> subprocess.CompletedProcess:
    """Ejecuta ffmpeg/ffprobe y, si falla, lanza FFmpegError con la causa."""
    result = subprocess.run(cmd, capture_output=True)
    if result.returncode != 0:
        stderr = result.stderr.decode("utf-8", errors="replace") if result.stderr else ""
        lines = [ln.strip() for ln in stderr.splitlines() if ln.strip()]
        cause = " · ".join(lines[-STDERR_LINES:]) or f"código {result.returncode}"
        raise FFmpegError(f"{what} falló: {cause}")
    return result


# Frecuencias habituales: lo que mide ffprobe se ajusta a la más cercana
# (un .mkv puede dar 19001/317 en lugar de 60000/1001).
STANDARD_RATES = [Fraction(n, d) for n, d in (
    (24000, 1001), (24, 1), (25, 1), (30000, 1001), (30, 1), (48, 1), (50, 1),
    (60000, 1001), (60, 1), (100, 1), (120000, 1001), (120, 1))]


def _parse_rate(value: str) -> Fraction | None:
    try:
        fps = Fraction(value)
    except (ValueError, ZeroDivisionError):
        return None
    if not 1 <= fps <= 240:
        return None  # absurda (p. ej. la base de tiempos de algunos webm)
    nearest = min(STANDARD_RATES, key=lambda std: abs(std - fps))
    return nearest if abs(nearest - fps) / fps < Fraction(1, 2000) else fps


def _probe_fps(src: str) -> tuple[Fraction | None, Fraction | None]:
    """(r_frame_rate, avg_frame_rate) del vídeo de origen; None si no son válidas."""
    cmd = ["ffprobe", "-v", "error", "-select_streams", "v:0",
           "-show_entries", "stream=r_frame_rate,avg_frame_rate", "-of", "default=noprint_wrappers=1", src]
    try:
        out = _run(cmd, "ffprobe").stdout.decode("utf-8", errors="replace")
    except FFmpegError:
        return None, None  # sin vídeo o ilegible: la conversión dará el error con su causa
    rates = dict(line.split("=", 1) for line in out.splitlines() if "=" in line)
    return _parse_rate(rates.get("r_frame_rate", "")), _parse_rate(rates.get("avg_frame_rate", ""))


def _target_fps(src_fps: Fraction | None) -> Fraction | None:
    """Frecuencia de salida si hay que reducirla: la de origen dividida por el menor
    entero que la deja <= MAX_FPS (50→25, 59,94→29,97, 60→30, 120→30). Así se
    descarta siempre el mismo número de fotogramas y el movimiento no da tirones.
    None si no hace falta reducir (o no se conoce la de origen)."""
    if not src_fps or src_fps <= MAX_FPS:
        return None
    return src_fps / math.ceil(src_fps / MAX_FPS)


def _fps_filter(src: str) -> str:
    """Prefijo de -vf que reduce la frecuencia con cadencia uniforme ("" si no hace falta)."""
    r, avg = _probe_fps(src)
    nominal = r or avg
    target = _target_fps(nominal)
    if not target:
        return ""
    fps = f"fps={target.numerator}/{target.denominator},"
    # Frecuencia constante: se renumeran las marcas de tiempo con una base exacta
    # (1/fps). Las del .mkv van en ms y 1/60 s no lo es: con ese redondeo, fps= elige
    # fotogramas irregulares (1-2-3) en vez de uno de cada dos.
    constant = r and avg and abs(r - avg) / r < Fraction(1, 200)
    if constant:
        return f"settb={nominal.denominator}/{nominal.numerator},setpts=STARTPTS+N," + fps
    # Frecuencia variable: renumerar desincronizaría el audio; fps= por marcas de tiempo.
    return fps


def _transcode(src: str, dst: str) -> None:
    fps_filter = _fps_filter(src)
    cmd = [
        # -loglevel error: stderr solo trae errores, que es lo que se guarda si falla
        "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y", "-i", src,
        # Encaja en MAX_WIDTH x MAX_HEIGHT sin ampliar: el nivel 3.1 admite como mucho
        # 3600 macrobloques por fotograma (1280x720), y -level solo etiqueta, no limita.
        # fps= antes de escalar: menos fotogramas que redimensionar.
        "-vf", (f"{fps_filter}scale=w='min({MAX_WIDTH},iw)':h='min({MAX_HEIGHT},ih)'"
                ":force_original_aspect_ratio=decrease:force_divisible_by=2"),
        # Nivel 3.1 a 720p = 30 fps como mucho. La reducción la hace fps= (cadencia
        # uniforme); -fpsmax queda de red si no se pudo leer la frecuencia de origen.
        # Nunca fps=MAX_FPS a secas: subiría los vídeos lentos duplicando fotogramas.
        "-fpsmax", str(MAX_FPS),
        "-c:v", "libx264", "-profile:v", "main", "-level", "3.1",
        "-preset", "veryfast", "-b:v", VIDEO_BITRATE, "-maxrate", VIDEO_BITRATE, "-bufsize", "3000k",
        "-pix_fmt", "yuv420p",
        "-c:a", "aac", "-b:a", "128k", "-ac", "2",
        "-movflags", "+faststart",
        dst,
    ]
    _run(cmd, "ffmpeg (conversión)")


def _probe_duration(video: str) -> float | None:
    """Duración real del archivo convertido (la de yt-dlp puede faltar o no cuadrar)."""
    cmd = ["ffprobe", "-v", "error", "-show_entries", "format=duration",
           "-of", "default=noprint_wrappers=1:nokey=1", video]
    out = _run(cmd, "ffprobe").stdout.decode("utf-8", errors="replace").strip()
    try:
        return float(out)
    except ValueError:
        return None


def _thumbnail(video: str, dst: Path, duration: float | None) -> None:
    """Saca un fotograma a los 5 s, o a mitad del vídeo si es más corto.

    Según la versión, ffmpeg falla o termina con código 0 sin escribir nada si el
    instante está fuera del vídeo: se juzga por el archivo y se reintenta desde 0 s."""
    first = min(5.0, duration / 2) if duration else 0.0
    for ss in dict.fromkeys((first, 0.0)):
        dst.unlink(missing_ok=True)
        cmd = ["ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y",
               "-ss", f"{ss:.3f}", "-i", video,
               "-frames:v", "1", "-vf", "scale=320:-2", str(dst)]
        subprocess.run(cmd, capture_output=True)
        if dst.exists() and dst.stat().st_size > 0:
            return
    raise RuntimeError("no se pudo generar la miniatura (¿el vídeo no tiene imagen?)")


def _process(job_id: str) -> None:
    job = jobs[job_id]
    log.info("Trabajo %s: %s", job_id, job["url"])
    _sql("UPDATE jobs SET attempts = attempts + 1 WHERE id = ?", (job_id,))
    try:
        _check_space()
        _set_status(job, "descargando")
        info, raw = _download(job)
        # Si no se pudo identificar al encolar, se anota ahora (detección de duplicados)
        if source_key(info):
            _sql("UPDATE jobs SET source = ? WHERE id = ?", (source_key(info), job_id))
        _set_status(job, "convirtiendo")
        # Todo se genera en tmp/ y solo se publica si vídeo y miniatura están bien:
        # así un fallo no deja archivos huérfanos ni entradas sin miniatura.
        tmp_video = TMP_DIR / f"{job_id}.out.mp4"
        tmp_thumb = TMP_DIR / f"{job_id}.thumb.jpg"
        _transcode(raw, str(tmp_video))
        duration = _probe_duration(str(tmp_video))
        _thumbnail(str(tmp_video), tmp_thumb, duration)
        video = MEDIA_DIR / f"{job_id}.mp4"
        thumb = THUMBS_DIR / f"{job_id}.jpg"
        tmp_thumb.replace(thumb)
        tmp_video.replace(video)
        try:
            catalog.add_item({
                "id": job_id,
                "title": info.get("title", job_id),
                "category": job["category"],
                "duration": info.get("duration") or (round(duration) if duration else None),
                "video": f"/media/{video.name}",
                "thumb": f"/thumbs/{thumb.name}",
                "size": video.stat().st_size,
                # Para detectar duplicados (T-064); la app ignora este campo
                "source": source_key(info),
                # T-051: perfiles que lo ven ([] = todos)
                "profiles": _job_profiles(job_id),
            })
        except Exception:
            video.unlink(missing_ok=True)
            thumb.unlink(missing_ok=True)
            raise
        _set_status(job, "listo")
        log.info("Trabajo %s listo: %s", job_id, info.get("title", job_id))
    except Exception as exc:  # noqa: BLE001
        _set_status(job, f"error: {exc}")
        # Traza completa solo para errores inesperados; los de ffmpeg ya traen la causa
        log.error("Trabajo %s (%s) falló: %s", job_id, job["url"], exc,
                  exc_info=not isinstance(exc, (FFmpegError, NoSpaceError, yt_dlp.utils.DownloadError)))
    finally:
        for f in TMP_DIR.glob(f"{job_id}.*"):
            f.unlink(missing_ok=True)
        _prune()


def _loop() -> None:
    while True:
        _process(_queue.get())


def start() -> None:
    _restore()
    threading.Thread(target=_loop, daemon=True).start()
