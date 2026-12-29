package com.sharedshoppinglists.app.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.sharedshoppinglists.app.data.local.entity.AffinityProgramEntity
import com.sharedshoppinglists.app.data.local.entity.DiscountCardEntity
import com.sharedshoppinglists.app.data.local.entity.SupermarketEntity
import com.sharedshoppinglists.app.data.remote.CatalogStatus
import com.sharedshoppinglists.app.data.remote.PriceHistory
import com.sharedshoppinglists.app.data.remote.PromoBancaria
import com.sharedshoppinglists.app.data.remote.SepaCatalogClient
import com.sharedshoppinglists.app.data.remote.SepaProductInfo
import com.sharedshoppinglists.app.domain.model.MedioPago
import com.sharedshoppinglists.app.domain.model.OpcionProducto
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate

/** La migracion de Tarjetas / Afinidad / Medios de pago a "Mis bancos y promos", de punta a punta. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PromoMigrationRunTest {
    private lateinit var db: AppDatabase
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private class FakeCatalog(private val online: Boolean = true) : SepaCatalogClient {
        var calls = 0
        override suspend fun getMediosPago(): List<MedioPago> {
            calls++
            if (!online) error("sin internet")
            return listOf(MedioPago(1, "Banco Nación", "banco", "Banco Nación", null))
        }
        override suspend fun getPromos(cadena: String?): List<PromoBancaria> = listOf(
            PromoBancaria(10, "DIA", "Banco Nación", "Visa", 20.0, "Martes", 15000.0, ""),
            PromoBancaria(11, "Jumbo", "Banco Galicia", "Visa", 15.0, "Sábados", 0.0, ""),
        )
        override suspend fun searchProducts(query: String, marca: String?, cadena: String?): List<SepaProductInfo> = emptyList()
        override suspend fun getCadenas(): List<String> = emptyList()
        override suspend fun getMarcas(query: String?): List<String> = emptyList()
        override suspend fun getStatus(): CatalogStatus? = null
        override suspend fun getHistorial(productId: String): PriceHistory? = null
        override suspend fun getPrecios(ids: List<String>): List<SepaProductInfo>? = null
        override suspend fun buscarOpciones(query: String): List<OpcionProducto> = emptyList()
    }

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        listOf("own_promos", "bank_promos", "payment_methods", "promo_migration").forEach {
            context.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    @After
    fun tearDown() = db.close()

    private suspend fun seed() {
        val ayer = LocalDate.now().minusDays(1).toEpochDay()
        db.discountCardDao().insert(DiscountCardEntity("c1", "u1", "LOYALTY", "Comunidad Coto",
            """{"Coto":{"percentage":"10"}}""", null, null))
        db.discountCardDao().insert(DiscountCardEntity("c2", "u1", "CREDIT", "Vencida",
            """{"DIA":{"percentage":"5"}}""", null, ayer))
        db.supermarketDao().insert(SupermarketEntity("s1", "u1", "Jumbo", ""))
        db.affinityProgramDao().insert(AffinityProgramEntity("a1", "u1", "Club Jumbo", "s1", 8.0, null, null))
        PaymentMethodsStore.saveSelectedIds(context, setOf(1))
    }

    @Test
    fun migra_tarjetas_afinidad_y_medios_una_sola_vez() = runTest {
        seed()
        val catalog = FakeCatalog()
        PromoMigration.run(context, db, catalog, "u1")

        val own = OwnPromosStore.load(context).sortedBy { it.id }
        assertEquals(listOf("aff:a1", "card:c1:Coto"), own.map { it.id })  // la vencida no pasa
        assertEquals(listOf("Jumbo"), own.first().cadenas)
        assertEquals(8.0, own.first().pct, 0.0)
        assertEquals("Comunidad Coto", own.last().medio)
        assertEquals(setOf("10"), ActivePromosStore.load(context))         // solo las de Banco Nación

        // Segunda vez: no duplica ni vuelve a pedir al servidor
        PromoMigration.run(context, db, catalog, "u1")
        assertEquals(2, OwnPromosStore.load(context).size)
        assertEquals(1, catalog.calls)
    }

    @Test
    fun sin_internet_reintenta_en_el_proximo_arranque() = runTest {
        seed()
        PromoMigration.run(context, db, FakeCatalog(online = false), "u1")
        assertEquals(emptySet<String>(), ActivePromosStore.load(context))
        assertEquals(2, OwnPromosStore.load(context).size)                // lo local ya migro

        PromoMigration.run(context, db, FakeCatalog(online = true), "u1")
        assertEquals(setOf("10"), ActivePromosStore.load(context))
    }
}
