package com.sharedshoppinglists.app.presentation.manualcomparator

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sharedshoppinglists.app.data.local.dao.PriceWatchDao
import com.sharedshoppinglists.app.data.local.entity.PriceWatchEntity
import com.sharedshoppinglists.app.data.remote.CatalogStatus
import com.sharedshoppinglists.app.data.remote.PriceHistory
import com.sharedshoppinglists.app.data.remote.SepaCatalogClient
import com.sharedshoppinglists.app.data.remote.SepaProductInfo
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PriceCatalogViewModel @Inject constructor(
    private val catalogClient: SepaCatalogClient,
    private val priceWatchDao: PriceWatchDao
) : ViewModel() {

    /** Ids de los productos que el usuario sigue (alertas de precio). */
    val watchedIds: StateFlow<Set<String>> = priceWatchDao.observeIds().map { it.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    private val _detail = MutableStateFlow<SepaProductInfo?>(null)
    val detail: StateFlow<SepaProductInfo?> = _detail.asStateFlow()

    private val _history = MutableStateFlow<PriceHistory?>(null)
    val history: StateFlow<PriceHistory?> = _history.asStateFlow()

    private val _historyLoading = MutableStateFlow(false)
    val historyLoading: StateFlow<Boolean> = _historyLoading.asStateFlow()

    fun openDetail(product: SepaProductInfo) {
        _detail.value = product
        _history.value = null
        viewModelScope.launch {
            _historyLoading.value = true
            val h = try { catalogClient.getHistorial(product.id) } catch (_: Exception) { null }
            if (_detail.value?.id == product.id) _history.value = h
            _historyLoading.value = false
        }
    }

    fun closeDetail() { _detail.value = null; _history.value = null }

    fun toggleWatch(product: SepaProductInfo) {
        viewModelScope.launch {
            if (product.id in watchedIds.value) priceWatchDao.delete(product.id)
            else priceWatchDao.insert(PriceWatchEntity(
                productId = product.id, nombre = product.nombre, marca = product.marca, cadena = product.cadena,
                imagen = product.imagen, lastPrice = product.precio, initialPrice = product.precio,
                addedAt = System.currentTimeMillis()))
        }
    }

    private val _products = MutableStateFlow<List<SepaProductInfo>>(emptyList())
    val products: StateFlow<List<SepaProductInfo>> = _products.asStateFlow()

    private val _cadenas = MutableStateFlow<List<String>>(emptyList())
    val cadenas: StateFlow<List<String>> = _cadenas.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _status = MutableStateFlow<CatalogStatus?>(null)
    val status: StateFlow<CatalogStatus?> = _status.asStateFlow()

    private val _filterCadena = MutableStateFlow<String?>(null)
    val filterCadena: StateFlow<String?> = _filterCadena.asStateFlow()

    private val _promos = MutableStateFlow<List<com.sharedshoppinglists.app.data.remote.PromoBancaria>>(emptyList())
    val promos: StateFlow<List<com.sharedshoppinglists.app.data.remote.PromoBancaria>> = _promos.asStateFlow()

    init {
        viewModelScope.launch {
            _cadenas.value = try { catalogClient.getCadenas() } catch (_: Exception) { emptyList() }
            _status.value = try { catalogClient.getStatus() } catch (_: Exception) { null }
            _promos.value = try { catalogClient.getPromos() } catch (_: Exception) { emptyList() }
        }
    }

    fun searchProducts(query: String, marca: String? = null) {
        if (query.length < 2) { _products.value = emptyList(); return }
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null
            try {
                _products.value = catalogClient.searchProducts(query, marca, _filterCadena.value)
            } catch (_: Exception) {
                _products.value = emptyList()
                _error.value = "No se pudieron cargar los precios. Revis\u00e1 tu conexi\u00f3n."
            }
            _isLoading.value = false
        }
    }

    fun setFilterCadena(cadena: String?) { _filterCadena.value = cadena }
}
