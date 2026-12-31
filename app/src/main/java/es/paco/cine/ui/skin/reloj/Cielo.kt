package es.paco.cine.ui.skin.reloj

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Separa el cielo del paisaje en una foto, para poder poner el reloj detrás de las montañas.
 *
 * Busca en cada columna la primera línea fuerte desde arriba (método de Shen y Wang: se prueban varios
 * umbrales y gana el que deja un cielo y un suelo más uniformes cada uno) y afina el borde con un filtro
 * guiado por la propia foto. Todo con aritmética: funciona sin internet y en el Fire Stick.
 */
class Cielo private constructor(
    val w: Int,
    val h: Int,
    /** Primer plano en pequeño: 0 = cielo, 1 = paisaje. */
    private val fg: FloatArray,
    private val a: FloatArray,
    private val b: FloatArray,
) {
    /** Primer plano en un punto, con coordenadas de 0 a 1. */
    fun at(x: Float, y: Float): Float = fg[min(h - 1, (y * h).toInt().coerceAtLeast(0)) * w + min(w - 1, (x * w).toInt().coerceAtLeast(0))]

    /**
     * Recorta de la foto grande solo el paisaje de un rectángulo (lo demás queda transparente).
     * [px]: píxeles del rectángulo, que empieza en ([x0], [y0]) y mide [rw]×[rh] dentro de una foto de [fw]×[fh].
     */
    fun cut(px: IntArray, x0: Int, y0: Int, rw: Int, rh: Int, fw: Int, fh: Int) {
        val sx = w.toFloat() / fw
        val sy = h.toFloat() / fh
        for (y in 0 until rh) {
            val gy = ((y0 + y + 0.5f) * sy - 0.5f).coerceIn(0f, h - 1.001f)
            val iy = gy.toInt(); val ty = gy - iy
            for (x in 0 until rw) {
                val gx = ((x0 + x + 0.5f) * sx - 0.5f).coerceIn(0f, w - 1.001f)
                val ix = gx.toInt(); val tx = gx - ix
                val i = iy * w + ix
                fun mix(m: FloatArray) = (m[i] * (1 - tx) + m[i + 1] * tx) * (1 - ty) + (m[i + w] * (1 - tx) + m[i + w + 1] * tx) * ty
                val p = px[y * rw + x]
                val v = mix(a) * luma(p) + mix(b)
                // Borde limpio: lo casi transparente fuera y lo casi opaco del todo.
                val t = ((v - 0.25f) / 0.5f).coerceIn(0f, 1f)
                val alpha = (t * t * (3 - 2 * t) * 255).toInt()
                px[y * rw + x] = (alpha shl 24) or (p and 0xFFFFFF)
            }
        }
    }

    companion object {
        private fun luma(p: Int) = ((p shr 16 and 255) * 0.299f + (p shr 8 and 255) * 0.587f + (p and 255) * 0.114f) / 255f

        /** [px]: la foto reducida a [w]×[h] (unos 480×270). Null si no se distingue un cielo. */
        fun find(px: IntArray, w: Int, h: Int): Cielo? {
            val border = border(px, w, h) ?: return null
            return of(FloatArray(w * h) { if (it / w >= border[it % w]) 1f else 0f }, px, w, h, max(3, w / 80))
        }

        /** Con lo que hay delante ya marcado en [mask] (0 = fondo, 1 = delante), afina el borde. */
        fun of(mask: FloatArray, px: IntArray, w: Int, h: Int, r: Int): Cielo {
            // Filtro guiado: el borde se pega a los contornos reales de la foto.
            val g = FloatArray(w * h) { luma(px[it]) }
            val mg = box(g, w, h, r)
            val mp = box(mask, w, h, r)
            val cgp = box(FloatArray(w * h) { g[it] * mask[it] }, w, h, r)
            val cgg = box(FloatArray(w * h) { g[it] * g[it] }, w, h, r)
            val a = FloatArray(w * h) { (cgp[it] - mg[it] * mp[it]) / (cgg[it] - mg[it] * mg[it] + 1e-4f) }
            val b = FloatArray(w * h) { mp[it] - a[it] * mg[it] }
            val a2 = box(a, w, h, r / 2)
            val b2 = box(b, w, h, r / 2)
            return Cielo(w, h, FloatArray(w * h) { (a2[it] * g[it] + b2[it]).coerceIn(0f, 1f) }, a2, b2)
        }

        /** Media en un cuadrado de lado 2r+1. */
        internal fun box(s: FloatArray, w: Int, h: Int, r: Int): FloatArray {
            val t = FloatArray(w * h)
            val o = FloatArray(w * h)
            for (y in 0 until h) {
                var sum = 0f; var n = 0
                for (x in -r until w) {
                    if (x + r < w) { sum += s[y * w + x + r]; n++ }
                    if (x - r - 1 >= 0) { sum -= s[y * w + x - r - 1]; n-- }
                    if (x >= 0) t[y * w + x] = sum / n
                }
            }
            for (x in 0 until w) {
                var sum = 0f; var n = 0
                for (y in -r until h) {
                    if (y + r < h) { sum += t[(y + r) * w + x]; n++ }
                    if (y - r - 1 >= 0) { sum -= t[(y - r - 1) * w + x]; n-- }
                    if (y >= 0) o[y * w + x] = sum / n
                }
            }
            return o
        }

        /** Fila donde acaba el cielo en cada columna. */
        internal fun border(px: IntArray, w: Int, h: Int): IntArray? {
            // Contornos (Sobel) por canal; vale el mayor, para no perder los que solo cambian de color.
            val grad = FloatArray(w * h)
            for (sh in intArrayOf(16, 8, 0)) {
                val c = box(FloatArray(w * h) { (px[it] shr sh and 255).toFloat() }, w, h, 1)
                for (y in 1 until h - 1) for (x in 0 until w) {
                    val l = max(0, x - 1); val r = min(w - 1, x + 1)
                    val u = (y - 1) * w; val m = y * w; val d = (y + 1) * w
                    val gx = c[u + r] + 2 * c[m + r] + c[d + r] - c[u + l] - 2 * c[m + l] - c[d + l]
                    val gy = c[d + l] + 2 * c[d + x] + c[d + r] - c[u + l] - 2 * c[u + x] - c[u + r]
                    grad[m + x] = max(grad[m + x], sqrt(gx * gx + gy * gy))
                }
            }
            // Sumas acumuladas por columna: R, G, B y sus productos, para comparar umbrales deprisa.
            val acc = Array(9) { DoubleArray(w * (h + 1)) }
            for (x in 0 until w) for (y in 0 until h) {
                val p = px[y * w + x]
                val r = (p shr 16 and 255).toDouble(); val g = (p shr 8 and 255).toDouble(); val b = (p and 255).toDouble()
                val v = doubleArrayOf(r, g, b, r * r, g * g, b * b, r * g, r * b, g * b)
                for (k in 0 until 9) acc[k][(y + 1) * w + x] = acc[k][y * w + x] + v[k]
            }
            var best = 0.0
            var out: IntArray? = null
            var bestT = 0f
            var t = 6f
            while (t < 420f) {
                val b = IntArray(w)
                var n = 0
                for (x in 0 until w) {
                    var y = 2
                    while (y < h && grad[y * w + x] <= t) y++
                    b[x] = y; n += y
                }
                val total = w * h
                if (n > total * 0.06 && n < total * 0.97) {
                    val s = DoubleArray(9); val a = DoubleArray(9)
                    for (k in 0 until 9) for (x in 0 until w) { s[k] += acc[k][b[x] * w + x]; a[k] += acc[k][h * w + x] }
                    val g = DoubleArray(9) { a[it] - s[it] }
                    val j = 1.0 / (2 * spread(s, n) + spread(g, total - n))
                    if (j > best) { best = j; out = b; bestT = t }
                }
                t *= 1.12f
            }
            val b = out ?: return null
            // Una montaña con bruma tiene el borde flojo a ratos y la columna se va hasta la siguiente línea.
            // Donde hay un salto sin contorno vertical que lo explique, se sigue el borde de la columna de al lado.
            fun loose(x: Int, y0: Int, y1: Int): Boolean {
                if (y1 - y0 <= h * 0.02f) return false
                var on = 0
                for (y in y0 until y1) if (max(grad[y * w + max(0, x - 1)], max(grad[y * w + x], grad[y * w + min(w - 1, x + 1)])) > bestT * 0.6f) on++
                return on < (y1 - y0) * 0.5f
            }
            fun follow(x: Int, from: Int) {
                if (b[x] <= b[from] || !loose(x, b[from], min(b[x], h))) return
                var at = -1; var top = bestT * 0.22f
                for (y in max(1, b[from] - 3)..min(h - 2, b[from] + 3)) if (grad[y * w + x] > top) { top = grad[y * w + x]; at = y }
                if (at >= 0) b[x] = at
            }
            for (x in 1 until w) follow(x, x - 1)
            for (x in w - 2 downTo 0) follow(x, x + 1)
            // Si aun así quedan cortes sin explicación donde va el reloj, mejor no recortar nada.
            var bad = 0
            for (x in (w * Medidas.IZQ).toInt()..(w * Medidas.DER).toInt()) {
                val lo = min(b[x], b[x - 1]); val hi = min(h, max(b[x], b[x - 1]))
                if (loose(x, lo, hi)) bad += hi - lo
            }
            if (bad > h * 0.05f) return null
            // Quitar picos sueltos (un pájaro, un cable) con la mediana de las columnas vecinas.
            val k = max(1, w / 160)
            val m = IntArray(w) { x -> IntArray(2 * k + 1) { b[(x - k + it).coerceIn(0, w - 1)] }.apply { sort() }[k] }
            // Un cielo de verdad tiene un borde bastante continuo; si salta sin parar es otra cosa (hojas, piedras…).
            val jump = (1 until w).sumOf { abs(m[it] - m[it - 1]) }.toDouble() / w / h
            return if (jump > 0.03) null else m
        }

        /** Dispersión de color de un grupo de píxeles (determinante y mayor valor propio aproximado). */
        private fun spread(s: DoubleArray, n: Int): Double {
            val mr = s[0] / n; val mg = s[1] / n; val mb = s[2] / n
            val rr = s[3] / n - mr * mr; val gg = s[4] / n - mg * mg; val bb = s[5] / n - mb * mb
            val rg = s[6] / n - mr * mg; val rb = s[7] / n - mr * mb; val gb = s[8] / n - mg * mb
            val det = rr * (gg * bb - gb * gb) - rg * (rg * bb - gb * rb) + rb * (rg * gb - gg * rb)
            return max(0.0, det) + rr + gg + bb + 1e-6
        }

        /** Dónde va el reloj: parte de arriba y altura (de 0 a 1 en la pantalla), qué trozo de la foto se ve y si se esconde. */
        data class Sitio(val top: Float, val height: Float, val crop: Float, val behind: Boolean)

        /**
         * Busca el encuadre de la foto y la altura del reloj para que solo su pie quede tras el horizonte.
         * Si taparía demasiado o partiría las cifras por la mitad, va entero por delante.
         * [view]: parte de la foto que cabe en la pantalla (1 = toda; las fotos 4:3 sobran por arriba o por abajo).
         */
        fun place(c: Cielo?, view: Float): Sitio {
            val free = 1f - view
            val normal = Sitio(Medidas.NORMAL, Medidas.ALTO, free * 0.4f, false)
            if (c == null) return normal
            var best: Sitio? = null
            var score = Float.MAX_VALUE
            for (ic in 0..(if (free > 0.02f) 5 else 0)) for (ih in 0..4) {
                val crop = if (free > 0.02f) free * ic / 5 else free * 0.4f
                val height = Medidas.ALTO * (1f - ih * 0.05f)
                var top = Medidas.MIN
                while (top + height <= Medidas.PIE) {
                    var up = 0f; var low = 0f
                    for (iy in 0 until 20) for (ix in 0 until 40) {
                        val y = top + height * (iy + 0.5f) / 20
                        val v = c.at(Medidas.IZQ + (Medidas.DER - Medidas.IZQ) * (ix + 0.5f) / 40, crop + y * view)
                        if (iy < 12) up += v / 480 else low += v / 320
                    }
                    // Buscado: arriba libre y tapada algo menos de la mitad del pie; mejor grande y centrado.
                    if (up < 0.04f && low < 0.62f) {
                        val d = abs(low - 0.36f) + ih * 0.05f + abs(top - Medidas.NORMAL) * 0.4f
                        if (d < score) { score = d; best = Sitio(top, height, crop, low > 0.02f) }
                    }
                    top += 0.008f
                }
            }
            return best?.takeIf { it.behind } ?: normal
        }

        /**
         * Lo mismo cuando lo de delante es una figura: puede tapar cualquier parte del reloj, pero cada cifra
         * tiene que seguir leyéndose. Null si no la toca, la tapa demasiado o el recorte no es claro.
         */
        fun placeFigure(c: Cielo, view: Float): Sitio? {
            val free = 1f - view
            var best: Sitio? = null
            var score = Float.MAX_VALUE
            for (ic in 0..(if (free > 0.02f) 5 else 0)) for (ih in 0..4) {
                val crop = if (free > 0.02f) free * ic / 5 else 0f
                val height = Medidas.ALTO * (1f - ih * 0.05f)
                var top = Medidas.MIN
                while (top + height <= Medidas.PIE) {
                    val digit = FloatArray(4)
                    var doubt = 0
                    for (iy in 0 until 20) for (ix in 0 until 40) {
                        val v = c.at(Medidas.IZQ + (Medidas.DER - Medidas.IZQ) * (ix + 0.5f) / 40, crop + (top + height * (iy + 0.5f) / 20) * view)
                        digit[ix / 10] += v / 200
                        if (v > 0.25f && v < 0.75f) doubt++
                    }
                    val all = digit.sum() / 4
                    // La figura tiene que seguir por debajo del reloj; si flota (el sol, una nube), no está delante.
                    var over = 0; var stands = 0
                    for (ix in 0 until 40) {
                        val x = Medidas.IZQ + (Medidas.DER - Medidas.IZQ) * (ix + 0.5f) / 40
                        if ((0 until 20).count { c.at(x, crop + (top + height * (it + 0.5f) / 20) * view) > 0.5f } < 2) continue
                        over++
                        if (c.at(x, crop + (top + height * 1.06f) * view) > 0.5f) stands++
                    }
                    if (all > 0.03f && digit.max() < 0.5f && doubt < 80 && over > 0 && stands >= over * 0.7f) {
                        val d = abs(all - 0.2f) + ih * 0.05f + abs(top - Medidas.NORMAL) * 0.4f
                        if (d < score) { score = d; best = Sitio(top, height, crop, true) }
                    }
                    top += 0.008f
                }
            }
            return best
        }
    }
}

