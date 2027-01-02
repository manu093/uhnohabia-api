package com.sharedshoppinglists.app.presentation.nearby

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Directions
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.sharedshoppinglists.app.data.remote.NearbyStore
import com.sharedshoppinglists.app.presentation.common.money
import com.sharedshoppinglists.app.presentation.common.qty

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NearbyScreen(viewModel: NearbyViewModel, listId: String, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(listId) { viewModel.load(listId) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        viewModel.search()
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Cerca tuyo", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") } },
        )
    }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text("Precios de góndola de tu lista en las sucursales cercanas, informados por los supermercados " +
                    "a Precios Claros. Coto y Carrefour no los informan: para esos usá el Tour.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Hasta", style = MaterialTheme.typography.labelLarge)
                    listOf(2.0, 5.0, 10.0).forEach { km ->
                        FilterChip(selected = state.radioKm == km, onClick = { viewModel.setRadius(km) },
                            enabled = !state.loading, label = { Text("${km.toInt()} km") })
                    }
                }
            }
            if (state.needsPermission) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Necesitamos tu ubicación", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("Se usa solo para buscar las sucursales cercanas en este momento; no se guarda.",
                                style = MaterialTheme.typography.bodyMedium)
                            Button(onClick = {
                                permission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION))
                            }) { Text("Permitir ubicación") }
                        }
                    }
                }
            }
            if (state.loading) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        state.status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
            state.error?.let { err ->
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        if (!state.needsPermission) OutlinedButton(onClick = { viewModel.search() }) { Text("Reintentar") }
                    }
                }
            }
            val r = state.result
            if (r != null && !state.loading) {
                if (state.approximate) {
                    item {
                        Text("Usamos tu ubicación aproximada: las distancias son estimadas.",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                itemsIndexed(r.sucursales, key = { _, s -> s.id }) { i, s ->
                    StoreCard(s, r.totalProductos, best = i == 0)
                }
                if (r.faltantes.isNotEmpty()) {
                    item {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                            Text("Ninguna sucursal cercana informa: ${r.faltantes.joinToString(", ")}.",
                                Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StoreCard(s: NearbyStore, totalProductos: Int, best: Boolean) {
    val context = LocalContext.current
    var open by rememberSaveable(s.id) { mutableStateOf(best) }
    Card(Modifier.fillMaxWidth(), colors = if (best) CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.primaryContainer) else CardDefaults.cardColors()) {
        Column(Modifier.padding(16.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text((if (best) "⭐ " else "") + s.cadena, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(listOf(s.nombre, s.direccion).filter { it.isNotBlank() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.LocationOn, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(distancia(s.distanciaKm) + " · ${s.encontrados} de $totalProductos productos",
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("≈ ${money(s.total)}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Icon(if (open) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        if (open) "Ocultar productos" else "Ver productos")
                }
            }
            if (open) {
                Spacer(Modifier.height(8.dp))
                s.productos.forEach { p ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(p.nombre, style = MaterialTheme.typography.bodyMedium)
                            val extra = buildList {
                                if (p.equivalente == null && p.cantidad != 1.0) add("${qty(p.cantidad)} × ${money(p.precio)}")
                                if (p.equivalente != null) add("${money(p.precio)}, contado como ${p.equivalente}")
                            }
                            if (extra.isNotEmpty()) Text(extra.joinToString(" · "), style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(money(p.subtotal), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    val label = android.net.Uri.encode("${s.cadena} ${s.nombre}")
                    val geo = Intent(Intent.ACTION_VIEW, "geo:${s.lat},${s.lng}?q=${s.lat},${s.lng}($label)".toUri())
                    try {
                        context.startActivity(geo)
                    } catch (_: ActivityNotFoundException) {
                        context.startActivity(Intent(Intent.ACTION_VIEW,
                            "https://www.google.com/maps/dir/?api=1&destination=${s.lat},${s.lng}".toUri()))
                    }
                }) {
                    Icon(Icons.Default.Directions, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Cómo llegar")
                }
            }
        }
    }
}

private fun distancia(km: Double): String =
    if (km < 1) "a ${(km * 1000).toInt() / 10 * 10} m" else "a ${qty(Math.round(km * 10) / 10.0)} km"
