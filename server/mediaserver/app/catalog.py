"""Catálogo JSON que la tablet descarga para saber qué vídeos sincronizar.

Contrato de perfiles (T-051; lo usa la app en T-069, no cambiarlo sin actualizar ambas):
- Nivel superior: "profiles": [{"id": str, "name": str, "photo": "/profiles/<id>.jpg" | null}]
- Cada elemento: "profiles": [ids]. Lista vacía o campo ausente = visible para todos.
"""
import json
import threading
import time
import uuid

from .config import CATALOG_FILE

_lock = threading.Lock()


class UnknownProfiles(ValueError):
    """Se han pedido perfiles que no existen."""

    def __init__(self, ids: list[str]):
        super().__init__(f"perfiles inexistentes: {', '.join(ids)}")
        self.ids = ids


def load() -> dict:
    if CATALOG_FILE.exists():
        catalog = json.loads(CATALOG_FILE.read_text(encoding="utf-8"))
    else:
        catalog = {"version": 0, "items": []}
    # Catálogos anteriores a T-051 no tienen perfiles
    catalog.setdefault("profiles", [])
    return catalog


def save(catalog: dict) -> None:
    # La tablet compara versiones para saber si hay cambios: debe crecer siempre,
    # aunque haya dos guardados en el mismo segundo o el reloj vaya hacia atrás.
    catalog["version"] = max(int(catalog.get("version", 0)) + 1, int(time.time()))
    tmp = CATALOG_FILE.with_suffix(".tmp")
    tmp.write_text(json.dumps(catalog, ensure_ascii=False, indent=2), encoding="utf-8")
    tmp.replace(CATALOG_FILE)


def _known(catalog: dict) -> set[str]:
    return {p["id"] for p in catalog["profiles"]}


def check_profiles(ids: list[str], catalog: dict | None = None) -> list[str]:
    """Devuelve `ids` sin repetir (en orden); UnknownProfiles si alguno no existe."""
    known = _known(catalog or load())
    unknown = [i for i in ids if i not in known]
    if unknown:
        raise UnknownProfiles(unknown)
    return list(dict.fromkeys(ids))


def add_item(item: dict) -> None:
    with _lock:
        catalog = load()
        if "profiles" in item:
            # Un perfil borrado mientras el vídeo se descargaba no debe quedar huérfano
            known = _known(catalog)
            item["profiles"] = [p for p in dict.fromkeys(item["profiles"]) if p in known]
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


# --- Perfiles (T-051) -------------------------------------------------------

def list_profiles() -> list[dict]:
    return load()["profiles"]


def add_profile(name: str) -> dict:
    with _lock:
        catalog = load()
        profile = {"id": uuid.uuid4().hex[:8], "name": name, "photo": None}
        catalog["profiles"].append(profile)
        save(catalog)
        return profile


def _update_profile(profile_id: str, **changes) -> dict | None:
    with _lock:
        catalog = load()
        for profile in catalog["profiles"]:
            if profile["id"] == profile_id:
                profile.update(changes)
                save(catalog)
                return profile
        return None


def rename_profile(profile_id: str, name: str) -> dict | None:
    return _update_profile(profile_id, name=name)


def set_photo(profile_id: str, photo: str | None) -> dict | None:
    return _update_profile(profile_id, photo=photo)


def delete_profile(profile_id: str) -> bool:
    """Borra el perfil y lo quita de todos los elementos (sin ids huérfanos)."""
    with _lock:
        catalog = load()
        before = len(catalog["profiles"])
        catalog["profiles"] = [p for p in catalog["profiles"] if p["id"] != profile_id]
        if len(catalog["profiles"]) == before:
            return False
        for item in catalog["items"]:
            if profile_id in item.get("profiles", []):
                item["profiles"] = [p for p in item["profiles"] if p != profile_id]
        save(catalog)
        return True


def set_item_profiles(item_id: str, ids: list[str]) -> dict | None:
    """Asigna perfiles a un elemento ([] = visible para todos). None si no existe;
    UnknownProfiles si algún perfil no existe."""
    with _lock:
        catalog = load()
        ids = check_profiles(ids, catalog)
        for item in catalog["items"]:
            if item["id"] == item_id:
                item["profiles"] = ids
                save(catalog)
                return item
        return None
