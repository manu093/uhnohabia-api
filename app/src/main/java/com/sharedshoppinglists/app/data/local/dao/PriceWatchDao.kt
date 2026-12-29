package com.sharedshoppinglists.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.sharedshoppinglists.app.data.local.entity.PriceWatchEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface PriceWatchDao {
    @Query("SELECT * FROM price_watch ORDER BY addedAt DESC")
    fun observeAll(): Flow<List<PriceWatchEntity>>

    @Query("SELECT * FROM price_watch")
    suspend fun getAll(): List<PriceWatchEntity>

    @Query("SELECT productId FROM price_watch")
    fun observeIds(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(watch: PriceWatchEntity)

    @Query("DELETE FROM price_watch WHERE productId = :productId")
    suspend fun delete(productId: String)

    @Query("UPDATE price_watch SET lastPrice = :price, checkedAt = :checkedAt WHERE productId = :productId")
    suspend fun updatePrice(productId: String, price: Double, checkedAt: Long)
}
