package com.sharedshoppinglists.app.data.remote

import com.sharedshoppinglists.app.BuildConfig
import com.sharedshoppinglists.app.domain.model.OwnPromo
import com.sharedshoppinglists.app.domain.model.PagoTour
import com.sharedshoppinglists.app.domain.model.TourAlternativa
import com.sharedshoppinglists.app.domain.model.TourProducto
import com.sharedshoppinglists.app.domain.model.TourPromo
import com.sharedshoppinglists.app.domain.model.TourRequest
import com.sharedshoppinglists.app.domain.model.TourResult
import com.sharedshoppinglists.app.domain.model.TourSuper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Cliente de POST /catalog/tour (reparte la lista entre varios supers). */
@Singleton
class TourApiClient @Inject constructor(httpClient: OkHttpClient) {

    // El tour puede buscar precios en vivo en varias cadenas: mas margen que el cliente comun
    private val client = httpClient.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()

    suspend fun tour(request: TourRequest): TourResult = withContext(Dispatchers.IO) {
        val body = TourJson.requestToJson(request).toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder().url("${BuildConfig.API_BASE_URL}/catalog/tour").post(body)
            .header("User-Agent", "UhNoHabia-Android/1.0").build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body.string().orEmpty()
            if (!resp.isSuccessful) {
                val detail = runCatching { JSONObject(text).optString("detail") }.getOrNull()
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() }
                    ?: "No se pudo calcular el tour (${resp.code}).")
            }
            TourJson.parseResult(text)
        }
    }
}

/** Conversion JSON <-> modelos (pura, testeable). */
object TourJson {

    fun promoToJson(p: OwnPromo): JSONObject = JSONObject()
        .put("id", p.id).put("medio", p.medio).put("pct", p.pct)
        .put("tope", p.tope ?: JSONObject.NULL)
        .put("dias", JSONArray(p.dias)).put("cadenas", JSONArray(p.cadenas))
        .put("compartido", p.compartido)
        .apply { p.vence?.let { put("vence", it) } }

    fun promoFromJson(o: JSONObject): OwnPromo = OwnPromo(
        id = o.optString("id"),
        medio = o.optString("medio"),
        pct = o.optDouble("pct", 0.0),
        tope = if (o.isNull("tope")) null else o.optDouble("tope"),
        dias = o.optJSONArray("dias").strings(),
        cadenas = o.optJSONArray("cadenas").strings(),
        compartido = o.optBoolean("compartido", false),
        vence = if (o.has("vence") && !o.isNull("vence")) o.optLong("vence") else null,
    )

    fun requestToJson(r: TourRequest): JSONObject = JSONObject().apply {
        put("productos", JSONArray().apply {
            r.items.forEach { i ->
                put(JSONObject().put("key", i.key).put("producto_id", i.productoId).put("nombre", i.nombre)
                    .put("cantidad", i.cantidad).put("unidad", i.unidad))
            }
        })
        put("dia_semana", r.dia)
        put("medios_pago_ids", JSONArray(r.mediosPagoIds))
        put("tarjetas_seleccionadas", JSONObject(r.tarjetasSeleccionadas.mapValues { JSONArray(it.value) }))
        put("promos_propias", JSONArray().apply { r.promosPropias.filter { it.vigente() }.forEach { put(promoToJson(it)) } })
        put("promos_ids", JSONArray(r.promosIds))
        if (r.cadenas.isNotEmpty()) put("cadenas", JSONArray(r.cadenas))
        put("excluidas", JSONArray(r.excluidas.toList()))
        put("fijados", JSONObject(r.fijados))
        put("max_supers", r.maxSupers)
        put("ahorro_minimo_por_super", r.ahorroMinimoPorSuper)
    }

    fun parseResult(text: String): TourResult {
        val o = JSONObject(text)
        val supers = o.optJSONArray("supers") ?: JSONArray()
        val alt = o.optJSONObject("alternativas") ?: JSONObject()
        val best = o.optJSONObject("mejorUnSuper")
        return TourResult(
            supers = (0 until supers.length()).map { i ->
                val s = supers.getJSONObject(i)
                val prods = s.optJSONArray("productos") ?: JSONArray()
                val promo = s.optJSONObject("promo")
                TourSuper(
                    cadena = s.getString("cadena"),
                    productos = (0 until prods.length()).map { j ->
                        val p = prods.getJSONObject(j)
                        TourProducto(p.optString("key"), p.optString("busqueda"), p.optString("nombre"),
                            p.optString("marca"), p.optDouble("precio"), p.optDouble("cantidad", 1.0),
                            p.optDouble("subtotal"))
                    },
                    subtotal = s.optDouble("subtotal"),
                    descuento = s.optDouble("descuento"),
                    total = s.optDouble("total"),
                    promo = promo?.let {
                        TourPromo(it.optString("medio"), it.optDouble("pct"), it.optNullableDouble("tope"),
                            it.optNullableDouble("gastoMaximoConDescuento"), it.optBoolean("topeCompartido", false))
                    },
                    margenConDescuento = s.optNullableDouble("margenConDescuento"),
                    pagos = (s.optJSONArray("pagos") ?: JSONArray()).let { arr ->
                        (0 until arr.length()).map { j ->
                            val pg = arr.getJSONObject(j)
                            PagoTour(pg.optString("medioPago"), if (pg.isNull("tarjeta")) null else pg.optString("tarjeta"),
                                pg.optDouble("monto"), pg.optDouble("descuentoPct"), pg.optDouble("ahorro"),
                                pg.optBoolean("topeAplicado"))
                        }
                    },
                )
            },
            totalOriginal = o.optDouble("totalOriginal", 0.0),
            totalFinal = o.optDouble("totalFinal", 0.0),
            ahorro = o.optDouble("ahorro", 0.0),
            faltantes = o.optJSONArray("faltantes").strings(),
            mejorUnSuperCadena = best?.optString("cadena"),
            mejorUnSuperTotal = best?.optNullableDouble("total"),
            mejorUnSuperFaltantes = best?.optJSONArray("faltantes").strings(),
            alternativas = alt.keys().asSequence().associateWith { k ->
                val arr = alt.getJSONArray(k)
                (0 until arr.length()).map { j ->
                    val a = arr.getJSONObject(j)
                    TourAlternativa(a.optString("cadena"), a.optString("nombre"), a.optString("marca"),
                        a.optDouble("precio"), a.optDouble("subtotal"))
                }
            },
            cadenasConsideradas = o.optJSONArray("cadenasConsideradas").strings(),
        )
    }

    private fun JSONArray?.strings(): List<String> =
        if (this == null) emptyList() else (0 until length()).map { getString(it) }

    private fun JSONObject.optNullableDouble(key: String): Double? =
        if (!has(key) || isNull(key)) null else optDouble(key)
}
