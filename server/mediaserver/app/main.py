import hmac
import json
import logging
from contextlib import asynccontextmanager
from datetime import datetime
from pathlib import Path
from typing import Literal

from fastapi import Depends, FastAPI, Header, HTTPException
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, Field

from . import catalog, worker
from .config import API_TOKEN, DEVICE_FILE, MEDIA_DIR, THUMBS_DIR

log = logging.getLogger("mediaserver")

# Ruta absoluta: el panel carga aunque uvicorn se arranque desde otro directorio
PANEL = Path(__file__).resolve().parent.parent / "panel" / "index.html"


@asynccontextmanager
async def lifespan(_app: FastAPI):
    if not API_TOKEN:
        log.warning("API_TOKEN está vacío: la API queda ABIERTA a cualquiera en la red. "
                    "Defínelo en server/.env.")
    worker.start()
    yield


app = FastAPI(title="multimedia_car", lifespan=lifespan)


def check_token(x_token: str = Header(default="")) -> None:
    # compare_digest: tiempo constante, no revela cuántos caracteres coinciden.
    # Se comparan bytes para admitir cualquier carácter en la cabecera.
    if API_TOKEN and not hmac.compare_digest(x_token.encode(), API_TOKEN.encode()):
        raise HTTPException(status_code=401, detail="Token no válido")


class NewRequest(BaseModel):
    url: str
    category: str = "General"


class DeviceReport(BaseModel):
    """Informe que la tablet envía al sincronizar (T-052; lo usa la app en T-068).
    El contrato está fijado en PLAN.md: no cambiarlo sin actualizar ambas tareas."""
    free_bytes: int = Field(ge=0)
    total_bytes: int = Field(ge=0)
    items: list[str]
    last_sync: datetime  # ISO-8601
    result: Literal["completa", "parcial", "error", "sin_wifi_casa"]
    app_version: str


@app.get("/api/catalog", dependencies=[Depends(check_token)])
def get_catalog() -> dict:
    return catalog.load()


@app.post("/api/requests", dependencies=[Depends(check_token)])
def new_request(req: NewRequest) -> dict:
    """Devuelve {"job": id, "duplicate": None} si encola, o el trabajo/elemento
    existente con "duplicate": "cola" | "catalogo" si el vídeo ya estaba."""
    return worker.request(req.url, req.category)


@app.get("/api/jobs", dependencies=[Depends(check_token)])
def list_jobs() -> list[dict]:
    return list(worker.jobs.values())


@app.post("/api/device", dependencies=[Depends(check_token)])
def post_device(report: DeviceReport) -> dict:
    """Guarda el último informe de la tablet (sustituye al anterior)."""
    data = report.model_dump(mode="json")
    tmp = DEVICE_FILE.with_suffix(".tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    tmp.replace(DEVICE_FILE)
    return {"ok": True}


@app.get("/api/device", dependencies=[Depends(check_token)])
def get_device() -> dict | None:
    """Último informe de la tablet, o null si aún no ha enviado ninguno."""
    if not DEVICE_FILE.exists():
        return None
    return json.loads(DEVICE_FILE.read_text(encoding="utf-8"))


@app.delete("/api/items/{item_id}", dependencies=[Depends(check_token)])
def delete_item(item_id: str) -> dict:
    if not catalog.remove_item(item_id):
        raise HTTPException(status_code=404, detail="No existe")
    for d, ext in ((MEDIA_DIR, "mp4"), (THUMBS_DIR, "jpg")):
        (d / f"{item_id}.{ext}").unlink(missing_ok=True)
    return {"ok": True}


app.mount("/media", StaticFiles(directory=MEDIA_DIR), name="media")
app.mount("/thumbs", StaticFiles(directory=THUMBS_DIR), name="thumbs")


@app.get("/")
def panel() -> FileResponse:
    return FileResponse(PANEL)
