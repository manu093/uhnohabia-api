"""Precios de gondola en las sucursales cercanas, con datos de SEPA (Precios Claros).

Los supermercados informan por ley el precio de cada producto en cada sucursal. Para una lista y una
ubicacion se buscan las sucursales cercanas, se elige para cada producto el mismo tipo de envase que el
Tour (tamaño habitual, sin variantes que no se pidieron) y se arma el total de la lista en cada sucursal.

Coto y Carrefour no informan a SEPA, asi que no aparecen aca (si en el Tour, con precios de su web).
"""
from __future__ import annotations

import math
import re
import time
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from typing import Callable

from api.optimizer import (WEIGHT_UNITS, _plain_singular, extract_weight, units_needed,
                           variant_penalty)
from api.routers.sepa import haversine_km
from api.voice_parser import normalize

# Comercios que informan a SEPA pero no son supermercados.
NO_SUPER = ("farmacity", "simplicity", "axion", "deheza", "naldo", "mercado libre", "ypf", "shell", "puma")
MAX_POR_CADENA = 3        # DIA tiene muchisimas sucursales: que no tape a las demas
MAX_SUCURSALES = 12
MAX_CANDIDATOS = 10       # envases equivalentes por producto (cada sucursal tiene los suyos)
MAX_PRODUCTOS = 40
MAX_PAGINAS = 4           # SEPA devuelve de a 100 y en orden alfabetico: "leche" tiene ~300
_UNIDADES = re.compile(r"\bx\s?(\d{1,3})\s?(?:u|un|unid|unidades)?\b")
_CACHE_TTL = 30 * 60

Getter = Callable[[str, dict], "dict | None"]
_cache: dict = {}


def _cached(key, fn):
    hit = _cache.get(key)
    if hit and time.time() - hit[0] < _CACHE_TTL:
        return hit[1]
    val = fn()
    if val is not None:
        if len(_cache) > 2000:
            _cache.clear()
        _cache[key] = (time.time(), val)
    return val


def es_super(bandera: str) -> bool:
    b = (bandera or "").lower()
    return bool(b) and not any(x in b for x in NO_SUPER)


class SepaNoResponde(Exception):
    """Precios Claros no contesto (caido o bloqueando): no es lo mismo que "no hay sucursales"."""


def sucursales_cercanas(get: Getter, lat: float, lng: float, radio_km: float) -> list[dict]:
    """Las sucursales de supermercado mas cercanas, con pocas por cadena para que haya variedad."""
    vistas: dict = {}
    for offset in (0, 30, 60, 90):
        data = get("/sucursales", {"lat": lat, "lng": lng, "limit": 30, "offset": offset})
        if data is None:
            if offset == 0:
                raise SepaNoResponde()
            break
        page = data.get("sucursales") or []
        for s in page:
            try:
                d = haversine_km(lat, lng, float(s["lat"]), float(s["lng"]))
            except (KeyError, TypeError, ValueError):
                continue
            if d <= radio_km and es_super(s.get("banderaDescripcion")):
                vistas[s["id"]] = {
                    "id": s["id"], "cadena": s.get("banderaDescripcion", ""),
                    "nombre": s.get("sucursalNombre", ""), "direccion": s.get("direccion", ""),
                    "localidad": (s.get("localidad") or "").title(), "lat": float(s["lat"]),
                    "lng": float(s["lng"]), "distanciaKm": round(d, 2),
                }
        # Vienen ordenadas por distancia: si la pagina ya se fue del radio, no hace falta seguir.
        if len(page) < 30 or all(_dist(lat, lng, s) > radio_km for s in page[-3:]):
            break
    por_cadena: Counter = Counter()
    out = []
    for s in sorted(vistas.values(), key=lambda x: x["distanciaKm"]):
        if por_cadena[s["cadena"]] < MAX_POR_CADENA:
            por_cadena[s["cadena"]] += 1
            out.append(s)
    return out[:MAX_SUCURSALES]


def _dist(lat, lng, s) -> float:
    try:
        return haversine_km(lat, lng, float(s["lat"]), float(s["lng"]))
    except (KeyError, TypeError, ValueError):
        return 0.0


def _rank(query: str, nombre: str) -> int:
    """0: arranca con lo buscado; 1: arranca con la primera palabra; 2: la tiene en otro lado; 3: resto."""
    q = [_plain_singular(w) for w in normalize(query).split()]
    n = [_plain_singular(w) for w in normalize(nombre).split()]
    if not q:
        return 3
    if n[:len(q)] == q:
        return 0
    if n and n[0] == q[0]:
        return 1
    return 2 if q[0] in n else 3


