package es.paco.cine.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import kotlinx.coroutines.delay

/*
 * Fotos a pantalla completa. Lo que no cabe (casi siempre, el alto de las verticales) se recorre
 * despacio de punta a punta. No usa nada de Android, para poder probarlo con Compose Desktop.
 */
object Barrido {
    val movimientos = listOf("barrido" to "Barrido", "zoom" to "Barrido y zoom lento", "no" to "Ninguno")
    val transiciones = listOf("fundido" to "Fundido", "negro" to "Fundido a negro", "deslizar" to "Deslizar", "zoom" to "Acercar", "no" to "Ninguna")

    val duraciones = listOf(500 to "Medio segundo", 1000 to "1 segundo", 1500 to "1,5 segundos", 2000 to "2 segundos", 3000 to "3 segundos", 5000 to "5 segundos")

    fun transicion(key: String, ms: Int): ContentTransform = when (key) {
        "negro" -> fadeIn(tween(ms / 2, ms / 2)) togetherWith fadeOut(tween(ms / 2))
        "deslizar" -> slideInHorizontally(tween(ms)) { it } togetherWith slideOutHorizontally(tween(ms)) { -it }
        "zoom" -> fadeIn(tween(ms)) + scaleIn(tween(ms), 1.15f) togetherWith fadeOut(tween(ms))
        "no" -> EnterTransition.None togetherWith ExitTransition.None
        else -> fadeIn(tween(ms)) togetherWith fadeOut(tween(ms))
    }

    /** Quieta en cada punta, para que dé tiempo a verla. */
    const val PAUSA = 1500L
    /** Lo que tarda en recorrer una pantalla entera de alto. */
    private const val PANTALLA = 15_000f
    private const val TELE = 16f / 9f

    /** Cuánta foto se queda fuera, en pantallas: 0,5 es media pantalla más. */
    fun fuera(w: Int, h: Int): Float {
        val r = w.toFloat() / h / TELE
        return maxOf(r, 1 / r) - 1
    }

    /** Milisegundos de punta a punta. 0 si apenas sobra nada: esa foto no se mueve. */
    fun ida(w: Int, h: Int, seconds: Int): Long {
        val f = fuera(w, h)
        if (f < 0.04f) return 0
        // Si cambian deprisa va algo más rápido, hasta un límite.
        return minOf(f * PANTALLA, maxOf(seconds * 1000f - 2 * PAUSA, f * PANTALLA / 2)).toLong().coerceAtLeast(2500)
    }

    /** Lo que se queda la foto: el tiempo elegido, o algo más si hace falta para verla entera. */
    fun estancia(w: Int, h: Int, seconds: Int, move: String): Long {
        val ida = if (move == "no") 0 else ida(w, h, seconds)
        return maxOf(seconds * 1000L, if (ida == 0L) 0 else ida + 2 * PAUSA)
    }
}

/** La foto llena la pantalla y se recorre, de arriba abajo y vuelta, mientras se vea. */
@Composable
fun FotoEntera(photo: ImageBitmap, seconds: Int, move: String, modifier: Modifier = Modifier) {
    val at = remember(photo) { Animatable(0f) }
    val zoom = remember(photo) { Animatable(0f) }
    LaunchedEffect(photo, seconds, move) {
        if (move != "zoom") { zoom.snapTo(0f); return@LaunchedEffect }
        // Se acerca un poco mientras se ve; si se queda mucho rato, se aleja y vuelve.
        var end = 1f
        while (true) { zoom.animateTo(end, tween((seconds * 1000).coerceIn(15_000, 40_000), easing = LinearEasing)); end = 1f - end }
    }
    LaunchedEffect(photo, seconds, move) {
        val ida = Barrido.ida(photo.width, photo.height, seconds)
        // Quieta: el centro, o algo más arriba si es vertical (ahí suelen estar las caras).
        if (ida == 0L || move == "no") { at.snapTo(if (photo.height > photo.width) 0.35f else 0.5f); return@LaunchedEffect }
        at.snapTo(0f)
        val suave = CubicBezierEasing(0.25f, 0.1f, 0.75f, 0.9f)
        var end = 1f
        while (true) {
            delay(Barrido.PAUSA)
            at.animateTo(end, tween(ida.toInt(), easing = suave))
            end = 1f - end
        }
    }
    Canvas(modifier.fillMaxSize().clipToBounds()) {
        val k = maxOf(size.width / photo.width, size.height / photo.height) * (1f + 0.08f * zoom.value)
        // at se lee aquí: al moverse solo se vuelve a dibujar, no se recompone nada.
        withTransform({
            translate((size.width - photo.width * k) * at.value, (size.height - photo.height * k) * at.value)
            scale(k, k, Offset.Zero)
        }) { drawImage(photo) }
    }
}
