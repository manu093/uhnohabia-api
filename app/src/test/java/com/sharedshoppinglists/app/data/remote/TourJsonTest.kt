package com.sharedshoppinglists.app.data.remote

import com.sharedshoppinglists.app.data.local.OwnPromosStore
import com.sharedshoppinglists.app.domain.model.OwnPromo
import com.sharedshoppinglists.app.domain.model.TourItem
import com.sharedshoppinglists.app.domain.model.TourRequest
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.json.JSONObject

class TourJsonTest : FunSpec({

    val naranja = OwnPromo("p1", "Naranja X", 25.0, 9500.0, listOf("Martes"), listOf("Changomas", "DIA", "Coto"))

    test("gasto maximo con descuento: 25% con tope 9500 -> 38000") {
        naranja.gastoMaximo shouldBe 38000.0
        naranja.copy(tope = null).gastoMaximo shouldBe null
    }

    test("dias: sin dias aplica siempre; Sabado == Sábados") {
        naranja.appliesOn("Martes") shouldBe true
        naranja.appliesOn("Miércoles") shouldBe false
        naranja.copy(dias = emptyList()).appliesOn("Domingo") shouldBe true
        naranja.copy(dias = listOf("Sábado")).appliesOn("Sábados") shouldBe true
        naranja.copy(dias = listOf("Miércoles")).appliesOn("Miercoles") shouldBe true
    }

    test("promos se guardan y se leen igual") {
        val promos = listOf(naranja, OwnPromo("p2", "MODO", 10.0, null), naranja.copy(id = "p3", compartido = true))
        OwnPromosStore.decode(OwnPromosStore.encode(promos)) shouldBe promos
        // Promos guardadas antes de existir "compartido" se leen con tope por super
        OwnPromosStore.decode("""[{"id":"v","medio":"X","pct":10,"tope":100,"dias":[],"cadenas":[]}]""")
            .single().compartido shouldBe false
        OwnPromosStore.decode("basura").shouldBeEmpty()
        OwnPromosStore.decode(null).shouldBeEmpty()
    }

    test("request con lo que espera el backend") {
        val req = TourRequest(
            items = listOf(TourItem("k1", "leche", 6.0, "Unidad")),
            dia = "Martes", mediosPagoIds = listOf(3), tarjetasSeleccionadas = mapOf("3" to listOf("Visa")),
            promosPropias = listOf(naranja), cadenas = emptyList(), excluidas = setOf("Jumbo"),
            fijados = mapOf("k1" to "DIA"), maxSupers = 3, ahorroMinimoPorSuper = 2000.0,
        )
        val o = TourJson.requestToJson(req)
        o.getJSONArray("productos").getJSONObject(0).getString("producto_id") shouldBe "cualquier_marca"
        o.getJSONArray("promos_propias").getJSONObject(0).getDouble("tope") shouldBe 9500.0
        o.getJSONObject("fijados").getString("k1") shouldBe "DIA"
        o.getJSONArray("excluidas").getString(0) shouldBe "Jumbo"
        o.has("cadenas") shouldBe false
        o.getInt("max_supers") shouldBe 3
    }

    test("parsea la respuesta del backend") {
        val json = """
        {"supers":[{"cadena":"DIA","productos":[{"key":"k1","busqueda":"leche","nombre":"Leche La Serenisima",
          "marca":"La Serenisima","precio":1500.0,"cantidad":6,"subtotal":9000.0}],"subtotal":9000.0,
          "descuento":2250.0,"total":6750.0,"pagos":[],
          "promo":{"medio":"Naranja X","tarjeta":null,"pct":25,"tope":9500,"gastoMaximoConDescuento":38000.0,"topeCompartido":true},
          "margenConDescuento":29000.0},
          {"cadena":"Carrefour","productos":[],"subtotal":0,"descuento":0,"total":0,"pagos":[],"promo":null,
          "margenConDescuento":null}],
         "totalOriginal":9000.0,"totalFinal":6750.0,"ahorro":2250.0,"faltantes":["fernet"],
         "mejorUnSuper":{"cadena":"DIA","total":6750.0,"faltantes":[]},
         "alternativas":{"k1":[{"cadena":"DIA","nombre":"L","marca":"M","precio":1500.0,"subtotal":9000.0}]},
         "cadenasConsideradas":["Carrefour","DIA"]}
        """.trimIndent()
        val r = TourJson.parseResult(json)
        r.supers.size shouldBe 2
        r.supers[0].total shouldBe 6750.0
        r.supers[0].promo?.gastoMaximoConDescuento shouldBe 38000.0
        r.supers[0].promo?.topeCompartido shouldBe true
        r.supers[0].margenConDescuento shouldBe 29000.0
        r.supers[0].productos[0].cantidad shouldBe 6.0
        r.supers[1].promo shouldBe null
        r.supers[1].margenConDescuento shouldBe null
        r.faltantes shouldBe listOf("fernet")
        r.mejorUnSuperCadena shouldBe "DIA"
        r.alternativas["k1"]?.first()?.cadena shouldBe "DIA"
        r.cadenasConsideradas shouldBe listOf("Carrefour", "DIA")
        JSONObject(json).has("supers") shouldBe true
    }
})
