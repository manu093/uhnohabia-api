"""Catalogo de productos/precios (Postgres) y optimizador de compra."""
import logging
import re
import threading
from collections import OrderedDict
from concurrent.futures import ThreadPoolExecutor
from typing import Optional

from fastapi import APIRouter, Header, HTTPException, Query
from psycopg2.extras import execute_values

from api import db, scraper
from api.config import SCRAPER_KEY, secret_matches
from api.optimizer import optimize, variant_penalty
from api.sources import VTEX_REALTIME_STORES, min_price_for, sepa_get, vtex_offer, vtex_search

log = logging.getLogger(__name__)
router = APIRouter()

_executor = ThreadPoolExecutor(max_workers=8)


def _require_scraper_key(header_key: Optional[str], body_key: Optional[str] = None):
    if not SCRAPER_KEY:
        raise HTTPException(503, "Endpoint deshabilitado")
    if not secret_matches(header_key or body_key, SCRAPER_KEY):
        raise HTTPException(401, "Unauthorized")


def _vtex_realtime_all(q: str, max_per_store: int) -> dict[str, list]:
    """Busca `q` en todas las cadenas VTEX en paralelo: {cadena: [productos]}."""
    futures = {cad: _executor.submit(vtex_search, url, q, 0, 9, 8) for cad, url in VTEX_REALTIME_STORES.items()}
    return {cad: f.result()[:max_per_store] for cad, f in futures.items()}


def _valid_vtex(p: dict, cadena: str) -> tuple[float, str] | None:
    offer = vtex_offer(p)
    if not offer:
        return None
    price, stock, image = offer
    if price < min_price_for(cadena) or stock <= 0:
        return None
    return price, image


# Precio que tenia el producto antes de su ultimo cambio (si cambio en los ultimos 30 dias).
_PREV_PRICE_SQL = ("(SELECT h.precio FROM precio_historial h WHERE h.id = v.id AND h.precio <> v.precio "
                   "AND h.fecha >= CURRENT_DATE - 30 ORDER BY h.fecha DESC LIMIT 1) AS precio_anterior")


def _product_row(r) -> dict:
    out = {"id": r[0], "nombre": r[1], "marca": r[2], "presentacion": r[3], "cadena": r[4], "precio": r[5],
           "precioLista": r[6], "imagen": r[7]}
    if len(r) > 8 and r[8]:
        out["precioAnterior"] = r[8]
    return out


@router.get("/catalog/productos")
def catalog_search(q: str = Query(..., min_length=2), marca: str = Query(None), cadena: str = Query(None),
                   limit: int = Query(30, le=100)):
    if not db.enabled():
        return []
    q_lower = q.lower().strip()
    words = q_lower.split()
    if not words:
        return []
    conditions = ["nombre_lower LIKE %s" for _ in words]
    params: list = [f"%{w}%" for w in words]
    sql = ("SELECT id,nombre,marca,presentacion,cadena,precio,precio_lista,imagen," + _PREV_PRICE_SQL
           + " FROM vtex_productos v WHERE " + " AND ".join(conditions))
    if marca:
        sql += " AND marca_lower LIKE %s"
        params.append(f"%{marca.lower().strip()}%")
    if cadena:
        sql += " AND cadena = %s"
        params.append(cadena)
    sql += " ORDER BY CASE WHEN nombre_lower LIKE %s THEN 0 ELSE 1 END, precio ASC LIMIT %s"
    params.extend([f"{q_lower}%", limit])
    with db.cursor() as cur:
        cur.execute(sql, params)
        rows = cur.fetchall()
    results = [_product_row(r) for r in rows if r[5] >= min_price_for(r[4])]

    if len(results) < 5 and not cadena:
        existing = {r["id"] for r in results}
        sepa_future = _executor.submit(_sepa_search_prices, q, words, marca)
        for cad, products in _vtex_realtime_all(q, 10).items():
            for p in products:
                doc_id = f"{cad}_{p.get('productId', '')}"
                name, brand = p.get("productName", ""), p.get("brand", "")
                if doc_id in existing or not all(w in name.lower() for w in words):
                    continue
                if marca and marca.lower() not in brand.lower():
                    continue
                valid = _valid_vtex(p, cad)
                if not valid:
                    continue
                results.append({"id": doc_id, "nombre": name, "marca": brand, "presentacion": "", "cadena": cad,
                                "precio": valid[0], "precioLista": valid[0], "imagen": valid[1]})
                existing.add(doc_id)
        for item in sepa_future.result():
            if item["id"] not in existing:
                results.append(item)
                existing.add(item["id"])

    return results[:limit]


