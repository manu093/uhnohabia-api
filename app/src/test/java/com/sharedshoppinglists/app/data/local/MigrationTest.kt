package com.sharedshoppinglists.app.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Las migraciones no pierden datos y dejan la base igual al esquema que espera Room. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class MigrationTest {
    private val dbName = "migration-test"

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Before
    fun skipOnWindows() {
        // MigrationTestHelper (Room 2.8) compara rutas con "/" y falla en Windows; corre en el CI (Linux).
        assumeFalse(System.getProperty("os.name").orEmpty().startsWith("Windows"))
    }

    @Test
    fun migrate8To10_keepsListsAndProducts() {
        helper.createDatabase(dbName, 8).apply {
            execSQL("INSERT INTO shopping_lists (id, name, ownerId, isShared, createdAt, updatedAt, emoji, color, pendingSync) " +
                "VALUES ('l1', 'Super', 'u1', 0, 1, 2, '', '', 1)")
            execSQL("INSERT INTO products (id, listId, name, quantity, unit, categoryId, categoryName, categoryEmoji, emoji, " +
                "preferredBrand, isPurchased, lastModifiedBy, lastModifiedAt, pendingSync) " +
                "VALUES ('p1', 'l1', 'Leche', 2.0, 'u', '', 'Otros', '', '', 'La Serenísima', 0, 'u1', 3, 1)")
            close()
        }
        // validateDroppedTables + esquema exportado: falla si la migracion no coincide con las entidades.
        val db = helper.runMigrationsAndValidate(dbName, 10, true, AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10)
        db.query("SELECT name, preferredBrand, pendingSync FROM products WHERE id = 'p1'").use { c ->
            c.moveToFirst()
            assertEquals("Leche", c.getString(0))
            assertEquals("La Serenísima", c.getString(1))
            assertEquals(1, c.getInt(2))
        }
        db.query("SELECT COUNT(*) FROM pending_deletes").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.query("SELECT COUNT(*) FROM price_watch").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.close()
    }

    @Test
    fun openWithRoom_afterMigration() {
        helper.createDatabase(dbName, 9).close()
        helper.runMigrationsAndValidate(dbName, 10, true, AppDatabase.MIGRATION_9_10).close()
        val room = androidx.room.Room.databaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_8_9, AppDatabase.MIGRATION_9_10)
            .allowMainThreadQueries().build()
        room.openHelper.writableDatabase // abre y valida contra las entidades
        room.close()
    }
}
