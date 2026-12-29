package com.sharedshoppinglists.app.presentation.shoppinglist

import com.sharedshoppinglists.app.domain.classifier.ProductClassifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sharedshoppinglists.app.data.remote.CatalogStatus
import com.sharedshoppinglists.app.data.remote.SepaCatalogClient
import com.sharedshoppinglists.app.domain.model.CustomCategory
import com.sharedshoppinglists.app.domain.model.KnownProduct
import com.sharedshoppinglists.app.domain.model.PendingInvitation
import com.sharedshoppinglists.app.domain.model.Product
import com.sharedshoppinglists.app.domain.model.ShoppingList
import com.sharedshoppinglists.app.domain.repository.AuthRepository
import com.sharedshoppinglists.app.domain.repository.CustomCategoryRepository
import com.sharedshoppinglists.app.domain.repository.KnownProductRepository
import com.sharedshoppinglists.app.domain.repository.SharedListRepository
import com.sharedshoppinglists.app.domain.repository.ShoppingListRepository
import com.google.firebase.firestore.FirebaseFirestore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.time.Instant
import java.util.UUID
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ShoppingListViewModel @Inject constructor(
    private val shoppingListRepository: ShoppingListRepository,
    private val authRepository: AuthRepository,
    private val customCategoryRepository: CustomCategoryRepository,
    private val knownProductRepository: KnownProductRepository,
    private val sharedListRepository: SharedListRepository,
    private val sepaCatalogClient: SepaCatalogClient
) : ViewModel() {

    private val _currentUserId = MutableStateFlow<String?>(null)
    private val _selectedListId = MutableStateFlow<String?>(null)
    private val _currentUserDisplayName = MutableStateFlow<String>("")

    val currentUserId: StateFlow<String?> = _currentUserId.asStateFlow()

    private val _autocompleteSuggestions = MutableStateFlow<List<KnownProduct>>(emptyList())
    val autocompleteSuggestions: StateFlow<List<KnownProduct>> = _autocompleteSuggestions.asStateFlow()

    private val _pendingInvitations = MutableStateFlow<List<PendingInvitation>>(emptyList())
    val pendingInvitations: StateFlow<List<PendingInvitation>> = _pendingInvitations.asStateFlow()

    private val _notifications = MutableStateFlow<List<String>>(emptyList())
    val notifications: StateFlow<List<String>> = _notifications.asStateFlow()

    private val _catalogStatus = MutableStateFlow<CatalogStatus?>(null)
    val catalogStatus: StateFlow<CatalogStatus?> = _catalogStatus.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()
    fun clearError() { _error.value = null }

    val shoppingLists: StateFlow<List<ShoppingList>> = _currentUserId
        .flatMapLatest { userId ->
            if (userId != null) shoppingListRepository.getLists(userId) else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val products: StateFlow<List<Product>> = _selectedListId
        .flatMapLatest { listId ->
            if (listId != null) shoppingListRepository.getProducts(listId) else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val categories: StateFlow<List<CustomCategory>> = customCategoryRepository.getAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init {
        loadCatalogStatus()
        // Invitacion abierta desde un link: se acepta en cuanto hay sesion iniciada
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                com.sharedshoppinglists.app.presentation.shared.PendingInviteLink.id, _currentUserId
            ) { inviteId, uid -> inviteId to uid }.collect { (inviteId, uid) ->
                if (inviteId != null && uid != null) {
                    com.sharedshoppinglists.app.presentation.shared.PendingInviteLink.id.value = null
                    acceptInvitation(inviteId)
                }
            }
        }
        viewModelScope.launch {
            authRepository.getCurrentUser().collect { user ->
                _currentUserId.value = user?.id
                if (user != null) {
                    // Get display name from Firebase Auth
                    val auth = com.google.firebase.auth.FirebaseAuth.getInstance()
                    _currentUserDisplayName.value = auth.currentUser?.displayName?.takeIf { it.isNotBlank() }
                        ?: auth.currentUser?.email?.substringBefore("@")
                        ?: "Yo"
                    loadPendingInvitations()
                    loadNotifications(user.id)
                } else {
                    _pendingInvitations.value = emptyList()
                }
            }
        }
    }

    private fun loadCatalogStatus() {
        viewModelScope.launch {
            sepaCatalogClient.getStatus()?.let { _catalogStatus.value = it }
        }
    }

    /** Al volver a la pantalla: reintenta si al abrir la app no habia conexion. */
    fun refreshCatalogStatusIfMissing() {
        if (_catalogStatus.value == null) loadCatalogStatus()
    }

    fun selectList(listId: String) {
        _selectedListId.value = listId
    }

    fun clearSelection() {
        _selectedListId.value = null
    }

    fun createList(name: String, emoji: String = "") {
        val userId = _currentUserId.value ?: return
        viewModelScope.launch {
            shoppingListRepository.createList(name, userId, emoji)
                .onFailure { _error.value = it.message ?: "No se pudo crear la lista." }
        }
    }

    fun deleteList(listId: String) {
        viewModelScope.launch {
            shoppingListRepository.deleteList(listId)
                .onFailure { _error.value = it.message ?: "No se pudo eliminar la lista." }
        }
    }

    fun renameList(listId: String, newName: String) {
        viewModelScope.launch {
            shoppingListRepository.renameList(listId, newName)
                .onFailure { _error.value = it.message ?: "No se pudo renombrar la lista." }
        }
    }

    private val _duplicateProduct = MutableStateFlow<Product?>(null)
    val duplicateProduct: StateFlow<Product?> = _duplicateProduct.asStateFlow()
    private var _pendingNewProduct: Product? = null

    fun addProduct(
        name: String,
        quantity: Double,
        unit: String,
        categoryId: String,
        categoryName: String,
        categoryEmoji: String,
        emoji: String,
        preferredBrand: String = ""
    ) {
        val listId = _selectedListId.value ?: return
        val userId = _currentUserDisplayName.value.ifBlank { _currentUserId.value ?: "" }
        val newProduct = Product(
            id = "",
            name = name,
            quantity = quantity,
            unit = unit,
            categoryId = categoryId,
            categoryName = categoryName,
            categoryEmoji = categoryEmoji,
            emoji = emoji,
            preferredBrand = preferredBrand,
            isPurchased = false,
            lastModifiedBy = userId,
            lastModifiedAt = Instant.now()
        )
        // Check for duplicate (same name, different brand or no brand)
        val existing = products.value.find {
            ProductClassifier.normalize(it.name) == ProductClassifier.normalize(name) && !it.isPurchased
        }
        if (existing != null) {
            _pendingNewProduct = newProduct
            _duplicateProduct.value = existing
            return
        }
        doAddProduct(listId, newProduct)
    }

    fun confirmAddDuplicate(merge: Boolean) {
        val listId = _selectedListId.value ?: return
        val existing = _duplicateProduct.value ?: return
        val pending = _pendingNewProduct ?: return
        _duplicateProduct.value = null
        _pendingNewProduct = null
        if (merge) {
            // Sum quantities to existing product
            viewModelScope.launch {
                shoppingListRepository.updateProduct(listId, existing.copy(
                    quantity = existing.quantity + pending.quantity,
                    lastModifiedAt = Instant.now()
                ))
            }
        } else {
            doAddProduct(listId, pending)
        }
    }

    fun dismissDuplicate() {
        _duplicateProduct.value = null
        _pendingNewProduct = null
    }

    private fun doAddProduct(listId: String, product: Product) {
        viewModelScope.launch {
            val resolved = withAutoCategory(product)
            shoppingListRepository.addProduct(listId, resolved)
                .onFailure { _error.value = it.message ?: "No se pudo agregar el producto." }
            // Se guarda ya clasificado: asi "Mis productos" se corrige solo si tenia "Otros"
            knownProductRepository.saveOrIncrement(
                KnownProduct(
                    id = UUID.randomUUID().toString(),
                    name = resolved.name,
                    emoji = resolved.emoji,
                    categoryId = resolved.categoryId,
                    defaultUnit = resolved.unit
                )
            )
        }
    }

    fun updateProduct(product: Product) {
        val listId = _selectedListId.value ?: return
        viewModelScope.launch {
            shoppingListRepository.updateProduct(listId, product)
                .onFailure { _error.value = it.message ?: "No se pudo actualizar el producto." }
        }
    }

    fun removeProduct(productId: String) {
        val listId = _selectedListId.value ?: return
        viewModelScope.launch {
            shoppingListRepository.removeProduct(listId, productId)
                .onFailure { _error.value = it.message ?: "No se pudo eliminar el producto." }
        }
    }

    fun toggleProductPurchased(productId: String, purchased: Boolean) {
        val listId = _selectedListId.value ?: return
        viewModelScope.launch {
            shoppingListRepository.markProductAsPurchased(listId, productId, purchased)
                .onFailure { _error.value = it.message ?: "No se pudo actualizar el producto." }
        }
    }

    fun searchProducts(query: String) {
        viewModelScope.launch {
            _autocompleteSuggestions.value = if (query.length >= 2) {
                knownProductRepository.searchByName(query)
            } else {
                emptyList()
            }
        }
    }

    fun clearSuggestions() {
        _autocompleteSuggestions.value = emptyList()
    }

    private fun loadPendingInvitations() {
        viewModelScope.launch {
            sharedListRepository.getPendingInvitations()
                .onSuccess { _pendingInvitations.value = it }
        }
    }

    /** Se llama al volver a la pantalla de listas: la invitacion puede haber llegado despues. */
    fun refreshInvitations() {
        if (_currentUserId.value != null) loadPendingInvitations()
    }

    fun acceptInvitation(invitationId: String) {
        val userId = _currentUserId.value ?: return
        viewModelScope.launch {
            sharedListRepository.acceptInvitation(invitationId)
                .onSuccess { listName ->
                    _pendingInvitations.value = _pendingInvitations.value.filter { it.id != invitationId }
                    _error.value = "Te uniste a la lista $listName"
                    // Fuerza a recargar las listas para que aparezca la nueva
                    _currentUserId.value = null
                    _currentUserId.value = userId
                }
                .onFailure { _error.value = it.message ?: "No se pudo aceptar la invitación." }
        }
    }

    fun declineInvitation(invitationId: String) {
        viewModelScope.launch {
            sharedListRepository.declineInvitation(invitationId)
                .onSuccess { _pendingInvitations.value = _pendingInvitations.value.filter { it.id != invitationId } }
                .onFailure { _error.value = it.message ?: "No se pudo rechazar la invitación." }
        }
    }

    fun createCategory(name: String, emoji: String) {
        viewModelScope.launch {
            val maxOrder = categories.value.maxOfOrNull { it.sortOrder } ?: -1
            val category = CustomCategory(
                id = UUID.randomUUID().toString(),
                name = name,
                emoji = emoji,
                sortOrder = maxOrder + 1
            )
            customCategoryRepository.insert(category)
        }
    }

    private fun loadNotifications(userId: String) {
        viewModelScope.launch {
            try {
                val docs = FirebaseFirestore.getInstance().collection("notifications")
                    .whereEqualTo("userId", userId)
                    .whereEqualTo("read", false)
                    .get()
                    .await()
                val messages = docs.documents.mapNotNull { it.getString("message") }
                _notifications.value = messages
                // Mark as read
                for (doc in docs.documents) {
                    doc.reference.update("read", true)
                }
            } catch (_: Exception) { }
        }
    }


    fun duplicateList(listId: String, newName: String) {
        val userId = _currentUserId.value ?: return
        viewModelScope.launch {
            val sourceProducts = shoppingListRepository.getProducts(listId).first()
            val result = shoppingListRepository.createList(newName, userId)
            result.getOrNull()?.let { newList ->
                sourceProducts.forEach { p ->
                    shoppingListRepository.addProduct(newList.id, p.copy(id = "", isPurchased = false))
                }
            }
        }
    }

    fun getFrequentProducts(): kotlinx.coroutines.flow.Flow<List<KnownProduct>> {
        return knownProductRepository.getMostUsed(10)
    }
    /**
     * Importa lineas pegadas (ej. de WhatsApp). Por cada una detecta cantidad/unidad y asigna
     * categoria y emoji: primero segun el historial del usuario (productos conocidos) y si no,
     * con el clasificador offline. Siempre usa una categoria real del usuario.
     */
    /**
     * Productos que llegan sin categoria (frecuentes, voz) o con "Otros"/📦 heredado de "Mis productos"
     * (de cuando la app no clasificaba): se clasifican con el diccionario. Una categoria elegida a mano
     * que no sea "Otros" se respeta.
     */
    private suspend fun withAutoCategory(product: Product): Product {
        val categories = try { customCategoryRepository.getAllOnce() } catch (_: Exception) { return product }
        val current = categories.firstOrNull { it.id == product.categoryId }
        val generic = (current == null && product.categoryName.isBlank()) ||
            ProductClassifier.normalize(current?.name ?: product.categoryName) == ProductClassifier.normalize(ProductClassifier.OTROS)
        val suggestion = ProductClassifier.classify(product.name)
        if (!generic || suggestion == null) {
            // Igual completa nombre y emoji de la categoria si venian vacios
            return if (current != null && product.categoryName.isBlank())
                product.copy(categoryName = current.name, categoryEmoji = current.emoji) else product
        }
        val target = categories.firstOrNull {
            ProductClassifier.normalize(it.name) == ProductClassifier.normalize(suggestion.categoryName)
        } ?: return product
        val emoji = product.emoji.takeIf { it.isNotBlank() && it != "\uD83D\uDCE6" } ?: suggestion.emoji
        return product.copy(categoryId = target.id, categoryName = target.name, categoryEmoji = target.emoji, emoji = emoji)
    }

    fun importProducts(lines: List<String>) {
        val listId = _selectedListId.value ?: return
        val userId = _currentUserDisplayName.value.ifBlank { _currentUserId.value ?: "" }
        viewModelScope.launch {
            val categories = try { customCategoryRepository.getAllOnce() } catch (_: Exception) { emptyList() }
            fun categoryNamed(name: String) = categories.firstOrNull {
                ProductClassifier.normalize(it.name) == ProductClassifier.normalize(name)
            }
            val fallback = categoryNamed(ProductClassifier.OTROS)
            // Lo que ya esta pendiente en la lista (y lo que se va agregando en esta importacion):
            // un producto repetido suma cantidad en vez de duplicarse.
            val current = try { shoppingListRepository.getProducts(listId).first() } catch (_: Exception) { products.value }
            val pendingByName = current.filter { !it.isPurchased }
                .associateBy { ProductClassifier.normalize(it.name) }.toMutableMap()

            lines.mapNotNull { ProductClassifier.parseLine(it) }.forEach { item ->
                val dup = pendingByName[ProductClassifier.normalize(item.name)]
                if (dup != null && dup.unit.equals(item.unit, ignoreCase = true)) {
                    val merged = dup.copy(quantity = dup.quantity + item.quantity, lastModifiedBy = userId, lastModifiedAt = Instant.now())
                    shoppingListRepository.updateProduct(listId, merged)
                        .onSuccess { pendingByName[ProductClassifier.normalize(item.name)] = it }
                        .onFailure { _error.value = it.message ?: "No se pudo importar ${item.name}." }
                    return@forEach
                }
                val known = try {
                    knownProductRepository.searchByName(item.name).firstOrNull {
                        ProductClassifier.normalize(it.name) == ProductClassifier.normalize(item.name)
                    }
                } catch (_: Exception) { null }
                val suggestion = ProductClassifier.classify(item.name)
                // Lo conocido gana, salvo que sea "Otros"/📦 (quedo asi de antes) y el diccionario sepa algo mejor
                val knownCategory = known?.categoryId?.takeIf { it.isNotBlank() }?.let { id -> categories.firstOrNull { it.id == id } }
                    ?.takeUnless { it.id == fallback?.id && suggestion != null }
                val category = knownCategory ?: suggestion?.let { categoryNamed(it.categoryName) } ?: fallback
                val emoji = known?.emoji?.takeIf { it.isNotBlank() && it != "\uD83D\uDCE6" } ?: suggestion?.emoji ?: known?.emoji ?: ""

                shoppingListRepository.addProduct(listId, Product(
                    id = "", name = item.name, quantity = item.quantity, unit = item.unit,
                    categoryId = category?.id ?: "",
                    categoryName = category?.name ?: ProductClassifier.OTROS,
                    categoryEmoji = category?.emoji ?: "\uD83D\uDCE6",
                    emoji = emoji,
                    isPurchased = false, lastModifiedBy = userId, lastModifiedAt = Instant.now()
                )).onSuccess {
                    pendingByName[ProductClassifier.normalize(item.name)] = it
                    knownProductRepository.saveOrIncrement(KnownProduct(
                        id = "", name = it.name, emoji = it.emoji, categoryId = it.categoryId, defaultUnit = it.unit))
                }
                  .onFailure { _error.value = it.message ?: "No se pudo importar ${item.name}." }
            }
        }
    }

    fun updateListEmoji(listId: String, emoji: String) {
        viewModelScope.launch {
            shoppingListRepository.updateListEmoji(listId, emoji)
                .onFailure { _error.value = it.message ?: "No se pudo cambiar el ícono." }
        }
    }

    fun dismissNotifications() {
        _notifications.value = emptyList()
    }

    fun uncheckAllProducts() {
        val listId = _selectedListId.value ?: return
        viewModelScope.launch {
            products.value.filter { it.isPurchased }.forEach { product ->
                shoppingListRepository.markProductAsPurchased(listId, product.id, false)
            }
        }
    }
}
