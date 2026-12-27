package com.sharedshoppinglists.app.presentation.common

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class MoneyTest : FunSpec({
    test("montos con separador de miles argentino") {
        money(12345.6) shouldBe "$12.346"
        money(0.0) shouldBe "$0"
        money(1234.5, 2) shouldBe "$1.234,50"
    }
    test("porcentaje con coma decimal") {
        percent(12.34) shouldBe "12,3"
    }
})
