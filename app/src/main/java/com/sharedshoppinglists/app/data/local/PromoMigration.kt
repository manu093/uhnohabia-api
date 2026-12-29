package com.sharedshoppinglists.app.data.local

import android.content.Context
import com.sharedshoppinglists.app.data.local.mapper.toDomain
import com.sharedshoppinglists.app.data.remote.PromoBancaria
import com.sharedshoppinglists.app.data.remote.SepaCatalogClient
import com.sharedshoppinglists.app.domain.model.MedioPago
import com.sharedshoppinglists.app.domain.model.OwnPromo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * Pasa la configuracion vieja de descuentos (Tarjetas, Afinidad y Medios de pago) a "Mis bancos y promos".
 * Corre una sola vez por instalacion; los ids son fijos, asi que repetirla no duplica nada.
 */
object PromoMigration {
    private const val PREFS = "promo_migration"
    private const val KEY_LOCAL = "local_v1"
    private const val KEY_MEDIOS = "medios_v1"

    suspend fun run(context: Context, db: AppDatabase, catalog: SepaCatalogClient, userId: String?) =
        withContext(Dispatchers.IO) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_LOCAL, false) && userId != null) {
                runCatching {
                    val migrated = fromCards(db) + fromAffinity(db, userId)
                    val current = OwnPromosStore.load(context)
                    val nuevas = migrated.filter { m -> current.none { it.id == m.id } }
                    if (nuevas.isNotEmpty()) OwnPromosStore.save(context, current + nuevas)
                    prefs.edit().putBoolean(KEY_LOCAL, true).apply()
                }
            }
            if (!prefs.getBoolean(KEY_MEDIOS, false)) {
                val selected = PaymentMethodsStore.getSelectedIds(context)
                if (selected.isEmpty()) {
                    prefs.edit().putBoolean(KEY_MEDIOS, true).apply()
                } else {
                    // Necesita internet: si falla, se reintenta en el proximo arranque
                    runCatching {
                        val ids = matchingPromoIds(catalog.getMediosPago().filter { it.id in selected }, catalog.getPromos())
                        ActivePromosStore.save(context, ActivePromosStore.load(context) + ids)
                        prefs.edit().putBoolean(KEY_MEDIOS, true).apply()
                    }
                }
            }
        }

    private suspend fun fromCards(db: AppDatabase): List<OwnPromo> {
        val hoy = LocalDate.now()
        return db.discountCardDao().getAllOnce().map { it.toDomain() }
            .filter { c -> c.validUntil == null || !c.validUntil.isBefore(hoy) }
            .flatMap { c ->
                c.applicableSupermarkets.mapNotNull { (superName, d) ->
                    val pct = d.percentage?.toDouble()?.takeIf { it > 0 } ?: return@mapNotNull null
                    OwnPromo(id = "card:${c.id}:$superName", medio = c.issuer, pct = pct, tope = null,
                        cadenas = listOf(superName), compartido = false, vence = c.validUntil?.toEpochDay())
                }
            }
    }

    private suspend fun fromAffinity(db: AppDatabase, userId: String): List<OwnPromo> {
        val hoy = LocalDate.now()
        val supers = db.supermarketDao().getByUserIdOnce(userId).associate { it.id to it.name }
        return db.affinityProgramDao().getByUserIdOnce(userId).map { it.toDomain() }
            .filter { a -> a.discountPercentage > 0 && (a.validUntil == null || !a.validUntil.isBefore(hoy)) }
            .map { a ->
                OwnPromo(id = "aff:${a.id}", medio = a.name, pct = a.discountPercentage, tope = null,
                    cadenas = listOfNotNull(supers[a.supermarketId]), compartido = false, vence = a.validUntil?.toEpochDay())
            }
    }

    /** Promos del sistema cuyo banco coincide con un medio de pago elegido ("Banco Nación" ~ "Nación"). */
    fun matchingPromoIds(medios: List<MedioPago>, promos: List<PromoBancaria>): Set<String> {
        val nombres = medios.flatMap { listOf(it.nombre, it.nombreDisplay) }.map(::norm).filter { it.length >= 3 }.toSet()
        return promos.filter { p ->
            val banco = norm(p.banco)
            banco.length >= 3 && nombres.any { n -> banco == n || banco.contains(n) || n.contains(banco) }
        }.map { it.id.toString() }.toSet()
    }

    private fun norm(s: String): String = OwnPromo.normName(s).replace(Regex("^banco\\s+(de\\s+(la\\s+)?)?"), "").trim()
}
