package com.sharedshoppinglists.app.data.repository

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.QuerySnapshot
import com.sharedshoppinglists.app.data.local.dao.CustomCategoryDao
import com.sharedshoppinglists.app.data.local.dao.PendingDeleteDao
import com.sharedshoppinglists.app.data.local.dao.ProductDao
import com.sharedshoppinglists.app.data.local.dao.ShoppingListDao
import com.sharedshoppinglists.app.data.local.entity.CustomCategoryEntity
import com.sharedshoppinglists.app.data.local.entity.PendingDeleteEntity
import com.sharedshoppinglists.app.data.local.entity.ProductEntity
import com.sharedshoppinglists.app.data.local.entity.ShoppingListEntity
import com.sharedshoppinglists.app.data.local.mapper.toDomain
import com.sharedshoppinglists.app.data.local.mapper.toEntity
import com.sharedshoppinglists.app.data.network.NetworkMonitor
import com.sharedshoppinglists.app.data.sync.OfflineSyncManager
import com.sharedshoppinglists.app.data.sync.OfflineSyncManager.Companion.LISTS_COLLECTION
import com.sharedshoppinglists.app.data.sync.OfflineSyncManager.Companion.PRODUCTS_SUBCOLLECTION
import com.sharedshoppinglists.app.domain.model.Product
import com.sharedshoppinglists.app.domain.model.ShoppingList
import com.sharedshoppinglists.app.domain.repository.ShoppingListRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/**
 * Room es la fuente de verdad de la UI. Firestore se sincroniza asi:
 * - Lectura: un listener en vivo mientras la pantalla observa las listas o los productos.
 *   Firestore cobra la consulta completa al engancharse y despues solo los documentos que
 *   cambian (antes se hacia un get() completo cada vez que se abria una lista).
 * - Escritura: primero local con pendingSync = true; se sube en segundo plano y se limpia el
 *   flag al confirmar. Lo que no se pudo subir lo reintenta [OfflineSyncManager].
 * - Borrado: queda registrado en pending_deletes hasta que Firestore lo confirma, para que
 *   lo borrado sin conexion no vuelva a bajar.
 */
