"""Tour de compras: reparte una lista entre varios supermercados para pagar lo menos posible,
aprovechando el tope de descuento de cada promo ("25% con tope $9.500" = conviene gastar
hasta $38.000 en ese super) y mandando el resto a donde sea mas barato.

Logica pura: recibe las ofertas (precio de cada producto en cada cadena) y las promos ya
filtradas por dia y medio de pago.

Algoritmo: para cada combinacion de hasta `max_stores` cadenas se reparte la lista con
busqueda local (mover un producto a otra cadena o intercambiar dos) mientras baje el total,
calculando el costo exacto de cada cadena con sus promos y topes. Se elige la mejor
combinacion, pero solo se suma un super mas si ahorra al menos `min_saving_per_store`.
"""
from dataclasses import dataclass, field
from itertools import combinations

from api.optimizer import apply_discounts

MAX_ITEMS_FOR_SWAPS = 60


@dataclass
class Offer:
    nombre: str        # producto concreto en esa cadena
    marca: str
    precio: float      # precio unitario
    cantidad: float    # unidades a comprar

    @property
    def total(self) -> float:
        return self.precio * self.cantidad


@dataclass
class Plan:
    chains: tuple
    assign: dict = field(default_factory=dict)   # item key -> cadena
    missing: list = field(default_factory=list)  # items sin oferta en estas cadenas
    cost: float = float("inf")


class _CostModel:
    """Costo de comprar `subtotal` en cada cadena con sus promos.

    Las promos comunes son por cadena. Las compartidas (`shared`) tienen UN tope para todos los
    supers (ej: Naranja X 25% con tope $9.500 por semana en cualquier super adherido): ahi el
    costo ya no se puede calcular cadena por cadena y se evalua el reparto completo."""

    def __init__(self, promos_by_chain: dict[str, list[tuple]], shared: list[dict] | None = None):
        self.promos = promos_by_chain
        self.shared = [g for g in (shared or []) if g.get("pct", 0) > 0 and g.get("tope")]
        self._cache: dict[tuple, float] = {}
        self._total_cache: dict[tuple, float] = {}

    @property
    def has_shared(self) -> bool:
        return bool(self.shared)

    def discount(self, chain: str, subtotal: float) -> float:
        promos = self.promos.get(chain)
        if not promos or subtotal <= 0:
            return 0.0
        key = (chain, round(subtotal, 2))
        if key not in self._cache:
            self._cache[key] = sum(p["ahorro"] for p in apply_discounts(subtotal, promos))
        return self._cache[key]

    def cost(self, chain: str, subtotal: float) -> float:
        return subtotal - self.discount(chain, subtotal)

    def allocate(self, sums: dict[str, float]) -> dict[str, list[dict]]:
        """Pagos de cada cadena, repartiendo el tope de las promos compartidas."""
        if not self.shared:
            return {c: apply_discounts(s, self.promos.get(c, [])) for c, s in sums.items() if s > 0}
        budget = {i: float(g["tope"]) for i, g in enumerate(self.shared)}
        top_shared = max(g["pct"] for g in self.shared)

        def fallback(c):  # las cadenas con peor alternativa propia usan primero el tope compartido
            return max((p[2] for p in self.promos.get(c, []) if p[2] < top_shared), default=0)

        out = {}
        for c in sorted((c for c, s in sums.items() if s > 0), key=lambda c: (fallback(c), c)):
            promos = list(self.promos.get(c, []))
            for i, g in enumerate(self.shared):
                if c in g["cadenas"] and budget[i] > 0.005:
                    promos.append((g["medio"], None, g["pct"], None, budget[i], i))
            pagos = apply_discounts(sums[c], promos)
            for pg in pagos:
                if "grupo" in pg:
                    budget[pg["grupo"]] -= pg["ahorro"]
            out[c] = pagos
        return out

    def total(self, sums: dict[str, float]) -> float:
        if not self.shared:
            return sum(self.cost(c, s) for c, s in sums.items())
        key = tuple(sorted((c, round(s, 2)) for c, s in sums.items()))
        if key not in self._total_cache:
            pagos = self.allocate(sums)
            self._total_cache[key] = sum(sums.values()) - sum(
                pg["ahorro"] for lst in pagos.values() for pg in lst)
        return self._total_cache[key]

    def delta(self, sums: dict[str, float], changes: dict[str, float]) -> float:
        """Cuanto cambia el total si las cadenas de `changes` pasan a esos subtotales."""
        if not self.shared:
            return sum(self.cost(c, n) - self.cost(c, sums[c]) for c, n in changes.items())
        return self.total({**sums, **changes}) - self.total(sums)

    def shared_left(self, sums: dict[str, float]) -> dict[int, float]:
        """Tope que queda sin usar de cada promo compartida."""
        used = {i: 0.0 for i in range(len(self.shared))}
        for lst in self.allocate(sums).values():
            for pg in lst:
                if "grupo" in pg:
                    used[pg["grupo"]] += pg["ahorro"]
        return {i: max(0.0, float(g["tope"]) - used[i]) for i, g in enumerate(self.shared)}


