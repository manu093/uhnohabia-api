package com.sharedshoppinglists.app.presentation.tour

import com.sharedshoppinglists.app.data.remote.PromoBancaria
import com.sharedshoppinglists.app.domain.model.OwnPromo
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class TourSelectionTest : FunSpec({

    val all = listOf("Carrefour", "Changomas", "Coto", "DIA", "Jumbo")
    val naranja = OwnPromo("n", "Naranja X", 25.0, 9500.0, listOf("Martes"), listOf("Changomas", "dia", "Coto"))
    val db = listOf(
        PromoBancaria(1, "DIA", "Banco Nación", "Visa/Mastercard", 20.0, "Martes", 15000.0, ""),
        PromoBancaria(2, "Jumbo", "Banco Galicia", "Visa", 15.0, "Sábados", 12000.0, ""),
        PromoBancaria(3, "Carrefour", "Banco Carrefour", "Tarjeta Carrefour", 20.0, "", 0.0, ""),
    )

    test("supers con promo del dia: propias + del sistema, activos primero") {
        val cps = TourViewModel.chainPromos("Martes", listOf(naranja), db, emptySet(), all)
        cps.map { it.cadena } shouldBe listOf("Changomas", "Coto", "DIA", "Carrefour")  // Jumbo es de sabado
        cps.first { it.cadena == "DIA" }.promos.map { it.medio to it.activa } shouldBe
            listOf("Naranja X" to true, "Banco Nación · Visa/Mastercard" to false)
        cps.first { it.cadena == "Carrefour" }.tieneActiva shouldBe false
        cps.first { it.cadena == "Carrefour" }.promos.single().tope shouldBe null  // tope 0 = sin tope
    }

    test("La tengo activa la promo del sistema") {
        val cps = TourViewModel.chainPromos("Martes", emptyList(), db, setOf("3"), all)
        cps.first().cadena shouldBe "Carrefour"
        cps.first().tieneActiva shouldBe true
    }

    test("por defecto se eligen los supers con promo activa y el resto entra por precio") {
        val s = TourUiState(dia = "Martes", promos = listOf(naranja), dbPromos = db, cadenas = all)
        s.chosenChains shouldBe setOf("Changomas", "Coto", "DIA")
        s.excludedForRequest shouldBe emptySet()
    }

    test("elegir Changomas, DIA y Coto sin supers sin promo excluye al resto") {
        val s = TourUiState(dia = "Martes", promos = listOf(naranja), dbPromos = db, cadenas = all,
            selectedChains = setOf("Changomas", "DIA", "Coto"), includeNoPromo = false)
        s.excludedForRequest shouldBe setOf("Carrefour", "Jumbo")
    }

    test("destildar un super con promo lo excluye aunque se sumen los sin promo") {
        val s = TourUiState(dia = "Martes", promos = listOf(naranja), dbPromos = db, cadenas = all,
            selectedChains = setOf("Changomas", "DIA"), includeNoPromo = true)
        s.excludedForRequest shouldBe setOf("Coto")
    }
})
