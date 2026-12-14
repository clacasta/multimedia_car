"""T-052: la tablet informa al servidor (POST/GET /api/device)."""
import importlib
import json

import pytest

from app import config, main

INFORME = {
    "free_bytes": 3_000_000_000,
    "total_bytes": 32_000_000_000,
    "items": ["abc123", "def456"],
    "last_sync": "2026-12-14T18:30:00+01:00",
    "result": "parcial",
    "app_version": "0.1.0",
}


def test_sin_informe_devuelve_null(client, auth):
    r = client.get("/api/device", headers=auth)
    assert r.status_code == 200 and r.json() is None


def test_informe_valido_se_guarda_y_se_devuelve(client, auth):
    r = client.post("/api/device", json=INFORME, headers=auth)
    assert r.status_code == 200 and r.json() == {"ok": True}
    assert client.get("/api/device", headers=auth).json() == INFORME
    assert json.loads(config.DEVICE_FILE.read_text(encoding="utf-8")) == INFORME
    assert not config.DEVICE_FILE.with_suffix(".tmp").exists()


def test_el_nuevo_informe_sustituye_al_anterior(client, auth):
    client.post("/api/device", json=INFORME, headers=auth)
    nuevo = {**INFORME, "items": [], "result": "completa"}
    client.post("/api/device", json=nuevo, headers=auth)
    assert client.get("/api/device", headers=auth).json() == nuevo


def test_persiste_tras_reiniciar(auth):
    """Un servidor nuevo (módulo recargado, otro TestClient) sigue viendo el informe."""
    from fastapi.testclient import TestClient

    with TestClient(main.app) as c:
        assert c.post("/api/device", json=INFORME, headers=auth).status_code == 200
    recargado = importlib.reload(main)
    try:
        with TestClient(recargado.app) as c:
            assert c.get("/api/device", headers=auth).json() == INFORME
    finally:
        importlib.reload(main)


@pytest.mark.parametrize("ruta", ["/api/device"])
@pytest.mark.parametrize("cabeceras", [{}, {"X-Token": "incorrecto"}])
def test_sin_token_401(client, ruta, cabeceras):
    assert client.get(ruta, headers=cabeceras).status_code == 401
    assert client.post(ruta, json=INFORME, headers=cabeceras).status_code == 401
    assert not config.DEVICE_FILE.exists()


@pytest.mark.parametrize("cambio", [
    {"result": "otra_cosa"},
    {"free_bytes": -1},
    {"free_bytes": "mucho"},
    {"total_bytes": None},
    {"items": "abc123"},
    {"last_sync": "ayer"},
    {"app_version": None},
])
def test_informe_invalido_422(client, auth, cambio):
    r = client.post("/api/device", json={**INFORME, **cambio}, headers=auth)
    assert r.status_code == 422
    assert not config.DEVICE_FILE.exists()


@pytest.mark.parametrize("falta", sorted(INFORME))
def test_falta_un_campo_422(client, auth, falta):
    cuerpo = {k: v for k, v in INFORME.items() if k != falta}
    assert client.post("/api/device", json=cuerpo, headers=auth).status_code == 422


@pytest.mark.parametrize("resultado", ["completa", "parcial", "error", "sin_wifi_casa"])
def test_resultados_admitidos(client, auth, resultado):
    r = client.post("/api/device", json={**INFORME, "result": resultado}, headers=auth)
    assert r.status_code == 200


def test_fecha_utc_con_z(client, auth):
    """Android puede mandar la hora en UTC con «Z»."""
    cuerpo = {**INFORME, "last_sync": "2026-12-14T17:30:00Z"}
    assert client.post("/api/device", json=cuerpo, headers=auth).status_code == 200
    assert client.get("/api/device", headers=auth).json()["last_sync"] == "2026-12-14T17:30:00Z"
