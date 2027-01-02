package com.sharedshoppinglists.app.data.remote

import com.sharedshoppinglists.app.BuildConfig
import com.sharedshoppinglists.app.domain.model.TourItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject

/** Producto de la lista en una sucursal cercana (precio de gondola informado a SEPA). */
data class NearbyItem(
    val key: String,
    val busqueda: String,
    val nombre: String,
    val precio: Double,
    val cantidad: Double,
    val subtotal: Double,
    /** Si la sucursal no tiene el tamaño habitual, el precio se cuenta como si fuera de este tamaño. */
    val equivalente: String? = null,
)

data class NearbyStore(
    val id: String,
    val cadena: String,
    val nombre: String,
    val direccion: String,
    val localidad: String,
    val lat: Double,
    val lng: Double,
    val distanciaKm: Double,
    val total: Double,
    val encontrados: Int,
    val productos: List<NearbyItem>,
)

data class NearbyResult(
    val sucursales: List<NearbyStore>,
    val faltantes: List<String>,
    val totalProductos: Int,
    val radioKm: Double,
)

/**
 * Precios de la lista en las sucursales cercanas.
 *
 * Precios Claros (SEPA) bloquea las IP de servidores como Koyeb, asi que el telefono le consulta directo
 * (sucursales, busquedas y precios por sucursal) y el servidor hace la parte de elegir el envase de cada
 * producto y armar los totales (`/catalog/cerca/elegir` y `/catalog/cerca/totales`). La ubicacion solo va a
 * Precios Claros, redondeada a ~100 m.
 */
class NearbyApiClient @Inject constructor(httpClient: OkHttpClient) {

    private val client = httpClient.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()
    private val sepa = httpClient.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()

    /** onStatus recibe textos de progreso para mostrar mientras tanto. */
    suspend fun cerca(lat0: Double, lng0: Double, items: List<TourItem>, radioKm: Double,
                      onStatus: (String) -> Unit = {}): NearbyResult = withContext(Dispatchers.IO) {
        val lat = Math.round(lat0 * 1000) / 1000.0
        val lng = Math.round(lng0 * 1000) / 1000.0
        onStatus("Buscando supermercados cercanos…")
        val raw = coroutineScope {
            listOf(0, 30, 60, 90).map { off ->
                async { sepaGet("/sucursales", mapOf("lat" to "$lat", "lng" to "$lng", "limit" to "30", "offset" to "$off")) }
            }.awaitAll()
        }
        if (raw[0] == null) throw IllegalStateException("Precios Claros no está respondiendo. Probá de nuevo en un rato.")
        val todas = raw.filterNotNull().flatMap { it.optJSONArray("sucursales").objects() }
        var radio = radioKm
        var sucs = NearbyFilter.cercanas(todas, lat, lng, radio)
        if (sucs.size < 3 && radio < 15) { radio = 15.0; sucs = NearbyFilter.cercanas(todas, lat, lng, radio) }
        if (sucs.isEmpty()) return@withContext NearbyResult(emptyList(), items.map { it.nombre }, items.size, radio)
        val ids = sucs.joinToString(",") { it.getString("id") }

        onStatus("Buscando tus productos en ${sucs.size} sucursales…")
        val gate = Semaphore(6)
        val resultados = coroutineScope {
            items.map { it ->
                async { it.key to gate.withPermit { buscar(it.nombre, ids) } }
            }.awaitAll()
        }
        val elegidos = post("/catalog/cerca/elegir", JSONObject()
            .put("productos", NearbyJson.productos(items))
            .put("resultados", JSONObject().apply { resultados.forEach { (k, rows) -> put(k, rows) } }))
            .getJSONObject("elegidos")

        onStatus("Comparando precios…")
        val pids = elegidos.keys().asSequence().flatMap { k ->
            elegidos.getJSONObject(k).optJSONArray("candidatos").objects().map { it.getString("id") }
        }.toSet()
        val precios = JSONObject()
        coroutineScope {
            pids.map { pid -> async { pid to gate.withPermit { sepaGet("/producto", mapOf("id_producto" to pid, "array_sucursales" to ids)) } } }
                .awaitAll()
        }.forEach { (pid, d) ->
            val m = JSONObject()
            d?.optJSONArray("sucursales").objects().forEach { s ->
                val precio = s.optJSONObject("preciosProducto")?.optDouble("precioLista", 0.0) ?: 0.0
                if (precio > 0) m.put("${s.opt("comercioId")}-${s.opt("banderaId")}-${s.opt("id")}", precio)
            }
            precios.put(pid, m)
        }
        val body = JSONObject().put("lat", lat).put("lng", lng).put("radio_km", radio)
            .put("sucursales", JSONArray(sucs)).put("productos", NearbyJson.productos(items))
            .put("elegidos", elegidos).put("precios", precios)
        NearbyJson.parse(post("/catalog/cerca/totales", body).toString())
    }