def _sepa_search_prices(q: str, words: list[str], marca: Optional[str]) -> list[dict]:
    """Fallback para Coto y otras cadenas sin VTEX."""
    out = []
    data = sepa_get("/productos", {"string": q, "lat": "-34.83", "lng": "-58.39"})
    for sp in (data or {}).get("productos", [])[:10]:
        sp_name, sp_marca = sp.get("nombre", ""), sp.get("marca", "")
        if not all(w in sp_name.lower() for w in words):
            continue
        if marca and marca.lower() not in sp_marca.lower():
            continue
        sp_id = sp.get("id", "")
        pdata = sepa_get("/producto", {"id_producto": sp_id, "lat": "-34.83", "lng": "-58.39"})
        for suc in (pdata or {}).get("sucursales", [])[:5]:
            cad_name = suc.get("banderaDescripcion", "")
            try:
                precio = float(suc.get("preciosProducto", {}).get("precioLista") or 0)
            except (TypeError, ValueError):
                continue
            if precio < 100:
                continue
            out.append({"id": f"SEPA_{sp_id}_{cad_name[:10]}", "nombre": sp_name, "marca": sp_marca,
                        "presentacion": sp.get("presentacion", ""), "cadena": cad_name,
                        "precio": precio, "precioLista": precio, "imagen": ""})
    return out


@router.get("/catalog/cadenas")
def catalog_cadenas():
    if not db.enabled():
        return []
    with db.cursor() as cur:
        cur.execute("SELECT DISTINCT cadena FROM vtex_productos ORDER BY cadena")
        return [r[0] for r in cur.fetchall() if r[0]]


@router.get("/catalog/promos")
def catalog_promos(cadena: str = Query(None)):
    if not db.enabled():
        return []
    cols = "id,cadena,banco,tarjeta,descuento_pct,dia_semana,tope_reintegro,condiciones"
    with db.cursor() as cur:
        if cadena:
            cur.execute(f"SELECT {cols} FROM promos_bancarias WHERE LOWER(cadena) LIKE %s ORDER BY descuento_pct DESC",
                        (f"%{cadena.lower()}%",))
        else:
            cur.execute(f"SELECT {cols} FROM promos_bancarias ORDER BY cadena,descuento_pct DESC")
        rows = cur.fetchall()
    return [{"id": r[0], "cadena": r[1], "banco": r[2], "tarjeta": r[3], "descuentoPct": r[4], "diaSemana": r[5],
             "topeReintegro": r[6], "condiciones": r[7]} for r in rows]


@router.get("/catalog/marcas")
def catalog_marcas(q: str = Query(None)):
    if not db.enabled():
        return []
    with db.cursor() as cur:
        if q:
            cur.execute("SELECT DISTINCT marca FROM vtex_productos WHERE marca_lower LIKE %s ORDER BY marca LIMIT 20",
                        (f"%{q.lower()}%",))
        else:
            cur.execute("SELECT DISTINCT marca FROM vtex_productos ORDER BY marca LIMIT 50")
        return [r[0] for r in cur.fetchall() if r[0]]


