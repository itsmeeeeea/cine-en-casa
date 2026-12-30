package es.paco.cine.ui

import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.repeatOnLifecycle
import coil.compose.AsyncImage

val Accent = Color(0xFFE50914)
/** Tarjetas sin imagen: gris oscuro algo translúcido, para que se note el fondo. */
val Surface1 = Color(0xD91E1E22)
/** Pastillas translúcidas (estilo de la referencia de Paco). */
val PillBg = Color(0x8C141418)
val PillBorder = Color(0x26FFFFFF)
val ChipBg = Color(0x40FFFFFF)
val TextDim = Color(0xFFC4C4CC)

/** Aspecto elegido en Ajustes: color de acento y fondo. */
object Look {
    val accents = linkedMapOf(
        "amarillo" to "Amarillo",
        "rojo" to "Rojo",
        "blanco" to "Blanco",
        "azul" to "Azul",
        "rosa" to "Rosa",
    )
    /** Colores de acento según la skin elegida (para pintar las muestras en Ajustes). */
    val accentList: List<Triple<String, String, Color>>
        get() = accents.map { (k, name) -> Triple(k, name, es.paco.cine.ui.skin.Skins.accent(k)) }
    val backgrounds = linkedMapOf(
        "telon" to ("Telón" to es.paco.cine.R.drawable.fondo_telon),
        "ondas" to ("Ondas" to es.paco.cine.R.drawable.fondo_ondas),
        "navidad" to ("Navidad" to es.paco.cine.R.drawable.fondo_navidad),
        "galaxia" to ("Galaxia" to es.paco.cine.R.drawable.fondo_galaxia),
        "kittv" to ("Kittv" to es.paco.cine.R.drawable.fondo_rosa),
    )
    var accentKey by mutableStateOf("amarillo")
    var backgroundKey by mutableStateOf("telon")
    val accent: Color get() = es.paco.cine.ui.skin.Skins.accent(accentKey)
    val backgroundRes: Int get() = (backgrounds[backgroundKey] ?: backgrounds.values.first()).second
}

/** Color de acento (foco, progreso). Antes era celeste fijo; ahora se elige en Ajustes. */
val Celeste: Color get() = Look.accent

/** Fondo elegido, con un velo oscuro para que el texto se lea siempre. */
@Composable
fun AppBackground(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().background(Color.Black)) {
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(Look.backgroundRes), null,
            contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
        )
        Box(Modifier.fillMaxSize().background(Color(0x33000000)))
    }
}

/**
 * Todas las pantallas se diseñan para 1280 de ancho (como la maqueta) y se escalan
 * al tamaño real de la tele, para que nada salga gigante en el Fire Stick.
 */
@Composable
fun CineTheme(content: @Composable () -> Unit) {
    val metrics = androidx.compose.ui.platform.LocalContext.current.resources.displayMetrics
    val density = androidx.compose.ui.unit.Density(metrics.widthPixels / 1280f, 1f)
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides density) {
        CineMaterial(content)
    }
}

@Composable
private fun CineMaterial(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            background = Color.Black,
            surface = Surface1,
            onSurface = Color.White,
            onBackground = Color.White,
        ),
        content = content,
    )
}

/** Box that grows and gets a white border when it has the remote's focus. */
@Composable
fun FocusBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(8.dp),
    focusedScale: Float = 1.08f,
    onFocused: () -> Unit = {},
    focusBorder: Boolean = true,
    content: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) focusedScale else 1f, label = "scale")
    Box(
        modifier = modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocused()
            }
            .clip(shape)
            .then(if (focused && focusBorder) Modifier.border(2.dp, Celeste, shape) else Modifier)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
    ) { content(focused) }
}

@Composable
fun TvButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    FocusBox(onClick = onClick, modifier = modifier, shape = RoundedCornerShape(50), focusedScale = 1.06f) { focused ->
        Text(
            text = text,
            color = if (focused) Color.Black else Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            modifier = Modifier
                .background(
                    when {
                        focused -> Color.White
                        primary -> Accent
                        else -> Color(0x33FFFFFF)
                    },
                )
                .padding(horizontal = 22.dp, vertical = 10.dp),
        )
    }
}

/** Carátula; si no hay, o mientras no carga o falla, el nombre en grande en su hueco. */
@Composable
fun PosterImage(poster: String?, title: String) {
    var loaded by remember(poster) { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        if (!loaded) PosterTitle(title)
        if (poster != null) AsyncImage(
            model = poster, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
            onSuccess = { loaded = true }, onError = { loaded = false },
        )
    }
}

/** Géneros debajo de una carátula; nada si no se conocen. */
@Composable
fun GenreLine(genres: List<String>, width: Dp) {
    if (genres.isNotEmpty()) Text(
        genres.take(2).joinToString(" · "), color = TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.width(width).padding(top = 6.dp),
    )
}

