import hmac
import json
import uuid
import logging
from contextlib import asynccontextmanager
from datetime import datetime
from pathlib import Path
from typing import Literal

from fastapi import Depends, FastAPI, Header, HTTPException, Query, Request
from fastapi.concurrency import run_in_threadpool
from fastapi.responses import FileResponse, JSONResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel, Field

from . import catalog, stats, worker
from .config import API_TOKEN, DEVICE_FILE, MEDIA_DIR, PROFILES_DIR, THUMBS_DIR, TMP_DIR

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


@app.exception_handler(catalog.UnknownProfiles)
def _unknown_profiles(_request, exc: catalog.UnknownProfiles) -> JSONResponse:
    return JSONResponse(status_code=422, content={"detail": str(exc), "unknown": exc.ids})


def check_token(x_token: str = Header(default="")) -> None:
    # compare_digest: tiempo constante, no revela cuántos caracteres coinciden.
    # Se comparan bytes para admitir cualquier carácter en la cabecera.
    if API_TOKEN and not hmac.compare_digest(x_token.encode(), API_TOKEN.encode()):
        raise HTTPException(status_code=401, detail="Token no válido")


class NewRequest(BaseModel):
    url: str
    category: str = "General"
    # T-051: perfiles que verán el vídeo (o los de la lista); vacío = todos
    profiles: list[str] = []


class ProfileIn(BaseModel):
    name: str = Field(min_length=1, max_length=40, pattern=r"\S")


class ItemProfiles(BaseModel):
    profiles: list[str]


# Foto de perfil: se recorta a un cuadrado de PHOTO_SIZE px (la app la pinta pequeña)
PHOTO_SIZE = 256
MAX_PHOTO_BYTES = 10 * 1024 * 1024


class DeviceReport(BaseModel):
    """Informe que la tablet envía al sincronizar (T-052; lo usa la app en T-068).
    El contrato está fijado en PLAN.md: no cambiarlo sin actualizar ambas tareas."""
    free_bytes: int = Field(ge=0)
    total_bytes: int = Field(ge=0)
    items: list[str]
    last_sync: datetime  # ISO-8601
    result: Literal["completa", "parcial", "error", "sin_wifi_casa"]
    app_version: str


class Session(BaseModel):
    """Sesión de visionado (T-053; la envía la app en T-070). Contrato fijado en
    PLAN.md: no cambiarlo sin actualizar ambas tareas."""
    id: str = Field(min_length=1, max_length=64)  # uuid generado en la tablet
    item_id: str
    profile_id: str | None = None  # no se comprueba que exista: el perfil pudo borrarse
    started_at: datetime            # ISO-8601; sin zona se entiende en TZ
    seconds: int = Field(ge=0)


class SessionBatch(BaseModel):
    sessions: list[Session]


@app.get("/api/catalog", dependencies=[Depends(check_token)])
def get_catalog() -> dict:
    return catalog.load()


@app.post("/api/requests", dependencies=[Depends(check_token)])
def new_request(req: NewRequest) -> dict:
    """Devuelve {"job": id, "duplicate": None} si encola, o el trabajo/elemento
    existente con "duplicate": "cola" | "catalogo" si el vídeo ya estaba."""
    return worker.request(req.url, req.category, req.profiles)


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


# --- Estadísticas de uso (T-053) -------------------------------------------

@app.post("/api/stats", dependencies=[Depends(check_token)])
def post_stats(batch: SessionBatch) -> dict:
    """Guarda sesiones de visionado. Idempotente por id: la tablet borra solo las
    que vuelven en `accepted`."""
    return {"accepted": stats.save([s.model_dump() for s in batch.sessions])}


@app.get("/api/stats", dependencies=[Depends(check_token)])
def get_stats(week: str | None = Query(default=None, pattern=r"^\d{4}-W\d{2}$")) -> dict:
    """Resumen de la semana ISO `AAAA-Www` (por defecto la actual)."""
    try:
        return stats.summary(week)
    except ValueError as exc:
        raise HTTPException(status_code=422, detail=str(exc)) from None


# --- Perfiles (T-051) -------------------------------------------------------

def _square_jpeg(src: str, dst: str) -> None:
    """Recorta al cuadrado central y reduce a PHOTO_SIZE px (ffmpeg ya está en la imagen)."""
    side = "'min(iw,ih)'"
    worker._run(["ffmpeg", "-nostdin", "-hide_banner", "-loglevel", "error", "-y", "-i", src,
                 "-vf", f"crop={side}:{side},scale={PHOTO_SIZE}:{PHOTO_SIZE}",
                 "-frames:v", "1", "-q:v", "3", dst], "ffmpeg (foto)")


