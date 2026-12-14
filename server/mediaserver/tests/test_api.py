import pytest

from app import catalog, config, main, worker

RUTAS_PROTEGIDAS = [
    ("get", "/api/catalog", None),
    ("get", "/api/jobs", None),
    ("post", "/api/requests", {"url": "https://example.com/v"}),
    ("delete", "/api/items/abc123", None),
]


@pytest.mark.parametrize("metodo,ruta,cuerpo", RUTAS_PROTEGIDAS)
@pytest.mark.parametrize("cabeceras", [{}, {"X-Token": "incorrecto"}])
def test_rutas_api_piden_token(client, metodo, ruta, cuerpo, cabeceras):
    r = client.request(metodo, ruta, json=cuerpo, headers=cabeceras)
    assert r.status_code == 401


def test_token_vacio_desactiva_la_autenticacion(client, monkeypatch):
    monkeypatch.setattr(main, "API_TOKEN", "")
    assert client.get("/api/catalog").status_code == 200


def test_get_catalog(client, auth, item):
    assert client.get("/api/catalog", headers=auth).json() == {"version": 0, "items": [], "profiles": []}
    catalog.add_item(item)
    assert client.get("/api/catalog", headers=auth).json()["items"] == [item]


def test_post_request_encola_trabajo(client, auth):
    r = client.post("/api/requests", json={"url": "https://example.com/v", "category": "Dibujos"},
                    headers=auth)
    assert r.status_code == 200
    job_id = r.json()["job"]
    assert worker._queue.get_nowait() == job_id
    jobs = client.get("/api/jobs", headers=auth).json()
    assert jobs == [{"id": job_id, "url": "https://example.com/v", "category": "Dibujos",
                     "status": "en cola"}]


def test_post_request_categoria_por_defecto(client, auth):
    job_id = client.post("/api/requests", json={"url": "https://example.com/v"}, headers=auth).json()["job"]
    assert worker.jobs[job_id]["category"] == "General"


def test_post_request_sin_url_es_422(client, auth):
    assert client.post("/api/requests", json={}, headers=auth).status_code == 422


def test_delete_item_borra_catalogo_y_archivos(client, auth, item):
    catalog.add_item(item)
    video = config.MEDIA_DIR / "abc123.mp4"
    thumb = config.THUMBS_DIR / "abc123.jpg"
    video.write_bytes(b"mp4!")
    thumb.write_bytes(b"jpg!")
    r = client.delete("/api/items/abc123", headers=auth)
    assert r.status_code == 200 and r.json() == {"ok": True}
    assert catalog.load()["items"] == []
    assert not video.exists() and not thumb.exists()


def test_delete_item_inexistente_es_404(client, auth):
    assert client.delete("/api/items/no-existe", headers=auth).status_code == 404


def test_media_y_thumbs_se_sirven(client):
    (config.MEDIA_DIR / "abc123.mp4").write_bytes(b"mp4!")
    (config.THUMBS_DIR / "abc123.jpg").write_bytes(b"jpg!")
    assert client.get("/media/abc123.mp4").content == b"mp4!"
    assert client.get("/thumbs/abc123.jpg").content == b"jpg!"
    assert client.get("/media/no-existe.mp4").status_code == 404


def test_panel(client):
    r = client.get("/")
    assert r.status_code == 200
    assert "text/html" in r.headers["content-type"]


def test_panel_desde_otro_directorio(client, tmp_path, monkeypatch):
    """T-016: la ruta del panel no depende del directorio de trabajo."""
    monkeypatch.chdir(tmp_path)
    r = client.get("/")
    assert r.status_code == 200 and "<html" in r.text.lower()


def test_arranque_llama_al_worker(monkeypatch):
    """T-016: el lifespan arranca el worker una vez al iniciar la app."""
    from fastapi.testclient import TestClient

    from app import main, worker

    llamadas = []
    monkeypatch.setattr(worker, "start", lambda: llamadas.append(1))
    with TestClient(main.app):
        pass
    assert llamadas == [1]


def test_token_correcto_200_e_incorrecto_401(client, auth):
    """T-058."""
    assert client.get("/api/catalog", headers=auth).status_code == 200
    assert client.get("/api/catalog", headers={"X-Token": auth["X-Token"] + "x"}).status_code == 401
    assert client.get("/api/catalog", headers={"X-Token": auth["X-Token"][:-1]}).status_code == 401


def test_token_con_caracteres_raros_no_rompe(client):
    r = client.get("/api/catalog", headers={"X-Token": "ñandú".encode()})
    assert r.status_code == 401


@pytest.mark.parametrize("token,avisa", [("", True), ("secreto", False)])
def test_aviso_si_el_token_esta_vacio(monkeypatch, caplog, token, avisa):
    """T-058: con API_TOKEN vacío se avisa al arrancar."""
    from fastapi.testclient import TestClient

    monkeypatch.setattr(main, "API_TOKEN", token)
    monkeypatch.setattr(worker.log, "propagate", True)
    caplog.set_level("WARNING", logger="mediaserver")
    with TestClient(main.app):
        pass
    assert any("API_TOKEN está vacío" in r.getMessage() for r in caplog.records) is avisa
