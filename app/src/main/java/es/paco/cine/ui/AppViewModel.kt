package es.paco.cine.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import es.paco.cine.data.Episode
import es.paco.cine.data.Movie
import es.paco.cine.data.Progress
import es.paco.cine.data.Repository
import es.paco.cine.data.ServerConfig
import es.paco.cine.data.Show
import es.paco.cine.data.Tmdb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Home : Screen
    data class MovieDetail(val path: String) : Screen
    data class ShowDetail(val key: String) : Screen
    data object Search : Screen
    data object Settings : Screen
    data class FixMatch(val isShow: Boolean, val id: String, val query: String) : Screen
}

/** An entry in "Seguir viendo". */
data class ContinueItem(val movie: Movie?, val show: Show?, val episode: Episode?, val progress: Progress?)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    val repo = Repository.get(app)
    val library = repo.library
    val progress = repo.progress
    val config = repo.config

    private val _stack = MutableStateFlow<List<Screen>>(listOf(Screen.Home))
    val stack = _stack.asStateFlow()

    /** Key of the last focused card on the home screen, to put the focus back when returning. */
    var lastHomeFocus: String? = null

    private val _status = MutableStateFlow<String?>(null)
    val status = _status.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    init {
        val c = config.value
        if (c.availableShares.isEmpty() && c.shares.isNotEmpty()) {
            val only = es.paco.cine.data.defaultShares(c.shares)
            repo.saveConfig(c.copy(availableShares = c.shares, shares = only))
            if (only != c.shares) rescan()
        }
        if (config.value.host.isBlank() || config.value.shares.isEmpty()) {
            autoSetup()
        }
    }

    fun navigate(s: Screen) { _stack.value = _stack.value + s }
    fun back(): Boolean {
        if (_stack.value.size <= 1) return false
        _stack.value = _stack.value.dropLast(1)
        return true
    }

    fun clearStatus() { _status.value = null }

    /** Finds the router's disk on its own and scans it. */
    fun autoSetup(user: String = config.value.user, password: String = config.value.password) {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            _status.value = "Buscando el disco del router…"
            val r = repo.discover(user, password)
            r.onSuccess { d ->
                repo.saveConfig(config.value.copy(host = d.host, shares = es.paco.cine.data.defaultShares(d.shares), availableShares = d.shares, user = user, password = password))
                _busy.value = false
                rescan()
            }.onFailure { e ->
                _busy.value = false
                _status.value = "No encuentro el disco del router (${e.message ?: e.javaClass.simpleName}). Revisa Ajustes."
            }
        }
    }

    fun rescan() {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            val r = repo.scan { msg -> _status.value = msg }
            _status.value = r.fold(
                { lib ->
                    val noKey = repo.tmdbKey.isBlank()
                    "Biblioteca actualizada: ${lib.movies.size} películas y ${lib.shows.size} series." +
                        if (noKey) " Falta la clave de TMDB para las carátulas." else ""
                },
                { e -> "Error al leer el disco: ${e.message ?: e.javaClass.simpleName}" },
            )
            _busy.value = false
        }
    }

    fun saveSettings(c: ServerConfig, rescanAfter: Boolean) {
        repo.saveConfig(c)
        if (rescanAfter) {
            if (c.host.isBlank()) autoSetup(c.user, c.password) else rediscoverShares(c)
        }
    }

    private fun rediscoverShares(c: ServerConfig) {
        viewModelScope.launch {
            _busy.value = true
            _status.value = "Conectando con ${c.host}…"
            val shares = withContext(Dispatchers.IO) {
                runCatching { es.paco.cine.data.SmbSource.listShares(c.host, c.user, c.password) }
            }
            _busy.value = false
            shares.onSuccess {
                repo.saveConfig(c.copy(shares = c.shares.ifEmpty { es.paco.cine.data.defaultShares(it) }, availableShares = it))
                rescan()
            }.onFailure { e -> _status.value = "No puedo entrar en ${c.host}: ${e.message}" }
        }
    }

    fun toggleShare(share: String) {
        val c = config.value
        val shares = if (share in c.shares) c.shares - share else c.shares + share
        repo.saveConfig(c.copy(shares = shares))
    }

    fun setWatched(paths: List<String>, watched: Boolean) = repo.setWatched(paths, watched)

    suspend fun searchTmdb(query: String, isShow: Boolean): List<Tmdb.SearchResult> =
        withContext(Dispatchers.IO) { runCatching { repo.searchTmdb(query, isShow) }.getOrDefault(emptyList()) }

    fun rematch(isShow: Boolean, id: String, tmdbId: Int) {
        viewModelScope.launch {
            _status.value = "Actualizando datos…"
            runCatching {
                if (isShow) library.value.shows.firstOrNull { it.key == id }?.let { repo.rematchShow(it, tmdbId) }
                else library.value.movies.firstOrNull { it.path == id }?.let { repo.rematchMovie(it, tmdbId) }
            }
            _status.value = null
            back()
        }
    }

    // ---------- Derived lists ----------

    fun continueWatching(): List<ContinueItem> {
        val prog = progress.value
        val lib = library.value
        val items = mutableListOf<Pair<Long, ContinueItem>>()
        for (m in lib.movies) {
            val p = prog[m.path] ?: continue
            if (p.inProgress) items += p.updatedAt to ContinueItem(m, null, null, p)
        }
        for (s in lib.shows) {
            val withProg = s.episodes.mapNotNull { e -> prog[e.path]?.let { e to it } }
            val last = withProg.maxByOrNull { it.second.updatedAt } ?: continue
            val (ep, p) = last
            if (p.inProgress) {
                items += p.updatedAt to ContinueItem(null, s, ep, p)
            } else if (p.watched) {
                val idx = s.episodes.indexOfFirst { it.path == ep.path }
                val next = s.episodes.getOrNull(idx + 1)
                if (next != null && prog[next.path]?.watched != true) {
                    items += p.updatedAt to ContinueItem(null, s, next, prog[next.path])
                }
            }
        }
        return items.sortedByDescending { it.first }.map { it.second }
    }

    /** The episode to play when pressing "Reproducir" on a show. */
    fun nextEpisode(show: Show): Episode? {
        val prog = progress.value
        val lastTouched = show.episodes.mapNotNull { e -> prog[e.path]?.let { e to it } }.maxByOrNull { it.second.updatedAt }
        if (lastTouched != null) {
            if (lastTouched.second.inProgress) return lastTouched.first
            val idx = show.episodes.indexOf(lastTouched.first)
            show.episodes.drop(idx + 1).firstOrNull { prog[it.path]?.watched != true }?.let { return it }
        }
        return show.episodes.firstOrNull { prog[it.path]?.watched != true } ?: show.episodes.firstOrNull()
    }
}
