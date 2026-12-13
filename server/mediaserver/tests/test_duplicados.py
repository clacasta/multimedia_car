"""T-064: pedir un vídeo que ya está en la cola o en el catálogo no crea otro trabajo."""
import pytest

from app import catalog, worker

YT = "Youtube:jNQXAC9IVRw"
INSPECT_REAL = worker.inspect  # antes de que el conftest lo sustituya


@pytest.fixture
def resuelve(monkeypatch):
    """Simula yt-dlp: todas las variantes de URL del mismo vídeo dan la misma clave."""
    claves = {
        "https://www.youtube.com/watch?v=jNQXAC9IVRw": YT,
        "https://youtu.be/jNQXAC9IVRw?t=10": YT,
        "https://www.youtube.com/watch?v=jNQXAC9IVRw&list=PLx": YT,
        "https://www.youtube.com/watch?v=otro": "Youtube:otro",
    }
    def inspect(url):
        clave = claves.get(url)
        return {"extractor_key": clave.split(":")[0], "id": clave.split(":")[1]} if clave else None

    monkeypatch.setattr(worker, "inspect", inspect)


def pedir(client, auth, url):
    r = client.post("/api/requests", json={"url": url, "category": "X"}, headers=auth)
    assert r.status_code == 200
    return r.json()


def test_misma_url_en_cola(client, auth, resuelve):
    primero = pedir(client, auth, "https://www.youtube.com/watch?v=jNQXAC9IVRw")
    assert primero["duplicate"] is None
    segundo = pedir(client, auth, "https://youtu.be/jNQXAC9IVRw?t=10")
    assert segundo == {"job": primero["job"], "duplicate": "cola"}
    assert len(worker.jobs) == 1 and worker._queue.qsize() == 1


def test_ya_en_el_catalogo(client, auth, resuelve, item):
    catalog.add_item({**item, "source": YT})
    r = pedir(client, auth, "https://www.youtube.com/watch?v=jNQXAC9IVRw&list=PLx")
    assert r == {"item": item["id"], "duplicate": "catalogo"}
    assert worker.jobs == {}


def test_otro_video_si_se_encola(client, auth, resuelve, item):
    catalog.add_item({**item, "source": YT})
    r = pedir(client, auth, "https://www.youtube.com/watch?v=otro")
    assert r["duplicate"] is None and r["job"] in worker.jobs


@pytest.mark.parametrize("estado", ["listo", "error: algo"])
def test_trabajo_terminado_no_bloquea(client, auth, resuelve, estado):
    """Un trabajo terminado no cuenta: si el vídeo se quitó del catálogo o falló, se puede repetir."""
    primero = pedir(client, auth, "https://www.youtube.com/watch?v=jNQXAC9IVRw")
    worker._set_status(worker.jobs[primero["job"]], estado)
    segundo = pedir(client, auth, "https://youtu.be/jNQXAC9IVRw?t=10")
    assert segundo["duplicate"] is None and segundo["job"] != primero["job"]


def test_sin_identificar_se_encola_siempre(client, auth):
    a = pedir(client, auth, "https://example.com/a")
    b = pedir(client, auth, "https://example.com/a")
    assert a["duplicate"] is None and b["duplicate"] is None and a["job"] != b["job"]


def test_la_clave_se_anota_al_descargar(monkeypatch):
    """Si no se identificó al encolar, la clave del vídeo descargado se guarda igual."""
    info = {"extractor_key": "Youtube", "id": "abc"}
    monkeypatch.setattr(worker, "_download", lambda job: (info, "x.mkv"))
    monkeypatch.setattr(worker, "_transcode", lambda src, dst: (_ for _ in ()).throw(RuntimeError("x")))
    job_id = worker.enqueue("https://example.com/v", "X")
    worker._process(worker._queue.get_nowait())
    assert worker._sql("SELECT source FROM jobs WHERE id = ?", (job_id,)) == [("Youtube:abc",)]


def test_source_key():
    assert worker.source_key({"extractor_key": "Youtube", "id": "x"}) == "Youtube:x"
    # resultado sin procesar de yt-dlp (url_result): trae ie_key en vez de extractor_key
    assert worker.source_key({"_type": "url", "ie_key": "Youtube", "id": "x"}) == "Youtube:x"
    assert worker.source_key({"id": "x"}) is None
    # Respuesta real de yt-dlp para watch?v=…&list=… con noplaylist (vista en el minipc)
    assert worker.source_key({"_type": "url", "ie_key": "Youtube", "id": "jNQXAC9IVRw",
                              "extractor_key": "YoutubeTab",
                              "url": "https://www.youtube.com/watch?v=jNQXAC9IVRw"}) == YT


class YDL:
    resultado = None

    def __init__(self, opts):
        assert opts["noplaylist"] is True

    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False

    def extract_info(self, url, download, process):
        assert download is False and process is False
        if isinstance(YDL.resultado, Exception):
            raise YDL.resultado
        return YDL.resultado


def test_inspect(monkeypatch):
    monkeypatch.setattr(worker, "inspect", INSPECT_REAL)
    monkeypatch.setattr(worker.yt_dlp, "YoutubeDL", YDL)
    YDL.resultado = {"extractor_key": "Youtube", "id": "jNQXAC9IVRw"}
    assert worker.source_key(worker.inspect("https://youtu.be/jNQXAC9IVRw")) == YT
    YDL.resultado = RuntimeError("Private video")
    assert worker.inspect("https://youtu.be/privado") is None


def test_migracion_de_base_antigua():
    """Una jobs.db de antes de T-064 (sin columna source) se actualiza sola."""
    import sqlite3
    from contextlib import closing

    from app import config
    with closing(sqlite3.connect(config.JOBS_DB)) as c, c:
        c.execute("CREATE TABLE jobs (id TEXT PRIMARY KEY, url TEXT NOT NULL, category TEXT NOT NULL,"
                  " status TEXT NOT NULL, created REAL NOT NULL, attempts INTEGER NOT NULL DEFAULT 0)")
        c.execute("INSERT INTO jobs VALUES ('viejo', 'u', 'c', 'listo', 1, 1)")
    assert worker._sql("SELECT id, source FROM jobs") == [("viejo", None)]
