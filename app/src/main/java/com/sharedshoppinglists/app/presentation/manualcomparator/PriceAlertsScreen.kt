package com.sharedshoppinglists.app.presentation.manualcomparator

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sharedshoppinglists.app.data.local.dao.PriceWatchDao
import com.sharedshoppinglists.app.data.local.entity.PriceWatchEntity
import com.sharedshoppinglists.app.data.remote.SepaCatalogClient
import com.sharedshoppinglists.app.presentation.common.money
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PriceAlertsViewModel @Inject constructor(
    private val dao: PriceWatchDao,
    private val catalog: SepaCatalogClient
) : ViewModel() {
    val watches: StateFlow<List<PriceWatchEntity>> = dao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    /** Precio de hoy por producto, solo para mostrar: los avisos y lastPrice los maneja PriceAlertWorker. */
    private val _current = MutableStateFlow<Map<String, Double>>(emptyMap())
    val current: StateFlow<Map<String, Double>> = _current.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            val list = dao.getAll()
            if (list.isEmpty()) return@launch
            _refreshing.value = true
            catalog.getPrecios(list.map { it.productId })?.let { prices ->
                _current.value = prices.filter { it.precio > 0 }.associate { it.id to it.precio }
            }
            _refreshing.value = false
        }
    }

    fun remove(id: String) { viewModelScope.launch { dao.delete(id) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PriceAlertsScreen(viewModel: PriceAlertsViewModel, onBack: () -> Unit) {
    val watches by viewModel.watches.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val current by viewModel.current.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val notificationsOff = Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Alertas de precio") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver") } },
            actions = { IconButton(onClick = { viewModel.refresh() }) { Icon(Icons.Default.Refresh, "Actualizar") } }
        )
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (notificationsOff) {
                Text("Las notificaciones están desactivadas: activalas en Ajustes de Android para recibir los avisos.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(16.dp))
                TextButton(onClick = {
                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName))
                }, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Abrir ajustes de notificaciones") }
            }
            if (watches.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text("No seguís ningún producto.\n\nEn Precios, tocá un producto y elegí \"Avisarme cuando baje\": " +
                        "revisamos los precios varias veces por día y te avisamos si baja.",
                        textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(watches, key = { it.productId }) { w -> WatchCard(w, current[w.productId] ?: w.lastPrice, onRemove = { viewModel.remove(w.productId) }) }
                }
            }
        }
    }
}

@Composable
private fun WatchCard(w: PriceWatchEntity, price: Double, onRemove: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(w.nombre, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                Text(listOf(w.marca, w.cadena).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val diff = price - w.initialPrice
                if (w.initialPrice > 0 && kotlin.math.abs(diff) >= 1) {
                    val pct = (diff / w.initialPrice * 100).toInt()
                    Text("${if (diff < 0) "▼" else "▲"} ${kotlin.math.abs(pct)}% desde que lo seguís (${money(w.initialPrice)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (diff < 0) Color(0xFF2E7D32) else MaterialTheme.colorScheme.error)
                }
            }
            Text(money(price), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            IconButton(onClick = onRemove) { Icon(Icons.Default.Delete, "Dejar de seguir") }
        }
    }
}
