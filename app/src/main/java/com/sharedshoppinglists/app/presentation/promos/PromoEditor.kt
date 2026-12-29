package com.sharedshoppinglists.app.presentation.promos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.sharedshoppinglists.app.domain.model.OwnPromo
import com.sharedshoppinglists.app.presentation.common.money
import com.sharedshoppinglists.app.presentation.common.qty
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Nombres como los guarda la base de promos ("Sábados" en plural). */
val PROMO_DAYS = listOf("Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábados", "Domingo")

val DAY_LABELS = mapOf(
    "Lunes" to "Lun", "Martes" to "Mar", "Miércoles" to "Mié", "Jueves" to "Jue",
    "Viernes" to "Vie", "Sábados" to "Sáb", "Domingo" to "Dom",
)

/** Dia para mostrar: la base guarda "Sábados" en plural. */
fun diaTexto(d: String): String = if (d == "Sábados") "Sábado" else d

/** "Leche Entera La Serenísima" + marca, sin repetir la marca si ya esta en el nombre ni dejar " · " colgando. */
fun nombreConMarca(nombre: String, marca: String): String =
    if (marca.isBlank() || OwnPromo.normName(nombre).contains(OwnPromo.normName(marca))) nombre else "$nombre · $marca"

private val DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy")

fun venceText(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).format(DATE_FMT)

/** Resumen de una promo propia: "Naranja X · 25% · tope $9.500" + días, súper y vencimiento. */
@Composable
fun OwnPromoRow(p: OwnPromo, onEdit: () -> Unit, onDelete: () -> Unit) {
    val vencida = !p.vigente()
    Row(Modifier.fillMaxWidth().clickable(onClick = onEdit).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("${p.medio} · ${qty(p.pct)}%" + (p.tope?.let { " · tope ${money(it)}" } ?: ""),
                style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                color = if (vencida) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            val dias = if (p.dias.isEmpty()) "Todos los días" else p.dias.joinToString(", ") { DAY_LABELS[it] ?: it }
            val supers = if (p.cadenas.isEmpty()) "todos los súper" else p.cadenas.joinToString(", ")
            Text("$dias · $supers" + (p.gastoMaximo?.let {
                    " · hasta ${money(it)}" + if (p.compartido) " en total" else " por súper"
                } ?: ""),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            p.vence?.let {
                Text(if (vencida) "Venció el ${venceText(it)} (no se usa)" else "Vence el ${venceText(it)}",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (vencida) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Borrar") }
    }
}

@Composable
fun PromoDialog(initial: OwnPromo, cadenas: List<String>, onDismiss: () -> Unit, onSave: (OwnPromo) -> Unit) {
    var medio by remember { mutableStateOf(initial.medio) }
    var pct by remember { mutableStateOf(if (initial.pct > 0) qty(initial.pct) else "") }
    var tope by remember { mutableStateOf(initial.tope?.let { qty(it) } ?: "") }
    var dias by remember { mutableStateOf(initial.dias.toSet()) }
    var supers by remember { mutableStateOf(initial.cadenas.toSet()) }
    var vence by remember { mutableStateOf(initial.vence) }
    // Las promos nuevas arrancan con tope compartido: es lo habitual (ej: Naranja X, tope por semana)
    var compartido by remember { mutableStateOf(if (initial.id.isBlank()) true else initial.compartido) }
    val pctValue = pct.replace(",", ".").toDoubleOrNull()
    val topeValue = tope.replace(".", "").replace(",", ".").toDoubleOrNull()
    val valid = medio.isNotBlank() && pctValue != null && pctValue > 0 && pctValue <= 100
    // Supers del catalogo + los que ya tenia la promo (p. ej. migrados de "Mis súper")
    val opciones = (cadenas + initial.cadenas.filter { c -> cadenas.none { it.equals(c, ignoreCase = true) } })

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial.id.isBlank()) "Nueva promo" else "Editar promo") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(medio, { medio = it }, label = { Text("Medio de pago (ej: Naranja X)") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(pct, { pct = it }, label = { Text("% desc.") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    OutlinedTextField(tope, { tope = it }, label = { Text("Tope $ (opcional)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1.4f))
                }
                if (pctValue != null && pctValue > 0 && topeValue != null && topeValue > 0) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Un solo tope para todos los súper", style = MaterialTheme.typography.bodyMedium)
                            Text(if (compartido) "El tope se reparte entre los súper (lo más común)"
                                else "Cada súper tiene su propio tope",
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = compartido, onCheckedChange = { compartido = it })
                    }
                    Text("Conviene gastar hasta ${money(topeValue / (pctValue / 100))}" +
                        if (compartido) " en total" else " por súper",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
                Text("Días (ninguno = todos)", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    PROMO_DAYS.forEach { d ->
                        FilterChip(selected = d in dias, onClick = { dias = if (d in dias) dias - d else dias + d },
                            label = { Text(DAY_LABELS[d] ?: d) })
                    }
                }
                Text("Súper (ninguno = todos)", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    opciones.forEach { c ->
                        FilterChip(selected = c in supers, onClick = { supers = if (c in supers) supers - c else supers + c },
                            label = { Text(c) })
                    }
                }
                vence?.let { v ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Vence el ${venceText(v)}", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { vence = null }) { Text("Quitar") }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onSave(initial.copy(medio = medio.trim(), pct = pctValue ?: 0.0, tope = topeValue?.takeIf { it > 0 },
                    dias = PROMO_DAYS.filter { it in dias }, cadenas = opciones.filter { it in supers },
                    compartido = compartido, vence = vence))
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}
