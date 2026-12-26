package com.silva.vidtube.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.NorthWest
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.SportsSoccer
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.ChildCare
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.silva.vidtube.data.Library
import com.silva.vidtube.data.FeedEntry
import androidx.compose.foundation.layout.heightIn
import com.silva.vidtube.data.Repository
import com.silva.vidtube.data.VideoItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** El botón de buscar del Inicio pide abrir la búsqueda con el teclado listo. */
object SearchLaunch {
    @Volatile var focusNext = false
    /** Lo dicho con el micrófono del Inicio: la búsqueda se abre ya buscándolo. */
    @Volatile var voiceQuery: String? = null
}

class SearchViewModel : ViewModel() {
    var text by mutableStateOf("")
    var submitted by mutableStateOf<String?>(null)
        private set
    var suggestions by mutableStateOf<List<String>>(emptyList())
        private set
    var results: Paged? by mutableStateOf(null)
        private set
    private var suggestJob: Job? = null
    /** Películas de TMDB que coinciden con lo buscado (fila de pósters arriba). */
    var movies by mutableStateOf<List<com.silva.vidtube.data.TmdbMovie>>(emptyList())
        private set
    /** Se abrió la categoría Películas o Series: arriba van las filas de TMDB. */
    var movieCategory by mutableStateOf(false)
        private set
    var seriesCategory by mutableStateOf(false)
        private set

    fun onTextChange(value: String) {
        text = value
        submitted = null
        suggestJob?.cancel()
        if (value.isBlank()) {
            suggestions = emptyList()
            return
        }
        suggestJob = viewModelScope.launch {
            delay(250)
            suggestions = Repository.suggestions(value)
        }
    }

    fun submit(query: String = text) {
        val q = query.trim()
        if (q.isEmpty()) return
        text = q
        submitted = q
        suggestions = emptyList()
        Library.addSearch(q)
        movieCategory = false
        seriesCategory = false
        movies = emptyList()
        if (com.silva.vidtube.data.Tmdb.isConfigured()) viewModelScope.launch {
            movies = runCatching { com.silva.vidtube.data.Tmdb.search(q) }.getOrDefault(emptyList())
                .filter { it.rating > 0 || it.year != null }.take(12)
        }
        val p = Paged(viewModelScope) { Repository.search(q) }
        results = p
        p.loadIfNeeded()
    }

    /** Categoría general: películas/series completas, deportes y noticias actuales. */
    fun openCategory(label: String, chip: String) {
        suggestJob?.cancel()
        text = label
        submitted = label
        suggestions = emptyList()
        movies = emptyList()
        movieCategory = chip == "c:peliculas"
        seriesCategory = chip == "c:series"
        val p = Paged(viewModelScope) { loadChip(chip) }
        results = p
        p.loadIfNeeded()
    }
}

