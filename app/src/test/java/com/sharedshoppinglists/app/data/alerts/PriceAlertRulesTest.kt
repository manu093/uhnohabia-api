package com.sharedshoppinglists.app.data.alerts

import com.sharedshoppinglists.app.data.local.entity.PriceWatchEntity
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

class PriceAlertRulesTest : FunSpec({
    fun watch(id: String, last: Double) = PriceWatchEntity(id, "Prod $id", "", "DIA", "", last, last, 0L)

    test("avisa bajas de al menos 3% y \$50, la mayor primero") {
        val ws = listOf(watch("a", 1000.0), watch("b", 2000.0), watch("c", 3000.0))
        val drops = PriceAlertRules.drops(ws, mapOf("a" to 900.0, "b" to 1500.0, "c" to 3000.0))
        drops.map { it.watch.productId } shouldBe listOf("b", "a")
        drops.first().pct shouldBe 25.0
    }
    test("ignora cambios chicos, subas y productos sin precio") {
        val ws = listOf(watch("a", 1000.0), watch("b", 10000.0), watch("c", 1000.0), watch("d", 1000.0), watch("e", 1000.0))
        PriceAlertRules.drops(ws, mapOf(
            "a" to 980.0,    // -2%: menos del minimo porcentual
            "b" to 9960.0,   // -$40: menos del minimo en pesos
            "c" to 1200.0,   // suba
            "d" to 0.0,      // sin precio valido
        )).shouldBeEmpty()   // "e" no vino en la respuesta
    }
})
