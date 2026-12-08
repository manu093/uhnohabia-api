package com.sharedshoppinglists.app.presentation.tour

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sharedshoppinglists.app.data.local.OwnPromosStore
import com.sharedshoppinglists.app.data.local.PaymentMethodsStore
import com.sharedshoppinglists.app.data.remote.SepaCatalogClient
import com.sharedshoppinglists.app.data.remote.TourApiClient
import com.sharedshoppinglists.app.domain.model.OpcionProducto
import com.sharedshoppinglists.app.domain.model.OwnPromo
import com.sharedshoppinglists.app.domain.model.TourItem
import com.sharedshoppinglists.app.domain.model.TourRequest
import com.sharedshoppinglists.app.domain.model.TourResult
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
import java.util.Calendar
import java.util.UUID
import javax.inject.Inject

data class TourUiState(
    val items: List<TourItem> = emptyList(),
    val removed: Set<String> = emptySet(),          // productos sacados del tour
    val dia: String = TourViewModel.today(),
    val maxSupers: Int = 3,
    val excluded: Set<String> = emptySet(),         // supers que el usuario no quiere
    val pinned: Map<String, String> = emptyMap(),   // producto -> super fijado
    val promos: List<OwnPromo> = emptyList(),
    val cadenas: List<String> = emptyList(),
    val options: Map<String, List<OpcionProducto>> = emptyMap(),
    val loadingOptions: Set<String> = emptySet(),
    val result: TourResult? = null,
    val loading: Boolean = false,
    val error: String? = null,
) {
    val activeItems get() = items.filter { it.key !in removed }
    val promosToday get() = promos.filter { it.appliesOn(dia) }
}

@HiltViewModel
class TourViewModel @Inject constructor(
    private val shoppingListRepository: ShoppingListRepository,
    private val catalog: SepaCatalogClient,
    private val tourApi: TourApiClient,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _state = MutableStateFlow(TourUiState(promos = OwnPromosStore.load(context)))
    val state: StateFlow<TourUiState> = _state.asStateFlow()
    private var job: Job? = null
    private var loadedListId: String? = null

    fun load(listId: String) {
        if (loadedListId == listId) return
        loadedListId = listId
        viewModelScope.launch {
            val products = shoppingListRepository.getProducts(listId).first().filter { !it.isPurchased }
            val items = products.map { p ->
                val nombre = if (p.preferredBrand.isNotBlank()) "${p.name} ${p.preferredBrand}" else p.name
                TourItem(key = p.id, nombre = nombre, cantidad = p.quantity.coerceAtLeast(0.1), unidad = p.unit)
            }
            _state.update { it.copy(items = items) }
            recompute()
            runCatching { catalog.getCadenas() }.getOrNull()?.let { c -> _state.update { it.copy(cadenas = c) } }
        }
    }

    fun recompute() {
        val s = _state.value
        if (s.activeItems.isEmpty()) {
            _state.update { it.copy(result = null, loading = false, error = "No hay productos pendientes en la lista.") }
            return
        }
        job?.cancel()
        job = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val chainPrefs = context.getSharedPreferences("chain_prefs", Context.MODE_PRIVATE)
                val req = TourRequest(
                    items = s.activeItems,
                    dia = s.dia,
                    mediosPagoIds = PaymentMethodsStore.getSelectedIds(context).toList(),
                    tarjetasSeleccionadas = PaymentMethodsStore.getCardSelections(context).mapKeys { it.key.toString() },
                    promosPropias = s.promos,
                    cadenas = chainPrefs.getStringSet("selected_chains", null)?.toList() ?: emptyList(),
                    excluidas = s.excluded,
                    fijados = s.pinned.filterKeys { it !in s.removed },
                    maxSupers = s.maxSupers,
                    ahorroMinimoPorSuper = 2000.0,
                )
                val result = tourApi.tour(req)
                _state.update { it.copy(result = result, loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.message ?: "No se pudo calcular el tour.") }
            }
        }
    }

    // --- Ajustes generales ---
    fun setDay(dia: String) { _state.update { it.copy(dia = dia) }; recompute() }
    fun setMaxSupers(n: Int) { _state.update { it.copy(maxSupers = n.coerceIn(1, 6)) }; recompute() }
    fun excludeChain(c: String) {
        _state.update { s -> s.copy(excluded = s.excluded + c, pinned = s.pinned.filterValues { it != c }) }
        recompute()
    }
    fun includeChain(c: String) { _state.update { it.copy(excluded = it.excluded - c) }; recompute() }

    // --- Ajustes por producto ---
    fun pin(key: String, cadena: String?) {
        _state.update { s ->
            s.copy(pinned = if (cadena == null) s.pinned - key else s.pinned + (key to cadena),
                excluded = if (cadena == null) s.excluded else s.excluded - cadena)
        }
        recompute()
    }

    fun setQuantity(key: String, qty: Double) {
        if (qty <= 0) return
        _state.update { s -> s.copy(items = s.items.map { if (it.key == key) it.copy(cantidad = qty) else it }) }
        recompute()
    }

    fun removeItem(key: String) { _state.update { it.copy(removed = it.removed + key) }; recompute() }
    fun restoreItem(key: String) { _state.update { it.copy(removed = it.removed - key) }; recompute() }

    fun loadOptions(key: String) {
        val s = _state.value
        if (key in s.options || key in s.loadingOptions) return
        val item = s.items.find { it.key == key } ?: return
        _state.update { it.copy(loadingOptions = it.loadingOptions + key) }
        viewModelScope.launch {
            val opts = runCatching { catalog.buscarOpciones(item.nombre) }.getOrDefault(emptyList())
            _state.update { it.copy(options = it.options + (key to opts), loadingOptions = it.loadingOptions - key) }
        }
    }

    /** opcion == null -> "cualquier marca" (el mas barato de cada super). */
    fun chooseOption(key: String, opcion: OpcionProducto?) {
        _state.update { s ->
            s.copy(items = s.items.map { item ->
                if (item.key != key) item
                else if (opcion == null) item.copy(productoId = "cualquier_marca", marcaElegida = null)
                else item.copy(
                    productoId = opcion.preciosPorCadena.minByOrNull { it.precio }?.productoId ?: "cualquier_marca",
                    marcaElegida = listOf(opcion.marca, opcion.presentacion).filter { it.isNotBlank() }.joinToString(" · ")
                        .ifBlank { opcion.nombre },
                )
            })
        }
        recompute()
    }

    // --- Mis promos ---
    fun savePromo(p: OwnPromo) {
        val withId = if (p.id.isBlank()) p.copy(id = UUID.randomUUID().toString()) else p
        val list = _state.value.promos.filter { it.id != withId.id } + withId
        OwnPromosStore.save(context, list)
        _state.update { it.copy(promos = list) }
        recompute()
    }

    fun deletePromo(id: String) {
        val list = _state.value.promos.filter { it.id != id }
        OwnPromosStore.save(context, list)
        _state.update { it.copy(promos = list) }
        recompute()
    }

    companion object {
        /** Nombres como los guarda la base de promos ("Sábados" en plural). */
        val DAYS = listOf("Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábados", "Domingo")

        fun today(): String = when (Calendar.getInstance().get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> "Lunes"; Calendar.TUESDAY -> "Martes"; Calendar.WEDNESDAY -> "Miércoles"
            Calendar.THURSDAY -> "Jueves"; Calendar.FRIDAY -> "Viernes"; Calendar.SATURDAY -> "Sábados"
            else -> "Domingo"
        }
    }
}