class ShoppingListRepositoryImpl @Inject constructor(
    private val shoppingListDao: ShoppingListDao,
    private val productDao: ProductDao,
    private val customCategoryDao: CustomCategoryDao,
    private val pendingDeleteDao: PendingDeleteDao,
    private val firestore: FirebaseFirestore,
    private val networkMonitor: NetworkMonitor,
    private val externalScope: CoroutineScope
) : ShoppingListRepository {

    /** Ultima vez que se subio updatedAt de cada lista (para no escribir en cada tilde). */
    private val lastRemoteTouch = ConcurrentHashMap<String, Long>()

    // ---------- Listas ----------

    override suspend fun createList(name: String, ownerId: String, emoji: String): Result<ShoppingList> = runCatching {
        val now = Instant.now()
        val list = ShoppingList(
            id = UUID.randomUUID().toString(),
            name = name,
            ownerId = ownerId,
            members = listOf(ownerId),
            isShared = false,
            emoji = emoji,
            createdAt = now,
            updatedAt = now
        )
        val entity = list.toEntity(pendingSync = true)
        shoppingListDao.insert(entity)
        pushList(entity, isNew = true)
        list
    }

    override suspend fun renameList(listId: String, newName: String): Result<Unit> =
        editList(listId) { it.copy(name = newName) }

    override suspend fun updateListEmoji(listId: String, emoji: String): Result<Unit> =
        editList(listId) { it.copy(emoji = emoji) }

    private suspend fun editList(listId: String, change: (ShoppingListEntity) -> ShoppingListEntity): Result<Unit> = runCatching {
        val entity = shoppingListDao.getById(listId) ?: throw IllegalStateException("List not found")
        val updated = change(entity).copy(updatedAt = Instant.now().toEpochMilli(), pendingSync = true)
        shoppingListDao.update(updated)
        pushList(updated)
    }

    private fun pushList(entity: ShoppingListEntity, isNew: Boolean = false) {
        if (!networkMonitor.isCurrentlyOnline()) return
        externalScope.launch {
            try {
                OfflineSyncManager.syncListToFirestore(firestore, entity, isNew)
                shoppingListDao.updatePendingSync(entity.id, false)
                lastRemoteTouch[entity.id] = System.currentTimeMillis()
            } catch (e: Exception) {
                Log.w(TAG, "List ${entity.id} queda pendiente", e)
            }
        }
    }

    override suspend fun deleteList(listId: String): Result<Unit> = runCatching {
        productDao.deleteByListId(listId)
        shoppingListDao.deleteById(listId)
        pendingDeleteDao.deleteProductsOfList(listId)
        pendingDeleteDao.insert(PendingDeleteEntity(listId, listId, PendingDeleteEntity.KIND_LIST))
        if (networkMonitor.isCurrentlyOnline()) {
            try {
                OfflineSyncManager.deleteListRemote(firestore, listId)
                pendingDeleteDao.deleteById(listId)
            } catch (e: Exception) {
                Log.w(TAG, "Borrado de lista $listId queda pendiente", e)
            }
        }
    }

    override fun getLists(userId: String): Flow<List<ShoppingList>> = channelFlow {
        val snapshots = Channel<QuerySnapshot>(Channel.CONFLATED)
        val registration = firestore.collection(LISTS_COLLECTION)
            .whereArrayContains("members", userId)
            .addSnapshotListener { snap, error ->
                if (error != null) Log.w(TAG, "Listener de listas", error)
                if (snap != null) snapshots.trySend(snap)
            }
        // Cada snapshot trae el resultado completo, asi que si llegan varios juntos alcanza con el ultimo.
        launch(Dispatchers.IO) {
            for (snap in snapshots) {
                try { applyRemoteLists(snap) } catch (e: Exception) { Log.w(TAG, "applyRemoteLists", e) }
            }
        }
        launch {
            shoppingListDao.getAll().collect { entities -> send(entities.map { it.toDomain() }) }
        }
        awaitClose { registration.remove() }
    }

    private suspend fun applyRemoteLists(snap: QuerySnapshot) {
        val deleted = pendingDeleteDao.idsOfKind(PendingDeleteEntity.KIND_LIST).toSet()
        val remoteIds = mutableSetOf<String>()
        for (doc in snap.documents) {
            val id = doc.id
            remoteIds.add(id)
            if (id in deleted) continue
            val remoteUpdatedAt = getTimestampMillis(doc, "updatedAt")
            val existing = shoppingListDao.getById(id)
            if (existing == null) {
                shoppingListDao.insert(ShoppingListEntity(
                    id = id,
                    name = doc.getString("name") ?: "",
                    ownerId = doc.getString("ownerId") ?: "",
                    isShared = doc.getBoolean("isShared") ?: false,
                    emoji = doc.getString("emoji") ?: "",
                    createdAt = getTimestampMillis(doc, "createdAt"),
                    updatedAt = remoteUpdatedAt,
                    pendingSync = false
                ))
            } else if (!existing.pendingSync) {
                val updated = existing.copy(
                    name = if (remoteUpdatedAt >= existing.updatedAt) doc.getString("name") ?: existing.name else existing.name,
                    emoji = if (remoteUpdatedAt >= existing.updatedAt) doc.getString("emoji") ?: existing.emoji else existing.emoji,
                    ownerId = doc.getString("ownerId") ?: existing.ownerId,
                    isShared = doc.getBoolean("isShared") ?: existing.isShared,
                    updatedAt = maxOf(remoteUpdatedAt, existing.updatedAt)
                )
                if (updated != existing) shoppingListDao.update(updated)
            }
        }

        // Una lista COMPARTIDA ya sincronizada que no vuelve del servidor = te sacaron o la
        // borraron. Solo con datos del servidor: el cache puede estar incompleto.
        if (snap.metadata.isFromCache) return
        for (local in shoppingListDao.getAllSync()) {
            if (local.isShared && !local.pendingSync && local.id !in remoteIds) {
                productDao.deleteByListId(local.id)
                shoppingListDao.deleteById(local.id)
            }
        }
    }

    // ---------- Productos ----------

    override fun getProducts(listId: String): Flow<List<Product>> = channelFlow {
        val snapshots = Channel<QuerySnapshot>(Channel.CONFLATED)
        val registration = firestore.collection(LISTS_COLLECTION).document(listId)
            .collection(PRODUCTS_SUBCOLLECTION)
            .addSnapshotListener { snap, error ->
                if (error != null) Log.w(TAG, "Listener de productos", error)
                if (snap != null) snapshots.trySend(snap)
            }
        launch(Dispatchers.IO) {
            for (snap in snapshots) {
                try { applyRemoteProducts(listId, snap) } catch (e: Exception) { Log.w(TAG, "applyRemoteProducts", e) }
            }
        }
        launch {
            productDao.getByListId(listId).collect { entities -> send(entities.map { it.toDomain() }) }
        }
        awaitClose { registration.remove() }
    }

    private suspend fun applyRemoteProducts(listId: String, snap: QuerySnapshot) {
        if (shoppingListDao.getById(listId) == null) return // la lista ya no existe local
        val deleted = pendingDeleteDao.idsOfKind(PendingDeleteEntity.KIND_PRODUCT).toSet()
        val categories = customCategoryDao.getAllOnce()
        val existingCategories = categories.map { it.name }.toMutableSet()
        var maxOrder = categories.maxOfOrNull { it.sortOrder } ?: 7

        for (doc in snap.documents) {
            val id = doc.id
            if (id in deleted) continue
            val categoryName = doc.getString("categoryName") ?: "Otros"
            val categoryEmoji = doc.getString("categoryEmoji") ?: "📦"
            val categoryId = doc.getString("categoryId") ?: ""

            if (categoryName.isNotBlank() && categoryName !in existingCategories) {
                maxOrder++
                customCategoryDao.insert(CustomCategoryEntity(
                    id = categoryId.ifBlank { UUID.randomUUID().toString() },
                    name = categoryName,
                    emoji = categoryEmoji,
                    sortOrder = maxOrder
                ))
                existingCategories.add(categoryName)
            }

            val existing = productDao.getById(id)
            val remoteTimestamp = getTimestampMillis(doc, "lastModifiedAt")
            if (existing == null) {
                productDao.insert(ProductEntity(
                    id = id,
                    listId = listId,
                    name = doc.getString("name") ?: "",
                    quantity = (doc.get("quantity") as? Number)?.toDouble() ?: 1.0,
                    unit = doc.getString("unit") ?: "Unidad",
                    categoryId = categoryId,
                    categoryName = categoryName,
                    categoryEmoji = categoryEmoji,
                    emoji = doc.getString("emoji") ?: "",
                    preferredBrand = doc.getString("preferredBrand") ?: "",
                    isPurchased = doc.getBoolean("isPurchased") ?: false,
                    lastModifiedBy = doc.getString("lastModifiedBy") ?: "",
                    lastModifiedAt = remoteTimestamp,
                    pendingSync = false
                ))
            } else if (!existing.pendingSync && remoteTimestamp > existing.lastModifiedAt) {
                productDao.update(existing.copy(
                    name = doc.getString("name") ?: existing.name,
                    quantity = (doc.get("quantity") as? Number)?.toDouble() ?: existing.quantity,
                    unit = doc.getString("unit") ?: existing.unit,
                    categoryId = categoryId.ifBlank { existing.categoryId },
                    categoryName = categoryName,
                    categoryEmoji = categoryEmoji,
                    emoji = doc.getString("emoji") ?: existing.emoji,
                    preferredBrand = doc.getString("preferredBrand") ?: existing.preferredBrand,
                    isPurchased = doc.getBoolean("isPurchased") ?: existing.isPurchased,
                    lastModifiedBy = doc.getString("lastModifiedBy") ?: existing.lastModifiedBy,
                    lastModifiedAt = remoteTimestamp
                ))
            }
        }

        // Productos borrados en otro dispositivo (solo con datos del servidor y respetando
        // los agregados offline que todavia no subieron).
        if (snap.metadata.isFromCache) return
        val remoteIds = snap.documents.map { it.id }.toSet()
        for (local in productDao.getByListIdSync(listId)) {
            if (!local.pendingSync && local.id !in remoteIds) productDao.deleteById(local.id)
        }
    }

    override suspend fun addProduct(listId: String, product: Product): Result<Product> = runCatching {
        val newProduct = product.copy(id = UUID.randomUUID().toString())
        val entity = newProduct.toEntity(listId, pendingSync = true)
        productDao.insert(entity)
        touchList(listId)
        pushProduct(entity)
        newProduct
    }

    override suspend fun updateProduct(listId: String, product: Product): Result<Product> = runCatching {
        val updated = product.copy(lastModifiedAt = Instant.now())
        val entity = updated.toEntity(listId, pendingSync = true)
        productDao.update(entity)
        touchList(listId)
        pushProduct(entity)
        updated
    }

    override suspend fun removeProduct(listId: String, productId: String): Result<Unit> = runCatching {
        productDao.deleteById(productId)
        pendingDeleteDao.insert(PendingDeleteEntity(productId, listId, PendingDeleteEntity.KIND_PRODUCT))
        touchList(listId)
        if (networkMonitor.isCurrentlyOnline()) {
            externalScope.launch {
                try {
                    OfflineSyncManager.productRef(firestore, listId, productId).delete().await()
                    pendingDeleteDao.deleteById(productId)
                } catch (e: Exception) {
                    Log.w(TAG, "Borrado de producto $productId queda pendiente", e)
                }
            }
        }
    }

    override suspend fun markProductAsPurchased(listId: String, productId: String, purchased: Boolean): Result<Unit> = runCatching {
        val entity = productDao.getById(productId) ?: throw IllegalStateException("Product not found")
        val now = Instant.now().toEpochMilli()
        val modifiedBy = FirebaseAuth.getInstance().currentUser?.uid ?: entity.lastModifiedBy
        productDao.markAsPurchased(productId, purchased, modifiedBy, now, pendingSync = true)
        touchList(listId)
        pushProduct(entity.copy(isPurchased = purchased, lastModifiedBy = modifiedBy, lastModifiedAt = now))
    }

    private fun pushProduct(entity: ProductEntity) {
        if (!networkMonitor.isCurrentlyOnline()) return
        externalScope.launch {
            try {
                OfflineSyncManager.productRef(firestore, entity.listId, entity.id)
                    .set(OfflineSyncManager.productToMap(entity)).await()
                // Solo si no hubo otro cambio local mientras subia.
                val current = productDao.getById(entity.id)
                if (current != null && current.lastModifiedAt == entity.lastModifiedAt) {
                    productDao.updatePendingSync(entity.id, false)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Producto ${entity.id} queda pendiente", e)
            }
        }
    }

    /**
     * Marca la lista como modificada. En Firestore se sube como mucho una vez por minuto
     * (Alexa usa updatedAt para elegir la ultima lista; no hace falta escribirlo en cada tilde).
     */
    private suspend fun touchList(listId: String) {
        val listEntity = shoppingListDao.getById(listId) ?: return
        val now = Instant.now().toEpochMilli()
        val online = networkMonitor.isCurrentlyOnline()
        shoppingListDao.update(listEntity.copy(updatedAt = now, pendingSync = listEntity.pendingSync || !online))
        if (!online) return
        val last = lastRemoteTouch[listId] ?: 0L
        if (now - last < REMOTE_TOUCH_INTERVAL_MS) return
        lastRemoteTouch[listId] = now
        externalScope.launch {
            try {
                firestore.collection(LISTS_COLLECTION).document(listId).update("updatedAt", now).await()
            } catch (_: Exception) {
                lastRemoteTouch.remove(listId)
            }
        }
    }

    companion object {
        private const val TAG = "ShoppingListRepo"
        private const val REMOTE_TOUCH_INTERVAL_MS = 60_000L

        private fun getTimestampMillis(doc: DocumentSnapshot, field: String): Long = try {
            // Long (app) o Timestamp (productos viejos escritos por Alexa/backend).
            when (val raw = doc.get(field)) {
                is Number -> raw.toLong()
                is com.google.firebase.Timestamp -> raw.toDate().time
                else -> 0L // sin dato: nunca le gana a un cambio local
            }
        } catch (_: Exception) {
            0L
        }
    }
}