def _solve_subset(chains: tuple, keys: list, offers: dict, model: _CostModel, pinned: dict) -> Plan:
    """Busqueda local desde varios repartos iniciales; se queda con el mejor."""
    import random
    rnd = random.Random(7)

    def max_pct(c):
        own = [p[2] for p in model.promos.get(c, [])] + [g["pct"] for g in model.shared if c in g["cadenas"]]
        return max(own, default=0) / 100

    starts = [
        lambda k, avail: min(avail, key=lambda c: offers[k][c].total),                      # mas barato
        lambda k, avail: min(avail, key=lambda c: offers[k][c].total * (1 - max_pct(c))),  # con descuento
    ] + [lambda k, avail: rnd.choice(avail) for _ in range(4 if len(chains) > 1 else 0)]  # al azar
    best = None
    for start in starts:
        plan = _local_search(chains, keys, offers, model, pinned, start)
        if best is None or plan.cost < best.cost - 1e-9:
            best = plan
    return best


def _local_search(chains: tuple, keys: list, offers: dict, model: _CostModel, pinned: dict, start) -> Plan:
    plan = Plan(chains=chains)
    sums = {c: 0.0 for c in chains}
    movable = []
    for k in keys:
        avail = [c for c in chains if c in offers[k]]
        if k in pinned:
            if pinned[k] in avail:
                plan.assign[k] = pinned[k]
                sums[pinned[k]] += offers[k][pinned[k]].total
            else:
                plan.missing.append(k)
            continue
        if not avail:
            plan.missing.append(k)
            continue
        best = start(k, avail)
        plan.assign[k] = best
        sums[best] += offers[k][best].total
        movable.append(k)

    improved = True
    rounds = 0
    while improved and rounds < 50:
        improved = False
        rounds += 1
        # 1) mover un producto a otra cadena
        for k in movable:
            src = plan.assign[k]
            best_gain, best_dst = 1e-6, None
            for dst in chains:
                if dst == src or dst not in offers[k]:
                    continue
                a, b = offers[k][src].total, offers[k][dst].total
                delta = model.delta(sums, {src: sums[src] - a, dst: sums[dst] + b})
                if -delta > best_gain:
                    best_gain, best_dst = -delta, dst
            if best_dst:
                sums[src] -= offers[k][src].total
                sums[best_dst] += offers[k][best_dst].total
                plan.assign[k] = best_dst
                improved = True
        # 2) intercambiar dos productos de cadenas distintas
        if not improved and len(movable) <= MAX_ITEMS_FOR_SWAPS and len(chains) > 1:
            for i, k1 in enumerate(movable):
                for k2 in movable[i + 1:]:
                    c1, c2 = plan.assign[k1], plan.assign[k2]
                    if c1 == c2 or c2 not in offers[k1] or c1 not in offers[k2]:
                        continue
                    n1 = sums[c1] - offers[k1][c1].total + offers[k2][c1].total
                    n2 = sums[c2] - offers[k2][c2].total + offers[k1][c2].total
                    delta = model.delta(sums, {c1: n1, c2: n2})
                    if delta < -1e-6:
                        sums[c1], sums[c2] = n1, n2
                        plan.assign[k1], plan.assign[k2] = c2, c1
                        improved = True
        # 3) cadena de dos movimientos: k1 pasa de s a d y k2 pasa de d a e (e != s). Sirve para
        #    "hacer lugar" bajo un tope: cada movimiento solo empeora, los dos juntos mejoran.
        if not improved and len(movable) <= MAX_ITEMS_FOR_SWAPS and len(chains) > 2:
            for k1 in movable:
                s = plan.assign[k1]
                for d in chains:
                    if d == s or d not in offers[k1]:
                        continue
                    for k2 in movable:
                        if k2 == k1 or plan.assign[k2] != d:
                            continue
                        for e in chains:
                            if e in (s, d) or e not in offers[k2]:
                                continue
                            ns = sums[s] - offers[k1][s].total
                            nd = sums[d] + offers[k1][d].total - offers[k2][d].total
                            ne = sums[e] + offers[k2][e].total
                            delta = model.delta(sums, {s: ns, d: nd, e: ne})
                            if delta < -1e-6:
                                sums[s], sums[d], sums[e] = ns, nd, ne
                                plan.assign[k1], plan.assign[k2] = d, e
                                improved = True
                                break
                        if improved:
                            break
                    if improved:
                        break
                if improved:
                    break
    plan.cost = model.total(sums)
    return plan


