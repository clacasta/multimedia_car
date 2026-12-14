"""Flujo del worker con yt-dlp y ffmpeg simulados: no hace falta red ni ffmpeg."""
import subprocess
from collections import namedtuple

import pytest

from app import catalog, config, worker

shutil_usage = namedtuple("usage", "total used free")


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
    estado = {"fallos_miniatura": 0, "llamadas": [], "duracion": "12.0",
              "fps": "r_frame_rate=25/1\navg_frame_rate=25/1"}

    def run(cmd, **kwargs):
        estado["llamadas"].append(cmd)
        if cmd[0] == "ffprobe":
            salida = estado["fps"] if "stream=r_frame_rate,avg_frame_rate" in cmd else estado["duracion"]
            return subprocess.CompletedProcess(cmd, 0, (salida + "\n").encode(), b"")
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
        "source": None,
        "profiles": [],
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


STDERR_CORRUPTO = (
    b"[mov,mp4,m4a,3gp,3g2,mj2 @ 0x55d] moov atom not found\n"
    + b"".join(f"linea de relleno {n}\n".encode() for n in range(10))
    + b"\n/tmp/abc.mkv: Invalid data found when processing input\n"
)


@pytest.fixture
def log_capturado(monkeypatch, caplog):
    # El logger no propaga (tiene su propio handler a stderr); en tests sí, para caplog.
    monkeypatch.setattr(worker.log, "propagate", True)
    caplog.set_level("INFO", logger="mediaserver")
    return caplog


def test_fallo_de_conversion_muestra_la_causa(descarga_falsa, monkeypatch, log_capturado):
    """T-014: el error del trabajo y el log llevan las últimas líneas de stderr de ffmpeg."""
    def run(cmd, **kwargs):
        return subprocess.CompletedProcess(cmd, 1, b"", STDERR_CORRUPTO)

    monkeypatch.setattr(worker.subprocess, "run", run)
    job_id = procesar()
    status = worker.jobs[job_id]["status"]
    assert status.startswith("error: ffmpeg (conversión) falló: ")
    assert status.endswith("Invalid data found when processing input")
    assert "moov atom" not in status  # solo las STDERR_LINES últimas líneas
    assert status.count(" · ") == worker.STDERR_LINES - 1
    assert catalog.load()["items"] == []
    assert list(config.TMP_DIR.iterdir()) == []
    [error] = [r for r in log_capturado.records if r.levelname == "ERROR"]
    assert job_id in error.getMessage() and "Invalid data found" in error.getMessage()
    assert not error.exc_info  # error conocido: sin traza


def test_fallo_sin_stderr_da_el_codigo(descarga_falsa, monkeypatch):
    monkeypatch.setattr(worker.subprocess, "run",
                        lambda cmd, **kw: subprocess.CompletedProcess(cmd, 69, b"", b""))
    job_id = procesar()
    assert worker.jobs[job_id]["status"] == "error: ffmpeg (conversión) falló: código 69"


def test_error_inesperado_se_registra_con_traza(monkeypatch, log_capturado):
    def fake(job):
        raise KeyError("algo raro")

    monkeypatch.setattr(worker, "_download", fake)
    procesar()
    [error] = [r for r in log_capturado.records if r.levelname == "ERROR"]
    assert error.exc_info


def test_trabajo_listo_se_registra(descarga_falsa, ffmpeg_falso, log_capturado):
    job_id = procesar()
    assert any(f"Trabajo {job_id} listo" in r.getMessage() for r in log_capturado.records)


class YoutubeDLFalso:
    """Sustituye a yt_dlp.YoutubeDL: guarda las opciones y devuelve `info`."""
    opciones: dict = {}
    info: dict = {}

    def __init__(self, opts):
        YoutubeDLFalso.opciones = opts

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False

    def extract_info(self, url, download):
        assert download is True
        return YoutubeDLFalso.info

    def prepare_filename(self, info):  # no debe usarse
        raise AssertionError("prepare_filename no es fiable tras fusionar formatos")


def test_descarga_usa_la_ruta_real(monkeypatch):
    """T-013: la ruta sale de requested_downloads (vídeo + audio ya fusionados)."""
    monkeypatch.setattr(worker.yt_dlp, "YoutubeDL", YoutubeDLFalso)
    final = str(config.TMP_DIR / "abc.mkv")
    YoutubeDLFalso.info = {"title": "T", "ext": "webm", "requested_downloads": [{"filepath": final}]}
    info, raw = worker._download({"id": "abc", "url": "https://example.com/v"})
    assert raw == final
    assert "writethumbnail" not in YoutubeDLFalso.opciones


def test_descarga_sin_ruta_es_error(monkeypatch):
    monkeypatch.setattr(worker.yt_dlp, "YoutubeDL", YoutubeDLFalso)
    YoutubeDLFalso.info = {"title": "T"}
    with pytest.raises(RuntimeError, match="no informó del archivo"):
        worker._download({"id": "abc", "url": "https://example.com/v"})


def test_fallo_de_descarga(monkeypatch):
    def fake(job):
        raise RuntimeError("vídeo no disponible")

    monkeypatch.setattr(worker, "_download", fake)
    job_id = procesar()
    assert worker.jobs[job_id]["status"] == "error: vídeo no disponible"


