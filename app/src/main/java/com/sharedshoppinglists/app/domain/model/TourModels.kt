package com.sharedshoppinglists.app.domain.model

/** Promo cargada por el usuario: "Naranja X 25% los martes, tope $9.500, en Changomas, DIA y Coto". */
data class OwnPromo(
    val id: String,
    val medio: String,
    val pct: Double,
    val tope: Double?,              // tope de descuento en pesos; null = sin tope
    val dias: List<String> = emptyList(),     // vacio = todos los dias
    val cadenas: List<String> = emptyList(),  // vacio = todos los supers
    val compartido: Boolean = false,          // un solo tope para todos los supers (ej: Naranja X, tope semanal)
    val vence: Long? = null,                  // ultimo dia valido (epochDay); null = sin vencimiento
) {
    fun vigente(hoy: Long = java.time.LocalDate.now().toEpochDay()): Boolean = vence == null || hoy <= vence

    /** Si aplica en ese super (vacio = todos), sin importar mayusculas ni tildes. */
    fun appliesTo(cadena: String): Boolean =
        cadenas.isEmpty() || cadenas.any { normName(it) == normName(cadena) }

    /** Gasto maximo que recibe descuento completo: 25% con tope $9.500 -> $38.000. */
    val gastoMaximo: Double? get() = tope?.takeIf { pct > 0 }?.let { it / (pct / 100.0) }

    fun appliesOn(dia: String): Boolean =
        dias.isEmpty() || dias.any { sameDay(it, dia) }

    companion object {
        fun sameDay(a: String, b: String): Boolean = normDay(a) == normDay(b)
        fun normName(s: String): String = java.text.Normalizer.normalize(s.lowercase().trim(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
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
    val promosIds: List<Int> = emptyList(),   // promos de la base marcadas como "La tengo"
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
    val topeCompartido: Boolean = false,
)

/** Como pagar en un super: "$38.000 con Naranja X (25%), ahorrás $9.500". */
data class PagoTour(
    val medio: String,
    val tarjeta: String?,
    val monto: Double,
    val pct: Double,
    val ahorro: Double,
    val topeAplicado: Boolean,
)

data class TourSuper(
    val cadena: String,
    val productos: List<TourProducto>,
    val subtotal: Double,
    val descuento: Double,
    val total: Double,             // estimado a pagar en ese super
    val promo: TourPromo?,
    val margenConDescuento: Double?,   // cuanto mas se puede gastar con descuento
    val pagos: List<PagoTour> = emptyList(),
)

/** Una promo vigente el dia elegido, para la seccion "Supers con promo". */
data class DayPromo(
    val id: String,            // "own:<id>" o "db:<id>"
    val medio: String,
    val pct: Double,
    val tope: Double?,
    val propia: Boolean,       // cargada en "Mis promos"
    val activa: Boolean,       // propia, o de la base marcada como "La tengo"
    val compartido: Boolean = false,
)

data class ChainPromos(val cadena: String, val promos: List<DayPromo>) {
    val tieneActiva get() = promos.any { it.activa }
}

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
