"""Configuración común de los tests.

`app.config` lee el entorno al importarse, así que DATA_DIR y API_TOKEN se fijan
aquí, antes de que ningún test importe `app`."""
import os
import queue
import shutil
import tempfile
from pathlib import Path

_DATA_DIR = Path(tempfile.mkdtemp(prefix="multimedia_car_tests_"))
os.environ["DATA_DIR"] = str(_DATA_DIR)
os.environ["API_TOKEN"] = "token-de-prueba"

import pytest  # noqa: E402

from app import catalog, config, stats, worker  # noqa: E402

TOKEN = "token-de-prueba"


@pytest.fixture(autouse=True)
def datos_limpios(monkeypatch):
    """Cada test empieza con data/ vacío, sin trabajos y sin hilo del worker."""
    for d in (config.MEDIA_DIR, config.THUMBS_DIR, config.TMP_DIR):
        shutil.rmtree(d, ignore_errors=True)
        d.mkdir(parents=True)
    config.CATALOG_FILE.unlink(missing_ok=True)
    config.JOBS_DB.unlink(missing_ok=True)
    config.DEVICE_FILE.unlink(missing_ok=True)
    config.STATS_DB.unlink(missing_ok=True)
    # Zona fija: los resúmenes de estadísticas no dependen de la máquina de tests
    monkeypatch.setattr(stats, "TIMEZONE", "Europe/Madrid")
    shutil.rmtree(config.PROFILES_DIR, ignore_errors=True)
    config.PROFILES_DIR.mkdir(parents=True)
    worker.jobs.clear()
    monkeypatch.setattr(worker, "_queue", queue.Queue())
    # Nunca arrancar el hilo real: descargaría de verdad.
    monkeypatch.setattr(worker, "start", lambda: None)
    # inspect() consulta a yt-dlp por la red; en los tests, «no identificado» por defecto.
    monkeypatch.setattr(worker, "inspect", lambda url: None)
    yield


@pytest.fixture
def client():
    from fastapi.testclient import TestClient

    from app.main import app

    with TestClient(app) as c:
        yield c


@pytest.fixture
def auth():
    return {"X-Token": TOKEN}


@pytest.fixture
def item():
    return {
        "id": "abc123",
        "title": "Vídeo de prueba",
        "category": "Dibujos",
        "duration": 10,
        "video": "/media/abc123.mp4",
        "thumb": "/thumbs/abc123.jpg",
        "size": 4,
    }


def pytest_sessionfinish(session, exitstatus):
    shutil.rmtree(_DATA_DIR, ignore_errors=True)


__all__ = ["catalog", "config", "worker", "TOKEN"]
