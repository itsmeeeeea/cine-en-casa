package es.paco.cine.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import es.paco.cine.BuildConfig
import es.paco.cine.data.Movie
import es.paco.cine.data.NameParser
import es.paco.cine.data.Show
import es.paco.cine.data.Tmdb
import es.paco.cine.data.tmdbImage
import kotlinx.coroutines.launch

@Composable
fun TvTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    password: Boolean = false,
    onDone: () -> Unit = {},
) {
    val focusManager = LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    fun end(t: String) = TextFieldValue(t, TextRange(t.length))
    var typed by remember { mutableStateOf(end(value)) }
    // El texto puede cambiar desde fuera (el móvil).
    val shown = if (typed.text == value) typed else end(value)
    OutlinedTextField(
        value = shown,
        onValueChange = { Mando.escrito = System.currentTimeMillis(); typed = it; if (it.text != value) onValueChange(it.text) },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (password) KeyboardType.Password else KeyboardType.Text,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = {
            onDone()
            // Cerrar el teclado siempre: si no hay nada debajo el foco no se mueve y se quedaría abierto.
            keyboard?.hide()
            if (!focusManager.moveFocus(FocusDirection.Down)) focusManager.moveFocus(FocusDirection.Right)
        }),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = Color.White, unfocusedTextColor = Color.White,
            focusedBorderColor = Color.White, unfocusedBorderColor = Color(0x66FFFFFF),
            focusedLabelColor = Color.White, unfocusedLabelColor = TextDim,
            cursorColor = Accent,
        ),
        modifier = modifier.onPreviewKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when (e.key) {
                Key.DirectionDown -> focusManager.moveFocus(FocusDirection.Down)
                Key.DirectionUp -> focusManager.moveFocus(FocusDirection.Up)
                // Al llegar al borde del texto se pasa al botón de al lado; si no, el campo no deja salir.
                Key.DirectionRight -> shown.selection.end >= shown.text.length && focusManager.moveFocus(FocusDirection.Right)
                Key.DirectionLeft -> shown.selection.start == 0 && focusManager.moveFocus(FocusDirection.Left)
                Key.DirectionCenter -> { keyboard?.show(); true }
                else -> false
            }
        },
    )
}

