"""Cola de trabajos: descarga con yt-dlp y convierte con ffmpeg a un formato
que el MT8163 de la bq Aquaris M8 decodifica por hardware (H.264 + AAC)."""
import logging
import queue
import subprocess
import sys
import threading
import uuid
from pathlib import Path

import yt_dlp

from . import catalog
from .config import MAX_FPS, MAX_HEIGHT, MAX_WIDTH, MEDIA_DIR, THUMBS_DIR, TMP_DIR, VIDEO_BITRATE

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

jobs: dict[str, dict] = {}
_queue: "queue.Queue[str]" = queue.Queue()


def enqueue(url: str, category: str) -> str:
    job_id = uuid.uuid4().hex[:12]
    jobs[job_id] = {"id": job_id, "url": url, "category": category, "status": "en cola"}
    _queue.put(job_id)
    return job_id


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


def _transcode(src: str, dst: str) -> None:
    cmd = [
        # -loglevel error: stderr solo trae errores, que es lo que se guarda si falla
        "ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y", "-i", src,
        # Encaja en MAX_WIDTH x MAX_HEIGHT sin ampliar: el nivel 3.1 admite como mucho
        # 3600 macrobloques por fotograma (1280x720), y -level solo etiqueta, no limita.
        "-vf", (f"scale=w='min({MAX_WIDTH},iw)':h='min({MAX_HEIGHT},ih)'"
                ":force_original_aspect_ratio=decrease:force_divisible_by=2"),
        # Nivel 3.1 a 720p = 30 fps como mucho. -fpsmax baja los vídeos más rápidos
        # y deja como están los más lentos (fps=N los subiría duplicando fotogramas).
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
    try:
        job["status"] = "descargando"
        info, raw = _download(job)
        job["status"] = "convirtiendo"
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
            })
        except Exception:
            video.unlink(missing_ok=True)
            thumb.unlink(missing_ok=True)
            raise
        job["status"] = "listo"
        log.info("Trabajo %s listo: %s", job_id, info.get("title", job_id))
    except Exception as exc:  # noqa: BLE001
        job["status"] = f"error: {exc}"
        # Traza completa solo para errores inesperados; los de ffmpeg ya traen la causa
        log.error("Trabajo %s (%s) falló: %s", job_id, job["url"], exc,
                  exc_info=not isinstance(exc, (FFmpegError, yt_dlp.utils.DownloadError)))
    finally:
        for f in TMP_DIR.glob(f"{job_id}.*"):
            f.unlink(missing_ok=True)


def _loop() -> None:
    while True:
        _process(_queue.get())


def start() -> None:
    threading.Thread(target=_loop, daemon=True).start()
