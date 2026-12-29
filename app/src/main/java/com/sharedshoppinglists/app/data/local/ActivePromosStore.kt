package com.sharedshoppinglists.app.data.local

import android.content.Context

/** Promos bancarias del sistema que el usuario marco con "La tengo" (ids de la base de promos). */
object ActivePromosStore {
    private const val PREFS = "bank_promos"
    private const val KEY = "active_promo_ids"

    fun load(context: Context): Set<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet(KEY, emptySet()).orEmpty().toSet()

    fun save(context: Context, ids: Set<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet(KEY, ids).apply()
    }
}
