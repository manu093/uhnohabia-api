"""Compara precios del catalogo (API del backend) con los que muestra hoy la web de cada super.

Uso:  python scripts/verificar_precios.py [--por-cadena 15] [--api URL]

Toma una muestra de productos comunes por cadena, consulta el precio actual en la tienda
(API publica VTEX por productId; Coto por su buscador JSON) y reporta diferencias.
No necesita credenciales: solo lee la API publica del backend y las webs de los supers.
"""
import argparse
import random
import sys
import time
from collections import defaultdict

import requests

API = "https://colonial-albertine-pepin-5207cd9b.koyeb.app"
HEADERS = {"User-Agent": "Mozilla/5.0", "Accept": "application/json"}
VTEX = {
    "DIA": "https://diaonline.supermercadosdia.com.ar",
    "Jumbo": "https://www.jumbo.com.ar",
    "Disco": "https://www.disco.com.ar",
    "Carrefour": "https://www.carrefour.com.ar",
    "Changomas": "https://www.masonline.com.ar",
    "Vea": "https://www.vea.com.ar",
    "Josimar": "https://www.josimar.com.ar",
}
COTO = "https://www.coto.com.ar/sitios/cdigi/browse"
TERMINOS = ["leche", "yerba", "aceite", "arroz", "fideos", "azucar", "cafe", "galletitas",
            "detergente", "papel higienico", "gaseosa", "cerveza", "queso", "harina", "atun"]
TOLERANCIA = 0.02  # hasta 2% se considera igual (redondeos)


def catalogo(api: str, por_cadena: int) -> dict[str, list[dict]]:
    vistos, por = set(), defaultdict(list)
    for t in TERMINOS:
        try:
            for p in requests.get(f"{api}/catalog/productos", params={"q": t, "limit": 100}, timeout=30).json():
                if p["id"] not in vistos:
                    vistos.add(p["id"])
                    por[p["cadena"]].append(p)
        except (requests.RequestException, ValueError) as e:
            print(f"  ! catalogo '{t}': {e}", file=sys.stderr)
    rnd = random.Random(42)
    return {c: rnd.sample(ps, min(por_cadena, len(ps))) for c, ps in por.items()}


def precio_vtex(base: str, pid: str):
    r = requests.get(f"{base}/api/catalog_system/pub/products/search",
                     params={"fq": f"productId:{pid}"}, headers=HEADERS, timeout=20)
    data = r.json() if r.status_code in (200, 206) else []
    if not data:
        return None, "no está en la web"
    offer = data[0]["items"][0]["sellers"][0]["commertialOffer"]
    if int(offer.get("AvailableQuantity", 0)) <= 0:
        return float(offer.get("Price") or 0), "sin stock"
    return float(offer["Price"]), None


def precio_coto(nombre: str, pid: str):
    r = requests.get(COTO, params={"_dyncharset": "utf-8", "Dy": "1", "Ntt": nombre, "Nty": "1",
                                   "Ntk": "product.displayName", "format": "json",
                                   "pushSite": "CotoDigital"}, headers=HEADERS, timeout=20)
    if r.status_code != 200:
        return None, f"HTTP {r.status_code}"
    raw_id = pid.removeprefix("Coto_")

    def buscar(obj):
        if isinstance(obj, dict):
            attrs = obj.get("attributes")
            # El precio esta en el sub-registro del SKU (el del producto no lo trae).
            if (isinstance(attrs, dict) and "sku.activePrice" in attrs
                    and attrs.get("product.repositoryId", [""])[0] == raw_id):
                return attrs
            for v in obj.values():
                if (x := buscar(v)) is not None:
                    return x
        elif isinstance(obj, list):
            for v in obj:
                if (x := buscar(v)) is not None:
                    return x
        return None

    attrs = buscar(r.json())
    if not attrs:
        return None, "no está en la web"
    try:
        return float(attrs.get("sku.activePrice", ["0"])[0]), None
    except ValueError:
        return None, "precio ilegible"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--por-cadena", type=int, default=15)
    ap.add_argument("--api", default=API)
    args = ap.parse_args()

    try:
        status = requests.get(f"{args.api}/catalog/status", timeout=30).json()
        print(f"Ultima actualizacion del catalogo: {status.get('lastRun')}  ({status.get('totalProducts')} productos)\n")
    except (requests.RequestException, ValueError):
        pass

    muestra = catalogo(args.api, args.por_cadena)
    resumen, peores = {}, []
    for cadena in sorted(muestra):
        ok = dif = falta = 0
        desvios = []
        for p in muestra[cadena]:
            try:
                if cadena in VTEX:
                    web, problema = precio_vtex(VTEX[cadena], p["id"].split("_", 1)[1])
                elif cadena == "Coto":
                    web, problema = precio_coto(p["nombre"], p["id"])
                else:
                    continue
            except (requests.RequestException, ValueError, KeyError, IndexError) as e:
                web, problema = None, f"error: {type(e).__name__}"
            time.sleep(0.4)  # no saturar las webs
            if problema and not web:
                falta += 1
                peores.append((999, cadena, p["nombre"], p["precio"], None, problema))
                continue
            d = (web - p["precio"]) / p["precio"] if p["precio"] else 0
            desvios.append(d)
            if abs(d) <= TOLERANCIA and not problema:
                ok += 1
            else:
                dif += 1
                peores.append((abs(d), cadena, p["nombre"], p["precio"], web, problema or ""))
        n = ok + dif + falta
        med = sorted(desvios)[len(desvios) // 2] if desvios else 0
        resumen[cadena] = (n, ok, dif, falta, med)

    print(f"{'Cadena':<11}{'Muestra':>8}{'Igual':>7}{'Distinto':>9}{'No esta':>8}{'Desvio mediano':>16}")
    for c, (n, ok, dif, falta, med) in resumen.items():
        print(f"{c:<11}{n:>8}{ok:>7}{dif:>9}{falta:>8}{med:>+15.1%}")

    print("\nMayores diferencias de precio (catalogo -> web hoy):")
    for d, c, nom, cat, web, prob in sorted((x for x in peores if x[4]), reverse=True)[:20]:
        web_s = f"${web:,.0f}".replace(",", ".") if web else "-"
        dd = f"{(web - cat) / cat:+.0%}" if web else ""
        print(f"  {c:<10} {nom[:48]:<48} ${cat:,.0f}".replace(",", ".") + f" -> {web_s} {dd} {prob}")
    faltan = [x for x in peores if not x[4]]
    if faltan:
        print(f"\nNo encontrados en la web hoy ({len(faltan)}):")
        for _, c, nom, cat, _, prob in faltan[:15]:
            print(f"  {c:<10} {nom[:48]:<48} {prob}")


if __name__ == "__main__":
    main()
