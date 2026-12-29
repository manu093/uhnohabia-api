package com.sharedshoppinglists.app.data.local

import com.sharedshoppinglists.app.data.remote.PromoBancaria
import com.sharedshoppinglists.app.data.remote.TourJson
import com.sharedshoppinglists.app.domain.model.MedioPago
import com.sharedshoppinglists.app.domain.model.OwnPromo
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class PromoMigrationTest : FunSpec({

    val promos = listOf(
        PromoBancaria(1, "DIA", "Banco Nación", "Visa", 20.0, "Martes", 15000.0, ""),
        PromoBancaria(2, "Coto", "Nación", "Mastercard", 15.0, "Miércoles", 0.0, ""),
        PromoBancaria(3, "Jumbo", "Banco Galicia", "Visa", 15.0, "Sábados", 12000.0, ""),
        PromoBancaria(4, "Carrefour", "", "Tarjeta Carrefour", 10.0, "", 0.0, ""),
    )

    test("los medios de pago elegidos marcan La tengo en las promos de ese banco") {
        val nacion = MedioPago(1, "Banco de la Nación", "banco", "Banco Nación", null)
        PromoMigration.matchingPromoIds(listOf(nacion), promos) shouldBe setOf("1", "2")
    }

    test("sin medios elegidos no se marca nada (ni las de banco vacio)") {
        PromoMigration.matchingPromoIds(emptyList(), promos) shouldBe emptySet()
    }

    test("promo vencida no se usa y el vencimiento sobrevive al guardado") {
        val p = OwnPromo("aff:1", "Club Coto", 10.0, null, cadenas = listOf("coto"), vence = 100)
        p.vigente(hoy = 100) shouldBe true
        p.vigente(hoy = 101) shouldBe false
        OwnPromo("x", "Y", 5.0, null).vigente() shouldBe true
        TourJson.promoFromJson(TourJson.promoToJson(p)) shouldBe p
        OwnPromosStore.decode(OwnPromosStore.encode(listOf(p))) shouldBe listOf(p)
    }

    test("aplica al super sin importar mayusculas ni tildes; sin supers = todos") {
        val p = OwnPromo("a", "MODO", 20.0, null, cadenas = listOf("Día", "COTO"))
        p.appliesTo("DIA") shouldBe true
        p.appliesTo("coto") shouldBe true
        p.appliesTo("Jumbo") shouldBe false
        OwnPromo("b", "X", 5.0, null).appliesTo("Jumbo") shouldBe true
    }
})