def tamano(nombre: str) -> tuple[float | None, str | None]:
    """Peso/volumen del envase o, si no tiene, cantidad de unidades ("X 6", "X12", "Maple" = 30)."""
    w = extract_weight(nombre)
    if w[0]:
        return w
    n = normalize(nombre)
    m = _UNIDADES.search(n)
    if m and int(m.group(1)) > 1:
        return float(m.group(1)), "u"
    if "maple" in n.split():
        return 30.0, "u"
    return None, None


def tamano_txt(valor: float | None, unidad: str | None) -> str:
    """(1000, 'g') -> '1 kg'; (500, 'ml') -> '500 ml'; (12, 'u') -> '12 u'."""
    if not valor or not unidad:
        return ""
    if unidad in ("g", "ml") and valor >= 1000:
        v, u = valor / 1000, {"g": "kg", "ml": "L"}[unidad]
    else:
        v, u = valor, unidad
    return f"{v:g} {u}"


def candidatos(query: str, productos: list[dict]) -> tuple[list[dict], tuple | None]:
    """Los envases equivalentes a lo pedido, del mas conveniente al menos (como el Tour), y el
    tamaño habitual al que se llevan los precios para que los totales sean comparables."""
    rows = []
    qwords = [_plain_singular(w) for w in normalize(query).split()]
    for p in productos:
        nombre = p.get("nombre") or ""
        words = [_plain_singular(w) for w in normalize(nombre).split()]
        # Cada palabra buscada tiene que ser el comienzo de una palabra del nombre ("pan" no es "panal").
        if not all(any(w.startswith(q) for w in words) for q in qwords):
            continue
        rows.append({**p, "_vp": variant_penalty(query, nombre), "_rk": _rank(query, nombre)})
    if not rows:
        return [], None
    rows.sort(key=lambda r: (r["_vp"], r["_rk"], r.get("precioMin") or 0))
    top = (rows[0]["_vp"], rows[0]["_rk"])
    if top[0] > 0 and top[1] >= 2:
        return [], None  # coincidencia debil y encima variante: mejor faltante que otra cosa
    group = [r for r in rows if (r["_vp"], r["_rk"]) == top]
    sized = [(r, tamano(r["nombre"])) for r in group]
    sized = [(r, s) for r, s in sized if s[0]]
    if len(sized) >= 3:
        unit = Counter(s[1] for _, s in sized).most_common(1)[0][0]
        same = [(r, s[0]) for r, s in sized if s[1] == unit]
        # El tamaño que mas sucursales cercanas venden (yerba de 1 kg, maple de 12), no el que mas
        # productos distintos tiene.
        counts: Counter = Counter()
        for r, w in same:
            counts[w] += max(1, int(r.get("cantSucursalesDisponible") or 1))
        common = max(counts, key=lambda w: (counts[w], w))
        ok = [(r, w) for r, w in same if common / 2 <= w <= common * 2]
        ok.sort(key=lambda rw: (rw[0].get("precioMin") or 0) / rw[1])
        return [r for r, _ in ok[:MAX_CANDIDATOS]], (common, unit)
    return group[:MAX_CANDIDATOS], None


def _precio(s: dict) -> float | None:
    pp = s.get("preciosProducto") or {}
    try:
        v = float(pp.get("precioLista") or 0)
    except (TypeError, ValueError):
        return None
    return v if v > 0 else None


def armar(get: Getter, lat: float, lng: float, productos: list[dict], radio_km: float = 5.0) -> dict:
    # La ubicacion se redondea (~100 m) antes de mandarla a SEPA.
    lat, lng = round(lat, 3), round(lng, 3)
    sucs = sucursales_cercanas(get, lat, lng, radio_km)
    if len(sucs) < 3 and radio_km < 15:
        sucs = sucursales_cercanas(get, lat, lng, 15.0)
    if not sucs:
        return {"sucursales": [], "faltantes": [p.get("nombre", "") for p in productos], "radioKm": radio_km}
    ids = ",".join(s["id"] for s in sucs)
    key_ids = tuple(sorted(s["id"] for s in sucs))

    def buscar(p):
        q = (p.get("nombre") or "").strip()
        if not q:
            return p, ([], None)
        return p, candidatos(q, _cached(("q", normalize(q), key_ids), lambda: todos(q)))

    def pagina(q, offset):
        return get("/productos", {"string": q, "array_sucursales": ids, "limit": 100, "offset": offset})

    def todos(q):
        first = pagina(q, 0)
        if first is None:
            return None
        prods = list(first.get("productos") or [])
        total = int(first.get("total") or 0)
        offsets = list(range(100, min(total, 100 * MAX_PAGINAS), 100))
        with ThreadPoolExecutor(max_workers=3) as ex2:
            for d in ex2.map(lambda o: pagina(q, o), offsets):
                prods += (d or {}).get("productos") or []
        return prods

    def detalle(pid):
        return pid, _cached(("p", pid, key_ids),
                            lambda: get("/producto", {"id_producto": pid, "array_sucursales": ids}))

    with ThreadPoolExecutor(max_workers=8) as ex:
        elegidos = list(ex.map(buscar, productos))
        pids = sorted({c["id"] for _, (cs, _) in elegidos for c in cs})
        detalles = dict(ex.map(detalle, pids))

    # precio[pid][sucursal] ; la sucursal viene como "<comercio>-<bandera>-<id>" en /sucursales
    # y como id suelto + comercioId/banderaId en /producto.
    precio: dict = {}
    for pid, d in detalles.items():
        for s in (d or {}).get("sucursales") or []:
            v = _precio(s)
            if v is None:
                continue
            full = f"{s.get('comercioId')}-{s.get('banderaId')}-{s.get('id')}"
            precio.setdefault(pid, {})[full] = v

    return totales(sucs, elegidos, precio, len(productos), radio_km)


