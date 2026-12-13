"""Flujo del worker con yt-dlp y ffmpeg simulados: no hace falta red ni ffmpeg."""
import subprocess

import pytest

from app import catalog, config, worker


@pytest.fixture
def descarga_falsa(monkeypatch):
    def fake(job):
        raw = config.TMP_DIR / f"{job['id']}.mkv"
        raw.write_bytes(b"origen")
        return {"title": "Título", "duration": 12}, str(raw)

    monkeypatch.setattr(worker, "_download", fake)


@pytest.fixture
def ffmpeg_falso(monkeypatch):
    """Simula ffmpeg/ffprobe. `fallos_miniatura` = intentos de miniatura que no escriben nada."""
    estado = {"fallos_miniatura": 0, "llamadas": [], "duracion": "12.0"}

    def run(cmd, **kwargs):
        estado["llamadas"].append(cmd)
        if cmd[0] == "ffprobe":
            return subprocess.CompletedProcess(cmd, 0, stdout=estado["duracion"] + "\n", stderr="")
        dst = cmd[-1]
        if dst.endswith(".jpg"):
            if estado["fallos_miniatura"] > 0:
                estado["fallos_miniatura"] -= 1
                return subprocess.CompletedProcess(cmd, 0, b"", b"Output file is empty")
            open(dst, "wb").write(b"jpg")
        else:
            open(dst, "wb").write(b"mp4 convertido")
        return subprocess.CompletedProcess(cmd, 0, b"", b"")

    monkeypatch.setattr(worker.subprocess, "run", run)
    return estado


def miniaturas(estado):
    return [c for c in estado["llamadas"] if c[0] == "ffmpeg" and c[-1].endswith(".jpg")]


def procesar(url="https://example.com/v"):
    job_id = worker.enqueue(url, "Dibujos")
    worker._process(job_id)
    return job_id


def test_proceso_completo(descarga_falsa, ffmpeg_falso):
    job_id = procesar()
    assert worker.jobs[job_id]["status"] == "listo"
    [entrada] = catalog.load()["items"]
    assert entrada == {
        "id": job_id, "title": "Título", "category": "Dibujos", "duration": 12,
        "video": f"/media/{job_id}.mp4", "thumb": f"/thumbs/{job_id}.jpg",
        "size": len(b"mp4 convertido"),
    }
    assert (config.MEDIA_DIR / f"{job_id}.mp4").exists()
    assert (config.THUMBS_DIR / f"{job_id}.jpg").exists()
    assert list(config.TMP_DIR.iterdir()) == []


@pytest.mark.parametrize("duracion,instante", [("12.0", "5.000"), ("2.0", "1.000")])
def test_instante_de_miniatura(descarga_falsa, ffmpeg_falso, duracion, instante):
    """T-011: a los 5 s, o a mitad del vídeo si dura menos de 10 s."""
    ffmpeg_falso["duracion"] = duracion
    job_id = procesar()
    assert worker.jobs[job_id]["status"] == "listo"
    [cmd] = miniaturas(ffmpeg_falso)
    assert cmd[cmd.index("-ss") + 1] == instante


def test_miniatura_reintenta_desde_cero(descarga_falsa, ffmpeg_falso):
    """T-011: ffmpeg puede acabar sin escribir nada; se reintenta en 0 s."""
    ffmpeg_falso["fallos_miniatura"] = 1
    job_id = procesar()
    assert worker.jobs[job_id]["status"] == "listo"
    assert [c[c.index("-ss") + 1] for c in miniaturas(ffmpeg_falso)] == ["5.000", "0.000"]


def test_sin_miniatura_no_entra_en_catalogo(descarga_falsa, ffmpeg_falso):
    """T-011: si la miniatura falla, el trabajo acaba en error y no deja archivos."""
    ffmpeg_falso["fallos_miniatura"] = 2
    job_id = procesar()
    assert worker.jobs[job_id]["status"].startswith("error: no se pudo generar la miniatura")
    assert catalog.load()["items"] == []
    assert list(config.MEDIA_DIR.iterdir()) == []
    assert list(config.THUMBS_DIR.iterdir()) == []
    assert list(config.TMP_DIR.iterdir()) == []


def test_fallo_de_conversion(descarga_falsa, monkeypatch):
    def run(cmd, **kwargs):
        raise subprocess.CalledProcessError(1, cmd)

    monkeypatch.setattr(worker.subprocess, "run", run)
    job_id = procesar()
    assert worker.jobs[job_id]["status"].startswith("error:")
    assert catalog.load()["items"] == []
    assert list(config.TMP_DIR.iterdir()) == []


def test_fallo_de_descarga(monkeypatch):
    def fake(job):
        raise RuntimeError("vídeo no disponible")

    monkeypatch.setattr(worker, "_download", fake)
    job_id = procesar()
    assert worker.jobs[job_id]["status"] == "error: vídeo no disponible"


def test_parametros_de_conversion(ffmpeg_falso, tmp_path):
    """T-012 y T-055: caja 1280x720 sin ampliar y límite de fps sin subir los lentos."""
    worker._transcode(str(tmp_path / "in.mkv"), str(tmp_path / "out.mp4"))
    [cmd] = ffmpeg_falso["llamadas"]
    vf = cmd[cmd.index("-vf") + 1]
    assert f"min({config.MAX_WIDTH},iw)" in vf and f"min({config.MAX_HEIGHT},ih)" in vf
    assert "force_original_aspect_ratio=decrease" in vf and "force_divisible_by=2" in vf
    assert cmd[cmd.index("-fpsmax") + 1] == str(config.MAX_FPS)
    assert cmd[cmd.index("-level") + 1] == "3.1"