@router.get("/catalog/status")
def catalog_status():
    if not db.enabled():
        return {"lastRun": "", "totalProducts": 0}
    with db.cursor() as cur:
        cur.execute("SELECT ts, EXTRACT(EPOCH FROM (NOW() - ts)) / 3600 FROM scraper_runs ORDER BY ts DESC LIMIT 1")
        row = cur.fetchone()
        cur.execute("SELECT COUNT(*), COUNT(DISTINCT cadena) FROM vtex_productos")
        tp, nc = cur.fetchone()
        # Antiguedad por cadena: si la web de una cadena falla, el scraper conserva sus precios viejos
        # y la corrida global no lo refleja.
        cur.execute("SELECT cadena, EXTRACT(EPOCH FROM (NOW() - MAX(updated_at))) / 3600 "
                    "FROM vtex_productos GROUP BY cadena")
        cadenas = {c: round(float(h), 1) for c, h in cur.fetchall() if h is not None}
    out = {"lastRun": str(row[0]) if row else "", "totalProducts": tp, "totalCadenas": nc,
           "scraperRunning": scraper.is_running(), "cadenas": cadenas}
    if row and row[1] is not None:
        # Calculado en la base para no depender de la zona horaria del telefono.
        out["edadHoras"] = round(float(row[1]), 1)
    return out


@router.get("/catalog/historial")
def catalog_historial(id: str = Query(..., min_length=3), dias: int = Query(180, ge=7, le=365)):
    """Evolucion del precio de un producto: un punto por cada cambio, mas el precio actual."""
    if not db.enabled():
        return {"id": id, "puntos": []}
    with db.cursor() as cur:
        cur.execute("SELECT fecha, precio FROM precio_historial WHERE id = %s AND fecha >= CURRENT_DATE - %s "
                    "ORDER BY fecha", (id, dias))
        puntos = [{"fecha": str(f), "precio": p} for f, p in cur.fetchall()]
        # Precio vigente antes de la ventana, para que el grafico arranque desde el principio.
        cur.execute("SELECT precio FROM precio_historial WHERE id = %s AND fecha < CURRENT_DATE - %s "
                    "ORDER BY fecha DESC LIMIT 1", (id, dias))
        antes = cur.fetchone()
        cur.execute("SELECT precio FROM vtex_productos WHERE id = %s", (id,))
        actual = cur.fetchone()
    out = {"id": id, "puntos": puntos}
    if antes:
        out["precioInicial"] = antes[0]
    if actual:
        out["precioActual"] = actual[0]
    precios = [p["precio"] for p in puntos] + ([antes[0]] if antes else [])
    if precios:
        out["minimo"], out["maximo"] = min(precios), max(precios)
    return out


@router.get("/catalog/precios")
def catalog_precios(ids: str = Query(..., min_length=3)):
    """Precio actual de varios productos por id (para las alertas de precio de la app)."""
    id_list = [i.strip() for i in ids.split(",") if i.strip()][:100]
    if not db.enabled() or not id_list:
        return []
    with db.cursor() as cur:
        cur.execute("SELECT id,nombre,marca,presentacion,cadena,precio,precio_lista,imagen," + _PREV_PRICE_SQL
                    + " FROM vtex_productos v WHERE id = ANY(%s)", (id_list,))
        rows = cur.fetchall()
    return [_product_row(r) for r in rows]


@router.post("/catalog/scrape")
def catalog_trigger_scrape(x_api_key: Optional[str] = Header(None)):
    """Dispara el scraper manualmente. Requiere header X-Api-Key == SCRAPER_KEY."""
    _require_scraper_key(x_api_key)
    if scraper.is_running():
        return {"status": "already_running"}
    threading.Thread(target=scraper.run_catalog_scraper, daemon=True).start()
    return {"status": "started"}


