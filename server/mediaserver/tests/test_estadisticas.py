"""T-053: estadísticas de uso (POST/GET /api/stats). Zona: Europe/Madrid (conftest)."""
import sqlite3
from contextlib import closing

from app import catalog, config, stats


def sesion(id, item="abc123", inicio="2026-12-09T10:00:00+01:00", segundos=600, perfil=None):
    return {"id": id, "item_id": item, "profile_id": perfil, "started_at": inicio,
            "seconds": segundos}


def enviar(client, auth, *sesiones):
    r = client.post("/api/stats", json={"sessions": list(sesiones)}, headers=auth)
    assert r.status_code == 200, r.text
    return r.json()


def semana(client, auth, week=None):
    r = client.get("/api/stats", params={"week": week} if week else {}, headers=auth)
    assert r.status_code == 200, r.text
    return r.json()


def filas():
    with closing(sqlite3.connect(config.STATS_DB)) as conn:
        return conn.execute("SELECT COUNT(*) FROM sessions").fetchone()[0]


def test_token_obligatorio(client):
    assert client.post("/api/stats", json={"sessions": []}).status_code == 401
    assert client.get("/api/stats").status_code == 401


def test_lote_vacio(client, auth):
    assert enviar(client, auth) == {"accepted": []}


def test_reenviar_el_mismo_lote_no_duplica(client, auth):
    lote = [sesion("s1"), sesion("s2", segundos=300)]
    assert enviar(client, auth, *lote) == {"accepted": ["s1", "s2"]}
    # La tablet no recibió la respuesta y reenvía todo, con una sesión nueva
    assert enviar(client, auth, *lote, sesion("s3")) == {"accepted": ["s1", "s2", "s3"]}
    assert filas() == 3
    assert semana(client, auth, "2026-W50")["minutes"] == 25.0


def test_id_repetido_dentro_del_lote(client, auth):
    assert enviar(client, auth, sesion("s1"), sesion("s1")) == {"accepted": ["s1"]}
    assert filas() == 1


def test_una_sesion_repetida_conserva_los_datos_originales(client, auth):
    enviar(client, auth, sesion("s1", segundos=600))
    enviar(client, auth, sesion("s1", segundos=60))
    assert semana(client, auth, "2026-W50")["minutes"] == 10.0


def test_cuerpo_no_valido_da_422(client, auth):
    for malo in (
        {"sessions": [sesion("s1", segundos=-1)]},
        {"sessions": [sesion("s1", inicio="ayer")]},
        {"sessions": [{"id": "s1"}]},
        {"sessions": [sesion("")]},
        {},
    ):
        assert client.post("/api/stats", json=malo, headers=auth).status_code == 422, malo
    assert not config.STATS_DB.exists() or filas() == 0


def test_resumen_por_dia_video_y_perfil(client, auth):
    lucia = catalog.add_profile("Lucía")
    catalog.add_item({"id": "abc123", "title": "Vídeo de prueba", "profiles": []})
    enviar(client, auth,
           sesion("s1", inicio="2026-12-07T09:00:00+01:00", segundos=1200, perfil=lucia["id"]),
           sesion("s2", inicio="2026-12-09T18:00:00+01:00", segundos=600, perfil=lucia["id"]),
           sesion("s3", item="borrado", inicio="2026-12-09T19:00:00+01:00", segundos=1800),
           sesion("s4", inicio="2026-12-13T12:00:00+01:00", segundos=90, perfil="fantasma"),
           sesion("s5", inicio="2026-12-14T12:00:00+01:00", segundos=600))  # semana siguiente
    r = semana(client, auth, "2026-W50")
    assert r["week"] == "2026-W50" and r["start"] == "2026-12-07" and r["end"] == "2026-12-13"
    assert r["prev"] == "2026-W49" and r["next"] == "2026-W51"
    assert r["timezone"] == "Europe/Madrid"
    assert r["minutes"] == 61.5
    assert r["days"] == [
        {"date": "2026-12-07", "minutes": 20.0}, {"date": "2026-12-08", "minutes": 0.0},
        {"date": "2026-12-09", "minutes": 40.0}, {"date": "2026-12-10", "minutes": 0.0},
        {"date": "2026-12-11", "minutes": 0.0}, {"date": "2026-12-12", "minutes": 0.0},
        {"date": "2026-12-13", "minutes": 1.5}]
    # Ordenados de más a menos; el vídeo borrado del catálogo sale con su id y title null
    assert r["items"] == [{"id": "abc123", "title": "Vídeo de prueba", "minutes": 31.5},
                          {"id": "borrado", "title": None, "minutes": 30.0}]
    # Sin perfil → id null; perfil inexistente → name null, sin fallar
    assert r["profiles"] == [{"id": lucia["id"], "name": "Lucía", "minutes": 30.0},
                             {"id": None, "name": None, "minutes": 30.0},
                             {"id": "fantasma", "name": None, "minutes": 1.5}]


