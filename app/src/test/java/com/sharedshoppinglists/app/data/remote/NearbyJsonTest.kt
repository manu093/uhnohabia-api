package com.sharedshoppinglists.app.data.remote

import com.sharedshoppinglists.app.domain.model.TourItem
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class NearbyJsonTest : FunSpec({
    test("arma la lista de productos para el servidor") {
        val a = NearbyJson.productos(listOf(TourItem(key = "a", nombre = "leche", cantidad = 2.0, unidad = "")))
        a.getJSONObject(0).getString("nombre") shouldBe "leche"
        a.getJSONObject(0).getDouble("cantidad") shouldBe 2.0
    }
    test("elige supers cercanos, pocos por cadena y sin farmacias") {
        fun suc(id: String, b: String, lat: Double) = org.json.JSONObject().put("id", id).put("banderaDescripcion", b)
            .put("lat", "$lat").put("lng", "-58.4")
        val todas = listOf(suc("1", "Supermercados DIA", -34.600), suc("2", "Supermercados DIA", -34.601),
            suc("3", "Supermercados DIA", -34.602), suc("4", "Supermercados DIA", -34.603),
            suc("5", "FARMACITY", -34.6001), suc("6", "Jumbo", -34.604), suc("7", "Vea", -34.9))
        NearbyFilter.cercanas(todas, -34.6, -58.4, 5.0).map { it.getString("id") } shouldBe listOf("1", "2", "3", "6")
    }
    test("lee sucursales, productos, equivalente y faltantes") {
        val r = NearbyJson.parse("""{"sucursales":[{"id":"15-1-1","cadena":"Supermercados DIA","nombre":"241 - Caballito",
            "direccion":"Av 1","localidad":"Caba","lat":-34.61,"lng":-58.43,"distanciaKm":0.27,"total":3600,"encontrados":1,
            "productos":[{"key":"a","busqueda":"leche","nombre":"Leche Dia 1 Lt","precio":1800,"cantidad":2,"subtotal":3600},
                         {"key":"b","busqueda":"aceite","nombre":"Aceite 900 Ml","precio":3125,"cantidad":0.556,"subtotal":1736,"equivalente":"500 ml"}]}],
            "faltantes":["yerba"],"totalProductos":3,"radioKm":5}""")
        r.sucursales.size shouldBe 1
        val s = r.sucursales[0]
        s.cadena shouldBe "Supermercados DIA"
        s.productos[0].equivalente shouldBe null
        s.productos[1].equivalente shouldBe "500 ml"
        r.faltantes shouldBe listOf("yerba")
        r.totalProductos shouldBe 3
    }
})
