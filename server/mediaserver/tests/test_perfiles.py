"""T-051: perfiles por niño (parte servidor y panel)."""
import json
import subprocess

import pytest

from app import catalog, config, main, worker


@pytest.fixture
def foto_falsa(monkeypatch):
    """Simula ffmpeg al recortar la foto: copia la entrada como «JPG»; b"roto" falla."""
    def square(src, dst):
        data = open(src, "rb").read()
        if data == b"roto":
            raise worker.FFmpegError("ffmpeg (foto) falló: Invalid data found when processing input")
        open(dst, "wb").write(b"JPG:" + data)

    monkeypatch.setattr(main, "_square_jpeg", square)


def crear(client, auth, nombre):
    r = client.post("/api/profiles", json={"name": nombre}, headers=auth)
    assert r.status_code == 200
    return r.json()


def version():
    return catalog.load()["version"]


# --- contrato y compatibilidad ---------------------------------------------

def test_catalogo_antiguo_sin_perfiles_se_carga(client, auth, item):
    viejo = {"version": 7, "items": [item]}  # formato anterior a T-051
    config.CATALOG_FILE.write_text(json.dumps(viejo), encoding="utf-8")
    r = client.get("/api/catalog", headers=auth).json()
    assert r["profiles"] == [] and r["items"] == [item]  # sin "profiles" = visible para todos
    # y sigue aceptando cambios
    p = crear(client, auth, "Lucía")
    assert client.put(f"/api/items/{item['id']}/profiles", json={"profiles": [p["id"]]},
                      headers=auth).status_code == 200


def test_contrato_de_perfil(client, auth):
    p = crear(client, auth, "  Lucía ")
    assert set(p) == {"id", "name", "photo"}
    assert p["name"] == "Lucía" and p["photo"] is None and isinstance(p["id"], str)
    assert client.get("/api/catalog", headers=auth).json()["profiles"] == [p]
    assert client.get("/api/profiles", headers=auth).json() == [p]


# --- CRUD -------------------------------------------------------------------

def test_crear_renombrar_borrar_suben_la_version(client, auth):
    v0 = version()
    p = crear(client, auth, "Lucía")
    v1 = version()
    r = client.patch(f"/api/profiles/{p['id']}", json={"name": "Lucía M."}, headers=auth)
    assert r.json()["name"] == "Lucía M."
    v2 = version()
    assert client.delete(f"/api/profiles/{p['id']}", headers=auth).json() == {"ok": True}
    v3 = version()
    assert v0 < v1 < v2 < v3
    assert catalog.list_profiles() == []


@pytest.mark.parametrize("nombre", ["", "   ", "x" * 41])
def test_nombre_invalido_422(client, auth, nombre):
    assert client.post("/api/profiles", json={"name": nombre}, headers=auth).status_code == 422


def test_perfil_inexistente_404(client, auth, foto_falsa):
    assert client.patch("/api/profiles/nada", json={"name": "x"}, headers=auth).status_code == 404
    assert client.delete("/api/profiles/nada", headers=auth).status_code == 404
    assert client.put("/api/profiles/nada/photo", content=b"img", headers=auth).status_code == 404
    assert client.delete("/api/profiles/nada/photo", headers=auth).status_code == 404


@pytest.mark.parametrize("metodo,ruta", [
    ("get", "/api/profiles"), ("post", "/api/profiles"), ("patch", "/api/profiles/x"),
    ("delete", "/api/profiles/x"), ("put", "/api/profiles/x/photo"),
    ("delete", "/api/profiles/x/photo"), ("put", "/api/items/x/profiles"),
])
def test_perfiles_piden_token(client, metodo, ruta):
    assert client.request(metodo, ruta, json={"name": "x", "profiles": []}).status_code == 401


# --- asignación a elementos -------------------------------------------------

