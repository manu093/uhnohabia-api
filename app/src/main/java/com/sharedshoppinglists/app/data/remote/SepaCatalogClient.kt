package com.sharedshoppinglists.app.data.remote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

data class SepaProductInfo(
    val id: String,
    val nombre: String,
    val marca: String,
    val presentacion: String,
    val cadena: String,
    val precio: Double,
    val precioLista: Double,
    val imagen: String,
    /** Precio antes del ultimo cambio (si cambio en los ultimos 30 dias); 0 si no hay dato. */
    val precioAnterior: Double = 0.0
)

data class CatalogStatus(
    val lastRun: String,
    val totalProducts: Int,
    val totalCadenas: Int,
    /** Horas desde la ultima actualizacion del catalogo (calculado en el servidor). */
    val edadHoras: Double? = null,
    /** Horas desde la ultima actualizacion de cada cadena (puede quedar vieja si su web falla). */
    val edadPorCadena: Map<String, Double> = emptyMap()
)

data class PricePoint(val fecha: String, val precio: Double)

data class PriceHistory(
    val puntos: List<PricePoint>,
    val precioInicial: Double?,
    val precioActual: Double?,
    val minimo: Double?,
    val maximo: Double?
)

data class PromoBancaria(
    val id: Int,
    val cadena: String,
    val banco: String,
    val tarjeta: String,
    val descuentoPct: Double,
    val diaSemana: String,
    val topeReintegro: Double,
    val condiciones: String
)

interface SepaCatalogClient {
    suspend fun searchProducts(query: String, marca: String? = null, cadena: String? = null): List<SepaProductInfo>
    suspend fun getCadenas(): List<String>
    suspend fun getMarcas(query: String? = null): List<String>
    suspend fun getPromos(cadena: String? = null): List<PromoBancaria>
    suspend fun getStatus(): CatalogStatus?
    suspend fun getHistorial(productId: String): PriceHistory?
    suspend fun getPrecios(ids: List<String>): List<SepaProductInfo>?
    suspend fun getMediosPago(): List<com.sharedshoppinglists.app.domain.model.MedioPago>
    suspend fun buscarOpciones(query: String): List<com.sharedshoppinglists.app.domain.model.OpcionProducto>
}

/** optString devuelve el texto "null" cuando el JSON trae null: aca queda vacio. */
internal fun JSONObject.str(key: String): String = if (isNull(key)) "" else optString(key, "")

