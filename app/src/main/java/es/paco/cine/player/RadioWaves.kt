package es.paco.cine.player

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import es.paco.cine.data.ServerConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Opciones del visualizador que se eligen en Ajustes. */
object WaveLook {
    /** Paletas de 5 colores, de graves a agudos. */
    val palettes: List<Triple<String, String, List<Int>>> = listOf(
        Triple("arcoiris", "Arcoíris", listOf(0xFF7B4DFF.toInt(), 0xFF2F7BFF.toInt(), 0xFF22E07A.toInt(), 0xFFFF8A1F.toInt(), 0xFFFF3DA8.toInt())),
        Triple("frios", "Fríos", listOf(0xFF5B3CFF.toInt(), 0xFF2F7BFF.toInt(), 0xFF22D3EE.toInt(), 0xFF22E0B0.toInt(), 0xFFB57BFF.toInt())),
        Triple("calidos", "Cálidos", listOf(0xFFFF3B3B.toInt(), 0xFFFF8A1F.toInt(), 0xFFFFD23F.toInt(), 0xFFFF3DA8.toInt(), 0xFFC04DFF.toInt())),
        Triple("kittv", "Rosa", listOf(0xFFFF0DC7.toInt(), 0xFF8A4DFF.toInt(), 0xFFFF5C8A.toInt(), 0xFF4D7BFF.toInt(), 0xFFFF9AE0.toInt())),
        // Mezclas de cálidos y fríos
        Triple("fuego", "Hielo y fuego", listOf(0xFF2F7BFF.toInt(), 0xFFFF3B3B.toInt(), 0xFF22D3EE.toInt(), 0xFFFF8A1F.toInt(), 0xFF7B4DFF.toInt())),
        Triple("atardecer", "Atardecer", listOf(0xFF5B3CFF.toInt(), 0xFFFF8A1F.toInt(), 0xFFFF3DA8.toInt(), 0xFF2F7BFF.toInt(), 0xFFFFD23F.toInt())),
        Triple("aurora", "Aurora", listOf(0xFF22E07A.toInt(), 0xFFFF3DA8.toInt(), 0xFF22D3EE.toInt(), 0xFFFFD23F.toInt(), 0xFF8A4DFF.toInt())),
        Triple("tropical", "Tropical", listOf(0xFFFF8A1F.toInt(), 0xFF22D3EE.toInt(), 0xFFFF3DA8.toInt(), 0xFF22E07A.toInt(), 0xFF2F7BFF.toInt())),
    )
    /** Colores sueltos para elegir el de cada onda. */
    val tones: List<Pair<String, Int>> = listOf(
        "Rojo" to 0xFFFF3B3B.toInt(), "Naranja" to 0xFFFF8A1F.toInt(),
        "Ámbar" to 0xFFFFB020.toInt(), "Amarillo" to 0xFFFFD23F.toInt(), "Lima" to 0xFFB6E829.toInt(),
        "Verde" to 0xFF22E07A.toInt(), "Menta" to 0xFF22E0B0.toInt(), "Turquesa" to 0xFF22D3EE.toInt(),
        "Celeste" to 0xFF4FC3F7.toInt(), "Azul" to 0xFF2F7BFF.toInt(), "Añil" to 0xFF4D7BFF.toInt(),
        "Índigo" to 0xFF5B3CFF.toInt(), "Violeta" to 0xFF7B4DFF.toInt(), "Púrpura" to 0xFF8A4DFF.toInt(), "Morado" to 0xFFC04DFF.toInt(),
        "Magenta" to 0xFFFF0DC7.toInt(), "Rosa" to 0xFFFF3DA8.toInt(), "Frambuesa" to 0xFFFF5C8A.toInt(),
        "Blanco" to 0xFFF2F2F2.toInt(), "Crema" to 0xFFFFE3B0.toInt(), "Melocotón" to 0xFFFFB899.toInt(),
        "Rosa claro" to 0xFFFF9AE0.toInt(), "Lavanda" to 0xFFB57BFF.toInt(), "Azul hielo" to 0xFFA8DBFF.toInt(),
    )
    const val PROPIA = "propia"
    val motions = listOf("suave" to "Suave", "normal" to "Normal", "viva" to "Viva")
    val softs = listOf("poco" to "Limpio", "medio" to "Medio", "mucho" to "Mucho")