/** El nombre con la letra más grande que quepa en el hueco sin partir palabras. */
@Composable
fun PosterTitle(title: String) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 22.dp), contentAlignment = Alignment.Center) {
        val w = constraints.maxWidth
        val h = constraints.maxHeight
        val style = remember(title, w, h) {
            fun of(size: Int) = TextStyle(color = Color.White, fontSize = size.sp, lineHeight = (size * 1.15f).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            val word = title.split(' ').maxByOrNull { it.length }.orEmpty()
            of((30 downTo 13).firstOrNull { size ->
                measurer.measure(word, of(size), softWrap = false).size.width <= w &&
                    measurer.measure(title, of(size), constraints = Constraints(maxWidth = w)).size.height <= h
            } ?: 13)
        }
        Text(title, style = style, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun PosterCard(
    title: String,
    poster: String?,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    modifier: Modifier = Modifier,
    progress: Float? = null,
    watched: Boolean = false,
    badge: String? = null,
    width: Dp = 130.dp,
) {
    FocusBox(onClick = onClick, onFocused = onFocused, modifier = modifier.width(width).height(width * 1.5f)) {
        Box(Modifier.fillMaxSize().background(Surface1)) {
            PosterImage(poster, title)
            if (watched) Tag("✓ Vista", Modifier.align(Alignment.TopEnd).padding(4.dp))
            if (badge != null) Tag(badge, Modifier.align(Alignment.TopStart).padding(4.dp), Accent)
            if (progress != null && progress > 0f) ProgressLine(progress, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
fun WideCard(
    title: String,
    subtitle: String,
    image: String?,
    onClick: () -> Unit,
    onFocused: () -> Unit,
    progress: Float?,
    modifier: Modifier = Modifier,
    width: Dp = 260.dp,
) {
    Column(modifier.width(width)) {
        FocusBox(onClick = onClick, onFocused = onFocused, modifier = Modifier.width(width).height(width * 9 / 16)) {
            Box(Modifier.fillMaxSize().background(Surface1)) {
                if (image != null) AsyncImage(model = image, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                Box(
                    Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))),
                )
                Column(Modifier.align(Alignment.BottomStart).padding(10.dp)) {
                    Text(title, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle.isNotBlank()) Text(subtitle, color = TextDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (progress != null && progress > 0f) ProgressLine(progress, Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

@Composable
fun ProgressLine(fraction: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(4.dp).background(Color(0x66FFFFFF))) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).background(Celeste))
    }
}

@Composable
fun Tag(text: String, modifier: Modifier = Modifier, color: Color = Color(0xCC000000)) {
    Text(
        text, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
        modifier = modifier.clip(RoundedCornerShape(4.dp)).background(color).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
fun Backdrop(url: String?, modifier: Modifier = Modifier) {
    Box(modifier) {
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(listOf(Color(0xF2000000), Color(0x99000000), Color(0x22000000)))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.5f to Color.Transparent, 1f to Color.Black)))
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = modifier.padding(start = 48.dp, bottom = 8.dp, top = 4.dp))
}

fun formatTime(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

fun formatRuntime(min: Int?): String = when {
    min == null -> ""
    min >= 60 -> "${min / 60} h ${min % 60} min"
    else -> "$min min"
}

@Composable
fun Gap(size: Dp) = androidx.compose.foundation.layout.Spacer(Modifier.size(size))

/** Recuadro que avisa de un evento del calendario media hora antes. No quita el foco ni para el vídeo. */
@Composable
fun CalendarToast(mode: () -> String, playing: Boolean) {
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var event by remember { mutableStateOf<es.paco.cine.data.CalEvent?>(null) }
    LaunchedEffect(owner, playing) {
        // Solo avisa la pantalla que se está viendo: los menús callan mientras el reproductor está delante.
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            try {
                while (true) {
                    val m = mode()
                    if (m == "siempre" || m == "sin_video" && !playing) event = es.paco.cine.data.CalendarAlerts.next()
                    if (event != null) { kotlinx.coroutines.delay(15_000); event = null } else kotlinx.coroutines.delay(10_000)
                }
            } finally { event = null }
        }
    }
    val e = event ?: return
    val min = remember(e) { java.time.Duration.between(java.time.LocalDateTime.now(), e.start).toMinutes().toInt() + 1 }
    Box(Modifier.fillMaxSize().padding(28.dp)) {
        Column(
            Modifier.align(Alignment.TopEnd).widthIn(max = 420.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xE6222228)).padding(horizontal = 18.dp, vertical = 12.dp),
        ) {
            Text("En $min min · " + e.start.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")), color = Celeste, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(e.title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            if (e.location.isNotBlank()) Text(e.location, color = TextDim, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

/** Mosca: el logo de KITTV en una esquina del vídeo, como el de las cadenas de televisión. */
@Composable
fun ChannelBug(position: String) {
    if (position != "arriba_izq" && position != "abajo_der") return
    Box(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 28.dp)) {
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(es.paco.cine.R.drawable.kittv_logo), "KITTV",
            Modifier.align(if (position == "arriba_izq") Alignment.TopStart else Alignment.BottomEnd)
                .height(30.dp).graphicsLayer { alpha = 0.65f },
        )
    }
}