    /** Hasta 400 resultados de la busqueda (SEPA devuelve de a 100 y en orden alfabetico). */
    private suspend fun buscar(nombre: String, ids: String): JSONArray = coroutineScope {
        val out = JSONArray()
        val first = sepaGet("/productos", mapOf("string" to nombre, "array_sucursales" to ids, "limit" to "100", "offset" to "0"))
            ?: return@coroutineScope out
        val total = first.optInt("total", 0)
        val pages = listOf(first) + (100 until minOf(total, 400) step 100).map { off ->
            async { sepaGet("/productos", mapOf("string" to nombre, "array_sucursales" to ids, "limit" to "100", "offset" to "$off")) }
        }.awaitAll().filterNotNull()
        pages.forEach { pg ->
            pg.optJSONArray("productos").objects().forEach { p ->
                // Solo lo que usa el servidor, para no mandar de mas
                out.put(JSONObject().put("id", p.optString("id")).put("nombre", p.optString("nombre"))
                    .put("marca", p.optString("marca")).put("precioMin", p.optDouble("precioMin", 0.0))
                    .put("cantSucursalesDisponible", p.optInt("cantSucursalesDisponible", 1)))
            }
        }
        out
    }

    private fun sepaGet(path: String, params: Map<String, String>): JSONObject? {
        val url = (SEPA_BASE + path).toHttpUrl().newBuilder().apply { params.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0").header("Accept", "application/json").build()
        return runCatching {
            sepa.newCall(req).execute().use { r -> if (r.code == 200 || r.code == 206) JSONObject(r.body.string()) else null }
        }.getOrNull()
    }

    private fun post(path: String, json: JSONObject): JSONObject {
        val req = Request.Builder().url("${BuildConfig.API_BASE_URL}$path")
            .post(json.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("User-Agent", "UhNoHabia-Android/1.0").build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body.string()
            if (!resp.isSuccessful) {
                val detail = runCatching { JSONObject(text).optString("detail") }.getOrNull()
                throw IllegalStateException(detail?.takeIf { it.isNotBlank() && resp.code == 400 }
                    ?: "No se pudieron comparar los precios de las sucursales (${resp.code}).")
            }
            return JSONObject(text)
        }
    }

    private companion object {
        const val SEPA_BASE = "https://d3e6htiiul5ek9.cloudfront.net/prod"
    }
}

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

/** Que sucursales se consultan (mismas reglas que api/cerca.py: el servidor las vuelve a aplicar). */
object NearbyFilter {
    private val NO_SUPER = listOf("farmacity", "simplicity", "axion", "deheza", "naldo", "mercado libre", "ypf", "shell", "puma")
    const val MAX_POR_CADENA = 3
    const val MAX_SUCURSALES = 12

    fun esSuper(bandera: String): Boolean = bandera.isNotBlank() && NO_SUPER.none { bandera.lowercase().contains(it) }

    fun cercanas(todas: List<JSONObject>, lat: Double, lng: Double, radioKm: Double): List<JSONObject> {
        val vistas = LinkedHashMap<String, Pair<JSONObject, Double>>()
        todas.forEach { s ->
            val sl = s.optString("lat").toDoubleOrNull() ?: return@forEach
            val sg = s.optString("lng").toDoubleOrNull() ?: return@forEach
            val d = km(lat, lng, sl, sg)
            if (d <= radioKm && esSuper(s.optString("banderaDescripcion"))) vistas[s.optString("id")] = s to d
        }
        val porCadena = HashMap<String, Int>()
        return vistas.values.sortedBy { it.second }.filter { (s, _) ->
            val c = s.optString("banderaDescripcion")
            val n = porCadena.getOrDefault(c, 0)
            if (n < MAX_POR_CADENA) { porCadena[c] = n + 1; true } else false
        }.take(MAX_SUCURSALES).map { it.first }
    }

    fun km(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = Math.sin(dLat / 2).let { it * it } +
            Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) * Math.sin(dLng / 2).let { it * it }
        return r * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
    }
}

/** Conversion JSON (pura, testeable). */
object NearbyJson {
    fun productos(items: List<TourItem>): JSONArray = JSONArray().apply {
        items.forEach { put(JSONObject().put("key", it.key).put("nombre", it.nombre)
            .put("cantidad", it.cantidad).put("unidad", it.unidad)) }
    }

    fun parse(text: String): NearbyResult {
        val o = JSONObject(text)
        val sucs = o.optJSONArray("sucursales") ?: JSONArray()
        return NearbyResult(
            sucursales = (0 until sucs.length()).map { i ->
                val s = sucs.getJSONObject(i)
                val ps = s.optJSONArray("productos") ?: JSONArray()
                NearbyStore(
                    id = s.optString("id"), cadena = s.optString("cadena"), nombre = s.optString("nombre"),
                    direccion = s.optString("direccion"), localidad = s.optString("localidad"),
                    lat = s.optDouble("lat"), lng = s.optDouble("lng"),
                    distanciaKm = s.optDouble("distanciaKm", 0.0), total = s.optDouble("total", 0.0),
                    encontrados = s.optInt("encontrados", ps.length()),
                    productos = (0 until ps.length()).map { j ->
                        val p = ps.getJSONObject(j)
                        NearbyItem(
                            key = p.optString("key"), busqueda = p.optString("busqueda"),
                            nombre = p.optString("nombre"), precio = p.optDouble("precio", 0.0),
                            cantidad = p.optDouble("cantidad", 1.0), subtotal = p.optDouble("subtotal", 0.0),
                            equivalente = p.optString("equivalente").takeIf { it.isNotBlank() },
                        )
                    },
                )
            },
            faltantes = o.optJSONArray("faltantes")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            totalProductos = o.optInt("totalProductos", 0),
            radioKm = o.optDouble("radioKm", 5.0),
        )
    }
}
