from fastapi.testclient import TestClient

from api import cerca

# Dos DIA, un Jumbo, una Farmacity (no cuenta) y un DIA lejos.
SUCS = [
    {"id": "15-1-1", "banderaDescripcion": "Supermercados DIA", "sucursalNombre": "DIA 1", "lat": "-34.6000", "lng": "-58.4000", "direccion": "A 1", "localidad": "CABA"},
    {"id": "15-1-2", "banderaDescripcion": "Supermercados DIA", "sucursalNombre": "DIA 2", "lat": "-34.6010", "lng": "-58.4000", "direccion": "A 2", "localidad": "CABA"},
    {"id": "9-3-5", "banderaDescripcion": "Jumbo", "sucursalNombre": "Jumbo", "lat": "-34.6020", "lng": "-58.4000", "direccion": "B 1", "localidad": "CABA"},
    {"id": "2-1-7", "banderaDescripcion": "FARMACITY", "sucursalNombre": "Farma", "lat": "-34.6001", "lng": "-58.4000", "direccion": "C", "localidad": "CABA"},
    {"id": "15-1-9", "banderaDescripcion": "Supermercados DIA", "sucursalNombre": "DIA lejos", "lat": "-34.9000", "lng": "-58.4000", "direccion": "D", "localidad": "X"},
]
PRODS = {
    "leche": [
        {"id": "L1", "nombre": "Leche Entera La Serenisima 1 Lt", "marca": "LS", "precioMin": 2000, "cantSucursalesDisponible": 3},
        {"id": "L2", "nombre": "Leche Entera Dia 1 Lt", "marca": "DIA", "precioMin": 1800, "cantSucursalesDisponible": 2},
        {"id": "L3", "nombre": "Leche Entera Sachet 500 Ml", "marca": "X", "precioMin": 1100, "cantSucursalesDisponible": 1},
        {"id": "C1", "nombre": "Crema de Leche 200 Ml", "marca": "X", "precioMin": 900, "cantSucursalesDisponible": 3},
        {"id": "L4", "nombre": "Leche Chocolatada 1 Lt", "marca": "X", "precioMin": 1500, "cantSucursalesDisponible": 3},
    ],
}
PRECIOS = {  # id producto -> {sucursal id suelto: precio}
    "L1": {("15", "1", "1"): 2100, ("15", "1", "2"): 2100, ("9", "3", "5"): 2000},
    "L2": {("15", "1", "1"): 1800, ("15", "1", "2"): 1850},
    "L3": {("9", "3", "5"): 900},
}


def fake_get(path, params):
    if path == "/sucursales":
        return {"sucursales": SUCS if params.get("offset", 0) == 0 else []}
    if path == "/productos":
        ps = PRODS.get(params["string"], [])
        return {"total": len(ps), "productos": ps}
    if path == "/producto":
        rows = [{"comercioId": c, "banderaId": b, "id": i, "preciosProducto": {"precioLista": v}}
                for (c, b, i), v in PRECIOS.get(params["id_producto"], {}).items()]
        return {"sucursales": rows + [{"message": "sin precio"}]}
    return None


def test_sucursales_filtra_no_supers_y_lejanas():
    sucs = cerca.sucursales_cercanas(fake_get, -34.6, -58.4, 5)
    assert [s["id"] for s in sucs] == ["15-1-1", "15-1-2", "9-3-5"]
    assert sucs[0]["localidad"] == "Caba"


def test_elige_tamano_habitual_y_arma_totales():
    cerca._cache.clear()
    r = cerca.armar(fake_get, -34.6, -58.4, [{"key": "a", "nombre": "leche", "cantidad": 2},
                                              {"key": "b", "nombre": "yerba"}])
    assert r["faltantes"] == ["yerba"]
    por_id = {s["id"]: s for s in r["sucursales"]}
    # DIA 1: la de 1 L mas barata de la sucursal (la Dia), por 2
    dia = por_id["15-1-1"]["productos"][0]
    assert dia["nombre"] == "Leche Entera Dia 1 Lt" and dia["subtotal"] == 3600 and "equivalente" not in dia
    # Jumbo: prefiere el envase de 1 L aunque el de 500 ml rinda parecido; sin crema ni chocolatada
    jumbo = por_id["9-3-5"]["productos"][0]
    assert jumbo["nombre"] == "Leche Entera La Serenisima 1 Lt" and jumbo["subtotal"] == 4000
    # Ordenadas por total entre las que tienen los mismos productos
    assert [s["id"] for s in r["sucursales"]] == ["15-1-1", "15-1-2", "9-3-5"]


