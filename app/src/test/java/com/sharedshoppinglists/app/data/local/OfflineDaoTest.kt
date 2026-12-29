package com.sharedshoppinglists.app.data.local

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.sharedshoppinglists.app.data.local.entity.PendingDeleteEntity
import com.sharedshoppinglists.app.data.local.entity.PriceWatchEntity
import com.sharedshoppinglists.app.data.local.entity.ProductEntity
import com.sharedshoppinglists.app.data.local.entity.ShoppingListEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Lo que el sync offline necesita de Room: cambios pendientes, borrados pendientes y contadores. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class OfflineDaoTest {
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private fun product(id: String, purchased: Boolean = false, pending: Boolean = false) = ProductEntity(
        id = id, listId = "l1", name = "Prod $id", quantity = 1.0, unit = "u", isPurchased = purchased,
        lastModifiedBy = "u1", lastModifiedAt = 1L, pendingSync = pending)

    @Test
    fun markAsPurchasedOffline_isPendingUntilSynced() = runTest {
        db.shoppingListDao().insert(ShoppingListEntity("l1", "Super", "u1", false, 1, 1))
        db.productDao().insert(product("p1"))
        db.productDao().markAsPurchased("p1", true, "u1", 5L, pendingSync = true)
        assertEquals(listOf("p1"), db.productDao().getPendingSync().map { it.id })
        db.productDao().updatePendingSync("p1", false)
        assertTrue(db.productDao().getPendingSync().isEmpty())
    }

    @Test
    fun countsFollowChanges() = runTest {
        db.shoppingListDao().insert(ShoppingListEntity("l1", "Super", "u1", false, 1, 1))
        db.productDao().insertAll(listOf(product("p1"), product("p2"), product("p3", purchased = true)))
        val c = db.productDao().observeCounts("l1").first()
        assertEquals(3, c.total)
        assertEquals(2, c.pending)
        db.productDao().markAsPurchased("p1", true, "u1", 5L, pendingSync = true)
        assertEquals(1, db.productDao().observeCounts("l1").first().pending)
    }

    @Test
    fun pendingDeletes_byKindAndList() = runTest {
        val dao = db.pendingDeleteDao()
        dao.insert(PendingDeleteEntity("p1", "l1", PendingDeleteEntity.KIND_PRODUCT, 1))
        dao.insert(PendingDeleteEntity("p2", "l1", PendingDeleteEntity.KIND_PRODUCT, 2))
        dao.insert(PendingDeleteEntity("l2", "l2", PendingDeleteEntity.KIND_LIST, 3))
        assertEquals(setOf("p1", "p2"), dao.idsOfKind(PendingDeleteEntity.KIND_PRODUCT).toSet())
        dao.deleteProductsOfList("l1")
        assertEquals(listOf("l2"), dao.getAll().map { it.id })
    }

    @Test
    fun priceWatch_insertIgnoresDuplicatesAndUpdatesPrice() = runTest {
        val dao = db.priceWatchDao()
        dao.insert(PriceWatchEntity("DIA_1", "Yerba", "", "DIA", "", 1000.0, 1000.0, 1L))
        dao.insert(PriceWatchEntity("DIA_1", "Yerba", "", "DIA", "", 1.0, 1.0, 2L)) // no pisa
        dao.updatePrice("DIA_1", 900.0, 3L)
        val w = dao.getAll().single()
        assertEquals(900.0, w.lastPrice, 0.0)
        assertEquals(1000.0, w.initialPrice, 0.0)
        assertEquals(listOf("DIA_1"), dao.observeIds().first())
    }
}
