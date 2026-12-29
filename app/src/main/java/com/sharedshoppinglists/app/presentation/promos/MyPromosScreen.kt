package com.sharedshoppinglists.app.presentation.promos

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Store
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sharedshoppinglists.app.data.remote.PromoBancaria
import com.sharedshoppinglists.app.domain.model.OwnPromo
import com.sharedshoppinglists.app.presentation.common.money
import com.sharedshoppinglists.app.presentation.common.qty

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MyPromosScreen(viewModel: MyPromosViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<OwnPromo?>(null) }
    var filtro by rememberSaveable { mutableStateOf("") }
    var soloTengo by rememberSaveable { mutableStateOf(false) }

    // Sin importar tildes: "nacion" encuentra "Banco Nación"
    val q = OwnPromo.normName(filtro)
    val filtradas = state.db.filter { p ->
        (!soloTengo || p.id.toString() in state.activeIds) &&
            (q.isBlank() || listOf(p.banco, p.tarjeta, p.cadena).any { OwnPromo.normName(it).contains(q) })
    }
    val marcadas = state.db.count { it.id.toString() in state.activeIds }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Mis bancos y promos") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") } }
        )
    }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item {
                Spacer(Modifier.height(4.dp))
                Text("Lo que marques acá lo usan el Tour de compras, Precios y el comparador con tus precios.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            // --- Promos propias ---
            item {
                Text("Mis promos", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 8.dp))
                Text("Las que no están en la lista de abajo: billeteras, clubes, tarjetas del súper, etc.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.own.isEmpty()) {
                item { Text("Todavía no cargaste promos propias.", style = MaterialTheme.typography.bodyMedium) }
            }
            items(state.own, key = { "own_${it.id}" }) { p ->
                OwnPromoRow(p, onEdit = { editing = p }, onDelete = { viewModel.deletePromo(p.id) })
            }
            item {
                OutlinedButton(onClick = { editing = OwnPromo("", "", 0.0, null) }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Agregar promo")
                }
            }

            // --- Promos del sistema ---
            item {
                Text("Promos de los súper", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 16.dp))
                Text("Marcá \"La tengo\" en las de los bancos y tarjetas que usás ($marcadas marcadas).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(filtro, { filtro = it }, Modifier.fillMaxWidth(), singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    placeholder = { Text("Buscar banco, tarjeta o súper") })
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = soloTengo, onClick = { soloTengo = !soloTengo }, label = { Text("Solo las que tengo") })
                    if (filtro.isNotBlank() && filtradas.isNotEmpty()) {
                        val todas = filtradas.all { it.id.toString() in state.activeIds }
                        TextButton(onClick = { viewModel.setActive(filtradas.map { it.id }, !todas) }) {
                            Text(if (todas) "Desmarcar estas (${filtradas.size})" else "Marcar todas estas (${filtradas.size})")
                        }
                    }
                }
            }
            if (state.loading && state.db.isEmpty()) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            state.error?.let { err ->
                item {
                    Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { viewModel.refresh() }) { Text("Reintentar") }
                }
            }
            if (!state.loading && state.error == null && filtradas.isEmpty()) {
                item {
                    Text(if (soloTengo) "No marcaste ninguna todavía." else "No hay promos que coincidan.",
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            filtradas.groupBy { it.cadena }.forEach { (cadena, ps) ->
                item(key = "h_$cadena") {
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Store, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        Text(cadena, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    }
                }
                items(ps, key = { "db_${it.id}" }) { p ->
                    DbPromoItem(p, p.id.toString() in state.activeIds) { viewModel.toggle(p.id) }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    editing?.let { p ->
        PromoDialog(p, state.cadenas, onDismiss = { editing = null },
            onSave = { viewModel.savePromo(it); editing = null })
    }
}

@Composable
private fun DbPromoItem(promo: PromoBancaria, active: Boolean, onToggle: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onToggle),
        colors = CardDefaults.cardColors(containerColor =
            if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = active, onCheckedChange = { onToggle() })
            Column(Modifier.weight(1f)) {
                Text(listOf(promo.banco, promo.tarjeta).filter { it.isNotBlank() }.distinct().joinToString(" — "),
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text("${qty(promo.descuentoPct)}% · ${diaTexto(promo.diaSemana).ifBlank { "Todos los días" }}" +
                    (if (promo.topeReintegro > 0) " · tope ${money(promo.topeReintegro)}" else " · sin tope"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (active) Text("La tengo", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
    }
}
