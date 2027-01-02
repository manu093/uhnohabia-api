package com.sharedshoppinglists.app.presentation.common

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class CatalogFreshnessTest : FunSpec({
    test("textos segun la antiguedad") {
        CatalogFreshness.of(0.4) shouldBe Freshness("Precios actualizados hace menos de 1 hora", false)
        CatalogFreshness.of(1.2) shouldBe Freshness("Precios actualizados hace 1 hora", false)
        CatalogFreshness.of(8.4) shouldBe Freshness("Precios actualizados hace 8 horas", false)
        CatalogFreshness.of(30.0) shouldBe Freshness("Precios actualizados ayer", false)
    }
    test("despues de 36 horas avisa que pueden estar viejos") {
        CatalogFreshness.of(40.0) shouldBe Freshness("Precios de ayer: pueden estar desactualizados", true)
        CatalogFreshness.of(80.0) shouldBe Freshness("Precios de hace 3 días: pueden estar desactualizados", true)
    }
    test("avisa por cadena aunque el catalogo general este al dia") {
        val st = com.sharedshoppinglists.app.data.remote.CatalogStatus("", 0, 0, 5.0,
            mapOf("DIA" to 5.0, "Coto" to 69.0, "Jumbo" to 40.0))
        CatalogFreshness.staleChains(st).map { it.first } shouldBe listOf("Coto", "Jumbo")
        CatalogFreshness.forChain(st, "Coto") shouldBe "Precios de hace 2 días: su web no se pudo actualizar"
        CatalogFreshness.forChain(st, "DIA") shouldBe null
        CatalogFreshness.forChain(st, "Changomas") shouldBe null
    }
    test("sin dato no muestra nada") {
        CatalogFreshness.of(null) shouldBe null
    }
})