def test_otro_tamano_se_lleva_al_habitual():
    cerca._cache.clear()
    viejo = dict(PRECIOS)
    PRECIOS["L1"] = {("15", "1", "1"): 2100}
    PRECIOS["L2"] = {}
    try:
        r = cerca.armar(fake_get, -34.6, -58.4, [{"key": "a", "nombre": "leche"}])
    finally:
        PRECIOS.clear(); PRECIOS.update(viejo)
    jumbo = next(s for s in r["sucursales"] if s["id"] == "9-3-5")["productos"][0]
    assert jumbo["nombre"].endswith("500 Ml") and jumbo["subtotal"] == 1800 and jumbo["equivalente"] == "1 L"


def test_tamano_y_texto():
    assert cerca.tamano("Huevos Blancos X12 Map") == (12.0, "u")
    assert cerca.tamano("Huevos Color Maple") == (30.0, "u")
    assert cerca.tamano("Yerba 1 Kg") == (1000.0, "g")
    assert cerca.tamano_txt(1000.0, "g") == "1 kg" and cerca.tamano_txt(500.0, "ml") == "500 ml"


def test_endpoint_valida(monkeypatch):
    import main
    c = TestClient(main.app)
    assert c.post("/catalog/cerca", json={"productos": [{"nombre": "leche"}]}).status_code == 400
    assert c.post("/catalog/cerca", json={"lat": 40.7, "lng": -74.0, "productos": [{"nombre": "leche"}]}).status_code == 400
    assert c.post("/catalog/cerca", json={"lat": -34.6, "lng": -58.4, "productos": []}).status_code == 400
    monkeypatch.setattr("api.routers.catalog.sepa_get", fake_get)
    cerca._cache.clear()
    r = c.post("/catalog/cerca", json={"lat": -34.6, "lng": -58.4, "productos": [{"nombre": "leche"}]})
    assert r.status_code == 200 and r.json()["sucursales"][0]["cadena"] == "Supermercados DIA"


def test_sepa_caido_no_es_sin_sucursales(monkeypatch):
    import main
    c = TestClient(main.app)
    monkeypatch.setattr("api.routers.catalog.sepa_get", lambda path, params: None)
    cerca._cache.clear()
    r = c.post("/catalog/cerca", json={"lat": -34.6, "lng": -58.4, "productos": [{"nombre": "leche"}]})
    assert r.status_code == 502 and "Precios Claros" in r.json()["detail"]


def test_pasos_sueltos_dan_lo_mismo_que_armar():
    """El telefono trae los datos de SEPA y el servidor elige y suma: mismo resultado que armar()."""
    cerca._cache.clear()
    productos = [{"key": "a", "nombre": "leche", "cantidad": 2}, {"key": "b", "nombre": "yerba"}]
    directo = cerca.armar(fake_get, -34.6, -58.4, productos)
    sucs = cerca.filtrar_sucursales(SUCS, -34.6, -58.4, 5)
    assert [s["id"] for s in sucs] == ["15-1-1", "15-1-2", "9-3-5"]
    elegidos = cerca.elegir(productos, {"a": PRODS["leche"], "b": []})
    assert elegidos["b"]["candidatos"] == [] and elegidos["a"]["comun"] == [1000.0, "ml"]
    precio = {pid: {f"{c}-{b}-{i}": v for (c, b, i), v in m.items()} for pid, m in PRECIOS.items()}
    assert cerca.totales_desde(sucs, productos, elegidos, precio, 5.0) == directo


def test_endpoints_de_pasos():
    import main
    c = TestClient(main.app)
    r = c.post("/catalog/cerca/elegir", json={"productos": [{"key": 1, "nombre": "leche"}],
                                              "resultados": {"1": PRODS["leche"]}})
    assert r.status_code == 200
    elegidos = r.json()["elegidos"]
    assert [x["id"] for x in elegidos["1"]["candidatos"]][:2] == ["L2", "L1"]
    r = c.post("/catalog/cerca/totales", json={"lat": -34.6, "lng": -58.4, "sucursales": SUCS,
               "productos": [{"key": "1", "nombre": "leche"}], "elegidos": elegidos,
               "precios": {"L1": {"9-3-5": 2000}, "L2": {"15-1-1": 1800}}})
    assert r.status_code == 200
    assert [(s["id"], s["total"]) for s in r.json()["sucursales"]] == [("15-1-1", 1800.0), ("9-3-5", 2000.0)]
