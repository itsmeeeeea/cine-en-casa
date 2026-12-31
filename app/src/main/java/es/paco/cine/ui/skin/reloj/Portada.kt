package es.paco.cine.ui.skin.reloj

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Medidas del reloj, sobre una pantalla de 1280×720. */
object Medidas {
    const val CIFRAS = 236f
    const val IZQ = 345f / 1280
    const val DER = 935f / 1280
    const val ALTO = CIFRAS / 720
    const val MIN = 88f / 720
    const val NORMAL = 142f / 720
    /** Lo más abajo que puede llegar el pie de las cifras. */
    const val PIE = 452f / 720
}

/** Foto de fondo ya preparada (16:9) y lo que hace falta para meter el reloj dentro de ella. */
class Fondo(
    val photo: ImageBitmap,
    /** La misma, muy pequeña: al ampliarla queda desenfocada. Fondo del resto de pantallas. */
    val blur: ImageBitmap,
    /** El paisaje recortado que tapa el pie del reloj, y a qué altura empieza (de 0 a 1). */
    val front: ImageBitmap?,
    val frontTop: Float,
    val frontHeight: Float,
    /** Dónde empiezan las cifras (de 0 a 1). */
    val clockTop: Float,
    /** Altura de las cifras (de 0 a 1). */
    val clockHeight: Float,
    /** Cuánto oscurecer el cielo para que el reloj blanco se lea. */
    val shade: Float,
)

/** Un icono de la fila de abajo. [colors] vacío = cristal. */
class Ficha(val key: String, val label: String, val icon: ImageVector, val colors: List<Color>, val onClick: () -> Unit, val ink: Color = Color.White)

/** Botón redondo de arriba. Sin [onClick] no se puede elegir. */
class Boton(val key: String, val icon: ImageVector, val badge: Int = 0, val onClick: (() -> Unit)? = null)

class Continuar(val title: String, val subtitle: String, val progress: Float, val image: @Composable () -> Unit, val onClick: () -> Unit)

private val Cristal = Color(0x66101418)
private val Filo = Color(0x2EFFFFFF)

/** Caja que se elige con el mando: crece un poco y se rodea del color de acento. */
@Composable
fun Foco(
    onClick: () -> Unit,
    accent: Color,
    shape: Shape,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
    content: @Composable BoxScope.(Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.09f else 1f, label = "foco")
    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocused() }
            .clip(shape)
            .then(if (focused) Modifier.border(2.5.dp, accent, shape) else Modifier)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick),
    ) { content(focused) }
}

/** La foto con el reloj metido dentro: foto, cifras y, por delante, el trozo de paisaje que las tapa. */
@Composable
fun FotoConReloj(fondo: Fondo?, time: String, font: FontFamily) {
    val measurer = rememberTextMeasurer()
    Crossfade(fondo, animationSpec = tween(1200), label = "foto") { f ->
        Canvas(Modifier.fillMaxSize()) {
            val full = IntSize(size.width.toInt(), size.height.toInt())
            if (f != null) drawImage(f.photo, dstSize = full, filterQuality = FilterQuality.Medium)
            // Arriba, para los botones y el reloj; abajo, para la fila de iconos.
            val shade = f?.shade ?: 0f
            val veil = Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.22f + shade), 0.5f to Color.Black.copy(alpha = shade), 0.75f to Color.Transparent)
            drawRect(veil)
            val k = size.height / 720f
            val top = (f?.clockTop ?: Medidas.NORMAL) * size.height
            val digits = (f?.clockHeight ?: Medidas.ALTO) * size.height
            // Antonio: las cifras miden 0,859 del cuerpo de letra (de la línea base hacia arriba).
            val style = TextStyle(
                color = Color.White.copy(alpha = 0.96f), fontFamily = font, fontSize = (digits / CAP / density).sp, letterSpacing = (9f * k / density).sp,
                shadow = Shadow(Color.Black.copy(alpha = 0.18f), Offset(0f, 2f * k), 22f * k),
            )
            val t = measurer.measure(time, style, softWrap = false, maxLines = 1)
            drawText(t, topLeft = Offset((size.width - t.size.width + 9f * k) / 2, top + digits - t.firstBaseline))
            if (f?.front != null) {
                val y = (f.frontTop * size.height).toInt()
                val x = (Medidas.IZQ * size.width).toInt()
                val dst = IntSize((Medidas.DER * size.width).toInt() - x, ((f.frontTop + f.frontHeight) * size.height).toInt() - y)
                // El mismo velo que lleva la foto, solo sobre el recorte, para que no se note la unión.
                drawContext.canvas.saveLayer(Rect(0f, 0f, size.width, size.height), Paint())
                drawImage(f.front, dstOffset = IntOffset(x, y), dstSize = dst, filterQuality = FilterQuality.Medium)
                drawRect(veil, blendMode = BlendMode.SrcAtop)
                drawContext.canvas.restore()
            }
            drawRect(Brush.verticalGradient(0.58f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.62f)))
        }
    }
}

private const val CAP = 0.859f

