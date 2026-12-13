"""Cola de trabajos: descarga con yt-dlp y convierte con ffmpeg a un formato
que el MT8163 de la bq Aquaris M8 decodifica por hardware (H.264 + AAC)."""
import queue
import subprocess
import threading
import uuid
from pathlib import Path

import yt_dlp

from . import catalog
from .config import MAX_FPS, MAX_HEIGHT, MAX_WIDTH, MEDIA_DIR, THUMBS_DIR, TMP_DIR, VIDEO_BITRATE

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
        "writethumbnail": True,
        "noplaylist": True,
        "quiet": True,
    }
    with yt_dlp.YoutubeDL(opts) as ydl:
        info = ydl.extract_info(job["url"], download=True)
        return info, ydl.prepare_filename(info)


def _transcode(src: str, dst: str) -> None:
    cmd = [
        "ffmpeg", "-y", "-i", src,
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
    subprocess.run(cmd, check=True, capture_output=True)


def _probe_duration(video: str) -> float | None:
    """Duración real del archivo convertido (la de yt-dlp puede faltar o no cuadrar)."""
    cmd = ["ffprobe", "-v", "error", "-show_entries", "format=duration",
           "-of", "default=noprint_wrappers=1:nokey=1", video]
    out = subprocess.run(cmd, check=True, capture_output=True, text=True).stdout.strip()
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
        cmd = ["ffmpeg", "-y", "-ss", f"{ss:.3f}", "-i", video,
               "-frames:v", "1", "-vf", "scale=320:-2", str(dst)]
        subprocess.run(cmd, capture_output=True)
        if dst.exists() and dst.stat().st_size > 0:
            return
    raise RuntimeError("no se pudo generar la miniatura (¿el vídeo no tiene imagen?)")


def _process(job_id: str) -> None:
    job = jobs[job_id]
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
    except Exception as exc:  # noqa: BLE001
        job["status"] = f"error: {exc}"
    finally:
        for f in TMP_DIR.glob(f"{job_id}.*"):
            f.unlink(missing_ok=True)


def _loop() -> None:
    while True:
        _process(_queue.get())


def start() -> None:
    threading.Thread(target=_loop, daemon=True).start()
