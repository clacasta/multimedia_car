"""T-015: la cola de trabajos sobrevive a un reinicio y el historial está acotado."""
import queue

import pytest

from app import config, worker


def reiniciar(monkeypatch):
    """Simula un reinicio del proceso: memoria y cola vacías, datos en disco intactos."""
    worker.jobs.clear()
    monkeypatch.setattr(worker, "_queue", queue.Queue())
    worker._restore()


def en_cola(q):
    ids = []
    while not q.empty():
        ids.append(q.get_nowait())
    return ids


def test_enqueue_guarda_en_disco():
    job_id = worker.enqueue("https://example.com/a", "Dibujos")
    assert config.JOBS_DB.exists()
    assert worker._sql("SELECT url, category, status FROM jobs WHERE id = ?", (job_id,)) == [
        ("https://example.com/a", "Dibujos", "en cola")]


def test_reinicio_vuelve_a_encolar_los_pendientes(monkeypatch):
    a = worker.enqueue("https://example.com/a", "X")
    b = worker.enqueue("https://example.com/b", "X")
    c = worker.enqueue("https://example.com/c", "X")
    d = worker.enqueue("https://example.com/d", "X")
    worker._set_status(worker.jobs[a], "listo")
    worker._set_status(worker.jobs[b], "descargando")
    worker._set_status(worker.jobs[c], "convirtiendo")
    worker._set_status(worker.jobs[d], "error: algo")

    reiniciar(monkeypatch)

    assert en_cola(worker._queue) == [b, c]  # en el orden en que se pidieron
    assert [j["id"] for j in worker.jobs.values()] == [a, b, c, d]
    assert [j["status"] for j in worker.jobs.values()] == ["listo", "en cola", "en cola", "error: algo"]
    # El estado «en cola» también queda guardado
    assert worker._sql("SELECT status FROM jobs WHERE id = ?", (b,)) == [("en cola",)]


def test_reinicio_limpia_tmp(monkeypatch):
    (config.TMP_DIR / "abc.f137.mp4.part").write_bytes(b"a medias")
    reiniciar(monkeypatch)
    assert list(config.TMP_DIR.iterdir()) == []


def test_historial_visible_por_la_api_tras_reiniciar(client, auth, monkeypatch):
    job_id = worker.enqueue("https://example.com/a", "X")
    worker._set_status(worker.jobs[job_id], "listo")
    reiniciar(monkeypatch)
    assert client.get("/api/jobs", headers=auth).json() == [
        {"id": job_id, "url": "https://example.com/a", "category": "X", "status": "listo"}]


def test_proceso_cuenta_intentos_y_guarda_el_estado(monkeypatch):
    monkeypatch.setattr(worker, "_download", lambda job: (_ for _ in ()).throw(RuntimeError("caído")))
    job_id = worker.enqueue("https://example.com/a", "X")
    worker._process(worker._queue.get_nowait())
    assert worker._sql("SELECT status, attempts FROM jobs WHERE id = ?", (job_id,)) == [
        ("error: caído", 1)]


def test_trabajo_interrumpido_demasiadas_veces_se_descarta(monkeypatch):
    job_id = worker.enqueue("https://example.com/a", "X")
    worker._sql("UPDATE jobs SET status = 'descargando', attempts = ? WHERE id = ?",
                (worker.MAX_ATTEMPTS, job_id))
    reiniciar(monkeypatch)
    assert en_cola(worker._queue) == []
    assert worker.jobs[job_id]["status"].startswith("error: interrumpido")


@pytest.mark.parametrize("limite", [0, 3])
def test_historial_acotado(monkeypatch, limite):
    monkeypatch.setattr(worker, "JOB_HISTORY", limite)
    terminados = []
    for n in range(6):
        job_id = worker.enqueue(f"https://example.com/{n}", "X")
        worker._set_status(worker.jobs[job_id], "listo" if n % 2 else "error: x")
        terminados.append(job_id)
    pendiente = worker.enqueue("https://example.com/p", "X")

    worker._prune()

    conservados = terminados[len(terminados) - limite:] if limite else []
    assert [j["id"] for j in worker.jobs.values()] == conservados + [pendiente]
    assert {r[0] for r in worker._sql("SELECT id FROM jobs")} == set(conservados + [pendiente])


def test_prune_tras_cada_trabajo(monkeypatch):
    monkeypatch.setattr(worker, "JOB_HISTORY", 1)
    monkeypatch.setattr(worker, "_download", lambda job: (_ for _ in ()).throw(RuntimeError("x")))
    for n in range(3):
        worker.enqueue(f"https://example.com/{n}", "X")
        worker._process(worker._queue.get_nowait())
    assert len(worker.jobs) == 1
    assert worker._sql("SELECT COUNT(*) FROM jobs") == [(1,)]