@Composable
fun SearchScreen(
    onBack: () -> Unit,
    onVideo: (VideoItem) -> Unit,
    onChannel: (String) -> Unit,
    onMovie: (Long, Boolean) -> Unit = { _, _ -> },
    onSettings: () -> Unit = {},
    onTv: () -> Unit = {},
    /** Explorar (pestaña): categorías y buscador abajo. Si es false, es la búsqueda que abre el Inicio. */
    explore: Boolean = false,
    vm: SearchViewModel = viewModel(),
    moviesVm: MoviesViewModel = viewModel(),
) {
    LaunchedEffect(vm.movieCategory, vm.seriesCategory) {
        if (vm.movieCategory) moviesVm.load(tv = false)
        if (vm.seriesCategory) moviesVm.load(tv = true)
    }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    // Al abrir desde el buscador del Inicio, el teclado queda listo para escribir
    LaunchedEffect(Unit) {
        SearchLaunch.voiceQuery?.let { q ->
            SearchLaunch.voiceQuery = null
            SearchLaunch.focusNext = false
            vm.submit(q)
        }
        if (SearchLaunch.focusNext) {
            SearchLaunch.focusNext = false
            kotlinx.coroutines.delay(150)
            runCatching { focus.requestFocus() }
        }
    }

    val listen = rememberVoiceSearch { q ->
        keyboard?.hide()
        vm.submit(q)
    }

    Column(Modifier.fillMaxSize().background(VColors.Background)) {
        // Cabecera: título de la sección o lo que se buscó
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (vm.submitted != null) {
                IconButton(onClick = { vm.onTextChange("") }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, if (explore) "Volver a Explorar" else "Volver", tint = VColors.Text)
                }
            } else if (!explore) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Volver al Inicio", tint = VColors.Text)
                }
            } else {
                Spacer(Modifier.width(16.dp))
            }
            Text(
                vm.submitted ?: if (explore) "Explorar" else "Buscar",
                color = VColors.Text,
                fontSize = if (vm.submitted != null) 18.sp else 24.sp,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(Modifier.weight(1f)) {
        val results = vm.results
        // Filtros de resultados (se reinician con cada búsqueda)
        var typeF by remember(vm.submitted) { mutableStateOf(SearchFilter.TYPES[0]) }
        var lengthF by remember(vm.submitted) { mutableStateOf(SearchFilter.LENGTHS[0]) }
        var dateF by remember(vm.submitted) { mutableStateOf(SearchFilter.DATES[0]) }
        val filtering = typeF != SearchFilter.TYPES[0] || lengthF != SearchFilter.LENGTHS[0] || dateF != SearchFilter.DATES[0]
        if (vm.submitted != null && results != null) {
            val listState = remember(results) { androidx.compose.foundation.lazy.LazyListState() }
            KeepListAtTop(listState, moviesVm.rows.size + vm.movies.size + (if (vm.movieCategory || vm.seriesCategory) 1 else 0))
            FeedList(
                state = listState,
                paged = results,
                onVideo = onVideo,
                onChannel = onChannel,
                emptyTitle = "Sin resultados",
                emptySubtitle = "Prueba con otras palabras.",
                filter = if (filtering) ({ e: FeedEntry -> SearchFilter.matches(e, typeF, lengthF, dateF) }) else null,
                filterKey = Triple(typeF, lengthF, dateF),
                header = {
                    if (!vm.movieCategory && !vm.seriesCategory) item("filters") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(bottom = 8.dp),
                        ) {
                            item { FilterDropChip("Tipo", SearchFilter.TYPES, typeF) { typeF = it } }
                            item { FilterDropChip("Duración", SearchFilter.LENGTHS, lengthF) { lengthF = it } }
                            item { FilterDropChip("Fecha", SearchFilter.DATES, dateF) { dateF = it } }
                            if (filtering) item {
                                androidx.compose.material3.TextButton(onClick = {
                                    typeF = SearchFilter.TYPES[0]; lengthF = SearchFilter.LENGTHS[0]; dateF = SearchFilter.DATES[0]
                                }) { Text("Quitar filtros", color = VColors.Secondary, style = VType.Body) }
                            }
                        }
                    }
                    if (vm.movieCategory || vm.seriesCategory) movieRows(moviesVm, onMovie, onSettings, tv = vm.seriesCategory)
                    val ms = vm.movies
                    if (ms.isNotEmpty()) {
                        item("tmdb_search_t") { SectionTitle("Películas y series") }
                        item("tmdb_search") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(ms, key = { it.id }) { m -> PosterCard(m, width = 104.dp) { onMovie(m.id, m.tv) } }
                            }
                        }
                        item("tmdb_search_v") { SectionTitle("Videos") }
                    }
                },
            )
        } else {
            val recent by Library.searches.collectAsState()
            val rows: List<Pair<String, Boolean>> =
                if (vm.text.isBlank()) recent.map { it to true }
                else vm.suggestions.map { it to false }
            val catCols = if (videoColumns() > 1) 4 else 2
            LazyColumn(Modifier.readableWidth().fillMaxSize()) {
                if (vm.text.isBlank()) {
                    item("cat_title") { SectionTitle("Explorar categorías") }
                    items(searchCategories.chunked(catCols), key = { "cat_" + it.first().label }) { row ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                        ) {
                            row.forEach { cat ->
                                CategoryTile(cat, Modifier.weight(1f)) {
                                    keyboard?.hide()
                                    if (cat.chip == "tv") onTv()
                                    else if (cat.chip != null) vm.openCategory(cat.label, cat.chip) else vm.submit(cat.query)
                                }
                            }
                            repeat(catCols - row.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
                        }
                    }
                    if (rows.isNotEmpty()) item("recent_title") { SectionTitle("Búsquedas recientes") }
                }
                items(rows, key = { it.first + it.second }) { (s, isRecent) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                keyboard?.hide()
                                vm.submit(s)
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (isRecent) Icons.Outlined.History else Icons.Outlined.Search,
                            null,
                            tint = VColors.Text,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(16.dp))
                        Text(
                            s,
                            color = VColors.Text,
                            style = VType.Body,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { vm.onTextChange("$s ") }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Outlined.NorthWest, "Completar con «$s»", tint = VColors.Secondary, modifier = Modifier.size(20.dp))
                        }
                        // Borrar solo esta búsqueda reciente
                        if (isRecent) IconButton(onClick = { Library.removeSearch(s) }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Filled.Close, "Borrar «$s» de recientes", tint = VColors.Secondary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
        }
        // Buscador abajo también en Explorar: desde aquí se puede buscar sin volver al Inicio
        Row(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Buscador abajo, al alcance del pulgar
            Box(
                Modifier
                    .weight(1f)
                    .height(52.dp)
                    .clip(RoundedCornerShape(50))
                    .background(VColors.Raise)
                    .border(1.dp, VColors.Divider, RoundedCornerShape(50))
                    .padding(start = 16.dp, end = 4.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (vm.text.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Search, null, tint = VColors.Secondary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Buscar videos, canales, música…", color = VColors.Secondary, style = VType.Body)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BasicTextField(
                        value = vm.text,
                        onValueChange = vm::onTextChange,
                        singleLine = true,
                        textStyle = TextStyle(color = VColors.Text, fontSize = 16.sp),
                        cursorBrush = SolidColor(VColors.Red),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            keyboard?.hide()
                            vm.submit()
                        }),
                        modifier = Modifier.weight(1f).focusRequester(focus),
                    )
                    if (vm.text.isNotEmpty()) {
                        IconButton(onClick = { vm.onTextChange("") }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Filled.Close, "Borrar", tint = VColors.Text, modifier = Modifier.size(20.dp))
                        }
                    }
                    VoiceSearchButton(onClick = listen)
                }
            }
        }
    }
}

