package es.paco.cine.player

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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import es.paco.cine.data.ServerConfig
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** Colores que se pueden elegir para cada onda en Ajustes. */
object WaveColors {
    val all: List<Triple<String, String, Color>> = listOf(
        Triple("violeta", "Violeta", Color(0xFF7B4DFF)),
        Triple("azul", "Azul", Color(0xFF2F7BFF)),
        Triple("cian", "Cian", Color(0xFF22D3EE)),
        Triple("verde", "Verde", Color(0xFF22E07A)),
        Triple("amarillo", "Amarillo", Color(0xFFFFD23F)),
        Triple("naranja", "Naranja", Color(0xFFFF8A1F)),
        Triple("rojo", "Rojo", Color(0xFFFF3B3B)),
        Triple("rosa", "Rosa", Color(0xFFFF3DA8)),
    )
    val defaults = listOf("violeta", "azul", "verde", "naranja", "rosa")
    fun color(key: String?): Color = all.firstOrNull { it.first == key }?.third ?: Color.White
    fun forWave(cfg: ServerConfig, i: Int): String = cfg.vizColors.getOrNull(i) ?: defaults[i]
    fun bandNames(n: Int): List<String> = when (n) {
        3 -> listOf("Graves", "Medios", "Agudos")
        4 -> listOf("Graves", "Medio-graves", "Medio-agudos", "Agudos")
        else -> listOf("Graves", "Medio-graves", "Medios", "Medio-agudos", "Agudos")
    }
}

private class WaveState(seed: Float) {
    var amp = 0.06f
    var peak = 0.3f
    var lvl = 0f
    var ph = seed * 6f
    val seed = seed * 100f
}

/**
 * Ondas de luz de la Radio. Cada onda sigue una franja de frecuencias (graves → agudos).
 * El nivel de cada franja se compara con su propio pico reciente, así la figura siempre
 * llena su rango, suene alto o bajo. Los colores se suman como luz (BlendMode.Plus).
 * El borde suave se hace con varias capas un poco más grandes y más tenues (sin blur,
 * que el Fire Stick con Android 9 no tiene).
 */
@Composable
fun RadioWaves(bands: () -> FloatArray?, cfg: ServerConfig, modifier: Modifier = Modifier) {
    val n = cfg.vizWaves.coerceIn(3, 5)
    val waves = remember { List(5) { WaveState(Math.random().toFloat()) } }
    var frame by remember { mutableLongStateOf(0L) }
    val cfgNow by rememberUpdatedState(cfg)
    val source by rememberUpdatedState(bands)
    val time = remember { floatArrayOf(0f) }

    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0.016f else min(0.05f, (now - last) / 1e9f)
                last = now
                time[0] += dt
                val c = cfgNow
                val nn = c.vizWaves.coerceIn(3, 5)
                val sub = source()
                for (k in 0 until nn) {
                    val w = waves[k]
                    if (sub == null) { w.lvl = 0f } else {
                        // Sub-bandas que caen en la franja k.
                        val a = k * sub.size / nn
                        val z = max(a + 1, (k + 1) * sub.size / nn)
                        var s = 0f
                        for (j in a until z) s += sub[j]
                        val db = s / (z - a)
                        val v = ((db + 95f) / 70f).coerceIn(0f, 1f)
                        w.peak = max(v, max(w.peak - dt * 0.06f, 0.28f))
                        w.lvl = ((v / w.peak - 0.35f) / 0.65f).coerceIn(0f, 1f)
                    }
                    val sm = c.vizSmooth / 100f
                    val ka = 1f - exp(-dt / (0.03f + 0.22f * sm))
                    val kr = 1f - exp(-dt / (0.10f + 0.9f * sm))
                    val target = 0.07f + 0.93f * w.lvl.pow(1.3f)
                    w.amp += (target - w.amp) * (if (target > w.amp) ka else kr)
                    w.ph += dt * (0.5f + 2.2f * w.amp) * (if (k % 2 == 1) -1f else 1f)
                }
                frame = now
            }
        }
    }

    Canvas(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        frame // redibujar en cada fotograma
        val t = time[0]
        val cx = size.width / 2f
        val cy = size.height / 2f
        val half = size.width * 0.46f
        val maxH = size.height * 0.46f * (cfg.vizIntensity / 100f)
        val layers = 1 + (cfg.vizBlur / 25).coerceIn(0, 4)
        var tot = 0f
        val steps = 90
        for (k in 0 until n) {
            val w = waves[k]
            tot += w.amp
            val col = WaveColors.color(WaveColors.forWave(cfg, k))
            val c = 0.42f * sin(t * (0.13f + 0.05f * k) + w.seed) + 0.12f * sin(t * 0.41f + w.seed * 2)
            val wid = 0.30f + 0.28f * w.amp
            val up = 0.55f + 0.45f * sin(t * (0.21f + 0.04f * k) + w.seed * 3)
            val dn = 1.1f - up * 0.8f
            val fq = 1.6f + k * 0.35f
            val brush = Brush.verticalGradient(
                0f to col, 0.5f to col.copy(alpha = 0.28f), 1f to col,
                startY = cy - maxH, endY = cy + maxH,
            )
            for (l in 0 until layers) {
                val grow = 1f + l * 0.12f
                val path = Path()
                for (j in 0..steps) {
                    val u = -1f + 2f * j / steps
                    val pin = (1f - u * u).pow(2)
                    val g = exp(-((u - c) / wid).pow(2))
                    val r1 = 1f + 0.28f * sin(u * fq * PI.toFloat() + w.ph)
                    val x = cx + u * half * (1f + l * 0.03f)
                    val y = cy - maxH * w.amp * pin * g * up * r1 * grow
                    if (j == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                for (j in steps downTo 0) {
                    val u = -1f + 2f * j / steps
                    val pin = (1f - u * u).pow(2)
                    val g = exp(-((u - c) / wid).pow(2))
                    val r2 = 1f + 0.28f * sin(u * fq * PI.toFloat() - w.ph * 0.8f + 1.3f)
                    path.lineTo(cx + u * half * (1f + l * 0.03f), cy + maxH * w.amp * pin * g * dn * r2 * grow)
                }
                path.close()
                drawPath(path, brush, alpha = 0.9f / layers * (if (l == 0) 1.3f else 1f), blendMode = BlendMode.Plus)
            }
        }
        tot /= n
        // Línea central luminosa.
        val a = ((0.25f + 0.75f * tot) * cfg.vizCenter / 100f).coerceIn(0f, 1f)
        if (a > 0f) {
            val lh = max(2f, size.height * 0.012f)
            for (l in 0 until layers) {
                val th = lh * (1 + l * 1.5f)
                drawRect(
                    Brush.horizontalGradient(
                        0f to Color.Transparent, 0.5f to Color.White.copy(alpha = a / (l + 1)), 1f to Color.Transparent,
                        startX = cx - half, endX = cx + half,
                    ),
                    topLeft = Offset(cx - half, cy - th / 2), size = Size(2 * half, th), blendMode = BlendMode.Plus,
                )
            }
        }
    }
}
