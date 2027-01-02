package com.sharedshoppinglists.app.presentation.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
        val cuando = cuando(h)
        val stale = h >= STALE_HOURS
        return Freshness(if (stale) "Precios de $cuando: pueden estar desactualizados" else "Precios actualizados $cuando", stale)
    }

    /** Cadenas con precios viejos aunque el catalogo en general este al dia, de la mas vieja a la mas nueva. */
    fun staleChains(status: CatalogStatus?): List<Pair<String, Double>> =
        status?.edadPorCadena.orEmpty().filter { it.value >= STALE_HOURS }.toList().sortedByDescending { it.second }

    /** Aviso para una cadena puntual, o null si sus precios estan al dia. */
    fun forChain(status: CatalogStatus?, cadena: String): String? {
        val h = status?.edadPorCadena?.get(cadena) ?: return null
        return if (h >= STALE_HOURS) "Precios de ${cuando(h)}: su web no se pudo actualizar" else null
    }

    fun cuando(h: Double) = when {
            h < 1 -> "hace menos de 1 hora"
            h < 1.5 -> "hace 1 hora"
            h < 24 -> "hace ${h.roundToIntSafe()} horas"
            h < 48 -> "ayer"
            else -> "hace ${(h / 24).toInt()} días"
        }

    private fun Double.roundToIntSafe() = kotlin.math.round(this).toInt()
}

/** Linea "Precios actualizados hace X horas", en rojo con advertencia si son viejos. */
@Composable
fun CatalogFreshnessLabel(status: CatalogStatus?, modifier: Modifier = Modifier) {
    val f = CatalogFreshness.of(status?.edadHoras) ?: return
    val viejas = if (f.stale) emptyList() else CatalogFreshness.staleChains(status)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FreshnessLine(f.text, f.stale)
        if (viejas.isNotEmpty()) {
            val nombres = viejas.joinToString(", ") { it.first }
            FreshnessLine("$nombres: precios de ${CatalogFreshness.cuando(viejas.first().second)} (su web no se pudo actualizar)", true)
        }
    }
}

@Composable
private fun FreshnessLine(text: String, stale: Boolean) {
    val color = if (stale) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(if (stale) Icons.Default.Warning else Icons.Default.Update, contentDescription = null, tint = color, modifier = Modifier.size(14.dp))
        Text(text, style = MaterialTheme.typography.labelSmall, color = color,
            fontWeight = if (stale) FontWeight.SemiBold else FontWeight.Normal)
    }
}
