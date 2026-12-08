package com.sharedshoppinglists.app.domain.model

/** Promo cargada por el usuario: "Naranja X 25% los martes, tope $9.500, en Changomas, DIA y Coto". */
data class OwnPromo(
    val id: String,
    val medio: String,
    val pct: Double,
    val tope: Double?,              // tope de descuento en pesos; null = sin tope
    val dias: List<String> = emptyList(),     // vacio = todos los dias
    val cadenas: List<String> = emptyList(),  // vacio = todos los supers
) {
    /** Gasto maximo que recibe descuento completo: 25% con tope $9.500 -> $38.000. */
    val gastoMaximo: Double? get() = tope?.takeIf { pct > 0 }?.let { it / (pct / 100.0) }

    fun appliesOn(dia: String): Boolean =
        dias.isEmpty() || dias.any { sameDay(it, dia) }

    companion object {
        fun sameDay(a: String, b: String): Boolean = normDay(a) == normDay(b)
        private fun normDay(d: String): String {
            val n = java.text.Normalizer.normalize(d.lowercase().trim(), java.text.Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "")
            return if (n.endsWith("s") && n !in setOf("lunes", "martes", "miercoles", "jueves", "viernes")) n.dropLast(1) else n
        }
    }
}

/** Producto de la lista tal como se manda al tour. */
data class TourItem(
    val key: String,
    val nombre: String,            // lo que se busca ("leche larga vida")
    val cantidad: Double,
    val unidad: String,
    val productoId: String = "cualquier_marca",
    val marcaElegida: String? = null,   // texto para mostrar si se eligio una marca concreta
)

data class TourRequest(
    val items: List<TourItem>,
    val dia: String,
    val mediosPagoIds: List<Int>,
    val tarjetasSeleccionadas: Map<String, List<String>>,
    val promosPropias: List<OwnPromo>,
    val cadenas: List<String>,
    val excluidas: Set<String>,
    val fijados: Map<String, String>,
    val maxSupers: Int,
    val ahorroMinimoPorSuper: Double,
)

data class TourProducto(
    val key: String,
    val busqueda: String,
    val nombre: String,
    val marca: String,
    val precio: Double,
    val cantidad: Double,
    val subtotal: Double,
)

data class TourPromo(
    val medio: String,
    val pct: Double,
    val tope: Double?,
    val gastoMaximoConDescuento: Double?,
)

data class TourSuper(
    val cadena: String,
    val productos: List<TourProducto>,
    val subtotal: Double,
    val descuento: Double,
    val total: Double,             // estimado a pagar en ese super
    val promo: TourPromo?,
    val margenConDescuento: Double?,   // cuanto mas se puede gastar con descuento
)

data class TourAlternativa(
    val cadena: String,
    val nombre: String,
    val marca: String,
    val precio: Double,
    val subtotal: Double,
)

data class TourResult(
    val supers: List<TourSuper>,
    val totalOriginal: Double,
    val totalFinal: Double,
    val ahorro: Double,
    val faltantes: List<String>,
    val mejorUnSuperCadena: String?,
    val mejorUnSuperTotal: Double?,
    val mejorUnSuperFaltantes: List<String>,
    val alternativas: Map<String, List<TourAlternativa>>,
    val cadenasConsideradas: List<String>,
)