@Composable
fun SearchScreen(vm: AppViewModel) {
    val lib by vm.library.collectAsState()
    val prog by vm.progress.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val fieldFocus = remember { FocusRequester() }
    val index: List<Pair<Any, String>> = remember(lib) {
        lib.movies.map { m -> m to NameParser.normalize((listOf(m.title, m.fileTitle, m.director.orEmpty()) + m.cast + m.genres).joinToString(" | ")) } +
            lib.shows.map { s -> s to NameParser.normalize((listOf(s.title) + s.cast + s.genres).joinToString(" | ")) }
    }
    fun find(text: String): List<Any> {
        val q = NameParser.normalize(text)
        return if (q.isBlank()) emptyList() else index.filter { it.second.contains(q) }.map { it.first }.take(120)
    }
    var results by remember { mutableStateOf(find(query)) }
    // Las carátulas cambian al dejar de escribir un momento: a cada letra, el Fire Stick no da abasto con el teclado.
    LaunchedEffect(query, index) {
        kotlinx.coroutines.delay(300)
        results = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { find(query) }
    }
    Column(Modifier.fillMaxSize().padding(start = 48.dp, top = 32.dp, end = 48.dp)) {
        Text("Buscar", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Gap(10.dp)
        TvTextField("Título, actor, director o género", query, { query = it }, Modifier.width(600.dp).focusRequester(fieldFocus))
        Gap(16.dp)
        if (query.isNotBlank() && results.isEmpty()) Text("Sin resultados", color = TextDim)
        LazyVerticalGrid(
            columns = GridCells.Adaptive(130.dp),
            contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(results, key = { if (it is Movie) "m:" + it.path else "s:" + (it as Show).key }) { item ->
                Column {
                when (item) {
                    is Movie -> PosterCard(item.title, tmdbImage(item.poster, "w342"), { vm.volverA = "m:" + item.path; vm.navigate(Screen.MovieDetail(item.path)) }, {}, Modifier.volver(vm, "m:" + item.path),
                        progress = prog[item.path]?.takeIf { it.inProgress }?.fraction, watched = vm.isDone(item, prog))
                    is Show -> PosterCard(item.title, tmdbImage(item.poster, "w342"), { vm.volverA = "s:" + item.key; vm.navigate(Screen.ShowDetail(item.key)) }, {}, Modifier.volver(vm, "s:" + item.key), watched = vm.isDone(item, prog))
                }
                GenreLine((item as? Movie)?.genres ?: (item as Show).genres, 130.dp)
                }
            }
        }
    }
    FocoInicial(fieldFocus, alEntrar = remember { vm.volverA == null })
}

/**
 * Corregir el nombre de una película o serie: se escribe el título (con el teclado del
 * Fire Stick o desde el móvil con el QR), se elige una ficha de TMDB o se guarda el
 * nombre tal cual aunque no haya ficha.
 */
@Composable
fun FixMatchScreen(vm: AppViewModel, isShow: Boolean, id: String, initialQuery: String) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(initialQuery) }
    var year by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Tmdb.SearchResult>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    val fieldFocus = remember { FocusRequester() }
    val phoneUrl = remember { vm.phoneServer.address() }
    val phoneFix by vm.phoneFix.collectAsState()
    fun search() {
        if (query.isBlank()) return
        searching = true
        scope.launch {
            results = vm.searchTmdb(query, isShow).let { r ->
                val y = year.toIntOrNull()
                if (y != null) r.sortedBy { if (it.year == y) 0 else 1 } else r
            }
            searching = false
        }
    }
    DisposableEffect(Unit) {
        vm.phoneServer.fixTarget = initialQuery
        vm.phoneServer.start()
        onDispose { vm.phoneServer.fixTarget = null; vm.phoneServer.stop() }
    }
    // Título enviado desde el móvil.
    LaunchedEffect(phoneFix) {
        val f = phoneFix ?: return@LaunchedEffect
        query = f.first
        year = f.second?.toString().orEmpty()
        vm.consumePhoneFix()
        search()
    }
    LaunchedEffect(Unit) {
        search()
    }
    FocoInicial(fieldFocus)
    Column(Modifier.fillMaxSize().padding(start = 48.dp, top = 32.dp, end = 48.dp)) {
        Text(if (isShow) "Corregir serie" else "Corregir película", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Gap(10.dp)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TvTextField("Título correcto", query, { query = it }, Modifier.width(460.dp).focusRequester(fieldFocus), onDone = { search() })
                TvTextField("Año (opcional)", year, { year = it.filter(Char::isDigit).take(4) }, Modifier.width(200.dp), onDone = { search() })
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Pill("Buscar ficha", onClick = { search() })
                    Pill("Guardar este nombre", onClick = { if (query.isNotBlank()) vm.renameManually(isShow, id, query.trim(), year.toIntOrNull()) })
                }
            }
            if (phoneUrl != null) {
                Row(
                    Modifier.clip(RoundedCornerShape(12.dp)).background(PillBg).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    QrCode(phoneUrl, 110)
                    Text("¿Sin teclado a mano?\nEscanea y escribe\nel nombre en el móvil.", color = TextDim, fontSize = 14.sp)
                }
            }
        }
        Gap(12.dp)
        if (searching) Text("Buscando…", color = TextDim)
        else if (results.isEmpty()) Text("Sin fichas. Puedes pulsar \"Guardar este nombre\" para dejarlo así.", color = TextDim)
        else Text("Elige la ficha correcta:", color = TextDim)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 8.dp, horizontal = 4.dp)) {
            items(results, key = { it.id }) { r ->
                FocusBox(onClick = { vm.rematch(isShow, id, r.id) }, focusedScale = 1.02f, modifier = Modifier.fillMaxWidth(0.8f)) { f ->
                    Row(Modifier.fillMaxWidth().background(if (f) Color(0x55FFFFFF) else PillBg).padding(8.dp)) {
                        Box(Modifier.width(60.dp).height(90.dp).background(Surface1, RoundedCornerShape(4.dp))) {
                            if (r.poster != null) AsyncImage(tmdbImage(r.poster, "w185"), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        }
                        Gap(12.dp)
                        Column {
                            Text(r.title + (r.year?.let { " ($it)" } ?: ""), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text(r.overview, color = TextDim, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}


/**
 * Elegir la carpeta del disco de una sección. OK entra en una carpeta; "Usar esta carpeta"
 * la guarda; Atrás sale sin cambiar nada.
 */
@Composable
fun FolderPickScreen(vm: AppViewModel, role: String) {
    val label = when (role) { "movies" -> "Películas"; "series" -> "Series"; "torrents" -> "Torrents"; else -> "Álbum" }
    var path by remember { mutableStateOf("") }
    var dirs by remember { mutableStateOf<List<String>?>(null) }
    val first = remember { FocusRequester() }
    LaunchedEffect(path) {
        dirs = null
        dirs = vm.listDirs(path)
    }
    Column(Modifier.fillMaxSize().padding(start = 64.dp, top = 36.dp, end = 64.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Carpeta de $label", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(if (path.isBlank()) "Disco" else "Disco / " + path.replace("/", " / "), color = TextDim, fontSize = 16.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (path.isNotBlank()) {
                Pill("✓ Usar esta carpeta", onClick = { vm.setSectionDir(role, path); vm.back() }, focusRequester = first)
                Pill("↑ Subir", onClick = { path = path.substringBeforeLast('/', "") })
            }
            Pill("Automática", onClick = { vm.setSectionDir(role, null); vm.back() }, focusRequester = if (path.isBlank()) first else null)
        }
        val list = dirs
        when {
            list == null -> Text("Leyendo…", color = TextDim, fontSize = 15.sp)
            list.isEmpty() -> Text("No hay subcarpetas.", color = TextDim, fontSize = 15.sp)
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(260.dp),
                contentPadding = PaddingValues(bottom = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(list, key = { it }) { d ->
                    Pill("📁  " + NameParser.printable(d), onClick = { path = if (path.isBlank()) d else "$path/$d" })
                }
            }
        }
    }
    FocoInicial(first)
    LaunchedEffect(path, dirs != null) { first.pedir() }
}
