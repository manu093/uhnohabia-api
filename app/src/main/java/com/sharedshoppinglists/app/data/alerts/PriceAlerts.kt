package com.sharedshoppinglists.app.data.alerts

import com.sharedshoppinglists.app.data.local.entity.PriceWatchEntity

/** Una baja de precio que vale la pena avisar. */
data class PriceDrop(val watch: PriceWatchEntity, val newPrice: Double) {
    val pct: Double get() = (1 - newPrice / watch.lastPrice) * 100
}

object PriceAlertRules {
    /** Baja minima para avisar: evita notificar redondeos o cambios de centavos. */
    const val MIN_DROP_PCT = 3.0
    const val MIN_DROP_PESOS = 50.0

    /** Bajas respecto del ultimo precio visto. [current] es productId -> precio actual. */
    fun drops(watches: List<PriceWatchEntity>, current: Map<String, Double>): List<PriceDrop> =
        watches.mapNotNull { w ->
            val now = current[w.productId] ?: return@mapNotNull null
            if (now <= 0 || w.lastPrice <= 0) return@mapNotNull null
            val diff = w.lastPrice - now
            if (diff >= MIN_DROP_PESOS && diff / w.lastPrice * 100 >= MIN_DROP_PCT) PriceDrop(w, now) else null
        }.sortedByDescending { it.pct }
}