@router.post("/catalog/import_products")
def catalog_import_products(body: dict, x_api_key: Optional[str] = Header(None)):
    """Importa productos desde un scraper externo (Raspberry Pi).
    Clave en header X-Api-Key (o `api_key` en el body, por compatibilidad)."""
    _require_scraper_key(x_api_key, body.get("api_key"))
    if not db.enabled():
        raise HTTPException(503, "DB not configured")
    rows, skipped = [], 0
    for p in body.get("products", []):
        try:
            precio = float(p["precio"])
            if precio <= 0:
                raise ValueError
            rows.append((str(p["id"]), p["nombre"], p["marca"], p.get("presentacion", ""), p["nombre"].lower(),
                         p["marca"].lower(), p["cadena"], precio, precio, ""))
        except (KeyError, TypeError, ValueError, AttributeError):
            skipped += 1
    rows = list({r[0]: r for r in rows}.values())
    if rows:
        with db.cursor(commit=True) as cur:
            execute_values(cur, """INSERT INTO vtex_productos (id,nombre,marca,presentacion,nombre_lower,marca_lower,
                cadena,precio,precio_lista,imagen) VALUES %s ON CONFLICT (id) DO UPDATE SET precio=EXCLUDED.precio,
                cadena=EXCLUDED.cadena,nombre=EXCLUDED.nombre,marca=EXCLUDED.marca,updated_at=NOW()""", rows)
    return {"imported": len(rows), "skipped": skipped}


@router.get("/catalog/medios_pago")
def catalog_medios_pago():
    if not db.enabled():
        return []
    with db.cursor() as cur:
        cur.execute("SELECT id,nombre,tipo,nombre_display,tarjetas_disponibles,activo FROM medios_pago "
                    "WHERE activo=TRUE ORDER BY tipo,nombre")
        rows = cur.fetchall()
    return [{"id": r[0], "nombre": r[1], "tipo": r[2], "nombreDisplay": r[3],
             "tarjetasDisponibles": r[4].split(",") if r[4] else None, "activo": r[5]} for r in rows]


@router.get("/catalog/buscar_opciones")
def catalog_buscar_opciones(q: str = Query(..., min_length=2)):
    """Opciones de producto agrupadas por nombre+marca con precio por cadena."""
    if not db.enabled():
        return []
    q_lower = q.lower().strip()
    words = q_lower.split()
    if not words:
        return []
    conditions = " AND ".join(["nombre_lower LIKE %s"] * len(words))
    with db.cursor() as cur:
        cur.execute(f"""SELECT nombre,marca,presentacion,cadena,id,precio FROM vtex_productos
            WHERE {conditions}
            ORDER BY CASE WHEN nombre_lower LIKE %s THEN 0 ELSE 1 END, precio ASC
            LIMIT 200""", [f"%{w}%" for w in words] + [f"{q_lower}%"])
        rows = cur.fetchall()
    groups: OrderedDict = OrderedDict()
    for nombre, marca, pres, cadena, pid, precio in rows:
        if precio < min_price_for(cadena):
            continue
        key = f"{nombre}|{marca}"
        if key not in groups:
            groups[key] = {"nombre": nombre, "marca": marca, "presentacion": pres, "preciosPorCadena": []}
        groups[key]["preciosPorCadena"].append({"cadena": cadena, "productoId": pid, "precio": precio})

    if len(groups) < 5:
        existing = {g["nombre"].lower() for g in groups.values()}
        for cad, products in _vtex_realtime_all(q, 5).items():
            for p in products:
                name, brand = p.get("productName", ""), p.get("brand", "")
                if name.lower() in existing:
                    continue
                valid = _valid_vtex(p, cad)
                if not valid:
                    continue
                key = f"{name}|{brand}"
                if key not in groups:
                    groups[key] = {"nombre": name, "marca": brand, "presentacion": "", "preciosPorCadena": []}
                groups[key]["preciosPorCadena"].append(
                    {"cadena": cad, "productoId": f"{cad}_{p.get('productId', '')}", "precio": valid[0]})
                existing.add(name.lower())
    return list(groups.values())[:50]


def _singular(w: str) -> str:
    """Singular simple: "panes" -> "pan", "flores" -> "flor", "leches"/"papas" -> "leche"/"papa"."""
    if len(w) > 4 and w.endswith("es") and w[-3] in "lrndzj":
        return w[:-2]
    return w[:-1] if len(w) > 3 and w.endswith("s") else w


_ACCENTS = {"a": "[aá]", "e": "[eé]", "i": "[ií]", "o": "[oó]", "u": "[uúü]",
             "á": "[aá]", "é": "[eé]", "í": "[ií]", "ó": "[oó]", "ú": "[uúü]"}


