package com.sharedshoppinglists.app.data.local

import android.content.Context
import com.sharedshoppinglists.app.data.remote.TourJson
import com.sharedshoppinglists.app.domain.model.OwnPromo
import org.json.JSONArray

/** Promos cargadas por el usuario ("Mis promos"), guardadas en el telefono. */
object OwnPromosStore {
    private const val PREFS = "own_promos"
    private const val KEY = "promos"

    fun load(context: Context): List<OwnPromo> = decode(
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
    )

    fun save(context: Context, promos: List<OwnPromo>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, encode(promos)).apply()
    }

    fun encode(promos: List<OwnPromo>): String =
        JSONArray().apply { promos.forEach { put(TourJson.promoToJson(it)) } }.toString()

    fun decode(raw: String?): List<OwnPromo> = try {
        if (raw.isNullOrBlank()) emptyList()
        else JSONArray(raw).let { arr -> (0 until arr.length()).map { TourJson.promoFromJson(arr.getJSONObject(it)) } }
    } catch (_: Exception) {
        emptyList()
    }
}
