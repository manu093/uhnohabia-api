package com.sharedshoppinglists.app.presentation.tour

import com.sharedshoppinglists.app.presentation.common.qty

import com.sharedshoppinglists.app.presentation.common.money
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.LocalOffer
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sharedshoppinglists.app.domain.model.OwnPromo
import com.sharedshoppinglists.app.domain.model.TourItem
import com.sharedshoppinglists.app.domain.model.TourProducto
import com.sharedshoppinglists.app.domain.model.TourSuper


private fun qtyText(q: Double): String = qty(q)

private val DAY_LABELS = mapOf(
    "Lunes" to "Lun", "Martes" to "Mar", "Miércoles" to "Mié", "Jueves" to "Jue",
    "Viernes" to "Vie", "Sábados" to "Sáb", "Domingo" to "Dom",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TourScreen(viewModel: TourViewModel, listId: String, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(listId) { viewModel.load(listId) }
    var itemSheet by remember { mutableStateOf<String?>(null) }
    var showPromos by remember { mutableStateOf(false) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Tour de compras", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") } },
            actions = {
                TextButton(onClick = { showPromos = true }) {
                    Icon(Icons.Default.LocalOffer, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Mis promos (${state.promos.size})")
                }
            }
        )
    }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (state.catalogStatus?.edadHoras != null) {
                item { com.sharedshoppinglists.app.presentation.common.CatalogFreshnessLabel(state.catalogStatus) }
            }
            item { Controls(state, viewModel) }
            item { PromoChainsSection(state, viewModel, onAddPromo = { showPromos = true }) }
            if (state.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            state.error?.let { err ->
                item { Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
            }
            if (state.chainPromos.none { it.tieneActiva }) {
                item {
                    HintCard("Para ${state.dia.lowercase()} no tenés promos activas: el tour elige solo por precio. " +
                        "Marcá \"La tengo\" arriba o agregá las tuyas en \"Mis promos\" (medio de pago, %, tope y súper).") {
                        showPromos = true
                    }
                }
            }
            state.result?.let { r ->
                item { SummaryCard(r.totalFinal, r.totalOriginal, r.ahorro, r.supers.size, r.mejorUnSuperCadena, r.mejorUnSuperTotal, r.mejorUnSuperFaltantes) }
                items(r.supers, key = { it.cadena }) { s ->
                    StoreCard(s, state, onExclude = { viewModel.excludeChain(s.cadena) }, onItem = { itemSheet = it })
                }
                if (r.faltantes.isNotEmpty()) {
                    item {
                        HintCard("No encontramos precio para: ${r.faltantes.joinToString(", ")}. " +
                            "Comprálos donde te quede cómodo.") {}
                    }
                }
            }
            val removed = state.items.filter { it.key in state.removed }
            if (removed.isNotEmpty() || state.excluded.isNotEmpty()) {
                item { RemovedSection(state, viewModel) }
            }
        }
    }

    itemSheet?.let { key ->
        val item = state.items.find { it.key == key }
        if (item != null) ItemSheet(item, state, viewModel, onDismiss = { itemSheet = null })
    }
    if (showPromos) PromosSheet(state, viewModel, onDismiss = { showPromos = false })
}

@Composable
private fun Controls(state: TourUiState, vm: TourViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("¿Qué día vas?", style = MaterialTheme.typography.labelLarge)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            TourViewModel.DAYS.forEach { d ->
                FilterChip(selected = state.dia == d, onClick = { vm.setDay(d) },
                    label = { Text(DAY_LABELS[d] ?: d) })
            }
        }
        Text("¿A cuántos súper como máximo?", style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..4).forEach { n ->
                FilterChip(selected = state.maxSupers == n, onClick = { vm.setMaxSupers(n) },
                    label = { Text(if (n == 1) "1 súper" else "$n súper") })
            }
        }
    }
}

@Composable
private fun HintCard(text: String, onClick: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) { Text(text, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium) }
}

