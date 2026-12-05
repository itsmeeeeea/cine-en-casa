package es.paco.cine.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

/** Iconos sencillos dibujados con líneas (sol, nube, campana, rueda). */
@Composable
fun WeatherIcon(code: Int) {
    val sunny = code in 0..2
    Canvas(Modifier.size(20.dp)) {
        val w = size.width
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round)
        if (sunny) {
            val c = Offset(w / 2, w / 2)
            drawCircle(Color(0xFFFFC94D), radius = w * 0.2f, center = c, style = stroke)
            for (i in 0 until 8) {
                val a = Math.toRadians(i * 45.0)
                val p1 = Offset(c.x + (w * 0.32f * cos(a)).toFloat(), c.y + (w * 0.32f * sin(a)).toFloat())
                val p2 = Offset(c.x + (w * 0.46f * cos(a)).toFloat(), c.y + (w * 0.46f * sin(a)).toFloat())
                drawLine(Color(0xFFFFC94D), p1, p2, strokeWidth = w * 0.09f, cap = StrokeCap.Round)
            }
        } else {
            val col = Color(0xFFCFD8DC)
            drawCircle(col, radius = w * 0.2f, center = Offset(w * 0.38f, w * 0.48f), style = stroke)
            drawCircle(col, radius = w * 0.16f, center = Offset(w * 0.64f, w * 0.52f), style = stroke)
            drawLine(col, Offset(w * 0.2f, w * 0.68f), Offset(w * 0.82f, w * 0.68f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
            if (code >= 51) {
                for (x in listOf(0.35f, 0.55f, 0.75f)) drawLine(Color(0xFF4FC3F7), Offset(w * x, w * 0.8f), Offset(w * (x - 0.07f), w * 0.95f), strokeWidth = w * 0.08f, cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
fun BellIcon() {
    Canvas(Modifier.size(20.dp)) {
        val w = size.width
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round)
        val path = Path().apply {
            moveTo(w * 0.2f, w * 0.72f)
            lineTo(w * 0.8f, w * 0.72f)
            lineTo(w * 0.72f, w * 0.6f)
            lineTo(w * 0.72f, w * 0.4f)
            cubicTo(w * 0.72f, w * 0.15f, w * 0.28f, w * 0.15f, w * 0.28f, w * 0.4f)
            lineTo(w * 0.28f, w * 0.6f)
            close()
        }
        drawPath(path, Color.White, style = stroke)
        drawLine(Color.White, Offset(w * 0.42f, w * 0.86f), Offset(w * 0.58f, w * 0.86f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
    }
}

@Composable
fun GearIcon() {
    Canvas(Modifier.size(20.dp)) {
        val w = size.width
        val c = Offset(w / 2, w / 2)
        drawCircle(Color.White, radius = w * 0.28f, center = c, style = Stroke(w * 0.09f))
        drawCircle(Color.White, radius = w * 0.1f, center = c, style = Stroke(w * 0.08f))
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            val p1 = Offset(c.x + (w * 0.33f * cos(a)).toFloat(), c.y + (w * 0.33f * sin(a)).toFloat())
            val p2 = Offset(c.x + (w * 0.46f * cos(a)).toFloat(), c.y + (w * 0.46f * sin(a)).toFloat())
            drawLine(Color.White, p1, p2, strokeWidth = w * 0.12f, cap = StrokeCap.Round)
        }
    }
}

@Suppress("unused")
private val unusedSize = Size.Zero
