import itertools
import random

import pytest

from api.tour import Offer, plan_tour


def promo(pct, tope=None, medio="Naranja X"):
    return (medio, None, pct, "Martes", tope)


def offers_from(prices):
    """prices: {key: {cadena: precio}} -> offers con cantidad 1"""
    return {k: {c: Offer(f"{k} {c}", "M", p, 1) for c, p in d.items()} for k, d in prices.items()}


def items(keys):
    return [{"key": k, "nombre": k} for k in keys]


def test_fill_the_cap_and_send_the_rest_to_the_cheapest():
    # A: 25% con tope $1000 (conviene hasta $4000). B: sin promo pero 10% mas barato.
    keys = [f"p{i}" for i in range(6)]
    prices = {k: {"A": 1000, "B": 900} for k in keys}
    r = plan_tour(items(keys), offers_from(prices), {"A": [promo(25, 1000)]}, max_stores=2, min_saving_per_store=0)
    by = {s["cadena"]: s for s in r["supers"]}
    assert len(by["A"]["productos"]) == 4 and by["A"]["descuento"] == 1000
    assert len(by["B"]["productos"]) == 2
    assert r["totalFinal"] == 4800  # 3000 en A + 1800 en B
    assert by["A"]["promo"]["gastoMaximoConDescuento"] == 4000
    assert by["A"]["margenConDescuento"] == 0


def test_user_scenario_three_capped_promos_plus_cheaper_store():
    # Martes: Naranja X 25% tope 9500 en Changomas, DIA y Coto. Carrefour sin descuento pero mas barato.
    random.seed(1)
    keys = [f"p{i}" for i in range(24)]
    prices = {}
    for k in keys:
        base = random.randint(2000, 9000)
        prices[k] = {"Changomas": base * 1.05, "DIA": base * 1.04, "Coto": base * 1.06, "Carrefour": base}
    nx = [promo(25, 9500)]
    r = plan_tour(items(keys), offers_from(prices), {"Changomas": nx, "DIA": nx, "Coto": nx},
                  max_stores=4, min_saving_per_store=0)
    by = {s["cadena"]: s for s in r["supers"]}
    assert set(by) == {"Changomas", "DIA", "Coto", "Carrefour"}
    for c in ("Changomas", "DIA", "Coto"):
        assert by[c]["descuento"] == 9500            # tope completo en los tres
        assert by[c]["subtotal"] >= 38000
    assert r["ahorro"] == 3 * 9500
    assert r["totalFinal"] < r["mejorUnSuper"]["total"]


def test_extra_store_only_if_it_saves_enough():
    keys = ["a", "b"]
    prices = {"a": {"A": 1000, "B": 990}, "b": {"A": 1000, "B": 1010}}
    one = plan_tour(items(keys), offers_from(prices), {}, max_stores=2, min_saving_per_store=500)
    assert len(one["supers"]) == 1
    two = plan_tour(items(keys), offers_from(prices), {}, max_stores=2, min_saving_per_store=0)
    assert len(two["supers"]) == 2 and two["totalFinal"] == 1990


def test_coverage_beats_price():
    # "c" solo existe en B: aunque B sea caro, el tour tiene que incluirlo
    prices = {"a": {"A": 100, "B": 500}, "c": {"B": 300}}
    r = plan_tour(items(["a", "c"]), offers_from(prices), {}, max_stores=1, min_saving_per_store=0)
    assert r["supers"][0]["cadena"] == "B" and r["faltantes"] == []


def test_pinned_and_excluded():
    prices = {"a": {"A": 100, "B": 200, "C": 50}, "b": {"A": 100, "B": 200, "C": 300}}
    r = plan_tour(items(["a", "b"]), offers_from(prices), {}, max_stores=3, min_saving_per_store=0,
                  pinned={"b": "B"}, excluded=["C"])
    assign = {p["key"]: s["cadena"] for s in r["supers"] for p in s["productos"]}
    assert assign == {"a": "A", "b": "B"}
    # pin a un super excluido se ignora
    r2 = plan_tour(items(["a"]), offers_from(prices), {}, pinned={"a": "C"}, excluded=["C"])
    assert r2["supers"][0]["cadena"] == "A"


def test_product_without_price_is_reported():
    r = plan_tour(items(["a", "x"]), offers_from({"a": {"A": 10}, "x": {}}), {})
    assert r["faltantes"] == ["x"]


def test_alternatives_sorted_by_price():
    r = plan_tour(items(["a"]), offers_from({"a": {"A": 30, "B": 10, "C": 20}}), {}, max_stores=1)
    assert [a["cadena"] for a in r["alternativas"]["a"]] == ["B", "C", "A"]


def _brute_force(keys, prices, promos, chains):
    from api.tour import _CostModel
    model = _CostModel(promos)
    best = float("inf")
    for combo in itertools.product(chains, repeat=len(keys)):
        sums = {}
        for k, c in zip(keys, combo):
            sums[c] = sums.get(c, 0) + prices[k][c]
        best = min(best, sum(model.cost(c, s) for c, s in sums.items()))
    return best


def test_local_search_matches_brute_force():
    rnd = random.Random(42)
    exact = 0
    trials = 150
    worst = 0.0
    for _ in range(trials):
        chains = ["A", "B", "C"]
        keys = [f"p{i}" for i in range(rnd.randint(3, 7))]
        prices = {k: {c: rnd.randint(500, 5000) for c in chains} for k in keys}
        promos = {}
        for c in chains:
            if rnd.random() < 0.7:
                promos[c] = [promo(rnd.choice([10, 15, 20, 25, 30]), rnd.choice([None, 500, 1000, 2000, 3000]))]
        r = plan_tour(items(keys), offers_from(prices), promos, max_stores=3, min_saving_per_store=0)
        opt = _brute_force(keys, prices, promos, chains)
        gap = (r["totalFinal"] - opt) / opt
        worst = max(worst, gap)
        exact += gap < 1e-6
    assert exact / trials >= 0.95, f"optimo en {exact}/{trials}"
    assert worst < 0.02, f"peor diferencia {worst:.2%}"


