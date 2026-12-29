package com.sharedshoppinglists.app.presentation.manualcomparator

import com.sharedshoppinglists.app.data.remote.PriceHistory
import com.sharedshoppinglists.app.data.remote.PricePoint
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import java.time.LocalDate

class PriceSeriesTest : FunSpec({
    val today = LocalDate.of(2026, 12, 29)

    test("arranca con el precio previo a la ventana y cierra hoy con el actual") {
        val h = PriceHistory(listOf(PricePoint("2026-11-01", 1200.0), PricePoint("2026-12-10", 1100.0)),
            precioInicial = 1000.0, precioActual = 1100.0, minimo = 1000.0, maximo = 1200.0)
        val s = PriceSeries.build(h, today, days = 180)
        s shouldBe listOf(today.minusDays(180) to 1000.0, LocalDate.of(2026, 11, 1) to 1200.0,
            LocalDate.of(2026, 12, 10) to 1100.0, today to 1100.0)
        PriceSeries.hasChanges(s) shouldBe true
    }
    test("un solo precio registrado no tiene cambios para graficar") {
        val h = PriceHistory(listOf(PricePoint("2026-12-27", 1500.0)), null, 1500.0, 1500.0, 1500.0)
        PriceSeries.hasChanges(PriceSeries.build(h, today)) shouldBe false
    }
    test("sin historial queda solo el precio actual") {
        val s = PriceSeries.build(PriceHistory(emptyList(), null, 1500.0, null, null), today)
        s shouldBe listOf(today to 1500.0)
    }
})