def plan_tour(items: list[dict], offers: dict, promos_by_chain: dict[str, list[tuple]],
              max_stores: int = 3, min_saving_per_store: float = 2000.0,
              pinned: dict | None = None, excluded: list | None = None,
              shared_promos: list[dict] | None = None) -> dict:
    """
    items: [{"key", "nombre", ...}] en el orden de la lista.
    offers: {key: {cadena: Offer}}.
    promos_by_chain: {cadena: [(medio, tarjeta, pct, dia, tope), ...]} ya filtradas.
    shared_promos: [{"medio", "pct", "tope", "cadenas": set}] promos con un solo tope para todos los supers.
    pinned: {key: cadena} productos que el usuario fijo en un super.
    """
    pinned = dict(pinned or {})
    excluded = set(excluded or [])
    keys = [i["key"] for i in items]
    by_key = {i["key"]: i for i in items}
    chains = sorted({c for k in keys for c in offers.get(k, {}) if c not in excluded})
    offers = {k: {c: o for c, o in offers.get(k, {}).items() if c not in excluded} for k in keys}
    model = _CostModel(promos_by_chain, shared_promos)
    sin_precio = [k for k in keys if not offers[k]]
    keys_ok = [k for k in keys if offers[k]]

    # Los supers fijados tienen que estar en el tour (si el super fue excluido, se ignora el pin)
    pinned = {k: c for k, c in pinned.items() if c in chains and k in offers and c in offers[k]}
    must = set(pinned.values())
    max_stores = max(1, min(max_stores, len(chains))) if chains else 0
    max_stores = max(max_stores, len(must))

    best_by_k: dict[int, Plan] = {}
    for k in range(1, max_stores + 1):
        for subset in combinations(chains, k):
            if not must.issubset(subset):
                continue
            plan = _solve_subset(subset, keys_ok, offers, model, pinned)
            cur = best_by_k.get(k)
            if cur is None or (len(plan.missing), plan.cost) < (len(cur.missing), cur.cost):
                best_by_k[k] = plan

    if not best_by_k:
        return _result(None, items, offers, model, by_key, sin_precio, best_single=None)

    # Menos supers salvo que uno mas ahorre lo suficiente (y nunca dejar productos afuera)
    ks = sorted(best_by_k)
    chosen = best_by_k[ks[0]]
    for k in ks[1:]:
        cand = best_by_k[k]
        if len(cand.missing) < len(chosen.missing):
            chosen = cand
        elif len(cand.missing) == len(chosen.missing) and \
                cand.cost < chosen.cost - min_saving_per_store * (k - len(chosen.chains)):
            chosen = cand
    return _result(chosen, items, offers, model, by_key, sin_precio, best_single=best_by_k.get(1))


