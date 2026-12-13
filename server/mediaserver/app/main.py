import hmac
import logging
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import Depends, FastAPI, Header, HTTPException
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

from . import catalog, worker
from .config import API_TOKEN, MEDIA_DIR, THUMBS_DIR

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
