package com.sharedshoppinglists.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.sharedshoppinglists.app.data.local.entity.PendingDeleteEntity

@Dao
interface PendingDeleteDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: PendingDeleteEntity)

    @Query("SELECT * FROM pending_deletes ORDER BY createdAt ASC")
    suspend fun getAll(): List<PendingDeleteEntity>

    @Query("SELECT id FROM pending_deletes WHERE kind = :kind")
    suspend fun idsOfKind(kind: String): List<String>

    @Query("DELETE FROM pending_deletes WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM pending_deletes WHERE listId = :listId AND kind = 'product'")
    suspend fun deleteProductsOfList(listId: String)
}
