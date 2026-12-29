package com.sharedshoppinglists.app.presentation.common

import java.text.NumberFormat
import java.util.Locale

private val AR = Locale.forLanguageTag("es-AR")

/** Monto en pesos con separador de miles argentino: money(12345.6) = "$12.346". */
fun money(v: Double, decimals: Int = 0): String =
    "$" + NumberFormat.getNumberInstance(AR).apply {
        minimumFractionDigits = decimals
        maximumFractionDigits = decimals
    }.format(v)

/** Porcentaje con coma decimal: percent(12.34) = "12,3". */
fun percent(v: Double, decimals: Int = 1): String = String.format(AR, "%.${decimals}f", v)

/** Cantidad sin ".0" y con coma decimal: qty(2.0) = "2", qty(1.5) = "1,5" (antes se truncaba a 1). */
fun qty(v: Double): String = NumberFormat.getNumberInstance(AR).apply {
    minimumFractionDigits = 0
    maximumFractionDigits = 2
    isGroupingUsed = false
}.format(v)
