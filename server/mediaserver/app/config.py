import os
from pathlib import Path

DATA_DIR = Path(os.getenv("DATA_DIR", "/data"))
MEDIA_DIR = DATA_DIR / "media"
THUMBS_DIR = DATA_DIR / "thumbs"
TMP_DIR = DATA_DIR / "tmp"
# Fotos de los perfiles (T-051), servidas sin token en /profiles/ como /thumbs (D-1)
PROFILES_DIR = DATA_DIR / "profiles"
CATALOG_FILE = DATA_DIR / "catalog.json"
JOBS_DB = DATA_DIR / "jobs.db"
# Último informe de la tablet (T-052)
DEVICE_FILE = DATA_DIR / "device.json"
# Sesiones de visionado que envía la tablet (T-053)
STATS_DB = DATA_DIR / "stats.db"
# Zona horaria para agrupar las estadísticas por día y semana (variable TZ del
# contenedor, p. ej. Europe/Madrid). Vacía = la hora local del sistema.
TIMEZONE = os.getenv("TZ", "")

API_TOKEN = os.getenv("API_TOKEN", "")
MAX_HEIGHT = int(os.getenv("MAX_HEIGHT", "720"))
MAX_WIDTH = int(os.getenv("MAX_WIDTH", "1280"))
MAX_FPS = int(os.getenv("MAX_FPS", "30"))
VIDEO_BITRATE = os.getenv("VIDEO_BITRATE", "1500k")
# Trabajos terminados (listos o con error) que se conservan en el historial
JOB_HISTORY = int(os.getenv("JOB_HISTORY", "50"))
# Espacio libre mínimo en DATA_DIR (GB) para aceptar una descarga
MIN_FREE_GB = float(os.getenv("MIN_FREE_GB", "5"))
# Vídeos que se encolan como mucho al pedir una lista o un canal
MAX_PLAYLIST_ITEMS = int(os.getenv("MAX_PLAYLIST_ITEMS", "50"))

for d in (MEDIA_DIR, THUMBS_DIR, TMP_DIR, PROFILES_DIR):
    d.mkdir(parents=True, exist_ok=True)
