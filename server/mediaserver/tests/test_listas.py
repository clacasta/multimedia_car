"""T-019: una lista o un canal se expande en un trabajo por vídeo (yt-dlp simulado)."""
import pytest

from app import catalog, worker


def video(vid):
    """Entrada de lista tal como la da yt-dlp sin procesar (redirección a un vídeo)."""
    return {"_type": "url", "ie_key": "Youtube", "id": vid,
            "url": f"https://www.youtube.com/watch?v={vid}", "title": f"Vídeo {vid}"}


def lista(*entradas, titulo="Mi lista"):
    # Las entradas llegan como generador perezoso, igual que en yt-dlp
    return {"_type": "playlist", "id": "PL1", "title": titulo, "extractor_key": "YoutubeTab",
            "entries": (e for e in entradas)}


@pytest.fixture
def yt(monkeypatch):
    """URL → resultado de inspect(); lo que no esté en el diccionario da None."""
    respuestas = {}
    monkeypatch.setattr(worker, "inspect", lambda url: respuestas.get(url))
    return respuestas


def pedir(client, auth, url, categoria="Dibujos"):
    r = client.post("/api/requests", json={"url": url, "category": categoria}, headers=auth)
    assert r.status_code == 200
    return r.json()


def test_lista_crea_un_trabajo_por_video(client, auth, yt):
    yt["https://www.youtube.com/playlist?list=PL1"] = lista(video("a"), video("b"), video("c"))
    r = pedir(client, auth, "https://www.youtube.com/playlist?list=PL1")
    assert r["playlist"] == "Mi lista" and r["duplicates"] == 0 and r["truncated"] is False
    assert len(r["jobs"]) == 3
    trabajos = [worker.jobs[j] for j in r["jobs"]]
    assert [t["url"] for t in trabajos] == [f"https://www.youtube.com/watch?v={v}" for v in "abc"]
    assert {t["category"] for t in trabajos} == {"Dibujos"}
    assert worker._queue.qsize() == 3
    assert [s for (s,) in worker._sql("SELECT source FROM jobs ORDER BY created, rowid")] == [
        "Youtube:a", "Youtube:b", "Youtube:c"]


def test_lista_larga_se_recorta(client, auth, yt, monkeypatch):
    monkeypatch.setattr(worker, "MAX_PLAYLIST_ITEMS", 2)
    yt["https://www.youtube.com/playlist?list=PL1"] = lista(*(video(v) for v in "abcde"))
    r = pedir(client, auth, "https://www.youtube.com/playlist?list=PL1")
    assert r["truncated"] is True and r["limit"] == 2 and len(r["jobs"]) == 2
    assert [worker.jobs[j]["url"][-1] for j in r["jobs"]] == ["a", "b"]


def test_lista_justo_en_el_limite_no_se_recorta(client, auth, yt, monkeypatch):
    monkeypatch.setattr(worker, "MAX_PLAYLIST_ITEMS", 3)
    yt["https://www.youtube.com/playlist?list=PL1"] = lista(*(video(v) for v in "abc"))
    r = pedir(client, auth, "https://www.youtube.com/playlist?list=PL1")
    assert r["truncated"] is False and len(r["jobs"]) == 3


def test_lista_no_duplica(client, auth, yt, item):
    """Con T-064: lo que ya está en el catálogo, en la cola o repetido en la lista no se encola."""
    catalog.add_item({**item, "source": "Youtube:a"})
    yt["https://www.youtube.com/watch?v=b"] = {"extractor_key": "Youtube", "id": "b"}
    assert pedir(client, auth, "https://www.youtube.com/watch?v=b")["duplicate"] is None
    yt["https://www.youtube.com/playlist?list=PL1"] = lista(video("a"), video("b"), video("c"), video("c"))
    r = pedir(client, auth, "https://www.youtube.com/playlist?list=PL1")
    assert r["duplicates"] == 3 and len(r["jobs"]) == 1
    assert worker.jobs[r["jobs"][0]]["url"].endswith("=c")


def test_canal_con_pestanas(client, auth, yt):
    """Un canal son listas anidadas (Videos, Shorts…) o enlaces a ellas."""
    yt["https://www.youtube.com/@canal/shorts"] = lista(video("s1"), titulo="Canal - Shorts")
    canal = lista(
        {**lista(video("v1"), video("v2"), titulo="Canal - Videos"), "ie_key": None},
        {"_type": "url", "ie_key": "YoutubeTab", "url": "https://www.youtube.com/@canal/shorts"},
        titulo="Canal",
    )
    yt["https://www.youtube.com/@canal"] = canal
    r = pedir(client, auth, "https://www.youtube.com/@canal")
    assert r["playlist"] == "Canal"
    assert [worker.jobs[j]["url"].split("=")[1] for j in r["jobs"]] == ["v1", "v2", "s1"]


def test_video_con_list_solo_descarga_ese_video(client, auth, yt):
    """watch?v=…&list=… con noplaylist es una redirección al vídeo, no una lista."""
    yt["https://www.youtube.com/watch?v=a&list=PL1"] = {
        "_type": "url", "ie_key": "Youtube", "id": "a", "extractor_key": "YoutubeTab",
        "url": "https://www.youtube.com/watch?v=a"}
    r = pedir(client, auth, "https://www.youtube.com/watch?v=a&list=PL1")
    assert r["duplicate"] is None and "playlist" not in r
    assert len(worker.jobs) == 1


def test_video_privado_de_la_lista_falla_solo(client, auth, yt, monkeypatch):
    """Un vídeo privado o borrado acaba en error sin afectar a los demás."""
    yt["https://www.youtube.com/playlist?list=PL1"] = lista(video("a"), video("privado"), video("c"))
    r = pedir(client, auth, "https://www.youtube.com/playlist?list=PL1")

    def descarga(job):
        if "privado" in job["url"]:
            raise RuntimeError("ERROR: [youtube] privado: Private video")
        raise RuntimeError("descarga simulada")  # basta con que el resto no se vea afectado

    monkeypatch.setattr(worker, "_download", descarga)
    for _ in r["jobs"]:
        worker._process(worker._queue.get_nowait())
    estados = [worker.jobs[j]["status"] for j in r["jobs"]]
    assert estados[1] == "error: ERROR: [youtube] privado: Private video"
    assert estados[0] == estados[2] == "error: descarga simulada"


def test_entradas_vacias_o_sin_url_se_ignoran(client, auth, yt):
    yt["https://www.youtube.com/playlist?list=PL1"] = lista(None, {"_type": "url", "id": "x"}, video("a"))
    r = pedir(client, auth, "https://www.youtube.com/playlist?list=PL1")
    assert len(r["jobs"]) == 1
