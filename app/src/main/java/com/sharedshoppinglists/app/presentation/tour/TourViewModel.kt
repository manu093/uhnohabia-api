package com.sharedshoppinglists.app.presentation.tour

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sharedshoppinglists.app.data.local.OwnPromosStore
import com.sharedshoppinglists.app.data.remote.SepaCatalogClient
import com.sharedshoppinglists.app.data.remote.TourApiClient
import com.sharedshoppinglists.app.data.remote.PromoBancaria
import com.sharedshoppinglists.app.domain.model.ChainPromos
import com.sharedshoppinglists.app.domain.model.DayPromo
import com.sharedshoppinglists.app.domain.model.OpcionProducto
import com.sharedshoppinglists.app.data.local.ActivePromosStore
import com.sharedshoppinglists.app.domain.model.OwnPromo
import com.sharedshoppinglists.app.domain.model.TourItem
import com.sharedshoppinglists.app.domain.model.TourRequest
import com.sharedshoppinglists.app.domain.model.TourResult
import com.sharedshoppinglists.app.domain.repository.ShoppingListRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Calendar
import javax.inject.Inject

data class TourUiState(
    val items: List<TourItem> = emptyList(),
    val catalogStatus: com.sharedshoppinglists.app.data.remote.CatalogStatus? = null,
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
    val dbPromos: List<PromoBancaria> = emptyList(),   // promos bancarias del sistema
    val activeDbIds: Set<String> = emptySet(),          // marcadas como "La tengo"
    val selectedChains: Set<String>? = null,            // null = los supers con promo activa
    val includeNoPromo: Boolean = true,                 // sumar supers sin promo si convienen
    val dayTotals: List<DayTotal>? = null,              // "¿Qué día conviene?" (null = no calculado)
    val loadingDays: Boolean = false,
) {
    val activeItems get() = items.filter { it.key !in removed }
    val promosToday get() = promos.filter { it.appliesOn(dia) }
    val allChains get() = (cadenas + result?.cadenasConsideradas.orEmpty() + dbPromos.map { it.cadena }).distinct().sorted()
    val chainPromos get() = TourViewModel.chainPromos(dia, promos, dbPromos, activeDbIds, allChains)
    val chosenChains: Set<String> get() = selectedChains ?: chainPromos.filter { it.tieneActiva }.map { it.cadena }.toSet()

    /** Supers que no entran al tour: los que sacaste, los que tienen promo y no elegiste,
     *  y (si no queres supers sin promo) todos los que no elegiste. */
    val excludedForRequest: Set<String> get() {
        val conPromo = chainPromos.filter { it.tieneActiva }.map { it.cadena }.toSet()
        val noElegidos = allChains.filter { it !in chosenChains }.toSet()
        return excluded + (noElegidos intersect conPromo) + (if (includeNoPromo) emptySet() else noElegidos)
    }
}

/** Total estimado del tour si compraras ese dia (con las promos de ese dia). */
data class DayTotal(val dia: String, val total: Double?, val ahorro: Double, val faltantes: Int)