def test_asignar_perfiles_a_un_video(client, auth, item):
    catalog.add_item(item)
    a, b = crear(client, auth, "A"), crear(client, auth, "B")
    v = version()
    r = client.put(f"/api/items/{item['id']}/profiles", json={"profiles": [b["id"], a["id"], b["id"]]},
                   headers=auth)
    assert r.status_code == 200 and r.json()["profiles"] == [b["id"], a["id"]]  # sin repetir
    assert version() > v
    r = client.put(f"/api/items/{item['id']}/profiles", json={"profiles": []}, headers=auth)
    assert r.json()["profiles"] == []  # vuelve a ser para todos


def test_asignar_perfil_inexistente_422(client, auth, item):
    catalog.add_item(item)
    r = client.put(f"/api/items/{item['id']}/profiles", json={"profiles": ["nada"]}, headers=auth)
    assert r.status_code == 422 and r.json()["unknown"] == ["nada"]
    assert "profiles" not in catalog.load()["items"][0]


def test_asignar_a_video_inexistente_404(client, auth):
    assert client.put("/api/items/nada/profiles", json={"profiles": []}, headers=auth).status_code == 404


def test_borrar_perfil_no_deja_ids_huerfanos(client, auth, item):
    a, b = crear(client, auth, "A"), crear(client, auth, "B")
    catalog.add_item({**item, "id": "uno", "profiles": [a["id"], b["id"]]})
    catalog.add_item({**item, "id": "dos", "profiles": [a["id"]]})
    catalog.add_item({**item, "id": "tres"})  # sin campo: para todos
    client.delete(f"/api/profiles/{a['id']}", headers=auth)
    items = {i["id"]: i for i in catalog.load()["items"]}
    assert items["uno"]["profiles"] == [b["id"]]
    assert items["dos"]["profiles"] == []
    assert "profiles" not in items["tres"]
    usados = {p for i in items.values() for p in i.get("profiles", [])}
    assert usados <= {p["id"] for p in catalog.list_profiles()}


# --- peticiones con perfiles ------------------------------------------------

def test_peticion_con_perfiles_llega_al_catalogo(client, auth, monkeypatch, tmp_path):
    a = crear(client, auth, "A")
    r = client.post("/api/requests", json={"url": "https://example.com/v", "profiles": [a["id"]]},
                    headers=auth)
    job_id = r.json()["job"]
    # Proceso simulado: descarga, conversión y miniatura sin red ni ffmpeg
    raw = config.TMP_DIR / f"{job_id}.mkv"
    monkeypatch.setattr(worker, "_download", lambda job: (raw.write_bytes(b"x"), ({"title": "T"}, str(raw)))[1])
    monkeypatch.setattr(worker, "_transcode", lambda src, dst: open(dst, "wb").write(b"mp4"))
    monkeypatch.setattr(worker, "_probe_duration", lambda v: 10.0)
    monkeypatch.setattr(worker, "_thumbnail", lambda v, dst, d: dst.write_bytes(b"jpg"))
    worker._process(worker._queue.get_nowait())
    assert catalog.load()["items"][0]["profiles"] == [a["id"]]


def test_peticion_sin_perfiles_es_para_todos(client, auth):
    job_id = client.post("/api/requests", json={"url": "https://example.com/v"}, headers=auth).json()["job"]
    assert worker._job_profiles(job_id) == []


def test_peticion_con_perfil_inexistente_422(client, auth):
    r = client.post("/api/requests", json={"url": "https://example.com/v", "profiles": ["nada"]},
                    headers=auth)
    assert r.status_code == 422 and worker.jobs == {}


def test_lista_con_perfiles(client, auth, monkeypatch):
    """Los vídeos de una lista (T-019) heredan los perfiles pedidos."""
    a = crear(client, auth, "A")
    entradas = [{"_type": "url", "ie_key": "Youtube", "id": v, "url": f"https://y/{v}"} for v in "xy"]
    monkeypatch.setattr(worker, "inspect", lambda url: {"_type": "playlist", "title": "L",
                                                         "entries": iter(entradas)})
    r = client.post("/api/requests", json={"url": "https://y/lista", "profiles": [a["id"]]}, headers=auth)
    assert [worker._job_profiles(j) for j in r.json()["jobs"]] == [[a["id"]], [a["id"]]]


