package com.sharedshoppinglists.app.data.sync

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.SetOptions
import com.sharedshoppinglists.app.data.local.dao.PendingDeleteDao
import com.sharedshoppinglists.app.data.local.dao.ProductDao
import com.sharedshoppinglists.app.data.local.dao.ShoppingListDao
import com.sharedshoppinglists.app.data.local.entity.PendingDeleteEntity
import com.sharedshoppinglists.app.data.local.entity.ProductEntity
import com.sharedshoppinglists.app.data.local.entity.ShoppingListEntity
import com.sharedshoppinglists.app.data.network.NetworkMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OfflineSyncManager @Inject constructor(
    private val shoppingListDao: ShoppingListDao,
    private val productDao: ProductDao,
    private val pendingDeleteDao: PendingDeleteDao,
    private val firestore: FirebaseFirestore,
    private val networkMonitor: NetworkMonitor
) {
    private val mutex = Mutex()

    fun startObserving(scope: CoroutineScope) {
        scope.launch {
            networkMonitor.isOnline
                .distinctUntilChanged()
                .filter { it }
                .collect { syncPendingChanges() }
        }
    }

    suspend fun syncPendingChanges() {
        // La reconexion y el WorkManager pueden dispararlo a la vez: una sola corrida por vez.
        mutex.withLock {
            try {
                syncPendingLists()
                syncPendingProducts()
                syncPendingDeletes()
            } catch (e: Exception) {
                Log.e(TAG, "Error syncing pending changes", e)
            }
        }
    }

    private suspend fun syncPendingLists() {
        for (list in shoppingListDao.getPendingSync()) {
            try {
                syncListToFirestore(firestore, list)
                shoppingListDao.updatePendingSync(list.id, false)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to sync list ${list.id}", e)
            }
        }
    }

    private suspend fun syncPendingProducts() {
        for (product in productDao.getPendingSync()) {
            try {
                productRef(firestore, product.listId, product.id)
                    .set(productToMap(product), SetOptions.merge()).await()
                productDao.updatePendingSync(product.id, false)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to sync product ${product.id}", e)
            }
        }
    }

    private suspend fun syncPendingDeletes() {
        for (item in pendingDeleteDao.getAll()) {
            try {
                when (item.kind) {
                    PendingDeleteEntity.KIND_PRODUCT ->
                        productRef(firestore, item.listId, item.id).delete().await()
                    PendingDeleteEntity.KIND_LIST -> deleteListRemote(firestore, item.id)
                }
                pendingDeleteDao.deleteById(item.id)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to sync delete ${item.id}", e)
            }
        }
    }

    companion object {
        private const val TAG = "OfflineSyncManager"
        const val LISTS_COLLECTION = "shoppingLists"
        const val PRODUCTS_SUBCOLLECTION = "products"

        fun productRef(firestore: FirebaseFirestore, listId: String, productId: String) =
            firestore.collection(LISTS_COLLECTION).document(listId)
                .collection(PRODUCTS_SUBCOLLECTION).document(productId)

        fun productToMap(p: ProductEntity): Map<String, Any> = mapOf(
            "name" to p.name,
            "quantity" to p.quantity,
            "unit" to p.unit,
            "categoryId" to p.categoryId,
            "categoryName" to p.categoryName,
            "categoryEmoji" to p.categoryEmoji,
            "emoji" to p.emoji,
            "preferredBrand" to p.preferredBrand,
            "isPurchased" to p.isPurchased,
            "lastModifiedBy" to p.lastModifiedBy,
            "lastModifiedAt" to p.lastModifiedAt
        )

        /**
         * Sube una lista modificada offline. Si ya existe solo se actualizan los campos
         * editables: pisar 'members' con el dueno sacaba de la lista a los demas miembros.
         */
        suspend fun syncListToFirestore(firestore: FirebaseFirestore, list: ShoppingListEntity, isNew: Boolean = false) {
            val ref = firestore.collection(LISTS_COLLECTION).document(list.id)
            try {
                if (isNew) throw FirebaseFirestoreException("nueva", FirebaseFirestoreException.Code.NOT_FOUND)
                ref.update(mapOf("name" to list.name, "emoji" to list.emoji, "updatedAt" to list.updatedAt)).await()
            } catch (e: FirebaseFirestoreException) {
                // Segun las reglas, un update sobre un doc inexistente puede volver como PERMISSION_DENIED.
                if (e.code != FirebaseFirestoreException.Code.NOT_FOUND &&
                    e.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw e
                ref.set(
                    mapOf(
                        "name" to list.name,
                        "ownerId" to list.ownerId,
                        // Sin 'members' la consulta whereArrayContains("members", uid) no la devuelve.
                        "members" to listOf(list.ownerId),
                        "isShared" to false,
                        "emoji" to list.emoji,
                        "createdAt" to list.createdAt,
                        "updatedAt" to list.updatedAt
                    )
                ).await()
            }
        }

        /**
         * Borra la lista en Firestore. Si es compartida, solo saca al usuario actual de
         * 'members' y avisa a los que quedan.
         */
        suspend fun deleteListRemote(firestore: FirebaseFirestore, listId: String) {
            val ref = firestore.collection(LISTS_COLLECTION).document(listId)
            val listDoc = ref.get().await()
            if (!listDoc.exists()) return
            @Suppress("UNCHECKED_CAST")
            val members = listDoc.get("members") as? List<String> ?: emptyList()
            if (members.size <= 1) {
                // Firestore no borra las subcolecciones: primero los productos (si no, quedan huerfanos)
                val products = ref.collection(PRODUCTS_SUBCOLLECTION).get().await().documents
                products.chunked(400).forEach { chunk ->
                    val batch = firestore.batch()
                    chunk.forEach { batch.delete(it.reference) }
                    batch.commit().await()
                }
                ref.delete().await()
                return
            }
            val user = FirebaseAuth.getInstance().currentUser ?: return
            val remaining = members - user.uid
            val updates = mutableMapOf<String, Any>("members" to remaining)
            if (remaining.size <= 1) updates["isShared"] = false
            ref.update(updates).await()

            val userName = user.displayName?.takeIf { it.isNotBlank() }
                ?: user.email?.substringBefore("@") ?: "Alguien"
            val listName = listDoc.getString("name") ?: "una lista"
            val batch = firestore.batch()
            for (memberId in remaining) {
                batch.set(
                    firestore.collection("notifications").document(),
                    mapOf(
                        "userId" to memberId,
                        "message" to "$userName eliminó la lista \"$listName\" de su dispositivo",
                        "type" to "member_left",
                        "listId" to listId,
                        "read" to false,
                        "createdAt" to System.currentTimeMillis()
                    )
                )
            }
            batch.commit().await()
        }
    }
}