@HiltViewModel
class TourViewModel @Inject constructor(
    private val shoppingListRepository: ShoppingListRepository,
    private val catalog: SepaCatalogClient,
    private val tourApi: TourApiClient,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _state = MutableStateFlow(TourUiState(
        promos = OwnPromosStore.load(context),
        activeDbIds = ActivePromosStore.load(context),
    ))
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
            runCatching { catalog.getPromos() }.getOrNull()?.let { p -> _state.update { it.copy(dbPromos = p) } }
            runCatching { catalog.getStatus() }.getOrNull()?.let { st -> _state.update { it.copy(catalogStatus = st) } }
        }
    }

    fun recompute(keepDays: Boolean = false) {
        val s = _state.value
        if (s.activeItems.isEmpty()) {
            _state.update { it.copy(result = null, loading = false, error = "No hay productos pendientes en la lista.") }
            return
        }
        job?.cancel()
        job = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                val result = tourApi.tour(buildRequest(s))
                // Cualquier cambio invalida la comparacion por dia
                _state.update { it.copy(result = result, loading = false, dayTotals = if (keepDays) it.dayTotals else null) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.message ?: "No se pudo calcular el tour.") }
            }
        }
    }

    private fun buildRequest(s: TourUiState): TourRequest {
        val chainPrefs = context.getSharedPreferences("chain_prefs", Context.MODE_PRIVATE)
        return TourRequest(
            items = s.activeItems,
            dia = s.dia,
            // Solo cuentan tus promos y las marcadas con "La tengo" (Mis bancos y promos)
            mediosPagoIds = emptyList(),
            tarjetasSeleccionadas = emptyMap(),
            promosPropias = s.promos,
            promosIds = s.activeDbIds.mapNotNull { it.toIntOrNull() },
            cadenas = chainPrefs.getStringSet("selected_chains", null)?.toList() ?: emptyList(),
            excluidas = s.excludedForRequest,
            fijados = s.pinned.filterKeys { it !in s.removed },
            maxSupers = s.maxSupers,
            ahorroMinimoPorSuper = 2000.0,
        )
    }

    /** Relee "Mis bancos y promos" (al volver de esa pantalla) y recalcula si cambio algo. */
    fun reloadPromos() {
        val own = OwnPromosStore.load(context)
        val active = ActivePromosStore.load(context)
        val s = _state.value
        if (own == s.promos && active == s.activeDbIds) return
        _state.update { it.copy(promos = own, activeDbIds = active) }
        if (s.items.isNotEmpty()) recompute()
    }

    /** Calcula el tour para cada dia de la semana (en paralelo) con la misma lista y ajustes. */
    fun compareDays() {
        val s = _state.value
        if (s.activeItems.isEmpty() || s.loadingDays) return
        _state.update { it.copy(loadingDays = true) }
        viewModelScope.launch {
            val totals = kotlinx.coroutines.coroutineScope {
                DAYS.map { d ->
                    async {
                        // Cada dia con sus propias promos: la eleccion de supers vuelve a "los que tienen promo"
                        val r = runCatching { tourApi.tour(buildRequest(s.copy(dia = d, selectedChains = null))) }.getOrNull()
                        DayTotal(d, r?.totalFinal, r?.ahorro ?: 0.0, r?.faltantes?.size ?: 0)
                    }
                }.map { it.await() }
            }
            _state.update { it.copy(dayTotals = totals, loadingDays = false) }
        }
    }

    // --- Ajustes generales ---
    // Al cambiar de dia cambian las promos: la eleccion de supers vuelve a "los que tienen promo"
    fun setDay(dia: String) { _state.update { it.copy(dia = dia, selectedChains = null) }; recompute(keepDays = true) }

    fun toggleChain(cadena: String) {
        _state.update { s ->
            val cur = s.chosenChains
            s.copy(selectedChains = if (cadena in cur) cur - cadena else cur + cadena,
                excluded = s.excluded - cadena)
        }
        recompute()
    }

    fun setIncludeNoPromo(v: Boolean) { _state.update { it.copy(includeNoPromo = v) }; recompute() }

    /** "La tengo" en una promo bancaria del sistema (se guarda igual que en Mis descuentos bancarios). */
    fun toggleDbPromo(id: Int) {
        val key = id.toString()
        val ids = _state.value.activeDbIds.let { if (key in it) it - key else it + key }
        ActivePromosStore.save(context, ids)
        _state.update { it.copy(activeDbIds = ids) }
        recompute()
    }
    fun setMaxSupers(n: Int) { _state.update { it.copy(maxSupers = n.coerceIn(1, 6)) }; recompute() }
    fun excludeChain(c: String) {
        _state.update { s ->
            s.copy(excluded = s.excluded + c, pinned = s.pinned.filterValues { it != c },
                selectedChains = s.chosenChains - c)
        }
        recompute()
    }
    fun includeChain(c: String) {
        _state.update { s -> s.copy(excluded = s.excluded - c, selectedChains = s.chosenChains + c) }
        recompute()
    }

    // --- Ajustes por producto ---
    fun pin(key: String, cadena: String?) {
        _state.update { s ->
            s.copy(pinned = if (cadena == null) s.pinned - key else s.pinned + (key to cadena),
                excluded = if (cadena == null) s.excluded else s.excluded - cadena,
                selectedChains = if (cadena != null && cadena !in s.chosenChains) s.chosenChains + cadena else s.selectedChains)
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

    companion object {
        /** Supers con alguna promo el dia elegido (propias + del sistema), los activos primero. */
        fun chainPromos(
            dia: String, own: List<OwnPromo>, db: List<PromoBancaria>, activeDbIds: Set<String>, allChains: List<String>,
        ): List<ChainPromos> {
            val map = linkedMapOf<String, MutableList<DayPromo>>()
            fun key(c: String) = allChains.firstOrNull { it.equals(c, ignoreCase = true) } ?: c
            own.filter { it.vigente() && it.appliesOn(dia) }.forEach { p ->
                val chains = p.cadenas.ifEmpty { allChains }
                chains.forEach { c ->
                    map.getOrPut(key(c)) { mutableListOf() }
                        .add(DayPromo("own:${p.id}", p.medio, p.pct, p.tope, propia = true, activa = true,
                            compartido = p.compartido && p.tope != null))
                }
            }
            db.filter { it.diaSemana.isBlank() || OwnPromo.sameDay(it.diaSemana, dia) }.forEach { p ->
                val medio = listOf(p.banco, p.tarjeta).filter { it.isNotBlank() }.distinct().joinToString(" · ")
                map.getOrPut(key(p.cadena)) { mutableListOf() }.add(
                    DayPromo("db:${p.id}", medio, p.descuentoPct, p.topeReintegro.takeIf { it > 0 },
                        propia = false, activa = p.id.toString() in activeDbIds)
                )
            }
            return map.map { (c, ps) -> ChainPromos(c, ps.sortedWith(compareBy({ !it.activa }, { -it.pct }))) }
                .sortedWith(compareBy({ !it.tieneActiva }, { it.cadena }))
        }

        /** Nombres como los guarda la base de promos ("Sábados" en plural). */
        val DAYS = listOf("Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábados", "Domingo")

        fun today(): String = when (Calendar.getInstance().get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> "Lunes"; Calendar.TUESDAY -> "Martes"; Calendar.WEDNESDAY -> "Miércoles"
            Calendar.THURSDAY -> "Jueves"; Calendar.FRIDAY -> "Viernes"; Calendar.SATURDAY -> "Sábados"
            else -> "Domingo"
        }
    }
}