def _accent_re(s: str) -> str:
    """Regex sin importar tildes: "azucar" encuentra "azúcar" (y al reves)."""
    return "".join(_ACCENTS.get(ch, re.escape(ch)) for ch in s)


def _word_regex(w: str) -> str:
    """Regex de Postgres: la palabra empieza ahi; si es corta (pan, te, sal) tiene que ser entera."""
    return r"\m" + _accent_re(w) + (r"\M" if len(w) <= 3 else "")


class _DbLookup:
    """Implementacion de optimizer.PriceLookup sobre Postgres + VTEX en vivo."""

    def __init__(self, cur):
        self.cur = cur

    def by_id(self, product_id):
        self.cur.execute("SELECT nombre,marca,precio,cadena FROM vtex_productos WHERE id=%s", (product_id,))
        return self.cur.fetchone()

    def same_product(self, cadena, nombre, marca):
        self.cur.execute("SELECT nombre,marca,precio FROM vtex_productos WHERE cadena=%s AND nombre_lower=%s "
                         "AND COALESCE(marca_lower,'')=%s ORDER BY precio LIMIT 1",
                         (cadena, (nombre or "").lower(), (marca or "").lower()))
        return self.cur.fetchone()

    def candidates(self, cadena, nombre):
        nombre_lower = nombre.lower().strip()
        words = nombre_lower.split()
        if not words:
            return []
        # Se busca en singular: "\mleche" encuentra "Leche Entera" y tambien "leches", mientras que
        # "leches" solo encontraba cosas como "Postre Tres Leches".
        singular = [_singular(w) for w in words]
        rows = self._candidates(cadena, " ".join(singular), singular)
        if not rows and singular != words:
            rows = self._candidates(cadena, nombre_lower, words)
        # Las variantes que no se pidieron (chocolatada, en polvo...) van despues.
        rows.sort(key=lambda r: (variant_penalty(nombre, r[0]), r[3], r[2]))
        # 4to campo: penalidad de variante, para que la eleccion por tamaño no mezcle chocolatada con leche.
        # Se devuelven bastantes para que esa eleccion tenga envases de distintos tamaños.
        return [(r[0], r[1], r[2], (variant_penalty(nombre, r[0]), r[3])) for r in rows[:30]]

    def _candidates(self, cadena, nombre_lower, words):
        # Cada palabra tiene que ser el comienzo de una palabra del nombre ("pan" no trae "panal").
        # rk 0: arranca con lo buscado como palabra entera ("Azúcar Ledesma", no "Azucarero");
        # 1: arranca con lo buscado; 2: la primera palabra entera en otro lado; 3: el resto.
        conditions = " AND ".join(["nombre_lower ~ %s"] * len(words))
        full, first = _accent_re(nombre_lower), _accent_re(words[0])
        self.cur.execute(f"""SELECT nombre,marca,precio,
            CASE WHEN nombre_lower ~ %s THEN 0 WHEN nombre_lower ~ %s THEN 1
                 WHEN nombre_lower ~ %s THEN 2 ELSE 3 END AS rk
            FROM vtex_productos WHERE cadena=%s AND {conditions}
            ORDER BY rk, precio LIMIT 60""",
            ["^" + full + r"(e?s)?\M", "^" + full, r"\m" + first + r"(e?s)?\M", cadena] + [_word_regex(w) for w in words])
        return [r for r in self.cur.fetchall() if r[2] >= min_price_for(cadena)]

    def realtime(self, cadena, nombre):
        base = VTEX_REALTIME_STORES.get(cadena)
        if not base:
            return None
        best = None
        for p in vtex_search(base, nombre, 0, 9, 10):
            valid = _valid_vtex(p, cadena)
            if valid and (best is None or valid[0] < best[2]):
                best = (p.get("productName", ""), p.get("brand", ""), valid[0])
        return best