data class SearchCategory(
    val label: String,
    val query: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val from: Long,
    val to: Long,
    /** Categoría general del Inicio que se usa en lugar de la búsqueda simple (películas completas, etc.). */
    val chip: String? = null,
)

private val searchCategories = listOf(
    SearchCategory("Películas", "películas completas en español", Icons.Outlined.Movie, 0xFF7A1F2B, 0xFF2A0A10, chip = "c:peliculas"),
    SearchCategory("Series", "series tráiler oficial", Icons.Outlined.Tv, 0xFF3B2A8A, 0xFF120B33, chip = "c:series"),
    SearchCategory("Música", "música 2026", Icons.Outlined.MusicNote, 0xFF8E2DC6, 0xFF2B0B42),
    SearchCategory("Conciertos", "concierto en vivo completo", Icons.Outlined.Mic, 0xFF8A1F6E, 0xFF2B0A22, chip = "c:conciertos"),
    SearchCategory("Videojuegos", "videojuegos gameplay", Icons.Outlined.SportsEsports, 0xFF2346B8, 0xFF0B1640),
    SearchCategory("Deportes", "deportes resumen", Icons.Outlined.SportsSoccer, 0xFF1F8A4C, 0xFF0A2E19, chip = "c:deportes"),
    SearchCategory("TV abierta", "tv en vivo", Icons.Outlined.LiveTv, 0xFFD7263D, 0xFF3A0A12, chip = "tv"),
    SearchCategory("Noticias", "noticias hoy", Icons.Outlined.Newspaper, 0xFFB5462A, 0xFF3A130A, chip = "c:noticias"),
    SearchCategory("Infantil", "canciones infantiles", Icons.Outlined.ChildCare, 0xFFE0912B, 0xFF4A2A06, chip = "c:infantil"),
    SearchCategory("Ciencia y tecnología", "ciencia y tecnología", Icons.Outlined.Science, 0xFF1B8FA6, 0xFF06303A),
    SearchCategory("Viajes y estilo de vida", "viajes vlog", Icons.Outlined.Flight, 0xFF2B6FD6, 0xFF0A2450),
    SearchCategory("Comida y recetas", "recetas fáciles", Icons.Outlined.Restaurant, 0xFFC7502A, 0xFF43160A),
    SearchCategory("Tendencias", "tendencias perú", Icons.Outlined.Whatshot, 0xFFB0101F, 0xFF3A050B),
)