# --- Pasos sueltos: el telefono consulta SEPA (Precios Claros bloquea las IP de servidores como Koyeb)
# --- y el servidor solo elige envases y arma los totales.

def elegir(productos: list[dict], resultados: dict) -> dict:
    """Para cada producto de la lista, los envases a consultar y el tamaño habitual.
    resultados: {key: [filas de /productos de SEPA]}."""
    out = {}
    for p in productos:
        key = str(p.get("key", ""))
        cands, comun = candidatos(p.get("nombre") or "", resultados.get(key) or [])
        out[key] = {"candidatos": [{"id": c["id"], "nombre": c.get("nombre", ""), "marca": c.get("marca", "")}
                                   for c in cands],
                    "comun": list(comun) if comun else None}
    return out


def filtrar_sucursales(raw: list[dict], lat: float, lng: float, radio_km: float) -> list[dict]:
    """Igual que sucursales_cercanas pero con las paginas ya traidas por el telefono."""
    return sucursales_cercanas(lambda path, params: {"sucursales": raw if params.get("offset", 0) == 0 else []},
                               lat, lng, radio_km)


def totales_desde(sucs: list[dict], productos: list[dict], elegidos: dict, precio: dict, radio_km: float) -> dict:
    """elegidos como los devuelve elegir(); precio: {id producto: {id sucursal completo: precio}}."""
    pares = []
    for p in productos:
        e = elegidos.get(str(p.get("key", ""))) or {}
        comun = e.get("comun")
        pares.append((p, (e.get("candidatos") or [], tuple(comun) if comun else None)))
    return totales(sucs, pares, precio, len(productos), radio_km)


def totales(sucs: list[dict], elegidos: list, precio: dict, total_productos: int, radio_km: float) -> dict:
    res = {s["id"]: {**s, "total": 0.0, "productos": []} for s in sucs}
    faltantes = []
    for p, (cands, comun_t) in elegidos:
        comun = comun_t[0] if comun_t else None
        qty = float(p.get("cantidad") or 1)
        unidad = (p.get("unidad") or "").lower().strip()
        alguno = False
        for sid, r in res.items():
            best = None
            for c in cands:
                v = precio.get(c["id"], {}).get(sid)
                if v is None:
                    continue
                if unidad in WEIGHT_UNITS:
                    units = units_needed(c["nombre"], qty, unidad)
                else:
                    # Otro tamaño que el habitual: se cuenta lo que costaria el habitual (cafe de 500 g
                    # contra uno de 250 g), para que el total de cada sucursal sea comparable.
                    w = tamano(c["nombre"])[0]
                    units = qty * (comun / w if comun and w else 1)
                # Primero el envase del tamaño habitual; si la sucursal no lo tiene, el mas parecido.
                w = tamano(c["nombre"])[0]
                lejania = abs(math.log(w / comun)) if comun and w else 0.0
                key = (round(lejania, 2), v * units)
                if best is None or key < best[0]:
                    best = (key, c, v, units)
            if best:
                alguno = True
                _, c, v, units = best
                sub = v * units
                item = {"key": p.get("key", ""), "busqueda": p.get("nombre", ""), "nombre": c["nombre"],
                        "marca": c.get("marca", ""), "precio": v, "cantidad": round(units, 3),
                        "subtotal": round(sub, 2)}
                if unidad not in WEIGHT_UNITS and comun_t and abs(units - qty) > 1e-6:
                    item["equivalente"] = tamano_txt(*comun_t)  # "se cuenta como 500 ml"
                r["productos"].append(item)
                r["total"] += sub
        if not alguno:
            faltantes.append(p.get("nombre", ""))

    out = []
    for r in res.values():
        if not r["productos"]:
            continue
        r["total"] = round(r["total"], 2)
        r["encontrados"] = len(r["productos"])
        out.append(r)
    # Primero las que tienen mas productos de la lista; entre esas, la mas barata.
    out.sort(key=lambda r: (-r["encontrados"], r["total"], r["distanciaKm"]))
    return {"sucursales": out, "faltantes": faltantes, "totalProductos": total_productos, "radioKm": radio_km}
