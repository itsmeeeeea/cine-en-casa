package es.paco.cine.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Piezas de la pantalla de Ajustes: apartados a la izquierda, filas «nombre · valor» a la
 * derecha y, al pulsar una fila, sus opciones en un panel lateral.
 * No usa nada de Android, para poder sacar capturas con Compose Desktop.
 */

/** Una de las opciones de un ajuste. [color] solo se usa en la cuadrícula de colores. */
class Opcion(
    val label: String, val selected: Boolean, val color: Color? = null, val muestra: (@Composable () -> Unit)? = null,
    val detail: String = "",
    /** Al elegirla el panel sigue abierto (cambia lo que enseña). */
    val sigue: Boolean = false,
    val onPick: () -> Unit,
)

/** Una fila. Con [options] abre el panel, con [onClick] hace algo y sin ninguna de las dos solo informa. */
class Ajuste(
    val title: String,
    val value: String = "",
    val detail: String = "",
    val muestra: (@Composable () -> Unit)? = null,
    val options: List<Opcion> = emptyList(),
    /** Se pueden marcar varias: el panel sigue abierto. */
    val multi: Boolean = false,
    /** Lo que la distingue, si puede haber dos con el mismo nombre. */
    val key: String = title,
    /** Raya de progreso debajo, de 0 a 1. */
    val progreso: Float? = null,
    /** El detalle cuenta un problema. */
    val alerta: Boolean = false,
    /** Título del panel; vacío, el de la fila. */
    val panel: String = "",
    val onClick: (() -> Unit)? = null,
) {
    val activo: Boolean get() = onClick != null || options.isNotEmpty()
}

class Apartado(
    val key: String,
    val title: String,
    val rows: List<Ajuste>,
    /** Fijo encima de las filas. */
    val top: (@Composable () -> Unit)? = null,
    /** Después de la última fila. */
    val bottom: (@Composable () -> Unit)? = null,
)

/** Fila con una sola opción elegida; el valor es el nombre de la elegida. */
fun elegir(title: String, options: List<Opcion>, detail: String = ""): Ajuste {
    val on = options.firstOrNull { it.selected }
    return Ajuste(title, on?.label.orEmpty(), detail, on?.muestra, options)
}

/** Dónde está el mando. Lo guarda el ViewModel para volver al mismo sitio desde otra pantalla. */
class EstadoAjustes {
    /** El mando está en el panel, no en las pestañas de encima. */
    var foco by mutableStateOf(false)
    enum class Zona { Menu, Filas, Opciones }
    var zona by mutableStateOf(Zona.Menu)
    var apartado by mutableStateOf("")
    var fila by mutableStateOf("")
    var opcion by mutableIntStateOf(0)

    /** Atrás: cierra el panel, vuelve al menú o, si ya está en él, devuelve false para salir. */
    fun atras(): Boolean = when (zona) {
        Zona.Opciones -> { zona = Zona.Filas; true }
        Zona.Filas -> { zona = Zona.Menu; true }
        Zona.Menu -> { apartado = ""; false }
    }
}

private val Tenue = Color(0xFFB4B4BC)
private val Resalte = Color(0x24FFFFFF)
private const val COLS = 6