@Composable
private fun SummaryCard(
    total: Double, original: Double, ahorro: Double, stores: Int,
    bestChain: String?, bestTotal: Double?, bestMissing: List<String>
) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text("Vas a gastar aprox.", style = MaterialTheme.typography.labelLarge)
            Text(money(total), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Text(
                "en $stores ${if (stores == 1) "súper" else "súpers"} · sin descuentos serían ${money(original)}",
                style = MaterialTheme.typography.bodyMedium
            )
            if (ahorro > 0) {
                Text("Ahorrás ${money(ahorro)} con promos", style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            }
            if (bestChain != null && bestTotal != null && stores > 1) {
                Spacer(Modifier.height(6.dp))
                val extra = bestTotal - total
                val falta = if (bestMissing.isNotEmpty()) " (y faltarían ${bestMissing.size} productos)" else ""
                Text(
                    "Todo en $bestChain: ${money(bestTotal)}$falta" +
                        if (extra > 0) " · el tour te ahorra ${money(extra)} más" else "",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun StoreCard(s: TourSuper, state: TourUiState, onExclude: () -> Unit, onItem: (String) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(s.cadena, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("${s.productos.size} productos", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("≈ ${money(s.total)}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    if (s.descuento > 0) {
                        Text(money(s.subtotal), style = MaterialTheme.typography.bodySmall,
                            textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                IconButton(onClick = onExclude) { Icon(Icons.Default.Close, "No ir a ${s.cadena}") }
            }
            s.promo?.let { p ->
                Spacer(Modifier.height(6.dp))
                Text("Cómo pagar", style = MaterialTheme.typography.labelLarge)
                s.pagos.forEach { pg ->
                    val promoTxt = if (pg.pct > 0) " (${qtyText(pg.pct)}%) → ahorrás ${money(pg.ahorro)}" +
                        (if (pg.topeAplicado) " · tope completo" else "") else ""
                    Text("• ${money(pg.monto)} con ${pg.medio}" + (pg.tarjeta?.let { " · $it" } ?: "") + promoTxt,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (pg.pct > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        fontWeight = if (pg.pct > 0) FontWeight.SemiBold else FontWeight.Normal)
                }
                p.gastoMaximoConDescuento?.let { max ->
                    val margen = s.margenConDescuento ?: 0.0
                    Text(
                        if (p.topeCompartido)
                            "Tope ${money(p.tope ?: 0.0)} compartido entre todos los súper (hasta ${money(max)} en total)" +
                                if (margen > 1) " · te quedan ${money(margen)} con descuento" else " · tope completo ✓"
                        else
                            "Tope ${money(p.tope ?: 0.0)}: conviene gastar hasta ${money(max)}" +
                                if (margen > 1) " · te quedan ${money(margen)} con descuento" else " · tope completo ✓",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            } ?: Text("Sin promo: acá conviene por precio", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            s.productos.forEach { p -> ProductRow(p, pinned = state.pinned[p.key] == s.cadena, onClick = { onItem(p.key) }) }
        }
    }
}

@Composable
private fun ProductRow(p: TourProducto, pinned: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pinned) Icon(Icons.Default.PushPin, "Fijado", Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary)
                Text(p.busqueda.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text("${p.nombre} · ${p.marca}", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(money(p.subtotal), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            if (p.cantidad != 1.0) Text("${qtyText(p.cantidad)} × ${money(p.precio)}", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun RemovedSection(state: TourUiState, vm: TourViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state.excluded.isNotEmpty()) {
            Text("Súpers que sacaste (tocá para volver a incluir)", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                state.excluded.sorted().forEach { c ->
                    InputChip(selected = false, onClick = { vm.includeChain(c) }, label = { Text(c) },
                        trailingIcon = { Icon(Icons.Default.Add, null, Modifier.size(16.dp)) })
                }
            }
        }
        val removed = state.items.filter { it.key in state.removed }
        if (removed.isNotEmpty()) {
            Text("Productos fuera del tour", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                removed.forEach { i ->
                    InputChip(selected = false, onClick = { vm.restoreItem(i.key) }, label = { Text(i.nombre) },
                        trailingIcon = { Icon(Icons.Default.Add, null, Modifier.size(16.dp)) })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItemSheet(item: TourItem, state: TourUiState, vm: TourViewModel, onDismiss: () -> Unit) {
    var showBrands by remember { mutableStateOf(false) }
    val alternatives = state.result?.alternativas?.get(item.key).orEmpty()
    val current = state.result?.supers?.firstOrNull { s -> s.productos.any { it.key == item.key } }?.cadena
    val step = if (item.unidad.lowercase() in setOf("kg", "litro", "l")) 0.5 else 1.0

    ModalBottomSheet(onDismissRequest = onDismiss) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 20.dp), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Text(item.nombre.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold)
                Text(item.marcaElegida ?: "Cualquier marca (la más barata de cada súper)",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Cantidad", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    IconButton(onClick = { vm.setQuantity(item.key, item.cantidad - step) }, enabled = item.cantidad > step) {
                        Icon(Icons.Default.Remove, "Menos")
                    }
                    Text("${qtyText(item.cantidad)} ${item.unidad}", style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { vm.setQuantity(item.key, item.cantidad + step) }) { Icon(Icons.Default.Add, "Más") }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Text("¿Dónde lo comprás?", style = MaterialTheme.typography.titleSmall)
                Row(Modifier.fillMaxWidth().clickable { vm.pin(item.key, null) }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = item.key !in state.pinned, onClick = { vm.pin(item.key, null) })
                    Text("Que lo elija el tour" + (current?.let { " (ahora: $it)" } ?: ""))
                }
            }
            items(alternatives, key = { "alt-" + it.cadena }) { a ->
                Row(Modifier.fillMaxWidth().clickable { vm.pin(item.key, a.cadena) }, verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = state.pinned[item.key] == a.cadena, onClick = { vm.pin(item.key, a.cadena) })
                    Column(Modifier.weight(1f)) {
                        Text(a.cadena, style = MaterialTheme.typography.bodyLarge)
                        Text("${a.nombre} · ${a.marca}", style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(money(a.subtotal), style = MaterialTheme.typography.bodyLarge)
                }
            }
            item {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                OutlinedButton(onClick = { showBrands = !showBrands; vm.loadOptions(item.key) }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (showBrands) "Ocultar marcas" else "Cambiar marca")
                }
            }
            if (showBrands) {
                item {
                    Row(Modifier.fillMaxWidth().clickable { vm.chooseOption(item.key, null) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = item.productoId == "cualquier_marca", onClick = { vm.chooseOption(item.key, null) })
                        Text("Cualquier marca (la más barata)")
                    }
                    if (item.key in state.loadingOptions) {
                        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }
                }
                items(state.options[item.key].orEmpty(), key = { "opt-" + it.nombre + it.marca }) { o ->
                    val selected = o.preciosPorCadena.any { it.productoId == item.productoId }
                    Row(Modifier.fillMaxWidth().clickable { vm.chooseOption(item.key, o) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = selected, onClick = { vm.chooseOption(item.key, o) })
                        Column(Modifier.weight(1f)) {
                            Text(o.nombre, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(o.preciosPorCadena.sortedBy { it.precio }.joinToString(" · ") { "${it.cadena} ${money(it.precio)}" },
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            item {
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                TextButton(onClick = { vm.removeItem(item.key); onDismiss() }) {
                    Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error)
                    Spacer(Modifier.width(6.dp))
                    Text("Sacar del tour", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PromosSheet(state: TourUiState, vm: TourViewModel, onDismiss: () -> Unit) {
    var editing by remember { mutableStateOf<OwnPromo?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            Text("Mis promos", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text("Cargá las promos de tus bancos y billeteras. El tour reparte la compra para aprovechar cada tope.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            state.promos.forEach { p ->
                Row(Modifier.fillMaxWidth().clickable { editing = p }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${p.medio} · ${qtyText(p.pct)}%" + (p.tope?.let { " · tope ${money(it)}" } ?: ""),
                            style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        val dias = if (p.dias.isEmpty()) "Todos los días" else p.dias.joinToString(", ") { DAY_LABELS[it] ?: it }
                        val supers = if (p.cadenas.isEmpty()) "todos los súper" else p.cadenas.joinToString(", ")
                        Text("$dias · $supers" + (p.gastoMaximo?.let {
                                " · hasta ${money(it)}" + if (p.compartido) " en total (tope compartido)" else " por súper"
                            } ?: ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { vm.deletePromo(p.id) }) { Icon(Icons.Default.Delete, "Borrar") }
                }
            }
            if (state.promos.isEmpty()) {
                Text("Todavía no cargaste promos.", Modifier.padding(vertical = 12.dp))
            }
            OutlinedButton(onClick = { editing = OwnPromo("", "", 0.0, null) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Add, null)
                Spacer(Modifier.width(6.dp))
                Text("Agregar promo")
            }
        }
    }
    editing?.let { p ->
        PromoDialog(p, state.cadenas.ifEmpty { state.result?.cadenasConsideradas.orEmpty() },
            onDismiss = { editing = null }, onSave = { vm.savePromo(it); editing = null })
    }
}

@Composable
private fun PromoDialog(initial: OwnPromo, cadenas: List<String>, onDismiss: () -> Unit, onSave: (OwnPromo) -> Unit) {
    var medio by remember { mutableStateOf(initial.medio) }
    var pct by remember { mutableStateOf(if (initial.pct > 0) qtyText(initial.pct) else "") }
    var tope by remember { mutableStateOf(initial.tope?.let { qtyText(it) } ?: "") }
    var dias by remember { mutableStateOf(initial.dias.toSet()) }
    var supers by remember { mutableStateOf(initial.cadenas.toSet()) }
    // Las promos nuevas arrancan con tope compartido: es lo habitual (ej: Naranja X, tope por semana)
    var compartido by remember { mutableStateOf(if (initial.id.isBlank()) true else initial.compartido) }
    val pctValue = pct.replace(",", ".").toDoubleOrNull()
    val topeValue = tope.replace(".", "").replace(",", ".").toDoubleOrNull()
    val valid = medio.isNotBlank() && pctValue != null && pctValue > 0 && pctValue <= 100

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
                    TourViewModel.DAYS.forEach { d ->
                        FilterChip(selected = d in dias, onClick = { dias = if (d in dias) dias - d else dias + d },
                            label = { Text(DAY_LABELS[d] ?: d) })
                    }
                }
                Text("Súper (ninguno = todos)", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    cadenas.forEach { c ->
                        FilterChip(selected = c in supers, onClick = { supers = if (c in supers) supers - c else supers + c },
                            label = { Text(c) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onSave(initial.copy(medio = medio.trim(), pct = pctValue ?: 0.0, tope = topeValue?.takeIf { it > 0 },
                    dias = TourViewModel.DAYS.filter { it in dias }, cadenas = cadenas.filter { it in supers } +
                        supers.filter { it !in cadenas }, compartido = compartido))
            }) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } }
    )
}

@Composable
private fun PromoChainsSection(state: TourUiState, vm: TourViewModel, onAddPromo: () -> Unit) {
    val chains = state.chainPromos
    var showOthers by remember { mutableStateOf(false) }
    val ocultasTotal = chains.sumOf { cp -> cp.promos.count { !it.activa } }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Súpers con promo el ${state.dia.lowercase()}", style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold)
            Text("Solo se usan tus promos y las que marcaste con \"La tengo\". Marcá a qué súper querés ir.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (state.promos.none { it.appliesOn(state.dia) }) {
                OutlinedButton(onClick = onAddPromo, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Cargar mi promo (ej: Naranja X)")
                }
            }
            if (chains.isEmpty()) {
                Text("No hay promos cargadas para este día.", style = MaterialTheme.typography.bodyMedium)
            }
            chains.forEach { cp ->
                val chosen = cp.cadena in state.chosenChains
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().clickable { vm.toggleChain(cp.cadena) },
                    verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = chosen, onCheckedChange = { vm.toggleChain(cp.cadena) })
                    Text(cp.cadena, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold)
                    val usada = state.result?.supers?.any { it.cadena == cp.cadena } == true
                    if (usada) Text("en el tour", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary)
                }
                val ocultas = cp.promos.count { !it.activa }
                if (!showOthers && ocultas > 0 && !cp.tieneActiva) {
                    Text("Sin promos tuyas acá ($ocultas del sistema que no marcaste)",
                        Modifier.padding(start = 40.dp), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                cp.promos.filter { it.activa || showOthers }.forEach { p ->
                    Row(Modifier.fillMaxWidth().padding(start = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${p.medio} · ${qtyText(p.pct)}%" + (p.tope?.let { " · tope ${money(it)}" } ?: " · sin tope"),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (p.activa) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                            val hasta = p.tope?.let { t ->
                                if (p.pct > 0) " · hasta ${money(t / (p.pct / 100))}" + (if (p.compartido) " entre todos" else "") else ""
                            } ?: ""
                            Text((if (p.propia) "Tuya" else if (p.activa) "La tenés" else "No la marcaste") + hasta,
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (!p.propia) {
                            FilterChip(selected = p.activa, onClick = { vm.toggleDbPromo(p.id.removePrefix("db:").toInt()) },
                                label = { Text("La tengo") })
                        }
                    }
                }
            }
            if (ocultasTotal > 0) {
                TextButton(onClick = { showOthers = !showOthers }) {
                    Text(if (showOthers) "Ocultar promos del sistema que no marcaste"
                        else "Ver promos del sistema que no marcaste ($ocultasTotal)")
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Sumar súpers sin promo", style = MaterialTheme.typography.bodyMedium)
                    Text("si alguno es más barato para lo que no entra en los topes",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = state.includeNoPromo, onCheckedChange = { vm.setIncludeNoPromo(it) })
            }
            TextButton(onClick = onAddPromo) {
                Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Agregar una promo mía")
            }
        }
    }
}