def _profile_or_404(profile_id: str) -> dict:
    for profile in catalog.list_profiles():
        if profile["id"] == profile_id:
            return profile
    raise HTTPException(status_code=404, detail="No existe ese perfil")


@app.get("/api/profiles", dependencies=[Depends(check_token)])
def list_profiles() -> list[dict]:
    return catalog.list_profiles()


@app.post("/api/profiles", dependencies=[Depends(check_token)])
def create_profile(body: ProfileIn) -> dict:
    return catalog.add_profile(body.name.strip())


@app.patch("/api/profiles/{profile_id}", dependencies=[Depends(check_token)])
def rename_profile(profile_id: str, body: ProfileIn) -> dict:
    profile = catalog.rename_profile(profile_id, body.name.strip())
    if profile is None:
        raise HTTPException(status_code=404, detail="No existe ese perfil")
    return profile


@app.delete("/api/profiles/{profile_id}", dependencies=[Depends(check_token)])
def delete_profile(profile_id: str) -> dict:
    """Borra el perfil, su foto y su id de todos los elementos del catálogo."""
    if not catalog.delete_profile(profile_id):
        raise HTTPException(status_code=404, detail="No existe ese perfil")
    (PROFILES_DIR / f"{profile_id}.jpg").unlink(missing_ok=True)
    return {"ok": True}


@app.put("/api/profiles/{profile_id}/photo", dependencies=[Depends(check_token)])
async def upload_photo(profile_id: str, request: Request) -> dict:
    """Cuerpo: la imagen en crudo (JPG, PNG, WebP…). Se guarda como JPG cuadrado."""
    _profile_or_404(profile_id)
    data = await request.body()
    if not data:
        raise HTTPException(status_code=422, detail="Falta la imagen")
    if len(data) > MAX_PHOTO_BYTES:
        raise HTTPException(status_code=413, detail="Imagen demasiado grande (máx. 10 MB)")
    tag = uuid.uuid4().hex[:8]
    src, out = TMP_DIR / f"foto-{tag}.in", TMP_DIR / f"foto-{tag}.jpg"
    try:
        src.write_bytes(data)
        try:
            await run_in_threadpool(_square_jpeg, str(src), str(out))
        except worker.FFmpegError as exc:
            raise HTTPException(status_code=422, detail=f"No es una imagen válida: {exc}") from exc
        out.replace(PROFILES_DIR / f"{profile_id}.jpg")
    finally:
        src.unlink(missing_ok=True)
        out.unlink(missing_ok=True)
    profile = catalog.set_photo(profile_id, f"/profiles/{profile_id}.jpg")
    if profile is None:  # borrado mientras se procesaba la foto
        (PROFILES_DIR / f"{profile_id}.jpg").unlink(missing_ok=True)
        raise HTTPException(status_code=404, detail="No existe ese perfil")
    return profile


@app.delete("/api/profiles/{profile_id}/photo", dependencies=[Depends(check_token)])
def delete_photo(profile_id: str) -> dict:
    _profile_or_404(profile_id)
    (PROFILES_DIR / f"{profile_id}.jpg").unlink(missing_ok=True)
    return catalog.set_photo(profile_id, None)


@app.put("/api/items/{item_id}/profiles", dependencies=[Depends(check_token)])
def set_item_profiles(item_id: str, body: ItemProfiles) -> dict:
    """Perfiles que ven un vídeo; [] = visible para todos."""
    item = catalog.set_item_profiles(item_id, body.profiles)
    if item is None:
        raise HTTPException(status_code=404, detail="No existe")
    return item


@app.delete("/api/items/{item_id}", dependencies=[Depends(check_token)])
def delete_item(item_id: str) -> dict:
    if not catalog.remove_item(item_id):
        raise HTTPException(status_code=404, detail="No existe")
    for d, ext in ((MEDIA_DIR, "mp4"), (THUMBS_DIR, "jpg")):
        (d / f"{item_id}.{ext}").unlink(missing_ok=True)
    return {"ok": True}


app.mount("/media", StaticFiles(directory=MEDIA_DIR), name="media")
app.mount("/thumbs", StaticFiles(directory=THUMBS_DIR), name="thumbs")
app.mount("/profiles", StaticFiles(directory=PROFILES_DIR), name="profiles")


@app.get("/")
def panel() -> FileResponse:
    return FileResponse(PANEL)
