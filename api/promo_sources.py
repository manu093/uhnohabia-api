"""Promos bancarias leidas de las paginas de los supermercados.

Hoy solo DIA publica sus promos en un formato que se puede leer (un JSON dentro de la pagina
"medios de pago y promociones" con titulo, dias, banco y texto legal). Changomas, Coto y
Carrefour las muestran como imagenes o las arman con JavaScript, asi que para esas cadenas
siguen las promos cargadas a mano y las que el usuario carga en la app.

Cada promo tiene una `clave` estable para que el id en la base no cambie entre corridas
(la app guarda los ids de las promos marcadas como "La tengo").
"""
import json
import logging
import re
from datetime import date

import requests

log = logging.getLogger(__name__)

DIA_PROMOS_URL = "https://diaonline.supermercadosdia.com.ar/medios-de-pago-y-promociones"
_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124 Mobile Safari/537.36"

_DAYS = {"monday": "Lunes", "tuesday": "Martes", "wednesday": "Miércoles", "thursday": "Jueves",
         "friday": "Viernes", "saturday": "Sábados", "sunday": "Domingo"}

_DATE = re.compile(r"(\d{2})/(\d{2})/(\d{4})")
_PCT = re.compile(r"(\d{1,2})\s*%\s*(?:\([^)]*\)\s*)?(?:DE\s+)?(?:DESCUENTO|REINTEGRO|AHORRO|DE AHORRO)")
_TOPE = re.compile(r"TOPE(?:\s+DE)?(?:\s+(?:REINTEGRO|DEVOLUCI[OÓ]N|DESCUENTO))?\s*(?:DE)?\s*:?\s*(?:HASTA\s+)?\$\s?([\d.]+)")


def _money(txt: str) -> float | None:
    try:
        v = float(txt.replace(".", "").replace(",", "."))
    except ValueError:
        return None
    return v if v > 0 else None


def _bank_name(item: dict, terms: str) -> str:
    banks = [b.get("__editorItemTitle", "").strip() for b in item.get("associatedBanks") or []]
    banks = [b for b in dict.fromkeys(banks) if b]
    name = banks[0] if banks else (item.get("__editorItemTitle") or "").strip()
    if name.lower() == "naranja" and re.search(r"NARANJA ?X", terms):
        name = "Naranja X"
    if name.lower() == "bna":
        name = "Banco Nación"
    if not name:
        name = re.sub(r"\s*\d+\s*%.*", "", (item.get("__editorItemTitle") or "")).strip()
    return name


def _pct_and_cap(title: str, terms: str) -> tuple[float | None, float | None]:
    m = re.search(r"(\d{1,2})\s*%", title)
    pct = float(m.group(1)) if m else None
    if pct:
        # Promos con varios planes en el mismo texto: "25% DE DESCUENTO CON TOPE DE $9.500"
        plan = re.search(rf"\b{int(pct)}\s*%\s*DE\s+(?:DESCUENTO|REINTEGRO)\s+CON\s+TOPE\s+DE\s+\$\s?([\d.]+)", terms)
        if plan:
            return pct, _money(plan.group(1))
    else:
        m = _PCT.search(terms)
        pct = float(m.group(1)) if m else None
    if not pct:
        return None, None
    if re.search(r"SIN TOPE", terms):
        return pct, None
    m = _TOPE.search(terms)
    return pct, (_money(m.group(1)) if m else None)


def _validity(terms: str) -> tuple[date | None, date | None]:
    dates = []
    for d, mth, y in _DATE.findall(terms):
        try:
            dates.append(date(int(y), int(mth), int(d)))
        except ValueError:
            pass
    if not dates:
        return None, None
    return min(dates), max(dates)


def _items_from_html(html: str) -> list[dict]:
    dec = json.JSONDecoder()
    seen, out = set(), []
    for m in re.finditer(r'\{"__editorItemTitle":"[^"]*","displayData"', html):
        try:
            obj, _ = dec.raw_decode(html, m.start())
        except ValueError:
            continue
        if "terms" not in obj or "daysToShow" not in obj:
            continue
        key = (obj.get("__editorItemTitle"), obj.get("terms", "")[:200])
        if key not in seen:
            seen.add(key)
            out.append(obj)
    return out


def parse_dia_promos(html: str, today: date | None = None) -> list[dict]:
    """Promos vigentes de DIA, una fila por dia de la semana (o dia None = todos los dias)."""
    today = today or date.today()
    rows = []
    for item in _items_from_html(html):
        if not item.get("active"):
            continue
        title = (item.get("__editorItemTitle") or "").strip()
        terms = item.get("terms") or ""
        pct, tope = _pct_and_cap(title, terms)
        if not pct or pct <= 0 or pct > 80:
            continue
        desde, hasta = _validity(terms)
        if hasta and hasta < today:
            continue
        if desde and hasta and desde > today:
            continue  # todavia no empezo
        days = item.get("daysToShow") or {}
        chosen = [es for en, es in _DAYS.items() if days.get(en)]
        dias = [None] if len(chosen) in (0, 7) else chosen
        banco = _bank_name(item, terms)
        semanal = bool(re.search(r"POR SEMANA", terms))
        for dia in dias:
            clave = f"dia:{banco}:{int(pct)}:{dia or 'todos'}:{int(tope or 0)}".lower()
            rows.append({
                "clave": clave, "cadena": "DIA", "banco": banco, "tarjeta": None, "pct": pct,
                "dia": dia, "tope": tope,
                "desde": desde.isoformat() if desde else None, "hasta": hasta.isoformat() if hasta else None,
                "condiciones": (f"{title}. " + ("Tope semanal. " if semanal else "") + terms[:600]).strip(),
            })
    # Misma clave dos veces (el sitio repite banners): queda la primera
    unique: dict[str, dict] = {}
    for r in rows:
        unique.setdefault(r["clave"], r)
    return list(unique.values())


def fetch_dia_promos(timeout: float = 30) -> list[dict]:
    r = requests.get(DIA_PROMOS_URL, headers={"User-Agent": _UA}, timeout=timeout)
    r.raise_for_status()
    r.encoding = "utf-8"
    return parse_dia_promos(r.text)
