package es.paco.cine.player

/** Cálculos de los saltos dentro de un vídeo (sin Android, para poder probarlos). */
object Seek {
    const val BACK_MS = 10_000L
    const val FORWARD_MS = 30_000L
    /** Al saltar hacia delante se deja este margen, para no terminar el vídeo sin querer. */
    const val END_MARGIN_MS = 10_000L
    /** Con el botón mantenido, un paso como mucho cada este tiempo. */
    const val HOLD_INTERVAL_MS = 200L

    /** Tamaño del paso según el tiempo que lleva pulsado el botón. */
    fun holdStep(forward: Boolean, heldMs: Long): Long {
        val base = if (forward) FORWARD_MS else BACK_MS
        val step = when {
            heldMs < 1_500 -> base
            heldMs < 4_000 -> 60_000L
            else -> 120_000L
        }
        return if (forward) step else -step
    }

    /** Punto al que se llega desde [from]; [length] es 0 si aún no se conoce la duración. */
    fun target(from: Long, delta: Long, length: Long): Long {
        val to = (from + delta).coerceAtLeast(0)
        if (length <= 0 || delta <= 0) return to
        // Si ya se está en los últimos segundos, avanzar no debe llevar hacia atrás.
        return to.coerceAtMost(maxOf(length - END_MARGIN_MS, from))
    }

    /** Minuto escrito en el teclado, en ms; null si no hay nada escrito o el vídeo no llega. */
    fun minuteToMs(typed: String, length: Long): Long? {
        val ms = (typed.toLongOrNull() ?: return null) * 60_000
        return if (length > 0 && ms >= length) null else ms
    }
}
