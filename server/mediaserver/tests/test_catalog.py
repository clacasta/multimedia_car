from app import catalog, config


def test_catalogo_vacio_si_no_existe():
    assert catalog.load() == {"version": 0, "items": [], "profiles": []}


def test_add_item_guarda_y_sube_version(item):
    catalog.add_item(item)
    data = catalog.load()
    assert data["items"] == [item]
    assert data["version"] > 0
    assert config.CATALOG_FILE.exists()


def test_add_item_con_mismo_id_reemplaza(item):
    catalog.add_item(item)
    catalog.add_item({**item, "title": "Otro título"})
    items = catalog.load()["items"]
    assert len(items) == 1
    assert items[0]["title"] == "Otro título"


def test_remove_item(item):
    catalog.add_item(item)
    catalog.add_item({**item, "id": "otro"})
    assert catalog.remove_item("abc123") is True
    assert [i["id"] for i in catalog.load()["items"]] == ["otro"]


def test_remove_item_inexistente_no_toca_el_catalogo(item, monkeypatch):
    catalog.add_item(item)
    version = catalog.load()["version"]
    monkeypatch.setattr(catalog.time, "time", lambda: version + 100)
    assert catalog.remove_item("no-existe") is False
    assert catalog.load()["version"] == version


def test_version_cambia_en_cada_guardado(item, monkeypatch):
    monkeypatch.setattr(catalog.time, "time", lambda: 1_000)
    catalog.add_item(item)
    assert catalog.load()["version"] == 1_000
    monkeypatch.setattr(catalog.time, "time", lambda: 2_000)
    catalog.remove_item(item["id"])
    assert catalog.load()["version"] == 2_000


def test_no_quedan_temporales(item):
    catalog.add_item(item)
    assert not config.CATALOG_FILE.with_suffix(".tmp").exists()


def test_version_crece_aunque_sea_el_mismo_segundo(item, monkeypatch):
    """T-056: dos cambios en el mismo segundo dan versiones distintas y crecientes."""
    monkeypatch.setattr(catalog.time, "time", lambda: 5_000)
    catalog.add_item(item)
    primera = catalog.load()["version"]
    catalog.add_item({**item, "id": "otro"})
    segunda = catalog.load()["version"]
    catalog.remove_item("otro")
    tercera = catalog.load()["version"]
    assert primera == 5_000
    assert primera < segunda < tercera


def test_version_crece_aunque_el_reloj_retroceda(item, monkeypatch):
    monkeypatch.setattr(catalog.time, "time", lambda: 9_000)
    catalog.add_item(item)
    monkeypatch.setattr(catalog.time, "time", lambda: 1_000)  # p. ej. reloj sin sincronizar
    catalog.remove_item(item["id"])
    assert catalog.load()["version"] == 9_001