def test_semana_vacia(client, auth):
    r = semana(client, auth, "2026-W01")
    assert r["minutes"] == 0 and r["items"] == [] and r["profiles"] == []
    assert len(r["days"]) == 7 and r["start"] == "2025-12-29"  # la semana 1 empieza en 2025


def test_sesion_que_cruza_medianoche_y_cambio_de_semana(client, auth):
    # Domingo 13-12 a las 23:50 (semana 50), 20 minutos: 10 en cada semana
    enviar(client, auth, sesion("s1", inicio="2026-12-13T23:50:00+01:00", segundos=1200))
    w50, w51 = semana(client, auth, "2026-W50"), semana(client, auth, "2026-W51")
    assert w50["minutes"] == 10.0 and w50["days"][6]["minutes"] == 10.0
    assert w51["minutes"] == 10.0 and w51["days"][0] == {"date": "2026-12-14", "minutes": 10.0}
    assert w50["items"][0]["minutes"] == 10.0 and w51["items"][0]["minutes"] == 10.0


def test_el_dia_se_decide_en_la_zona_del_contenedor(client, auth, monkeypatch):
    # 23:30 UTC del domingo = 00:30 del lunes en Madrid
    enviar(client, auth, sesion("s1", inicio="2026-12-13T23:30:00Z", segundos=600))
    assert semana(client, auth, "2026-W51")["days"][0]["minutes"] == 10.0
    assert semana(client, auth, "2026-W50")["minutes"] == 0
    monkeypatch.setattr(stats, "TIMEZONE", "UTC")
    assert semana(client, auth, "2026-W50")["days"][6]["minutes"] == 10.0
    assert semana(client, auth, "2026-W51")["minutes"] == 0


def test_fecha_sin_zona_se_entiende_en_la_del_contenedor(client, auth):
    enviar(client, auth, sesion("s1", inicio="2026-12-14T00:10:00", segundos=600))
    assert semana(client, auth, "2026-W51")["days"][0]["minutes"] == 10.0


def test_cambio_de_hora(client, auth):
    # 25-10-2026: en Madrid el domingo dura 25 horas (fin del horario de verano)
    enviar(client, auth, sesion("s1", inicio="2026-10-25T00:00:00+02:00", segundos=25 * 3600))
    r = semana(client, auth, "2026-W43")
    assert r["days"][6] == {"date": "2026-10-25", "minutes": 1500.0}
    assert semana(client, auth, "2026-W44")["minutes"] == 0


def test_semana_por_defecto_es_la_actual(client, auth):
    assert semana(client, auth)["week"] == stats.current_week()


def test_semana_no_valida_da_422(client, auth):
    for malo in ("2026-50", "2026-W5", "semana", "2026-W00", "2025-W53", "2026-W54"):
        r = client.get("/api/stats", params={"week": malo}, headers=auth)
        assert r.status_code == 422, malo
    assert semana(client, auth, "2026-W53")["start"] == "2026-12-28"  # 2026 sí tiene 53


def test_sesion_de_cero_segundos_no_aparece(client, auth):
    enviar(client, auth, sesion("s1", segundos=0))
    r = semana(client, auth, "2026-W50")
    assert r["minutes"] == 0 and r["items"] == []
