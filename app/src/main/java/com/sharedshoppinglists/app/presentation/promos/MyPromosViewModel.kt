package com.sharedshoppinglists.app.presentation.promos

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sharedshoppinglists.app.data.local.ActivePromosStore
import com.sharedshoppinglists.app.data.local.OwnPromosStore
import com.sharedshoppinglists.app.data.remote.PromoBancaria
import com.sharedshoppinglists.app.data.remote.SepaCatalogClient
import com.sharedshoppinglists.app.domain.model.OwnPromo
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class MyPromosState(
    val own: List<OwnPromo> = emptyList(),
    val db: List<PromoBancaria> = emptyList(),
    val cadenas: List<String> = emptyList(),
    val activeIds: Set<String> = emptySet(),
    val loading: Boolean = true,
    val error: String? = null,
)

/** Un solo lugar para tus promos: las propias y las del sistema marcadas con "La tengo".
 *  Lo leen el Tour, Precios y el comparador manual. */
@HiltViewModel
class MyPromosViewModel @Inject constructor(
    private val catalog: SepaCatalogClient,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _state = MutableStateFlow(MyPromosState(
        own = OwnPromosStore.load(context), activeIds = ActivePromosStore.load(context)))
    val state: StateFlow<MyPromosState> = _state.asStateFlow()

    init { refresh() }

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            val promos = runCatching { catalog.getPromos() }
            val cadenas = runCatching { catalog.getCadenas() }.getOrDefault(emptyList())
            _state.update {
                it.copy(db = promos.getOrDefault(it.db), cadenas = cadenas.ifEmpty { it.cadenas }, loading = false,
                    error = if (promos.isFailure) "No se pudieron cargar las promos de los súper. Revisá la conexión." else null)
            }
        }
    }

    fun savePromo(p: OwnPromo) {
        val withId = if (p.id.isBlank()) p.copy(id = UUID.randomUUID().toString()) else p
        val list = _state.value.own.filter { it.id != withId.id } + withId
        OwnPromosStore.save(context, list)
        _state.update { it.copy(own = list) }
    }

    fun deletePromo(id: String) {
        val list = _state.value.own.filter { it.id != id }
        OwnPromosStore.save(context, list)
        _state.update { it.copy(own = list) }
    }

    fun toggle(id: Int) = setActive(listOf(id), id.toString() !in _state.value.activeIds)

    /** Marca o desmarca varias de una (p. ej. todas las de un banco). */
    fun setActive(ids: List<Int>, active: Boolean) {
        val keys = ids.map { it.toString() }.toSet()
        val next = if (active) _state.value.activeIds + keys else _state.value.activeIds - keys
        ActivePromosStore.save(context, next)
        _state.update { it.copy(activeIds = next) }
    }
}
