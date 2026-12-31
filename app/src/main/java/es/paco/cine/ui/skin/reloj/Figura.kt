package es.paco.cine.ui.skin.reloj

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer

/**
 * Busca la figura principal de una foto (un personaje, una persona, un objeto) con U²-Netp, un modelo pequeño
 * que va dentro de la app (assets/u2netp.onnx, licencia Apache 2.0). Funciona sin internet.
 */
object Figura {
    private const val N = 320

    /** [px]: foto reducida a [w]×[h]. Devuelve, del mismo tamaño, 1 = figura y 0 = fondo. */
    fun find(model: ByteArray, px: IntArray, w: Int, h: Int): FloatArray {
        // A 320×320, que es lo que espera el modelo.
        val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
        val dev = floatArrayOf(0.229f, 0.224f, 0.225f)
        val input = FloatArray(3 * N * N)
        for (c in 0 until 3) {
            val ch = FloatArray(w * h) { (px[it] shr (16 - 8 * c) and 255) / 255f }
            val s = scale(ch, w, h, N, N)
            for (i in 0 until N * N) input[c * N * N + i] = (s[i] - mean[c]) / dev[c]
        }
        val env = OrtEnvironment.getEnvironment()
        // Se abre y se cierra cada vez: el Fire Stick tiene poca memoria y esto solo hace falta al cambiar de foto.
        val out = FloatArray(N * N)
        OrtSession.SessionOptions().use { o ->
            o.setIntraOpNumThreads(2)
            env.createSession(model, o).use { s ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, N.toLong(), N.toLong())).use { t ->
                    s.run(mapOf(s.inputNames.first() to t), setOf(s.outputNames.first())).use { r -> (r[0] as OnnxTensor).floatBuffer.get(out) }
                }
            }
        }
        return scale(out, N, N, w, h)
    }

    private fun scale(s: FloatArray, w: Int, h: Int, tw: Int, th: Int): FloatArray {
        val o = FloatArray(tw * th)
        for (y in 0 until th) {
            val fy = ((y + 0.5f) * h / th - 0.5f).coerceIn(0f, h - 1.001f); val iy = fy.toInt(); val ty = fy - iy
            for (x in 0 until tw) {
                val fx = ((x + 0.5f) * w / tw - 0.5f).coerceIn(0f, w - 1.001f); val ix = fx.toInt(); val tx = fx - ix
                val i = iy * w + ix
                o[y * tw + x] = (s[i] * (1 - tx) + s[i + 1] * tx) * (1 - ty) + (s[i + w] * (1 - tx) + s[i + w + 1] * tx) * ty
            }
        }
        return o
    }
}