def test_perfil_borrado_durante_la_descarga(client, auth, item):
    """Si el perfil desaparece antes de publicar el vídeo, no queda su id."""
    a = crear(client, auth, "A")
    catalog.delete_profile(a["id"])
    catalog.add_item({**item, "profiles": [a["id"]]})
    assert catalog.load()["items"][0]["profiles"] == []


def test_migracion_jobs_sin_columna_profiles():
    import sqlite3
    from contextlib import closing
    with closing(sqlite3.connect(config.JOBS_DB)) as c, c:
        c.execute("CREATE TABLE jobs (id TEXT PRIMARY KEY, url TEXT NOT NULL, category TEXT NOT NULL,"
                  " status TEXT NOT NULL, created REAL NOT NULL, attempts INTEGER NOT NULL DEFAULT 0,"
                  " source TEXT)")
        c.execute("INSERT INTO jobs VALUES ('viejo', 'u', 'c', 'en cola', 1, 0, NULL)")
    assert worker._job_profiles("viejo") == []


# --- fotos ------------------------------------------------------------------

def test_subir_foto(client, auth, foto_falsa):
    p = crear(client, auth, "A")
    v = version()
    r = client.put(f"/api/profiles/{p['id']}/photo", content=b"imagen", headers=auth)
    assert r.status_code == 200 and r.json()["photo"] == f"/profiles/{p['id']}.jpg"
    assert version() > v
    # servida sin token, como /thumbs (D-1)
    assert client.get(f"/profiles/{p['id']}.jpg").content == b"JPG:imagen"
    assert [f.name for f in config.TMP_DIR.iterdir()] == []


def test_foto_invalida_422(client, auth, foto_falsa):
    p = crear(client, auth, "A")
    r = client.put(f"/api/profiles/{p['id']}/photo", content=b"roto", headers=auth)
    assert r.status_code == 422 and "Invalid data" in r.json()["detail"]
    assert catalog.list_profiles()[0]["photo"] is None
    assert list(config.PROFILES_DIR.iterdir()) == [] and list(config.TMP_DIR.iterdir()) == []


def test_foto_vacia_o_enorme(client, auth, foto_falsa, monkeypatch):
    p = crear(client, auth, "A")
    assert client.put(f"/api/profiles/{p['id']}/photo", content=b"", headers=auth).status_code == 422
    monkeypatch.setattr(main, "MAX_PHOTO_BYTES", 10)
    assert client.put(f"/api/profiles/{p['id']}/photo", content=b"x" * 11, headers=auth).status_code == 413


def test_quitar_foto_y_borrar_perfil_borran_el_archivo(client, auth, foto_falsa):
    p = crear(client, auth, "A")
    client.put(f"/api/profiles/{p['id']}/photo", content=b"imagen", headers=auth)
    r = client.delete(f"/api/profiles/{p['id']}/photo", headers=auth)
    assert r.json()["photo"] is None and not (config.PROFILES_DIR / f"{p['id']}.jpg").exists()
    client.put(f"/api/profiles/{p['id']}/photo", content=b"imagen", headers=auth)
    client.delete(f"/api/profiles/{p['id']}", headers=auth)
    assert list(config.PROFILES_DIR.iterdir()) == []


def test_comando_de_la_foto(monkeypatch, tmp_path):
    """Recorte cuadrado central y tamaño PHOTO_SIZE."""
    llamadas = []
    monkeypatch.setattr(worker.subprocess, "run",
                        lambda cmd, **kw: llamadas.append(cmd) or subprocess.CompletedProcess(cmd, 0, b"", b""))
    main._square_jpeg("in", "out.jpg")
    [cmd] = llamadas
    vf = cmd[cmd.index("-vf") + 1]
    assert vf == f"crop='min(iw,ih)':'min(iw,ih)',scale={main.PHOTO_SIZE}:{main.PHOTO_SIZE}"
    assert cmd[-1] == "out.jpg" and "-frames:v" in cmd