def _result(plan: Plan | None, items, offers, model: _CostModel, by_key, sin_precio, best_single) -> dict:
    stores = []
    total_original = total_final = 0.0
    if plan:
        assigned = {c: [i["key"] for i in items if plan.assign.get(i["key"]) == c] for c in plan.chains}
        sums = {c: sum(offers[k][c].total for k in ks) for c, ks in assigned.items() if ks}
        allocation = model.allocate(sums)
        left = model.shared_left(sums) if model.has_shared else {}
        for chain in plan.chains:
            ks = assigned[chain]
            if not ks:
                continue
            productos = [{
                "key": k, "busqueda": by_key[k].get("nombre", ""), "nombre": offers[k][chain].nombre,
                "marca": offers[k][chain].marca, "precio": round(offers[k][chain].precio, 2),
                "cantidad": offers[k][chain].cantidad, "subtotal": round(offers[k][chain].total, 2),
            } for k in ks]
            subtotal = sum(p["subtotal"] for p in productos)
            pagos = [{k: v for k, v in pg.items() if k != "grupo"} for pg in allocation.get(chain, [])] or [
                {"medioPago": "Cualquier medio", "tarjeta": None, "monto": round(subtotal, 2),
                 "descuentoPct": 0, "ahorro": 0, "topeAplicado": False}]
            if not any(pg["ahorro"] for pg in pagos) and len(pagos) == 1:
                pagos[0]["medioPago"] = "Cualquier medio"
            ahorro = sum(p["ahorro"] for p in pagos)
            # "hasta $38.000": cuanto conviene gastar para usar todo el tope de la mejor promo
            options = [(p[0], p[1], p[2], p[4], None) for p in model.promos.get(chain, [])] + \
                      [(g["medio"], None, g["pct"], g["tope"], i) for i, g in enumerate(model.shared)
                       if chain in g["cadenas"]]
            best = max(options, key=lambda p: p[2]) if options else None
            promo = margen = None
            if best:
                compartido = best[4] is not None
                limite = round(best[3] / (best[2] / 100), 2) if best[3] and best[2] else None
                promo = {"medio": best[0], "tarjeta": best[1], "pct": best[2], "tope": best[3],
                         "gastoMaximoConDescuento": limite, "topeCompartido": compartido}
                if compartido:
                    margen = round(left.get(best[4], 0) / (best[2] / 100), 2)
                elif limite:
                    margen = round(max(0.0, limite - subtotal), 2)
            stores.append({
                "cadena": chain, "productos": productos, "subtotal": round(subtotal, 2),
                "descuento": round(ahorro, 2), "total": round(subtotal - ahorro, 2), "pagos": pagos,
                "promo": promo, "margenConDescuento": margen,
            })
            total_original += subtotal
            total_final += subtotal - ahorro

    def alternatives(k):
        return sorted(({"cadena": c, "nombre": o.nombre, "marca": o.marca, "precio": round(o.precio, 2),
                        "subtotal": round(o.total, 2)} for c, o in offers[k].items()), key=lambda a: a["subtotal"])

    comparacion = None
    if best_single and best_single.chains:
        c = best_single.chains[0]
        comparacion = {"cadena": c, "total": round(best_single.cost, 2),
                       "faltantes": [by_key[k].get("nombre", "") for k in best_single.missing]}
    return {
        "supers": stores,
        "totalOriginal": round(total_original, 2),
        "totalFinal": round(total_final, 2),
        "ahorro": round(total_original - total_final, 2),
        "faltantes": [by_key[k].get("nombre", "") for k in (plan.missing if plan else [])] +
                     [by_key[k].get("nombre", "") for k in sin_precio],
        "mejorUnSuper": comparacion,
        "alternativas": {i["key"]: alternatives(i["key"]) for i in items},
    }