@Singleton
class SepaCatalogClientImpl @Inject constructor(
    private val httpClient: OkHttpClient
) : SepaCatalogClient {

    private val baseUrl = com.sharedshoppinglists.app.BuildConfig.API_BASE_URL

    private fun get(url: String): String? = try {
        val req = Request.Builder().url(url).header("User-Agent", "UhNoHabia-Android/1.0").build()
        val resp = httpClient.newCall(req).execute()
        if (resp.isSuccessful) resp.body.string() else null
    } catch (_: Exception) { null }

    override suspend fun searchProducts(query: String, marca: String?, cadena: String?): List<SepaProductInfo> = withContext(Dispatchers.IO) {
        val url = "$baseUrl/catalog/productos".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .apply {
                if (!marca.isNullOrBlank()) addQueryParameter("marca", marca)
                if (!cadena.isNullOrBlank()) addQueryParameter("cadena", cadena)
            }
            .addQueryParameter("limit", "50")
            .build().toString()
        val body = get(url) ?: return@withContext emptyList()
        parseProducts(body)
    }

    private fun parseProducts(body: String): List<SepaProductInfo> {
        val arr = JSONArray(body)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            SepaProductInfo(
                id = o.getString("id"),
                nombre = o.getString("nombre"),
                marca = o.str("marca"),
                presentacion = o.str("presentacion"),
                cadena = o.str("cadena"),
                precio = o.optDouble("precio", 0.0),
                precioLista = o.optDouble("precioLista", 0.0),
                imagen = o.str("imagen"),
                precioAnterior = o.optDouble("precioAnterior", 0.0)
            )
        }
    }

    override suspend fun getHistorial(productId: String): PriceHistory? = withContext(Dispatchers.IO) {
        val url = "$baseUrl/catalog/historial".toHttpUrl().newBuilder()
            .addQueryParameter("id", productId).build().toString()
        val body = get(url) ?: return@withContext null
        runCatching {
            val o = JSONObject(body)
            val arr = o.optJSONArray("puntos") ?: JSONArray()
            fun opt(k: String) = if (o.has(k) && !o.isNull(k)) o.getDouble(k) else null
            PriceHistory(
                puntos = (0 until arr.length()).map { i ->
                    val p = arr.getJSONObject(i)
                    PricePoint(p.getString("fecha"), p.getDouble("precio"))
                },
                precioInicial = opt("precioInicial"), precioActual = opt("precioActual"),
                minimo = opt("minimo"), maximo = opt("maximo")
            )
        }.getOrNull()
    }

    /** Precio actual de varios productos; null si no hubo conexion (distinto de "no existen"). */
    override suspend fun getPrecios(ids: List<String>): List<SepaProductInfo>? = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        val out = mutableListOf<SepaProductInfo>()
        for (chunk in ids.chunked(100)) {
            val url = "$baseUrl/catalog/precios".toHttpUrl().newBuilder()
                .addQueryParameter("ids", chunk.joinToString(",")).build().toString()
            val body = get(url) ?: return@withContext null
            out += runCatching { parseProducts(body) }.getOrElse { return@withContext null }
        }
        out
    }

    override suspend fun getCadenas(): List<String> = withContext(Dispatchers.IO) {
        val body = get("$baseUrl/catalog/cadenas") ?: return@withContext emptyList()
        val arr = JSONArray(body)
        (0 until arr.length()).map { arr.getString(it) }
    }

    override suspend fun getMarcas(query: String?): List<String> = withContext(Dispatchers.IO) {
        val url = if (query != null) "$baseUrl/catalog/marcas?q=${java.net.URLEncoder.encode(query, "UTF-8")}" else "$baseUrl/catalog/marcas"
        val body = get(url) ?: return@withContext emptyList()
        val arr = JSONArray(body)
        (0 until arr.length()).map { arr.getString(it) }
    }

    override suspend fun getPromos(cadena: String?): List<PromoBancaria> = withContext(Dispatchers.IO) {
        val url = if (cadena != null) "$baseUrl/catalog/promos?cadena=${java.net.URLEncoder.encode(cadena, "UTF-8")}" else "$baseUrl/catalog/promos"
        val body = get(url) ?: return@withContext emptyList()
        val arr = JSONArray(body)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            PromoBancaria(
                id = o.optInt("id", 0), cadena = o.str("cadena"),
                banco = o.str("banco"), tarjeta = o.str("tarjeta"),
                descuentoPct = o.optDouble("descuentoPct", 0.0),
                diaSemana = o.str("diaSemana"),
                topeReintegro = o.optDouble("topeReintegro", 0.0),
                condiciones = o.str("condiciones")
            )
        }
    }

    override suspend fun getStatus(): CatalogStatus? = withContext(Dispatchers.IO) {
        val body = get("$baseUrl/catalog/status") ?: return@withContext null
        val o = JSONObject(body)
        CatalogStatus(o.str("lastRun"), o.optInt("totalProducts", 0), o.optInt("totalCadenas", 0),
            if (o.has("edadHoras") && !o.isNull("edadHoras")) o.getDouble("edadHoras") else null,
            o.optJSONObject("cadenas")?.let { c -> c.keys().asSequence().associateWith { c.getDouble(it) } } ?: emptyMap())
    }

    override suspend fun getMediosPago(): List<com.sharedshoppinglists.app.domain.model.MedioPago> = withContext(Dispatchers.IO) {
        val body = get("$baseUrl/catalog/medios_pago") ?: return@withContext emptyList()
        val arr = JSONArray(body)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val tarjetas = o.optJSONArray("tarjetasDisponibles")
            com.sharedshoppinglists.app.domain.model.MedioPago(
                id = o.getInt("id"), nombre = o.getString("nombre"),
                tipo = o.getString("tipo"), nombreDisplay = o.getString("nombreDisplay"),
                tarjetasDisponibles = if (tarjetas != null) (0 until tarjetas.length()).map { tarjetas.getString(it) } else null
            )
        }
    }

    override suspend fun buscarOpciones(query: String): List<com.sharedshoppinglists.app.domain.model.OpcionProducto> = withContext(Dispatchers.IO) {
        val url = "$baseUrl/catalog/buscar_opciones?q=${java.net.URLEncoder.encode(query, "UTF-8")}"
        val body = get(url) ?: return@withContext emptyList()
        val arr = JSONArray(body)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val precios = o.getJSONArray("preciosPorCadena")
            com.sharedshoppinglists.app.domain.model.OpcionProducto(
                nombre = o.getString("nombre"), marca = o.str("marca"),
                presentacion = o.str("presentacion"),
                preciosPorCadena = (0 until precios.length()).map { j ->
                    val p = precios.getJSONObject(j)
                    com.sharedshoppinglists.app.domain.model.PrecioCadena(p.getString("cadena"), p.getString("productoId"), p.getDouble("precio"))
                }
            )
        }
    }

}
