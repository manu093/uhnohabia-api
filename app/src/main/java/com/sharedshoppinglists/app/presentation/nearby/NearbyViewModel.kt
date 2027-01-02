package com.sharedshoppinglists.app.presentation.nearby

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sharedshoppinglists.app.data.location.CurrentLocation
import com.sharedshoppinglists.app.data.remote.NearbyApiClient
import com.sharedshoppinglists.app.data.remote.NearbyResult
import com.sharedshoppinglists.app.domain.model.TourItem
import com.sharedshoppinglists.app.domain.repository.ShoppingListRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NearbyUiState(
    val items: List<TourItem> = emptyList(),
    val radioKm: Double = 5.0,
    val loading: Boolean = false,
    val status: String? = null,
    val error: String? = null,
    val result: NearbyResult? = null,
    val approximate: Boolean = false,
    val needsPermission: Boolean = false,
)

@HiltViewModel
class NearbyViewModel @Inject constructor(
    private val repository: ShoppingListRepository,
    private val api: NearbyApiClient,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _state = MutableStateFlow(NearbyUiState())
    val state: StateFlow<NearbyUiState> = _state.asStateFlow()
    private var loadedListId: String? = null
    private var job: Job? = null

    fun load(listId: String) {
        if (loadedListId == listId) return
        loadedListId = listId
        viewModelScope.launch {
            val items = repository.getProducts(listId).first().filter { !it.isPurchased }.map { p ->
                val nombre = if (p.preferredBrand.isNotBlank()) "${p.name} ${p.preferredBrand}" else p.name
                TourItem(key = p.id, nombre = nombre, cantidad = p.quantity.coerceAtLeast(0.1), unidad = p.unit)
            }
            _state.update { it.copy(items = items) }
            search()
        }
    }

    fun setRadius(km: Double) {
        if (km == _state.value.radioKm) return
        _state.update { it.copy(radioKm = km) }
        search()
    }

    /** Se llama al volver del pedido de permiso o al tocar "Reintentar". */
    fun search() {
        val s = _state.value
        if (s.items.isEmpty()) {
            _state.update { it.copy(error = "No hay productos pendientes en la lista.", loading = false) }
            return
        }
        if (!CurrentLocation.hasPermission(context)) {
            _state.update { it.copy(needsPermission = true, loading = false) }
            return
        }
        job?.cancel()
        job = viewModelScope.launch {
            _state.update { it.copy(needsPermission = false, loading = true, error = null, status = "Buscando tu ubicación…",
                approximate = CurrentLocation.isApproximate(context)) }
            val loc = CurrentLocation.get(context)
            if (loc == null) {
                _state.update { it.copy(loading = false, status = null,
                    error = "No pudimos saber dónde estás. Revisá que la ubicación del teléfono esté activada.") }
                return@launch
            }
            try {
                val r = api.cerca(loc.latitude, loc.longitude, s.items.take(40), _state.value.radioKm) { msg ->
                    _state.update { it.copy(status = msg) }
                }
                _state.update { it.copy(result = r, loading = false, status = null,
                    error = if (r.sucursales.isEmpty()) "No encontramos supermercados que informen precios a menos de " +
                        "${_state.value.radioKm.toInt()} km. Probá con un radio más grande." else null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, status = null,
                    error = e.message ?: "No se pudieron consultar los precios. Revisá la conexión.") }
            }
        }
    }
}
