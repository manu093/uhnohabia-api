package com.sharedshoppinglists.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * Borrado hecho sin conexion (o que fallo contra Firestore) y que falta subir.
 * Sin esto, el producto o la lista borrados volvian a bajar en la proxima sincronizacion.
 */
@Entity(tableName = "pending_deletes")
data class PendingDeleteEntity(
    @PrimaryKey val id: String,
    /** Lista a la que pertenece el producto; para una lista es su propio id. */
    val listId: String,
    val kind: String,
    val createdAt: Long = System.currentTimeMillis()
) {
    companion object {
        const val KIND_PRODUCT = "product"
        const val KIND_LIST = "list"
    }
}
