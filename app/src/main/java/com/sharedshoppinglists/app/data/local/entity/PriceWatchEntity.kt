package com.sharedshoppinglists.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Producto del catalogo que el usuario sigue para que le avisemos cuando baja de precio. */
@Entity(tableName = "price_watch")
data class PriceWatchEntity(
    @PrimaryKey val productId: String,
    val nombre: String,
    val marca: String,
    val cadena: String,
    val imagen: String,
    /** Ultimo precio visto (se actualiza en cada chequeo, suba o baje). */
    val lastPrice: Double,
    /** Precio al momento de empezar a seguirlo, para mostrar la diferencia acumulada. */
    val initialPrice: Double,
    val addedAt: Long,
    val checkedAt: Long = 0L
)