@router.post("/catalog/optimizar")
def catalog_optimizar(body: dict):
    """Calcula la cadena optima y la distribucion de pagos para una lista de compras."""
    if not db.enabled():
        raise HTTPException(503, "DB not configured")
    medios_ids = body.get("medios_pago_ids", [])
    with db.cursor() as cur:
        cur.execute("SELECT DISTINCT cadena FROM vtex_productos")
        cadenas = [r[0] for r in cur.fetchall() if r[0]]
        promo_sql = ("SELECT cadena,banco,tarjeta,descuento_pct,dia_semana,tope_reintegro,medio_pago_id "
                     "FROM promos_bancarias")
        # Solo las promos de los medios de pago que el usuario tiene (igual que el tour):
        # sin medios elegidos no se aplica ningun descuento, en vez de todos los bancos.
        if medios_ids:
            cur.execute(promo_sql + " WHERE medio_pago_id IN %s", (tuple(medios_ids),))
            promos = cur.fetchall()
        else:
            promos = []
        return optimize(
            productos=body.get("productos", []), cadenas=cadenas, promos=promos, lookup=_DbLookup(cur),
            dia=body.get("dia_semana", ""), tarjetas_sel=body.get("tarjetas_seleccionadas", {}),
            cadenas_filter=body.get("cadenas", []),
        )


# --- Tour de compras ---------------------------------------------------------------------

def _norm_day(d: str) -> str:
    from api.voice_parser import normalize
    d = normalize(d or "")
    return d[:-1] if d.endswith("s") and d not in ("lunes", "martes", "miercoles", "jueves", "viernes") else d


def _own_promos_for(promos: list[dict], cadena: str, dia: str) -> list[tuple]:
    """Promos cargadas por el usuario en la app: {medio, cadenas, dias, pct, tope}."""
    from api.voice_parser import normalize
    out = []
    for p in promos or []:
        try:
            pct = float(p.get("pct") or 0)
        except (TypeError, ValueError):
            continue
        if pct <= 0 or pct > 100:
            continue
        cadenas = [normalize(c) for c in p.get("cadenas") or []]
        if cadenas and normalize(cadena) not in cadenas:
            continue
        dias = [_norm_day(d) for d in p.get("dias") or []]
        if dias and dia and _norm_day(dia) not in dias:
            continue
        tope = p.get("tope")
        if p.get("compartido") and tope:
            continue  # va como promo compartida (ver _shared_own_promos)
        out.append((str(p.get("medio") or "Mi promo"), None, pct, None, float(tope) if tope else None))
    return out


def _shared_own_promos(promos: list[dict], cadenas: list[str], dia: str) -> list[dict]:
    """Promos propias con UN tope para todos los supers (ej: Naranja X, tope semanal)."""
    from api.voice_parser import normalize
    out = []
    for p in promos or []:
        if not (p.get("compartido") and p.get("tope")):
            continue
        try:
            pct, tope = float(p.get("pct") or 0), float(p.get("tope"))
        except (TypeError, ValueError):
            continue
        if pct <= 0 or pct > 100 or tope <= 0:
            continue
        dias = [_norm_day(d) for d in p.get("dias") or []]
        if dias and dia and _norm_day(dia) not in dias:
            continue
        wanted = {normalize(c) for c in p.get("cadenas") or []}
        chains = {c for c in cadenas if not wanted or normalize(c) in wanted}
        if chains:
            out.append({"medio": str(p.get("medio") or "Mi promo"), "pct": pct, "tope": tope, "cadenas": chains})
    return out


class _NoRealtimeLookup(_DbLookup):
    def realtime(self, cadena, nombre):
        return None


