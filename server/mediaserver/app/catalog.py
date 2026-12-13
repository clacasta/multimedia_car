"""Catálogo JSON que la tablet descarga para saber qué vídeos sincronizar."""
import json
import threading
import time

from .config import CATALOG_FILE

_lock = threading.Lock()


def load() -> dict:
    if CATALOG_FILE.exists():
        return json.loads(CATALOG_FILE.read_text(encoding="utf-8"))
    return {"version": 0, "items": []}


def save(catalog: dict) -> None:
    # La tablet compara versiones para saber si hay cambios: debe crecer siempre,
    # aunque haya dos guardados en el mismo segundo o el reloj vaya hacia atrás.
    catalog["version"] = max(int(catalog.get("version", 0)) + 1, int(time.time()))
    tmp = CATALOG_FILE.with_suffix(".tmp")
    tmp.write_text(json.dumps(catalog, ensure_ascii=False, indent=2), encoding="utf-8")
    tmp.replace(CATALOG_FILE)


def add_item(item: dict) -> None:
    with _lock:
        catalog = load()
        catalog["items"] = [i for i in catalog["items"] if i["id"] != item["id"]]
        catalog["items"].append(item)
        save(catalog)


def remove_item(item_id: str) -> bool:
    with _lock:
        catalog = load()
        before = len(catalog["items"])
        catalog["items"] = [i for i in catalog["items"] if i["id"] != item_id]
        if len(catalog["items"]) == before:
            return False
        save(catalog)
        return True
