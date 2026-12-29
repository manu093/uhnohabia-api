package com.sharedshoppinglists.app.presentation.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Update
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sharedshoppinglists.app.data.remote.CatalogStatus

/** Frescura del catalogo de precios. */
data class Freshness(val text: String, val stale: Boolean)

object CatalogFreshness {
    /** Despues de esto los precios se consideran viejos: el scraper corre 2 veces por dia. */
    const val STALE_HOURS = 36.0

    fun of(edadHoras: Double?): Freshness? {
        val h = edadHoras ?: return null
        if (h < 0) return null
        val cuando = when {
            h < 1 -> "hace menos de 1 hora"
            h < 1.5 -> "hace 1 hora"
            h < 24 -> "hace ${h.roundToIntSafe()} horas"
            h < 48 -> "ayer"
            else -> "hace ${(h / 24).toInt()} días"
        }
        val stale = h >= STALE_HOURS
        return Freshness(if (stale) "Precios de $cuando: pueden estar desactualizados" else "Precios actualizados $cuando", stale)
    }

    private fun Double.roundToIntSafe() = kotlin.math.round(this).toInt()
}

/** Linea "Precios actualizados hace X horas", en rojo con advertencia si son viejos. */
@Composable
fun CatalogFreshnessLabel(status: CatalogStatus?, modifier: Modifier = Modifier) {
    val f = CatalogFreshness.of(status?.edadHoras) ?: return
    val color = if (f.stale) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(if (f.stale) Icons.Default.Warning else Icons.Default.Update, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Text(f.text, style = MaterialTheme.typography.labelSmall, color = color,
            fontWeight = if (f.stale) FontWeight.SemiBold else FontWeight.Normal)
    }
}