/** Portada: reloj gigante, fecha y tiempo, botones redondos, «Seguir viendo» y la fila de iconos. */
@Composable
fun Portada(
    date: String,
    weather: String?,
    weatherIcon: ImageVector?,
    clockTop: Float,
    buttons: List<Boton>,
    cont: Continuar?,
    tiles: List<Ficha>,
    accent: Color,
    logo: @Composable () -> Unit,
    focusOf: @Composable (String) -> Modifier,
    onFocused: (String) -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.padding(start = 48.dp, top = 34.dp).height(44.dp).clip(RoundedCornerShape(50)).background(Cristal).padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { logo() }

        Row(Modifier.align(Alignment.TopEnd).padding(end = 48.dp, top = 30.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            buttons.forEach { b ->
                val face: @Composable BoxScope.(Boolean) -> Unit = { f ->
                    Box(Modifier.fillMaxSize().background(if (f) Color(0x59FFFFFF) else Cristal, CircleShape), contentAlignment = Alignment.Center) {
                        Icono(b.icon, 24.dp, tint = Color.White.copy(alpha = if (b.onClick == null) 0.55f else 1f))
                    }
                    if (b.badge > 0) Box(Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 9.dp).size(16.dp).background(accent, CircleShape), contentAlignment = Alignment.Center) {
                        Text("${b.badge}", color = Color.Black, fontSize = 10.sp, lineHeight = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (b.onClick != null) Foco(b.onClick, accent, CircleShape, focusOf(b.key).size(52.dp), { onFocused(b.key) }, face)
                else Box(Modifier.size(52.dp)) { face(false) }
            }
        }

        // Fecha y tiempo, justo encima de las cifras.
        Row(
            Modifier.align(Alignment.TopCenter).offset(y = (clockTop * 720 - 46).dp).height(32.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            val style = LocalTextStyle.current.merge(TextStyle(color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium, shadow = Shadow(Color.Black.copy(alpha = 0.35f), Offset(0f, 1f), 10f)))
            Text(date, style = style, maxLines = 1)
            if (weather != null) {
                if (weatherIcon != null) Icono(weatherIcon, 22.dp, Modifier.padding(start = 6.dp))
                Text(weather, style = style, maxLines = 1)
            }
        }

        if (cont != null) Column(Modifier.align(Alignment.BottomStart).padding(start = 64.dp, bottom = 150.dp)) {
            Text("Seguir viendo", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 2.dp, bottom = 9.dp))
            val shape = RoundedCornerShape(18.dp)
            Foco(cont.onClick, accent, shape, focusOf("seguir").width(350.dp).height(92.dp), { onFocused("seguir") }) { f ->
                Row(Modifier.fillMaxSize().background(if (f) Color(0x8C20262C) else Cristal).then(if (f) Modifier else Modifier.border(1.dp, Filo, shape)), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(150.dp).fillMaxHeight()) { cont.image() }
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Text(cont.title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(cont.subtitle, color = Color(0xFFDADDE2), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                        if (cont.progress > 0f) Box(Modifier.padding(top = 9.dp).fillMaxWidth().height(3.dp).background(Color(0x4DFFFFFF), CircleShape)) {
                            Box(Modifier.fillMaxWidth(cont.progress.coerceIn(0f, 1f)).height(3.dp).background(accent, CircleShape))
                        }
                    }
                }
            }
        }

        val shape = RoundedCornerShape(26.dp)
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 26.dp).background(Cristal, shape).border(1.dp, Filo, shape).padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            tiles.forEach { t -> FichaIcono(t, 108.dp, 80.dp, accent, focusOf(t.key)) { onFocused(t.key) } }
        }
    }
}

@Composable
private fun FichaIcono(t: Ficha, w: Dp, h: Dp, accent: Color, modifier: Modifier, onFocused: () -> Unit) {
    Foco(t.onClick, accent, RoundedCornerShape(18.dp), modifier.width(w).height(h), onFocused) { f ->
        Column(
            Modifier.fillMaxSize().background(
                if (t.colors.isEmpty()) Brush.verticalGradient(listOf(Color(if (f) 0x66FFFFFF else 0x2EFFFFFF), Color(if (f) 0x4DFFFFFF else 0x1FFFFFFF)))
                else Brush.linearGradient(t.colors),
            ),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Icono(t.icon, 30.dp, tint = t.ink)
            Text(t.label, color = t.ink, fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.padding(top = 5.dp))
        }
    }
}

/** Los apartados de KITTV en la fila de abajo. */
fun fichas(open: (String) -> () -> Unit): List<Ficha> {
    fun c(a: Long, b: Long) = listOf(Color(a), Color(b))
    // Siete colores bien separados en tono y claridad. Al cambiar uno, compararlo con todos los demás.
    return listOf(
        Ficha("series", "Series", Iconos.series, c(0xFF2C66F2, 0xFF1546CC), open("series")),
        Ficha("peliculas", "Películas", Iconos.movies, c(0xFFEB2B3A, 0xFFC01220), open("peliculas")),
        Ficha("directo", "Directo", Iconos.tv, c(0xFF27B257, 0xFF14893C), open("directo")),
        Ficha("radio", "Radio", Iconos.radio, c(0xFFC23CE0, 0xFF981BBD), open("radio")),
        Ficha("camaras", "Cámaras", Iconos.cameras, c(0xFF2AD0E4, 0xFF0FB2CB), open("camaras"), TINTA),
        Ficha("album", "Álbum", Iconos.album, c(0xFFFFC737, 0xFFFFA914), open("album"), TINTA),
        Ficha("torrents", "Torrents", Iconos.torrents, c(0xFFF6F8FA, 0xFFD9DFE6), open("torrents"), TINTA),
        Ficha("buscar", "Buscar", Iconos.search, emptyList(), open("buscar")),
    )
}

/** Letra e icono sobre los colores claros. */
private val TINTA = Color(0xFF14181F)