def test_own_promos_filter_by_chain_and_day():
    from api.routers.catalog import _own_promos_for
    promos = [
        {"medio": "Naranja X", "cadenas": ["Changomas", "DIA", "Coto"], "dias": ["Martes"], "pct": 25, "tope": 9500},
        {"medio": "MODO", "cadenas": [], "dias": ["Sábado"], "pct": 10, "tope": None},
        {"medio": "roto", "pct": "abc"},
        {"medio": "cero", "pct": 0},
    ]
    assert _own_promos_for(promos, "dia", "Martes") == [("Naranja X", None, 25.0, None, 9500.0)]
    assert _own_promos_for(promos, "Carrefour", "Martes") == []
    assert _own_promos_for(promos, "Jumbo", "Sábados") == [("MODO", None, 10.0, None, None)]
    assert _own_promos_for(promos, "Coto", "Miércoles") == []


# --- Promos con un solo tope para todos los supers (ej: Naranja X, tope semanal) ---

def nx_shared(chains, pct=25, tope=9500):
    return [{"medio": "Naranja X", "pct": pct, "tope": tope, "cadenas": set(chains)}]


def test_shared_cap_is_used_once_across_stores():
    random.seed(1)
    keys = [f"p{i}" for i in range(24)]
    prices = {}
    for k in keys:
        base = random.randint(2000, 9000)
        prices[k] = {"Changomas": base * 1.05, "DIA": base * 1.04, "Coto": base * 1.06, "Carrefour": base}
    r = plan_tour(items(keys), offers_from(prices), {}, max_stores=4, min_saving_per_store=0,
                  shared_promos=nx_shared(["Changomas", "DIA", "Coto"]))
    # Un solo tope de $9.500 en total, no uno por super
    assert r["ahorro"] == pytest.approx(9500, abs=0.05)
    by = {s["cadena"]: s for s in r["supers"]}
    con_promo = [s for s in r["supers"] if s["descuento"] > 0]
    assert sum(s["descuento"] for s in con_promo) == pytest.approx(9500, abs=0.05)
    for s in con_promo:
        assert s["promo"]["topeCompartido"] is True
        assert s["promo"]["gastoMaximoConDescuento"] == 38000
        assert s["margenConDescuento"] == 0
    assert "Carrefour" in by  # lo que no entra en el tope va al mas barato


def test_shared_cap_margin_is_global():
    keys = ["a", "b"]
    prices = {"a": {"A": 1000, "B": 1100}, "b": {"A": 1100, "B": 1000}}
    r = plan_tour(items(keys), offers_from(prices), {}, max_stores=2, min_saving_per_store=0,
                  shared_promos=nx_shared(["A", "B"], pct=10, tope=1000))
    # 10% sin llegar al tope: cada producto va a su super mas barato, ahorro 200
    assert r["ahorro"] == pytest.approx(200)
    for s in r["supers"]:
        assert s["margenConDescuento"] == pytest.approx((1000 - 200) / 0.10)


def _brute_force_shared(keys, prices, promos, shared, chains):
    from api.tour import _CostModel
    model = _CostModel(promos, shared)
    best = float("inf")
    for combo in itertools.product(chains, repeat=len(keys)):
        sums = {}
        for k, c in zip(keys, combo):
            sums[c] = sums.get(c, 0) + prices[k][c]
        best = min(best, model.total(sums))
    return best


def test_local_search_with_shared_cap_matches_brute_force():
    rnd = random.Random(7)
    exact, trials, worst = 0, 120, 0.0
    for _ in range(trials):
        chains = ["A", "B", "C"]
        keys = [f"p{i}" for i in range(rnd.randint(3, 7))]
        prices = {k: {c: rnd.randint(500, 5000) for c in chains} for k in keys}
        promos = {}
        for c in chains:
            if rnd.random() < 0.4:
                promos[c] = [promo(rnd.choice([10, 20, 30]), rnd.choice([None, 500, 1500]), medio="Banco")]
        shared = nx_shared(rnd.sample(chains, rnd.randint(1, 3)), pct=rnd.choice([15, 25]),
                           tope=rnd.choice([500, 1500, 3000]))
        r = plan_tour(items(keys), offers_from(prices), promos, max_stores=3, min_saving_per_store=0,
                      shared_promos=shared)
        opt = _brute_force_shared(keys, prices, promos, shared, chains)
        gap = (r["totalFinal"] - opt) / opt
        worst = max(worst, gap)
        exact += gap < 1e-6
    assert exact / trials >= 0.95, f"optimo en {exact}/{trials}"
    assert worst < 0.02, f"peor diferencia {worst:.2%}"


def test_shared_own_promos_from_request():
    from api.routers.catalog import _own_promos_for, _shared_own_promos
    promos = [{"medio": "Naranja X", "cadenas": ["Changomas", "DIA", "Coto"], "dias": ["Martes"],
               "pct": 25, "tope": 9500, "compartido": True}]
    assert _own_promos_for(promos, "DIA", "Martes") == []
    sh = _shared_own_promos(promos, ["Carrefour", "Changomas", "Coto", "DIA"], "Martes")
    assert sh == [{"medio": "Naranja X", "pct": 25.0, "tope": 9500.0, "cadenas": {"Changomas", "Coto", "DIA"}}]
    assert _shared_own_promos(promos, ["DIA"], "Jueves") == []
