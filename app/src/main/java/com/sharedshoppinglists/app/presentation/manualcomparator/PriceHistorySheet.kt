package com.sharedshoppinglists.app.presentation.manualcomparator

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.sharedshoppinglists.app.data.remote.PriceHistory
import com.sharedshoppinglists.app.data.remote.SepaProductInfo
import com.sharedshoppinglists.app.presentation.common.money
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** Serie escalonada para el grafico: precio vigente desde cada fecha, cerrada en [today]. */
object PriceSeries {
    fun build(history: PriceHistory, today: LocalDate, days: Long = 180): List<Pair<LocalDate, Double>> {
        val out = mutableListOf<Pair<LocalDate, Double>>()
        history.precioInicial?.let { out += today.minusDays(days) to it }
        history.puntos.forEach { p ->
            runCatching { LocalDate.parse(p.fecha) }.getOrNull()?.let { out += it to p.precio }
        }
        val actual = history.precioActual ?: out.lastOrNull()?.second
        if (actual != null && (out.isEmpty() || out.last().first.isBefore(today))) out += today to actual
        return out
    }

    /** Hay algo para graficar si el precio cambio al menos una vez. */
    fun hasChanges(series: List<Pair<LocalDate, Double>>) = series.map { it.second }.distinct().size >= 2
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PriceHistorySheet(
    product: SepaProductInfo,
    history: PriceHistory?,
    loading: Boolean,
    watched: Boolean,
    onToggleWatch: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(product.nombre, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(listOf(product.marca, product.cadena).filter { it.isNotBlank() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Text(money(product.precio), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(12.dp))
            Text("Evolución del precio (últimos 6 meses)", style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            when {
                loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                history == null -> Text("No se pudo cargar el historial. Revisá tu conexión.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                else -> {
                    val series = PriceSeries.build(history, LocalDate.now())
                    if (PriceSeries.hasChanges(series)) {
                        PriceChart(series, Modifier.fillMaxWidth().height(160.dp))
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Stat("Mínimo", history.minimo)
                            Stat("Máximo", history.maximo)
                            Stat("Cambios", null, series.size.minus(1).coerceAtLeast(0).toString())
                        }
                    } else {
                        Text("Todavía no registramos cambios de precio para este producto. " +
                            "El historial se arma con cada actualización del catálogo.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            if (watched) {
                OutlinedButton(onClick = onToggleWatch, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.NotificationsActive, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Siguiendo: te avisamos si baja · Dejar de seguir")
                }
            } else {
                Button(onClick = onToggleWatch, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Notifications, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Avisarme cuando baje")
                }
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: Double?, text: String? = null) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text ?: value?.let { money(it) } ?: "-", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** Grafico escalonado simple (el precio se mantiene hasta el siguiente cambio). */
@Composable
private fun PriceChart(series: List<Pair<LocalDate, Double>>, modifier: Modifier) {
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val start = series.first().first
    val end = series.last().first
    val totalDays = ChronoUnit.DAYS.between(start, end).coerceAtLeast(1).toFloat()
    val minP = series.minOf { it.second }
    val maxP = series.maxOf { it.second }
    val range = (maxP - minP).takeIf { it > 0 } ?: 1.0
    val fmt = DateTimeFormatter.ofPattern("dd/MM")
    Column(modifier) {
        Row(Modifier.fillMaxWidth().weight(1f)) {
            Column(Modifier.width(60.dp).fillMaxHeight().padding(end = 6.dp), verticalArrangement = Arrangement.SpaceBetween) {
                Text(money(maxP), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(money(minP), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                Canvas(Modifier.fillMaxSize()) {
                    fun x(d: LocalDate) = ChronoUnit.DAYS.between(start, d) / totalDays * size.width
                    fun y(p: Double) = (size.height - 4f) - ((p - minP) / range).toFloat() * (size.height - 8f)
                    drawLine(grid, Offset(0f, y(maxP)), Offset(size.width, y(maxP)), 1f)
                    drawLine(grid, Offset(0f, y(minP)), Offset(size.width, y(minP)), 1f)
                    val path = Path()
                    series.forEachIndexed { i, (d, p) ->
                        if (i == 0) path.moveTo(x(d), y(p))
                        else {
                            path.lineTo(x(d), y(series[i - 1].second))
                            path.lineTo(x(d), y(p))
                        }
                    }
                    drawPath(path, line, style = Stroke(width = 3.dp.toPx()))
                    series.drop(1).dropLast(1).forEach { (d, p) -> drawCircle(line, 3.dp.toPx(), Offset(x(d), y(p))) }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 60.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(start.format(fmt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Hoy", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
