"""Estadísticas de uso (T-053).

La tablet envía sesiones de visionado (contrato fijado en PLAN.md, lo usa la app en
T-070) y se guardan en SQLite (STATS_DB). `id` lo genera la tablet: reenviar una
sesión ya guardada no la duplica.

El resumen semanal agrupa en la zona horaria TIMEZONE (variable TZ). Una sesión se
reparte entre días (y semanas) suponiendo que se vio seguida desde `started_at`:
una película que empieza el domingo a las 23:50 cuenta 10 minutos para ese domingo
y el resto para el lunes de la semana siguiente.
"""
import sqlite3
import threading
from contextlib import closing
from datetime import date, datetime, time, timedelta, tzinfo
from zoneinfo import ZoneInfo

from . import catalog
from .config import STATS_DB, TIMEZONE

_lock = threading.Lock()


def _tz() -> tzinfo | None:
    """Zona de TIMEZONE; None = hora local del sistema (datetime la usa sola)."""
    return ZoneInfo(TIMEZONE) if TIMEZONE else None


def _db() -> sqlite3.Connection:
    conn = sqlite3.connect(STATS_DB, timeout=10)
    conn.execute(
        "CREATE TABLE IF NOT EXISTS sessions ("
        " id TEXT PRIMARY KEY, item_id TEXT NOT NULL, profile_id TEXT,"
        " started_at TEXT NOT NULL, start_ts REAL NOT NULL, seconds INTEGER NOT NULL,"
        " received REAL NOT NULL)"
    )
    conn.execute("CREATE INDEX IF NOT EXISTS sessions_start ON sessions (start_ts)")
    return conn


def _timestamp(moment: datetime) -> float:
    """Instante UNIX; una fecha sin zona se interpreta en TIMEZONE."""
    if moment.tzinfo is None:
        moment = moment.replace(tzinfo=_tz())  # con None sigue «ingenua» = hora local
    return moment.timestamp()


def save(sessions: list[dict]) -> list[str]:
    """Guarda las sesiones nuevas e ignora las que ya estaban (mismo id).
    Devuelve los ids de todas: guardadas ahora o antes."""
    now = datetime.now().timestamp()
    rows = [(s["id"], s["item_id"], s.get("profile_id"), s["started_at"].isoformat(),
             _timestamp(s["started_at"]), s["seconds"], now) for s in sessions]
    with _lock, closing(_db()) as conn, conn:
        conn.executemany("INSERT OR IGNORE INTO sessions VALUES (?, ?, ?, ?, ?, ?, ?)", rows)
    return list(dict.fromkeys(s["id"] for s in sessions))


def iso_week(day: date) -> str:
    year, week, _ = day.isocalendar()
    return f"{year}-W{week:02d}"


def parse_week(week: str) -> date:
    """«AAAA-Www» → su lunes. ValueError si no es una semana ISO que exista."""
    try:
        monday = datetime.strptime(week + "-1", "%G-W%V-%u").date()
    except ValueError:
        raise ValueError(f"Semana no válida: {week!r} (formato AAAA-Www)") from None
    if iso_week(monday) != week:  # p. ej. 2025-W53, que no existe
        raise ValueError(f"Semana no válida: {week!r}")
    return monday


def current_week() -> str:
    return iso_week(datetime.now(_tz()).date())


def _midnight(day: date) -> float:
    return datetime.combine(day, time.min, tzinfo=_tz()).timestamp()


def _minutes(seconds: float) -> float:
    return round(seconds / 60, 1)


def summary(week: str | None = None) -> dict:
    """Resumen de una semana ISO (por defecto la actual) en minutos."""
    week = week or current_week()
    monday = parse_week(week)
    days = [monday + timedelta(days=i) for i in range(8)]  # 8: el lunes siguiente cierra
    edges = [_midnight(d) for d in days]                    # medianoches (con cambio de hora)
    start, end = edges[0], edges[-1]
    with _lock, closing(_db()) as conn:
        rows = conn.execute(
            "SELECT item_id, profile_id, start_ts, seconds FROM sessions"
            " WHERE start_ts < ? AND start_ts + seconds > ?", (end, start)).fetchall()

    per_day = [0.0] * 7
    per_item: dict[str, float] = {}
    per_profile: dict[str | None, float] = {}
    for item_id, profile_id, s, seconds in rows:
        e = s + seconds
        inside = 0.0
        for i in range(7):
            overlap = min(e, edges[i + 1]) - max(s, edges[i])
            if overlap > 0:
                per_day[i] += overlap
                inside += overlap
        if not inside:  # sesión de 0 segundos
            continue
        per_item[item_id] = per_item.get(item_id, 0) + inside
        per_profile[profile_id] = per_profile.get(profile_id, 0) + inside

    cat = catalog.load()
    titles = {i["id"]: i.get("title") for i in cat["items"]}
    names = {p["id"]: p["name"] for p in cat["profiles"]}
    by_minutes = lambda kv: -kv[1]  # noqa: E731
    return {
        "week": week,
        "start": monday.isoformat(),
        "end": days[6].isoformat(),
        "prev": iso_week(monday - timedelta(days=7)),
        "next": iso_week(monday + timedelta(days=7)),
        "timezone": TIMEZONE or None,
        "minutes": _minutes(sum(per_day)),
        "days": [{"date": d.isoformat(), "minutes": _minutes(m)} for d, m in zip(days, per_day)],
        # Un vídeo ya borrado del catálogo sale con title null (el panel muestra su id)
        "items": [{"id": k, "title": titles.get(k), "minutes": _minutes(v)}
                  for k, v in sorted(per_item.items(), key=by_minutes)],
        # id null = sesión sin perfil; name null = perfil que no existe (o ya borrado)
        "profiles": [{"id": k, "name": names.get(k), "minutes": _minutes(v)}
                     for k, v in sorted(per_profile.items(), key=by_minutes)],
    }
