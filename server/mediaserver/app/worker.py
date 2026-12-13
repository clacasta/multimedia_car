"""Cola de trabajos: descarga con yt-dlp y convierte con ffmpeg a un formato
que el MT8163 de la bq Aquaris M8 decodifica por hardware (H.264 + AAC)."""
import queue
import subprocess
import threading
import uuid

import yt_dlp

from . import catalog
from .config import MAX_HEIGHT, MEDIA_DIR, THUMBS_DIR, TMP_DIR, VIDEO_BITRATE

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
        "-vf", f"scale=-2:'min({MAX_HEIGHT},ih)'",
        "-c:v", "libx264", "-profile:v", "main", "-level", "3.1",
        "-preset", "veryfast", "-b:v", VIDEO_BITRATE, "-maxrate", VIDEO_BITRATE, "-bufsize", "3000k",
        "-pix_fmt", "yuv420p",
        "-c:a", "aac", "-b:a", "128k", "-ac", "2",
        "-movflags", "+faststart",
        dst,
    ]
    subprocess.run(cmd, check=True, capture_output=True)


def _thumbnail(video: str, dst: str) -> None:
    cmd = ["ffmpeg", "-y", "-ss", "5", "-i", video, "-frames:v", "1", "-vf", "scale=320:-2", dst]
    subprocess.run(cmd, check=True, capture_output=True)


def _process(job_id: str) -> None:
    job = jobs[job_id]
    try:
        job["status"] = "descargando"
        info, raw = _download(job)
        job["status"] = "convirtiendo"
        video = MEDIA_DIR / f"{job_id}.mp4"
        thumb = THUMBS_DIR / f"{job_id}.jpg"
        _transcode(raw, str(video))
        _thumbnail(str(video), str(thumb))
        catalog.add_item({
            "id": job_id,
            "title": info.get("title", job_id),
            "category": job["category"],
            "duration": info.get("duration"),
            "video": f"/media/{video.name}",
            "thumb": f"/thumbs/{thumb.name}",
            "size": video.stat().st_size,
        })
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