@router.post("/catalog/cerca")
def catalog_cerca(body: dict):
    """Precios de gondola de la lista en las sucursales cercanas (SEPA). Ver api/cerca.py.
    Body: lat, lng, productos [{key, nombre, cantidad, unidad}], radio_km (1 a 15, 5 por defecto)."""
    from api import cerca

    try:
        lat, lng = float(body.get("lat")), float(body.get("lng"))
    except (TypeError, ValueError):
        raise HTTPException(400, "Falta la ubicación")
    if not (-56 <= lat <= -21 and -74 <= lng <= -53):
        raise HTTPException(400, "Por ahora solo hay precios de sucursales de Argentina")
    productos = [p for p in (body.get("productos") or []) if (p.get("nombre") or "").strip()]
    if not productos:
        raise HTTPException(400, "La lista está vacía")
    if len(productos) > cerca.MAX_PRODUCTOS:
        raise HTTPException(400, f"La lista es demasiado larga (máximo {cerca.MAX_PRODUCTOS} productos)")
    for i, p in enumerate(productos):
        p.setdefault("key", str(i))
    radio = min(15.0, max(1.0, float(body.get("radio_km") or 5.0)))
    try:
        return cerca.armar(sepa_get, lat, lng, productos, radio)
    except cerca.SepaNoResponde:
        raise HTTPException(502, "Precios Claros no está respondiendo. Probá de nuevo en un rato.")


def _cerca_productos(body: dict) -> list[dict]:
    from api import cerca
    productos = [p for p in (body.get("productos") or []) if (p.get("nombre") or "").strip()]
    if not productos:
        raise HTTPException(400, "La lista está vacía")
    if len(productos) > cerca.MAX_PRODUCTOS:
        raise HTTPException(400, f"La lista es demasiado larga (máximo {cerca.MAX_PRODUCTOS} productos)")
    for i, p in enumerate(productos):
        p.setdefault("key", str(i))
        p["key"] = str(p["key"])
    return productos


@router.post("/catalog/cerca/elegir")
def catalog_cerca_elegir(body: dict):
    """Paso 1 cuando el telefono consulta SEPA: elige los envases a consultar de cada producto.
    Body: productos [{key, nombre}], resultados {key: [filas de /productos de SEPA]}."""
    from api import cerca
    productos = _cerca_productos(body)
    resultados = body.get("resultados") or {}
    if not isinstance(resultados, dict):
        raise HTTPException(400, "Formato inválido")
    return {"elegidos": cerca.elegir(productos, resultados)}


@router.post("/catalog/cerca/totales")
def catalog_cerca_totales(body: dict):
    """Paso 2: total de la lista en cada sucursal. Body: lat, lng, radio_km, sucursales (crudas de SEPA),
    productos [{key, nombre, cantidad, unidad}], elegidos (del paso 1), precios {id producto: {id sucursal: precio}}."""
    from api import cerca
    productos = _cerca_productos(body)
    try:
        lat, lng = float(body.get("lat")), float(body.get("lng"))
    except (TypeError, ValueError):
        raise HTTPException(400, "Falta la ubicación")
    radio = min(15.0, max(1.0, float(body.get("radio_km") or 5.0)))
    sucs = cerca.filtrar_sucursales(body.get("sucursales") or [], lat, lng, radio)
    precios = {str(k): {str(s): float(v) for s, v in (m or {}).items()} for k, m in (body.get("precios") or {}).items()}
    return cerca.totales_desde(sucs, productos, body.get("elegidos") or {}, precios, radio)