    /** Los 5 colores que tocan: los de la paleta o los elegidos uno a uno. */
    fun colors(cfg: ServerConfig): List<Int> {
        val base = (palettes.firstOrNull { it.first == cfg.vizPalette } ?: palettes[0]).third
        return if (cfg.vizPalette == PROPIA) List(5) { cfg.vizColors.getOrElse(it) { _ -> base[it] } } else base
    }
    /** Tiempo de subida y de bajada (s) de cada onda. */
    fun times(key: String): Pair<Float, Float> = when (key) {
        "suave" -> 0.09f to 0.45f
        "viva" -> 0.02f to 0.12f
        else -> 0.04f to 0.24f
    }
    /** Radio del desenfoque, en proporción a la altura del cuadro. */
    fun blur(key: String): Float = when (key) {
        "poco" -> 0f
        "mucho" -> 0.12f
        else -> 0.045f
    }
    /** Limpio se dibuja a resolución completa; con desenfoque basta media resolución. */
    fun scale(key: String): Float = if (key == "poco") 1f else 0.5f
}

private class WaveState {
    var amp = 0f
    var prev = 0f
    var peak = 0.4f
    var ph = 0f
    var sway = 0f
}

/**
 * Ondas de luz de la Radio. Cada onda sigue una franja de frecuencias (graves → agudos) y
 * SOLO se mueve con el sonido: sin sonido se queda quieta y se apaga. Altura = energía de
 * su franja; la ondulación y el vaivén avanzan con los cambios de esa energía.
 * Se dibuja en un mapa de bits con desenfoque real (BlurMaskFilter) y suma de luz (ADD),
 * siempre dentro de su cuadro.
 */
