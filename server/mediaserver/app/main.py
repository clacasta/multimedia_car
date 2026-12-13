from fastapi import Depends, FastAPI, Header, HTTPException
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

from . import catalog, worker
from .config import API_TOKEN, MEDIA_DIR, THUMBS_DIR

app = FastAPI(title="multimedia_car")


def check_token(x_token: str = Header(default="")) -> None:
    if API_TOKEN and x_token != API_TOKEN:
        raise HTTPException(status_code=401, detail="Token no válido")


class NewRequest(BaseModel):
    url: str
    category: str = "General"


@app.on_event("startup")
def _startup() -> None:
    worker.start()


@app.get("/api/catalog", dependencies=[Depends(check_token)])
def get_catalog() -> dict:
    return catalog.load()


@app.post("/api/requests", dependencies=[Depends(check_token)])
def new_request(req: NewRequest) -> dict:
    return {"job": worker.enqueue(req.url, req.category)}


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
    return FileResponse("panel/index.html")