@Composable
private fun CategoryTile(cat: SearchCategory, modifier: Modifier, onClick: () -> Unit) {
    // Tarjeta grafito con el color de la categoría solo en el ícono (sin degradados)
    Row(
        modifier
            .height(64.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(VColors.Surface)
            .border(1.dp, VColors.Divider, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(cat.icon, null, tint = androidx.compose.ui.graphics.Color(cat.from).copy(alpha = 1f).let { c ->
            // aclarar un poco los tonos oscuros para que se vean sobre grafito
            androidx.compose.ui.graphics.lerp(c, androidx.compose.ui.graphics.Color.White, 0.35f)
        }, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            cat.label,
            color = VColors.Text,
            style = VType.Meta,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
            maxLines = 2,
        )
    }
}

/** Filtros de la búsqueda: se aplican sobre los resultados que llegan (y piden más si quedan pocos). */
internal object SearchFilter {
    val TYPES = listOf("Todo", "Videos", "Shorts", "Canales")
    val LENGTHS = listOf("Cualquiera", "Menos de 4 min", "4 a 20 min", "Más de 20 min")
    val DATES = listOf("Cualquiera", "Hoy", "Esta semana", "Este mes", "Este año")

    fun matches(e: FeedEntry, type: String, length: String, date: String): Boolean {
        if (e is FeedEntry.Channel) return type == "Todo" || type == "Canales"
        if (e !is FeedEntry.Video) return type == "Todo" && length == LENGTHS[0] && date == DATES[0]
        val v = e.video
        when (type) {
            "Canales" -> return false
            "Videos" -> if (v.isShort) return false
            "Shorts" -> if (!v.isShort) return false
        }
        val sec = v.durationSec
        val okLength = when (length) {
            "Menos de 4 min" -> sec in 1 until 240
            "4 a 20 min" -> sec in 240..1200
            "Más de 20 min" -> sec > 1200
            else -> true
        }
        if (!okLength) return false
        val maxDays = when (date) {
            "Hoy" -> 1L
            "Esta semana" -> 7L
            "Este mes" -> 31L
            "Este año" -> 366L
            else -> return true
        }
        // Sin fecha conocida no se puede asegurar: queda fuera
        val age = v.ageDays ?: return false
        return age <= maxDays
    }
}

/** Chip con menú: muestra el valor elegido y se marca invertido cuando no es el predeterminado. */
@Composable
private fun FilterDropChip(label: String, options: List<String>, selected: String, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val active = selected != options.first()
    Box {
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(if (active) VColors.ChipSelected else VColors.Chip)
                .clickable(onClickLabel = "Filtrar por $label") { open = true }
                .heightIn(min = 36.dp)
                .padding(start = 14.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                if (active) selected else label,
                color = if (active) VColors.Background else VColors.Secondary,
                style = VType.Body,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
            )
            Icon(
                androidx.compose.material.icons.Icons.Filled.ArrowDropDown, null,
                tint = if (active) VColors.Background else VColors.Muted,
                modifier = Modifier.size(20.dp),
            )
        }
        androidx.compose.material3.DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = VColors.Surface,
        ) {
            options.forEach { o ->
                androidx.compose.material3.DropdownMenuItem(
                    text = {
                        Text(
                            o, color = VColors.Text, style = VType.Body,
                            fontWeight = if (o == selected) androidx.compose.ui.text.font.FontWeight.SemiBold else null,
                        )
                    },
                    onClick = { onSelect(o); open = false },
                )
            }
        }
    }
}