@router.post("/catalog/tour")
def catalog_tour(body: dict):
    """Reparte la lista entre varios supers para aprovechar los topes de descuento.
    Ver api/tour.py. Body: productos [{key, producto_id, nombre, cantidad, unidad}], dia_semana,
    medios_pago_ids, tarjetas_seleccionadas, promos_ids, promos_propias, cadenas, excluidas, fijados,
    max_supers, ahorro_minimo_por_super."""
    from api.optimizer import _pick_for_chain, card_ok, promo_applies, units_needed
    from api.tour import Offer, plan_tour

    if not db.enabled():
        raise HTTPException(503, "DB not configured")
    productos = body.get("productos") or []
    if not productos:
        raise HTTPException(400, "La lista está vacía")
    if len(productos) > 80:
        raise HTTPException(400, "La lista es demasiado larga (máximo 80 productos)")
    for i, p in enumerate(productos):
        p.setdefault("key", str(i))
    dia = body.get("dia_semana", "")
    medios_ids = body.get("medios_pago_ids") or []
    tarjetas_sel = body.get("tarjetas_seleccionadas") or {}
    allowed = set(body.get("cadenas") or [])

    with db.cursor() as cur:
        cur.execute("SELECT DISTINCT cadena FROM vtex_productos")
        cadenas = sorted(r[0] for r in cur.fetchall() if r[0] and (not allowed or r[0] in allowed))
        db_promos = []
        # Promos de la base que cuentan: las de los medios de pago elegidos y las que el usuario
        # marco como "La tengo" (promos_ids). Sin ninguna de las dos, solo cuentan las propias.
        promo_ids = [int(i) for i in (body.get("promos_ids") or []) if str(i).isdigit()]
        conds, params = [], []
        if medios_ids:
            conds.append("medio_pago_id IN %s")
            params.append(tuple(medios_ids))
        if promo_ids:
            conds.append("id IN %s")
            params.append(tuple(promo_ids))
        if conds:
            cur.execute("SELECT cadena,banco,tarjeta,descuento_pct,dia_semana,tope_reintegro,medio_pago_id "
                        "FROM promos_bancarias WHERE " + " OR ".join(conds), params)
            db_promos = cur.fetchall()
        lookup = _NoRealtimeLookup(cur)
        offers: dict = {p["key"]: {} for p in productos}
        missing = []
        for p in productos:
            for c in cadenas:
                pick = _pick_for_chain(c, p, lookup)
                if pick:
                    offers[p["key"]][c] = Offer(pick["nombre"], pick["marca"], float(pick["precio"]),
                                                float(pick["cantidad"]))
                elif (p.get("producto_id") in (None, "", "cualquier_marca")
                      and c in VTEX_REALTIME_STORES and (p.get("nombre") or "").strip()):
                    missing.append((p, c))

    # Lo que no esta en la base se busca en vivo, en paralelo y con tiempo limite
    if missing:
        futures = {_executor.submit(_DbLookup(None).realtime, c, p["nombre"]): (p, c) for p, c in missing[:40]}
        for fut, (p, c) in futures.items():
            try:
                rt = fut.result(timeout=12)
            except Exception:
                rt = None
            if rt:
                qty = units_needed(rt[0], p.get("cantidad", 1) or 1, p.get("unidad") or "")
                offers[p["key"]][c] = Offer(rt[0], rt[1], float(rt[2]), float(qty))

    own = body.get("promos_propias") or []
    promos_by_chain = {}
    for c in cadenas:
        lst = [(r[1], r[2], r[3], r[4], r[5]) for r in db_promos
               if r[0] == c and promo_applies(r[4], dia) and card_ok(r[2], r[6], tarjetas_sel)]
        lst += _own_promos_for(own, c, dia)
        if lst:
            promos_by_chain[c] = lst

    try:
        max_supers = int(body.get("max_supers") or 3)
        ahorro_min = float(body.get("ahorro_minimo_por_super") if body.get("ahorro_minimo_por_super") is not None
                           else 2000)
    except (TypeError, ValueError):
        raise HTTPException(400, "Parámetros inválidos")
    items = [{"key": p["key"], "nombre": p.get("nombre", "")} for p in productos]
    shared = _shared_own_promos(own, cadenas, dia)
    result = plan_tour(items, offers, promos_by_chain, max_stores=max(1, min(max_supers, 6)),
                       min_saving_per_store=max(0.0, ahorro_min),
                       pinned=body.get("fijados") or {}, excluded=body.get("excluidas") or [],
                       shared_promos=shared)
    result["dia"] = dia
    result["cadenasConsideradas"] = cadenas
    result["promosAplicadas"] = {c: [{"medio": p[0], "tarjeta": p[1], "pct": p[2], "tope": p[4]} for p in lst]
                                 for c, lst in promos_by_chain.items()}
    for g in shared:
        for c in g["cadenas"]:
            result["promosAplicadas"].setdefault(c, []).append(
                {"medio": g["medio"], "tarjeta": None, "pct": g["pct"], "tope": g["tope"], "compartido": True})
    return result
