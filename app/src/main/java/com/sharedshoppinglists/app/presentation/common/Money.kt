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
