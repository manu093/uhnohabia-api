import json
from datetime import date

from api.promo_sources import parse_dia_promos

NX_TERMS = ("PROMOCIÓN VÁLIDA LOS DÍAS MARTES DE LOS MESES DE NOVIEMBRE Y DICIEMBRE DE 2026. "
            "REINTEGRO CON TARJETA DE CRÉDITO NARANJAX SEGÚN EL PLAN DEL USUARIO: (1) PLAN INICIAL: 20% DE "
            "DESCUENTO CON TOPE DE $3.000 POR SEMANA. (2) PLAN TURBO: 25% DE DESCUENTO CON TOPE DE $9.500 POR "
            "SEMANA. (3) PLAN ÉPICO: 30% DE DESCUENTO CON TOPE DE $12.000 POR SEMANA.")


def _item(title, terms, days, banks, active=True):
    week = ["monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday"]
    return {"__editorItemTitle": title, "displayData": {"cardImage": "x.jpg"}, "active": active,
            "daysToShow": {**{d: d in days for d in week}, "all": True},
            "associatedBanks": [{"__editorItemTitle": b} for b in banks], "terms": terms}


def _page(items):
    return "<html><script>window.__STATE__ = {\"promos\": " + json.dumps(items, ensure_ascii=False, separators=(",", ":")) + "}</script></html>"


def test_parse_dia_promos():
    items = [
        _item("Naranja 25%", NX_TERMS, ["tuesday"], ["Naranja", "Naranja"]),
        _item("Naranja 30%", NX_TERMS, ["tuesday"], ["Naranja"]),
        _item("Banco del Sol", "VÁLIDA TODOS LOS MARTES, DESDE EL 01/10/2026 HASTA EL 31/12/2026. EL BENEFICIO "
              "CONSISTIRÁ EN UN 25% (VEINTICINCO POR CIENTO) DE REINTEGRO, CON UN TOPE DE $10.000 (PESOS DIEZ MIL)",
              ["tuesday"], ["Banco del Sol"]),
        _item("Viejo", "VIGENTE DEL 01/01/2026 AL 31/05/2026. 15% DE REINTEGRO SIN TOPE", ["monday"], ["X"]),
        _item("Apagada", "20% DE DESCUENTO", ["monday"], ["Y"], active=False),
        _item("3 cuotas", "3 CUOTAS SIN INTERÉS", ["monday"], ["Z"]),
        _item("Club", "10% DE DESCUENTO SIN TOPE", [], ["Club DIA"]),
    ]
    rows = {r["clave"]: r for r in parse_dia_promos(_page(items), date(2026, 12, 8))}
    nx = rows["dia:naranja x:25:martes:9500"]
    assert (nx["banco"], nx["pct"], nx["tope"], nx["dia"], nx["cadena"]) == ("Naranja X", 25, 9500, "Martes", "DIA")
    assert "Tope semanal" in nx["condiciones"]
    assert rows["dia:naranja x:30:martes:12000"]["tope"] == 12000
    sol = rows["dia:banco del sol:25:martes:10000"]
    assert sol["hasta"] == "2026-12-31" and sol["tope"] == 10000
    assert rows["dia:club dia:10:todos:0"]["dia"] is None
    assert len(rows) == 4  # sin la vencida, la apagada ni la de cuotas