def test_parametros_de_conversion(ffmpeg_falso, tmp_path):
    """T-012 y T-055: caja 1280x720 sin ampliar y límite de fps sin subir los lentos."""
    worker._transcode(str(tmp_path / "in.mkv"), str(tmp_path / "out.mp4"))
    probe, cmd = ffmpeg_falso["llamadas"]  # T-059: primero se mide la frecuencia de origen
    assert probe[0] == "ffprobe"
    vf = cmd[cmd.index("-vf") + 1]
    assert f"min({config.MAX_WIDTH},iw)" in vf and f"min({config.MAX_HEIGHT},ih)" in vf
    assert "force_original_aspect_ratio=decrease" in vf and "force_divisible_by=2" in vf
    assert cmd[cmd.index("-fpsmax") + 1] == str(config.MAX_FPS)
    assert cmd[cmd.index("-level") + 1] == "3.1"


def test_sin_espacio_no_descarga(monkeypatch, log_capturado):
    """T-057: por debajo de MIN_FREE_GB el trabajo falla antes de descargar nada."""
    monkeypatch.setattr(worker, "MIN_FREE_GB", 5.0)
    monkeypatch.setattr(worker.shutil, "disk_usage",
                        lambda path: shutil_usage(total=100e9, used=97e9, free=3e9))
    descargas = []
    monkeypatch.setattr(worker, "_download", lambda job: descargas.append(job))
    job_id = procesar()
    assert descargas == []
    assert worker.jobs[job_id]["status"] == (
        "error: sin espacio: quedan 3.0 GB libres en el servidor y el mínimo es 5 GB (MIN_FREE_GB)")
    for d in (config.MEDIA_DIR, config.THUMBS_DIR, config.TMP_DIR):
        assert list(d.iterdir()) == []
    [error] = [r for r in log_capturado.records if r.levelname == "ERROR"]
    assert "sin espacio" in error.getMessage() and not error.exc_info


def test_con_espacio_si_descarga(descarga_falsa, ffmpeg_falso, monkeypatch):
    monkeypatch.setattr(worker, "MIN_FREE_GB", 5.0)
    monkeypatch.setattr(worker.shutil, "disk_usage",
                        lambda path: shutil_usage(total=100e9, used=90e9, free=10e9))
    assert worker.jobs[procesar()]["status"] == "listo"


CFR = "settb={tb},setpts=STARTPTS+N,fps={fps},"


@pytest.mark.parametrize("origen,filtro", [
    ("r_frame_rate=50/1\navg_frame_rate=50/1", CFR.format(tb="1/50", fps="25/1")),
    ("r_frame_rate=60000/1001\navg_frame_rate=60000/1001", CFR.format(tb="1001/60000", fps="30000/1001")),
    # medida imprecisa de un .mkv: se ajusta a 60000/1001
    ("r_frame_rate=19001/317\navg_frame_rate=19001/317", CFR.format(tb="1001/60000", fps="30000/1001")),
    ("r_frame_rate=60/1\navg_frame_rate=60/1", CFR.format(tb="1/60", fps="30/1")),
    ("r_frame_rate=120/1\navg_frame_rate=120/1", CFR.format(tb="1/120", fps="30/1")),
    ("r_frame_rate=48/1\navg_frame_rate=48/1", CFR.format(tb="1/48", fps="24/1")),
    ("r_frame_rate=25/1\navg_frame_rate=25/1", ""),
    ("r_frame_rate=30000/1001\navg_frame_rate=30000/1001", ""),
    ("r_frame_rate=30/1\navg_frame_rate=30/1", ""),
    # r_frame_rate absurdo (base de tiempos): se usa la media, como frecuencia variable
    ("r_frame_rate=1000/1\navg_frame_rate=50/1", "fps=25/1,"),
    # frecuencia variable (media muy distinta de la nominal): sin renumerar
    ("r_frame_rate=60/1\navg_frame_rate=4000/77", "fps=30/1,"),
    # sin dato válido: sin filtro (queda -fpsmax)
    ("r_frame_rate=0/0\navg_frame_rate=0/0", ""),
])
def test_cadencia_uniforme(ffmpeg_falso, tmp_path, origen, filtro):
    """T-059: se divide la frecuencia por un entero en lugar de descartar fotogramas al azar."""
    ffmpeg_falso["fps"] = origen
    worker._transcode(str(tmp_path / "in.mkv"), str(tmp_path / "out.mp4"))
    cmd = ffmpeg_falso["llamadas"][-1]
    vf = cmd[cmd.index("-vf") + 1]
    assert vf.startswith(filtro + "scale=")
    assert cmd[cmd.index("-fpsmax") + 1] == str(config.MAX_FPS)


def test_cadencia_si_ffprobe_falla(monkeypatch, tmp_path):
    llamadas = []

    def run(cmd, **kw):
        llamadas.append(cmd)
        code = 1 if cmd[0] == "ffprobe" else 0
        return subprocess.CompletedProcess(cmd, code, b"", b"sin flujo de video")

    monkeypatch.setattr(worker.subprocess, "run", run)
    worker._transcode(str(tmp_path / "in.mkv"), str(tmp_path / "out.mp4"))
    vf = llamadas[-1][llamadas[-1].index("-vf") + 1]
    assert vf.startswith("scale=")