@Composable
fun AjustesPanel(
    estado: EstadoAjustes, apartados: List<Apartado>, acento: Color, pie: String,
    /** Vacío cuando va dentro de otra pantalla, con las pestañas encima. */
    titulo: String = "Ajustes",
    /** Con pestañas encima: ▲ desde la primera fila sale a ellas. */
    salida: Boolean = false,
    ancho: Int = 536,
) {
    val root = remember { FocusRequester() }
    val fuera = LocalFocusManager.current
    var pressed by remember { mutableStateOf(false) }
    val sec = apartados.firstOrNull { it.key == estado.apartado } ?: apartados.first()
    val filas = sec.rows.filter { it.activo }
    val exacta = filas.firstOrNull { it.key == estado.fila }
    val fila = exacta ?: filas.firstOrNull()
    // La fila puede quedarse sin opciones, o el apartado sin filas, mientras se mira.
    val zona = when {
        fila == null -> EstadoAjustes.Zona.Menu
        // Si la fila abierta desaparece, el panel se cierra: no debe pasar a otra.
        estado.zona == EstadoAjustes.Zona.Opciones && (exacta == null || fila.options.isEmpty()) -> EstadoAjustes.Zona.Filas
        else -> estado.zona
    }
    LaunchedEffect(zona) { if (estado.zona != zona) estado.zona = zona }
    val opcion = estado.opcion.coerceIn(0, maxOf(0, (fila?.options?.size ?: 1) - 1))
    val rejilla = fila?.options?.firstOrNull()?.color != null

    fun mover(dx: Int, dy: Int) {
        when (zona) {
            EstadoAjustes.Zona.Menu -> {
                if (dy != 0) {
                    val i = (apartados.indexOf(sec) + dy).coerceIn(apartados.indices)
                    estado.apartado = apartados[i].key
                    estado.fila = ""
                } else if (dx > 0 && fila != null) { estado.fila = fila.key; estado.zona = EstadoAjustes.Zona.Filas }
            }
            EstadoAjustes.Zona.Filas -> {
                if (dy != 0) estado.fila = filas[(filas.indexOf(fila) + dy).coerceIn(filas.indices)].key
                else if (dx < 0) estado.zona = EstadoAjustes.Zona.Menu
            }
            EstadoAjustes.Zona.Opciones -> {
                val n = fila!!.options.size
                if (rejilla) {
                    val x = opcion % COLS + dx
                    val to = opcion + dx + dy * COLS
                    if (x < 0) estado.zona = EstadoAjustes.Zona.Filas
                    else if (x < COLS && to in 0 until n) estado.opcion = to
                } else if (dy != 0) estado.opcion = (opcion + dy).coerceIn(0, n - 1)
                else if (dx < 0) estado.zona = EstadoAjustes.Zona.Filas
            }
        }
    }
    fun pulsar() {
        when (zona) {
            EstadoAjustes.Zona.Menu -> mover(1, 0)
            EstadoAjustes.Zona.Filas -> {
                estado.fila = fila!!.key
                if (fila.options.isEmpty()) fila.onClick?.invoke()
                else {
                    estado.opcion = maxOf(0, fila.options.indexOfFirst { it.selected })
                    estado.zona = EstadoAjustes.Zona.Opciones
                }
            }
            EstadoAjustes.Zona.Opciones -> {
                val o = fila!!.options[opcion]
                o.onPick()
                if (!fila.multi && !o.sigue) estado.zona = EstadoAjustes.Zona.Filas
            }
        }
    }

    Box(
        Modifier.fillMaxSize().background(if (titulo.isBlank()) Color.Transparent else Color(0x80000000)).focusRequester(root)
            .onFocusChanged { estado.foco = it.isFocused }
            .onKeyEvent { e ->
                val down = e.type == KeyEventType.KeyDown
                when (e.key) {
                    Key.DirectionUp -> {
                        val sale = salida && (zona == EstadoAjustes.Zona.Menu && sec === apartados.first() || zona == EstadoAjustes.Zona.Filas && fila === filas.first())
                        if (down) { if (sale) fuera.moveFocus(FocusDirection.Up) else mover(0, -1) }
                        true
                    }
                    Key.DirectionDown -> { if (down) mover(0, 1); true }
                    Key.DirectionLeft -> { if (down) mover(-1, 0); true }
                    Key.DirectionRight -> { if (down) mover(1, 0); true }
                    // Al soltar, y solo si se pulsó aquí: el mismo OK no debe valer para la pantalla siguiente.
                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                        if (down) pressed = true else if (pressed) { pressed = false; pulsar() }
                        true
                    }
                    else -> false
                }
            }
            .focusable(),
    ) {
        Row(Modifier.fillMaxSize().padding(top = if (titulo.isBlank()) 22.dp else 40.dp)) {
            Column(Modifier.width(290.dp).fillMaxHeight().padding(start = 48.dp, bottom = 28.dp)) {
                if (titulo.isNotBlank()) Text(titulo, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 16.dp, bottom = 20.dp))
                apartados.forEach { a ->
                    val on = a === sec
                    Row(
                        Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(8.dp))
                            .background(if (on && estado.foco && zona == EstadoAjustes.Zona.Menu) Resalte else Color.Transparent),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(3.dp).height(20.dp).background(if (on) acento else Color.Transparent))
                        Text(a.title, color = if (on) Color.White else Tenue, fontSize = 18.sp, maxLines = 1, modifier = Modifier.padding(start = 13.dp))
                    }
                }
                Box(Modifier.weight(1f))
                Text(pie, color = Color(0xFF8A8A92), fontSize = 13.sp, modifier = Modifier.padding(start = 16.dp))
            }
            Column(Modifier.padding(start = 56.dp).width(ancho.dp).fillMaxHeight()) {
                Text(sec.title, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 16.dp, top = 5.dp, bottom = 20.dp))
                if (sec.top != null) Box(Modifier.padding(start = 16.dp, bottom = 14.dp)) { sec.top.invoke() }
                androidx.compose.runtime.key(sec.key) {
                    Desplazable(
                        ver = if (zona == EstadoAjustes.Zona.Menu) null else fila?.key,
                        primera = filas.firstOrNull()?.key, ultima = filas.lastOrNull()?.key, modifier = Modifier.weight(1f),
                    ) { medir ->
                        sec.rows.forEach { r -> Fila(r, r === fila && estado.foco && zona != EstadoAjustes.Zona.Menu, acento, medir(r.key)) }
                        if (sec.bottom != null) Box(Modifier.padding(start = 16.dp, top = 18.dp)) { sec.bottom.invoke() }
                        Box(Modifier.height(28.dp))
                    }
                }
            }
        }
        if (zona == EstadoAjustes.Zona.Opciones) {
            Column(
                Modifier.align(Alignment.CenterEnd).width(390.dp).fillMaxHeight().background(Color(0xFF141418)).padding(start = 28.dp, end = 28.dp, top = 44.dp),
            ) {
                Text(fila!!.panel.ifBlank { fila.title }, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 14.dp, bottom = 18.dp))
                if (rejilla) Colores(fila.options, opcion)
                else Desplazable(ver = "$opcion", primera = "0", ultima = "${fila.options.lastIndex}", modifier = Modifier.weight(1f)) { medir ->
                    fila.options.forEachIndexed { i, o ->
                        Row(
                            medir("$i").fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(8.dp)).background(if (i == opcion) Resalte else Color.Transparent).padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            o.muestra?.invoke()
                            Column(Modifier.weight(1f).padding(vertical = if (o.detail.isBlank()) 0.dp else 6.dp)) {
                                Text(o.label, color = if (i == opcion || o.selected) Color.White else Tenue, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (o.detail.isNotBlank()) Text(o.detail, color = Tenue, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (o.selected) Text("✓", color = acento, fontSize = 18.sp)
                        }
                    }
                }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { root.requestFocus() } }
}

@Composable
private fun Fila(r: Ajuste, foco: Boolean, acento: Color, modifier: Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 50.dp).clip(RoundedCornerShape(8.dp)).background(if (foco) Resalte else Color.Transparent)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(r.title, color = if (r.activo) Color.White else Tenue, fontSize = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (r.detail.isNotBlank()) Text(r.detail, color = if (r.alerta) Color(0xFFFF8A80) else Tenue, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (r.progreso != null) Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(Color(0x33FFFFFF))) {
                Box(Modifier.fillMaxWidth(r.progreso.coerceIn(0f, 1f)).fillMaxHeight().background(acento))
            }
        }
        if (r.muestra != null || r.value.isNotBlank()) Row(
            Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        ) {
            r.muestra?.invoke()
            Text(r.value, color = if (foco) acento else Tenue, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (r.activo) Text("›", color = if (foco) Color.White else Color(0x66FFFFFF), fontSize = 20.sp)
    }
}

@Composable
private fun Colores(options: List<Opcion>, at: Int) {
    Column(Modifier.padding(start = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        options.chunked(COLS).forEachIndexed { y, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                row.forEachIndexed { x, o ->
                    Box(
                        Modifier.size(50.dp).border(2.dp, if (y * COLS + x == at) Color.White else Color.Transparent, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(Modifier.size(36.dp).clip(CircleShape).background(o.color ?: Color.Transparent), contentAlignment = Alignment.Center) {
                            if (o.selected) Text("✓", color = Color.Black, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        Text(options[at].label, color = Color.White, fontSize = 18.sp, modifier = Modifier.padding(start = 8.dp, top = 12.dp))
    }
}

/**
 * Columna que se mueve lo justo para que se vea [ver]. No usa el desplazamiento de Compose
 * porque en una tele lleva lo elegido al 30 % de la pantalla aunque ya se vea entero.
 */
@Composable
private fun Desplazable(ver: String?, primera: String?, ultima: String?, modifier: Modifier, content: @Composable (medir: (String) -> Modifier) -> Unit) {
    val sitios = remember { mutableStateMapOf<String, Pair<Float, Float>>() }
    var alto by remember { mutableIntStateOf(0) }
    var total by remember { mutableIntStateOf(0) }
    var y by remember { mutableStateOf(0f) }
    val max = (total - alto).coerceAtLeast(0).toFloat()
    val sitio = sitios[ver]
    LaunchedEffect(ver, sitio, max) {
        y = when {
            ver == null || ver == primera -> 0f
            ver == ultima -> max
            sitio == null -> y
            else -> {
                // Deja ver también un trozo de la fila siguiente.
                val margen = sitio.second * 0.8f
                y.coerceIn((sitio.first + sitio.second + margen - alto).coerceAtLeast(0f), maxOf(sitio.first - margen, (sitio.first + sitio.second + margen - alto).coerceAtLeast(0f)))
            }
        }.coerceIn(0f, max)
    }
    val suave by animateFloatAsState(y, label = "ajustes")
    Box(modifier.fillMaxWidth().clipToBounds().onSizeChanged { alto = it.height }) {
        Column(Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).onSizeChanged { total = it.height }.graphicsLayer { translationY = -suave }) {
            content { k ->
                Modifier.onGloballyPositioned {
                    val s = it.positionInParent().y to it.size.height.toFloat()
                    if (sitios[k] != s) sitios[k] = s
                }
            }
        }
    }
}