/**
 * Lo calculado para una foto: qué fila de la foto queda arriba del todo ([cropY]), dónde va el reloj y el trozo
 * de paisaje que lo tapa (ARGB, [fw]×[fh], desde la fila [fy] de la pantalla).
 */
class Preparado(val cropY: Int, val top: Float, val height: Float, val shade: Float, val front: IntArray?, val fy: Int, val fw: Int, val fh: Int)

/**
 * Prepara una foto de [bw]×[bh] para una pantalla de [bw]×[vh] (vh ≤ bh). [small] es la misma foto reducida a
 * [w]×[h]; [read] da los píxeles de un rectángulo (x, y, ancho, alto) de la grande. Con [cut] el reloj se mete detrás
 * del paisaje o, si no puede, de la figura que encuentre [figure] (ver [Figura]); sin él, va siempre por delante.
 */
fun preparar(small: IntArray, w: Int, h: Int, bw: Int, bh: Int, vh: Int, cut: Boolean, figure: () -> FloatArray?, read: (Int, Int, Int, Int) -> IntArray): Preparado {
    var sky = if (cut) Cielo.find(small, w, h) else null
    val view = vh.toFloat() / bh
    var p = Cielo.place(sky, view)
    var whole = false
    if (cut && !p.behind) figure()?.let { m ->
        val c = Cielo.of(m, small, w, h, max(2, w / 160))
        Cielo.placeFigure(c, view)?.let { p = it; sky = c; whole = true }
    }
    val front = sky
    val cropY = (p.crop * bh).toInt().coerceIn(0, bh - vh)
    // Claridad de la foto detrás del reloj: si es muy clara, se oscurece un poco.
    var sum = 0.0; var n = 0
    val from = ((p.crop + p.top * view) * h).toInt(); val to = ((p.crop + (p.top + p.height) * view) * h).toInt().coerceAtMost(h)
    for (y in from until to) for (x in (Medidas.IZQ * w).toInt() until (Medidas.DER * w).toInt()) {
        val c = small[y * w + x]
        sum += ((c shr 16 and 255) * 0.299 + (c shr 8 and 255) * 0.587 + (c and 255) * 0.114) / 255; n++
    }
    val shade = ((sum / max(1, n) - 0.58) * 0.7).coerceIn(0.0, 0.24).toFloat()
    if (!p.behind || front == null) return Preparado(cropY, p.top, p.height, shade, null, 0, 0, 0)
    val x0 = (Medidas.IZQ * bw).toInt()
    val fw = (Medidas.DER * bw).toInt() - x0
    val y0 = ((p.top + if (whole) -0.02f else p.height * 0.45f) * vh).toInt()
    val fh = ((p.top + p.height + 0.02f) * vh).toInt() - y0
    val px = read(x0, cropY + y0, fw, fh)
    front.cut(px, x0, cropY + y0, fw, fh, bw, bh)
    return Preparado(cropY, p.top, p.height, shade, px, y0, fw, fh)
}

/** Desenfoque fuerte de una imagen pequeña (tres medias seguidas). */
fun desenfocar(px: IntArray, w: Int, h: Int, r: Int): IntArray {
    val ch = intArrayOf(16, 8, 0).map { sh ->
        var c = FloatArray(w * h) { (px[it] shr sh and 255).toFloat() }
        repeat(3) { c = Cielo.box(c, w, h, r) }
        c
    }
    return IntArray(w * h) { (255 shl 24) or (ch[0][it].toInt() shl 16) or (ch[1][it].toInt() shl 8) or ch[2][it].toInt() }
}