@Composable
fun RadioWaves(bands: () -> FloatArray?, cfg: ServerConfig, modifier: Modifier = Modifier) {
    val waves = remember { List(5) { WaveState() } }
    var frame by remember { mutableLongStateOf(0L) }
    val cfgNow by rememberUpdatedState(cfg)
    val source by rememberUpdatedState(bands)
    val holder = remember { arrayOfNulls<Bitmap>(1) }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) } }
    val blit = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    val blurCache = remember { HashMap<Int, BlurMaskFilter>() }

    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0.016f else min(0.05f, (now - last) / 1e9f)
                last = now
                val c = cfgNow
                val n = c.vizWaves.coerceIn(3, 5)
                val sub = source()
                val (up, down) = WaveLook.times(c.vizMotion)
                val ka = 1f - exp(-dt / up)
                val kr = 1f - exp(-dt / down)
                for (k in 0 until 5) {
                    val w = waves[k]
                    var target = 0f
                    if (sub != null && k < n) {
                        val a = k * sub.size / n
                        val z = max(a + 1, (k + 1) * sub.size / n)
                        var s = 0f
                        for (j in a until z) s += sub[j]
                        val db = s / (z - a)
                        val v = ((db + 90f) / 60f).coerceIn(0f, 1f)
                        // Control de volumen lento: el pico baja despacio (unos 30 s).
                        w.peak = max(v, max(w.peak - dt * 0.03f, 0.4f))
                        target = if (db < -78f) 0f else ((v / w.peak - 0.3f) / 0.7f).coerceIn(0f, 1f).pow(1.4f)
                    }
                    w.amp += (target - w.amp) * (if (target > w.amp) ka else kr)
                    val flux = abs(w.amp - w.prev)
                    w.prev = w.amp
                    w.ph += flux * 9f * (if (k % 2 == 1) -1f else 1f)
                    w.sway += flux * 5f
                }
                frame = now
            }
        }
    }

    Canvas(modifier.clipToBounds()) {
        frame // redibujar en cada fotograma
        val c = cfgNow
        val n = c.vizWaves.coerceIn(3, 5)
        val sc = WaveLook.scale(c.vizSoft)
        val bw = max(16, (size.width * sc).toInt())
        val bh = max(9, (size.height * sc).toInt())
        var bmp = holder[0]
        if (bmp == null || bmp.width != bw || bmp.height != bh) {
            bmp?.recycle()
            bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            holder[0] = bmp
        }
        val b = bmp!!
        b.eraseColor(0)
        val cv = android.graphics.Canvas(b)
        val r = bh * WaveLook.blur(c.vizSoft)
        paint.maskFilter = if (r < 1f) null else blurCache.getOrPut(r.toInt()) { BlurMaskFilter(r, BlurMaskFilter.Blur.NORMAL) }
        val margin = max(2f, r * 2.2f)
        val cx = bw / 2f
        val cy = bh / 2f
        val half = bw / 2f - margin
        val maxH = bh / 2f - margin
        val pal = WaveLook.colors(c)
        val steps = 80
        var tot = 0f
        for (k in 0 until n) {
            val w = waves[k]
            tot += w.amp
            if (w.amp < 0.01f) continue
            // Cada onda tiene su sitio (graves a la izquierda) y se mece con el sonido.
            val base = -0.45f + 0.9f * k / (n - 1)
            val center = (base * 0.6f + 0.18f * sin(w.sway + k)).coerceIn(-0.6f, 0.6f)
            val wid = 0.28f + 0.25f * w.amp
            val upShare = if (k % 2 == 0) 0.85f else 0.4f
            val downShare = 1.25f - upShare
            val fq = 1.4f + k * 0.3f
            val col = pal[k]
            val mid = (col and 0x00FFFFFF) or (0x50 shl 24)
            paint.shader = LinearGradient(0f, cy - maxH, 0f, cy + maxH, intArrayOf(col, mid, col), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            val path = android.graphics.Path()
            for (j in 0..steps) {
                val u = -1f + 2f * j / steps
                val pin = (1f - u * u).pow(2)
                val g = exp(-((u - center) / wid).pow(2))
                val rip = (1f + 0.25f * sin(u * fq * PI.toFloat() + w.ph)) / 1.25f
                val y = cy - maxH * w.amp * pin * g * upShare * rip
                if (j == 0) path.moveTo(cx + u * half, y) else path.lineTo(cx + u * half, y)
            }
            for (j in steps downTo 0) {
                val u = -1f + 2f * j / steps
                val pin = (1f - u * u).pow(2)
                val g = exp(-((u - center) / wid).pow(2))
                val rip = (1f + 0.25f * sin(u * fq * PI.toFloat() - w.ph * 0.8f + 1.3f)) / 1.25f
                path.lineTo(cx + u * half, cy + maxH * w.amp * pin * g * downShare * rip)
            }
            path.close()
            cv.drawPath(path, paint)
        }
        // Línea central: fina y tenue en silencio, más brillante con sonido.
        tot /= n
        val a = (0.12f + 0.6f * tot).coerceIn(0f, 1f)
        paint.shader = LinearGradient(
            cx - half, 0f, cx + half, 0f,
            intArrayOf(0x00FFFFFF, (((a * 255).toInt()) shl 24) or 0xFFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP,
        )
        val th = max(1.5f, bh * 0.01f)
        cv.drawRect(cx - half, cy - th, cx + half, cy + th, paint)
        paint.shader = null

        drawIntoCanvas { it.nativeCanvas.drawBitmap(b, null, RectF(0f, 0f, size.width, size.height), blit) }
    }
}
