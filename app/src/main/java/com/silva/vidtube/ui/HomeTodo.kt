package com.silva.vidtube.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silva.vidtube.data.AudioCheck
import com.silva.vidtube.data.FeedEntry
import com.silva.vidtube.data.HomeMix
import com.silva.vidtube.data.HomePrefs
import com.silva.vidtube.data.Library
import com.silva.vidtube.data.VideoItem
import kotlinx.coroutines.flow.collectLatest

/**
 * «Todo» del Inicio: «Para ti» como carrusel infinito según lo que escuchas, y debajo
 * Tendencias, Populares y Nuevos lanzamientos, cada uno con su fila de videos y de Shorts.
 * Cada sección se pide recién cuando llegas a ella (así el Inicio abre rápido).
 */
@Composable
fun HomeTodo(
    vm: HomeViewModel,
    onVideo: (VideoItem) -> Unit,
    onChannel: (String) -> Unit,
    onMore: (chipId: String, title: String) -> Unit,
    onShorts: (List<VideoItem>) -> Unit,
    header: LazyListScope.() -> Unit,
    modifier: Modifier = Modifier,
    onMovie: (Long, Boolean) -> Unit = { _, _ -> },
) {
    val feed = vm.forYou
    LaunchedEffect(Unit) { feed.loadIfNeeded() }
    // Tendencias se adelanta un poco después de «Para ti» (es lo primero que verás al bajar)
    LaunchedEffect(feed.loaded) {
        if (!feed.loaded) return@LaunchedEffect
        kotlinx.coroutines.delay(1_200)
        vm.trendVideos.loadIfNeeded()
        kotlinx.coroutines.delay(1_000)
        vm.shortsRow(ShortsKind.TRENDING).loadIfNeeded()
    }

    // Los mismos filtros que en todo el Inicio: «No me interesa», canales bloqueados y
    // mixes con partes calladas por derechos (los largos solo después de revisados)
    val hidden by HomePrefs.hidden.collectAsState()
    val blocked by HomePrefs.blocked.collectAsState()
    val muted by AudioCheck.muted.collectAsState()
    val cleared by AudioCheck.cleared.collectAsState()
    val ok = { v: VideoItem -> HomePrefs.allowed(v, hidden, blocked) && AudioCheck.ready(v, muted, cleared) }

    val trendItems = vm.trendVideos.items
    val popularItems = vm.popularVideos.items
    val newItems = vm.newVideos.items
    // Lo que ya está al inicio del carrusel no se repite en Tendencias (pasa con cuentas nuevas)
    val carouselTop = remember(feed.items.take(10)) { feed.items.take(10).map { it.video.url }.toHashSet() }
    // Las 10 primeras tendencias van al Top 10; la fila Tendencias sigue con las demás
    val trendAll = remember(trendItems, carouselTop, hidden, blocked, muted, cleared) {
        videosOf(trendItems).filter { it.url !in carouselTop && ok(it) }.take(TOP + ROW)
    }
    val top10 = remember(trendAll) { if (trendAll.size >= TOP + 3) trendAll.take(TOP) else emptyList() }
    val trend = remember(trendAll, top10) { trendAll.drop(top10.size) }
    val popular = remember(popularItems, trendAll, hidden, blocked, muted, cleared) {
        val skip = trendAll.map { it.url }.toHashSet()
        videosOf(popularItems).filter { it.url !in skip && ok(it) }.take(ROW)
    }
    val newest = remember(newItems, trendAll, popular, hidden, blocked, muted, cleared) {
        val skip = (trendAll + popular).map { it.url }.toHashSet()
        videosOf(newItems).filter { it.url !in skip && ok(it) }.take(ROW)
    }
    // Los mixes de las secciones también se revisan (los que no están listos esperan)
    LaunchedEffect(trendItems, popularItems, newItems) {
        AudioCheck.enqueue((videosOf(trendItems).take(20) + videosOf(popularItems).take(20) + videosOf(newItems).take(20)))
    }

    // Secciones nuevas del Inicio completo
    val subs by Library.subscriptions.collectAsState()
    LaunchedEffect(subs.size) { if (vm.subsVideos.loaded) vm.subsVideos.refresh() }
    val subsItems = vm.subsVideos.items
    val fromSubs = remember(subsItems, subs, hidden, blocked, muted, cleared) {
        if (subs.isEmpty()) emptyList() else videosOf(subsItems).filter { ok(it) }.take(ROW)
    }
    val liveItems = vm.liveVideos.items
    val liveNow = remember(liveItems, hidden, blocked) {
        videosOf(liveItems).filter { HomePrefs.allowed(it, hidden, blocked) }.take(ROW)
    }
    val panelTitles by com.silva.vidtube.data.PanelLinks.titles.collectAsState()
    val later by Library.watchLater.collectAsState()
    val laterShown = remember(later, hidden, blocked) {
        later.filter { HomePrefs.allowed(it, hidden, blocked) && (progressOf(it) ?: 0f) < 0.95f }.take(ROW)
    }
    val country = remember { trendCountryName() }
    // Grupo 2
    val okAll = { v: VideoItem -> HomePrefs.allowed(v, hidden, blocked) }
    val seasonList = remember(vm.seasonVideos.items, hidden, blocked) { videosOf(vm.seasonVideos.items).filter { okAll(it) && !it.isShort }.take(ROW) }
    val history by Library.history.collectAsState()
    val listenAgain = remember(history, hidden, blocked) {
        history.filter { looksLikeMusic(it) && okAll(it) }.distinctBy { it.url }.take(ROW)
    }
    val musicTop = remember(vm.musicVideos.items, hidden, blocked, muted, cleared) { videosOf(vm.musicVideos.items).filter { ok(it) && !it.isShort }.take(ROW) }
    val newsList = remember(vm.newsVideos.items, hidden, blocked) { videosOf(vm.newsVideos.items).filter { okAll(it) && !it.isShort }.take(ROW) }
    // «Porque te gusta…»: tus 2 temas o canales más fuertes (búsquedas y lo que más ves)
    val likes = remember { Library.interests(2) }
    val movieItems = vm.movieVideos.items
    val movies = remember(movieItems, hidden, blocked) {
        videosOf(movieItems).filter { HomePrefs.allowed(it, hidden, blocked) }.take(ROW)
    }

    LazyColumn(modifier.fillMaxSize()) {
        header()
        item("py_title") { SectionTitle("Para ti", subtitle = "Según lo que escuchas") }
        item("py") { ForYouCarousel(feed, onVideo, onChannel) }
        if (subs.isNotEmpty()) {
            item("subs_t") {
                LaunchedEffect(Unit) { vm.subsVideos.loadIfNeeded() }
                SectionTitle("Novedades de tus canales", onMore = { onMore("subs", "Suscripciones") }, subtitle = "Lo último de los canales que sigues")
            }
            item("subs_a") { SubsAvatarsRow(subs.take(20), onChannel) }
            item("subs_v") {
                when {
                    fromSubs.isNotEmpty() -> VideoShelf(fromSubs, onVideo, onChannel)
                    !vm.subsVideos.loaded || vm.subsVideos.loading -> ShelfSkeleton()
                }
            }
        }
        val season = vm.season
        if (season != null) {
            item("season_t") {
                LaunchedEffect(Unit) { vm.seasonVideos.loadIfNeeded() }
                if (seasonList.isNotEmpty()) SectionTitle(season.title, onMore = { onMore("q:" + season.query, season.title) }, subtitle = season.subtitle)
            }
            item("season_v") { if (seasonList.isNotEmpty()) VideoShelf(seasonList, onVideo, onChannel) }
        }
        item("top_t") {
            if (top10.isNotEmpty()) SectionTitle("Top 10 en $country hoy", subtitle = "Lo que más se está viendo")
        }
        item("top_v") { if (top10.isNotEmpty()) RankedShelf(top10, onVideo, onChannel) }
        homeSection(
            key = "tend", title = "Tendencias", subtitle = "Lo que está sonando ahora",
            onMore = { onMore("todo", "Tendencias") },
            paged = vm.trendVideos, videos = trend,
            shortsTitle = "Shorts en tendencia", shorts = vm.shortsRow(ShortsKind.TRENDING),
            onVideo = onVideo, onChannel = onChannel, onShorts = onShorts,
        )
        item("live_t") {
            LaunchedEffect(Unit) { vm.liveVideos.loadIfNeeded() }
            val channels by com.silva.vidtube.data.PanelLinks.channels.collectAsState()
            if (channels.isNotEmpty() || liveNow.isNotEmpty()) {
                SectionTitle("En vivo ahora", onMore = { onMore("live", "En vivo") }, subtitle = "Tu TV abierta y directos de este momento")
            }
        }
        item("live_c") { PanelLiveRow(onVideo) }
        item("live_v") { if (liveNow.isNotEmpty()) VideoShelf(liveNow, onVideo, onChannel) }
        if (panelTitles.isNotEmpty()) {
            item("panel_t") {
                SectionTitle("Películas y series", onMore = { vm.selected = "c:peliculas" }, subtitle = "Lo último que se agregó a Vidtube")
            }
            item("panel_v") { PanelTitlesRow(panelTitles.take(ROW), onMovie) }
        } else {
            // Si tu panel aún no tiene películas, se muestran las completas de YouTube
            item("movies_t") {
                LaunchedEffect(Unit) { vm.movieVideos.loadIfNeeded() }
                if (movies.isNotEmpty()) SectionTitle("Películas y series", onMore = { vm.selected = "c:peliculas" }, subtitle = "Completas, para ver ahora")
            }
            item("movies_v") { if (movies.isNotEmpty()) VideoShelf(movies, onVideo, onChannel) }
        }
        item("music_t") {
            LaunchedEffect(Unit) { vm.musicVideos.loadIfNeeded() }
            if (listenAgain.isNotEmpty() || musicTop.isNotEmpty()) {
                SectionTitle("Música para ti", onMore = { onMore("trending_music", "Música") }, subtitle = "Lo que escuchas y lo más sonado")
            }
        }
        if (listenAgain.isNotEmpty()) {
            item("music_a_t") { SubRowTitle("Escuchar de nuevo") }
            item("music_a") { VideoShelf(listenAgain, onVideo, onChannel) }
        }
        item("music_b_t") { if (musicTop.isNotEmpty()) SubRowTitle("Lo más sonado en $country") }
        item("music_b") { if (musicTop.isNotEmpty()) VideoShelf(musicTop, onVideo, onChannel) }
        homeSection(
            key = "pop", title = "Populares", subtitle = "Lo más visto del mes",
            onMore = { onMore("sec:populares", "Populares") },
            paged = vm.popularVideos, videos = popular,
            shortsTitle = "Shorts populares", shorts = vm.shortsRow(ShortsKind.POPULAR),
            onVideo = onVideo, onChannel = onChannel, onShorts = onShorts,
        )
        likes.forEachIndexed { i, like ->
            val paged = vm.interestRow(like.query)
            item("like_t_$i") {
                LaunchedEffect(Unit) { paged.loadIfNeeded() }
                val list = remember(paged.items, hidden, blocked) { videosOf(paged.items).filter { okAll(it) && !it.isShort }.take(ROW) }
                if (list.isNotEmpty()) {
                    Column {
                        SectionTitle("Porque te gusta «${like.label}»", onMore = { onMore("q:" + like.query, like.label) }, subtitle = "Más de lo que buscas y ves")
                        VideoShelf(list, onVideo, onChannel)
                    }
                }
            }
        }
        homeSection(
            key = "new", title = "Nuevos lanzamientos", subtitle = "Lo que salió en los últimos días",
            onMore = { onMore("sec:nuevos", "Nuevos lanzamientos") },
            paged = vm.newVideos, videos = newest,
            shortsTitle = "Shorts nuevos", shorts = vm.shortsRow(ShortsKind.NEW),
            onVideo = onVideo, onChannel = onChannel, onShorts = onShorts,
        )
        item("news_t") {
            LaunchedEffect(Unit) { vm.newsVideos.loadIfNeeded() }
            if (newsList.isNotEmpty()) SectionTitle("Noticias de hoy", onMore = { onMore("c:noticias", "Noticias") }, subtitle = "Lo último de los noticieros")
        }
        item("news_v") { if (newsList.isNotEmpty()) VideoShelf(newsList, onVideo, onChannel) }
        if (laterShown.isNotEmpty()) {
            item("later_t") {
                SectionTitle("Lo guardaste para después", onMore = { onMore("sec:guardados", "Ver más tarde") }, subtitle = "Tu lista de Ver más tarde")
            }
            item("later_v") { VideoShelf(laterShown, onVideo, onChannel) }
        }
        item("end") { Spacer(Modifier.height(VSpace.lg)) }
    }
}

/** Título chico de una fila dentro de una sección (Música para ti). */
@Composable
private fun SubRowTitle(text: String) {
    Text(
        text, color = VColors.Secondary, style = VType.Headline,
        modifier = Modifier.padding(start = VSpace.md, top = VSpace.xs, bottom = VSpace.sm),
    )
}

private const val ROW = 15
private const val TOP = 10

private fun videosOf(items: List<FeedEntry>): List<VideoItem> =
    items.asSequence().filterIsInstance<FeedEntry.Video>().map { it.video }.toList()

/** Una sección: título, fila de videos y fila de Shorts. Si no trae nada, no ocupa lugar. */
private fun LazyListScope.homeSection(
    key: String,
    title: String,
    subtitle: String,
    onMore: () -> Unit,
    paged: Paged,
    videos: List<VideoItem>,
    shortsTitle: String,
    shorts: Paged,
    onVideo: (VideoItem) -> Unit,
    onChannel: (String) -> Unit,
    onShorts: (List<VideoItem>) -> Unit,
) {
    val waiting = !paged.loaded || (paged.loading && paged.items.isEmpty())
    item("${key}_t") {
        // Se pide al llegar a la sección
        LaunchedEffect(Unit) { paged.loadIfNeeded() }
        if (videos.isNotEmpty() || waiting) SectionTitle(title, onMore = onMore, subtitle = subtitle)
    }
    item("${key}_v") {
        when {
            videos.isNotEmpty() -> VideoShelf(videos, onVideo, onChannel)
            waiting && paged.error == null -> ShelfSkeleton()
        }
    }
    item("${key}_s") {
        LaunchedEffect(Unit) { shorts.loadIfNeeded() }
        val hidden by HomePrefs.hidden.collectAsState()
        val blocked by HomePrefs.blocked.collectAsState()
        val list = remember(shorts.items, hidden, blocked) {
            videosOf(shorts.items).filter { HomePrefs.allowed(it, hidden, blocked) }.take(ROW)
        }
        if (list.size >= 2) {
            Spacer(Modifier.height(VSpace.md))
            ShortsShelf(
                HomeTools(
                    shorts = list,
                    onShort = { v, all -> onShorts(listOf(v) + all.filter { it.url != v.url }) },
                    onAllShorts = { onShorts(list) },
                ),
                title = shortsTitle,
            )
        }
    }
}

/** Fila gris mientras carga una sección. */
@Composable
private fun ShelfSkeleton() {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        repeat(2) {
            Box(
                Modifier
                    .weight(1f)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(VColors.Chip)
            )
        }
    }
}

/**
 * Carrusel «Para ti»: tarjetas grandes que se deslizan de una en una y no se acaban.
 * La tarjeta del centro se reproduce sin sonido al quedarse quieta (como la vista previa del Inicio).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun ForYouCarousel(feed: ForYouFeed, onVideo: (VideoItem) -> Unit, onChannel: (String) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val screenW = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
    // Estilo Expo: la del centro grande y a color; las de los lados más chicas y en gris
    val cardW = (screenW - 72).coerceIn(240, 560).dp
    val sidePad = ((screenW.dp - cardW) / 2).coerceAtLeast(12.dp)
    val items = feed.items

    if (items.isEmpty()) {
        if (feed.error != null && !feed.loading) {
            ErrorView(feed.error ?: "", onRetry = { feed.refresh() })
        } else {
            CarouselSkeleton(cardW, sidePad)
        }
        return
    }

    val state = rememberLazyListState()
    val fling = androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior(state)
    // La tarjeta más cerca del centro es «la que estás viendo»
    val centered by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo
                .filter { (it.key as? String)?.startsWith("py:") == true }
                .minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - center) }
                ?.index ?: 0
        }
    }

    // Vista previa sin sonido de la tarjeta del centro (al dejar de deslizar)
    LaunchedEffect(state) {
        snapshotFlow { centered to state.isScrollInProgress }.collectLatest { (index, moving) ->
            feed.position = index
            val now = feed.items
            if (moving) {
                com.silva.vidtube.player.PreviewPlayer.request(context, null)
                return@collectLatest
            }
            val url = now.getOrNull(index)?.video?.url ?: return@collectLatest
            com.silva.vidtube.player.PreviewPlayer.prefetch(
                context, now.drop(index).take(3).map { it.video.url },
            )
            kotlinx.coroutines.delay(700)
            com.silva.vidtube.player.PreviewPlayer.request(context, url)
        }
    }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) com.silva.vidtube.player.PreviewPlayer.release()
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            com.silva.vidtube.player.PreviewPlayer.stop()
        }
    }

    LazyRow(
        state = state,
        flingBehavior = fling,
        contentPadding = PaddingValues(horizontal = sidePad),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        itemsIndexed(items, key = { _, p -> "py:" + p.video.url }) { i, p ->
            // Cerca del final llegan más: el carrusel no se acaba
            if (i >= items.size - 4) LaunchedEffect(items.size) { feed.loadMore() }
            ForYouCard(
                p, cardW, state, "py:" + p.video.url,
                onPlay = { com.silva.vidtube.player.PreviewPlayer.stop(); onVideo(p.video) },
                onChannel = onChannel,
            )
        }
        if (feed.loading) {
            item("py_loading") {
                Box(
                    Modifier.width(cardW).aspectRatio(16f / 9f)
                        .clip(RoundedCornerShape(18.dp)).background(VColors.Chip)
                )
            }
        }
    }
}

@Composable
private fun CarouselSkeleton(cardW: Dp, sidePad: Dp) {
    Row(
        Modifier.fillMaxWidth().padding(start = sidePad),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(2) {
            Box(
                Modifier.width(cardW).aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(18.dp)).background(VColors.Chip)
            )
        }
    }
}

/** Tarjeta del carrusel: miniatura grande con el título encima y por qué te la recomendamos. */
@Composable
private fun ForYouCard(
    pick: HomeMix.Pick,
    width: Dp,
    state: androidx.compose.foundation.lazy.LazyListState,
    key: String,
    onPlay: () -> Unit,
    onChannel: (String) -> Unit,
) {
    val v = pick.video
    Box(
        Modifier
            .width(width)
            .aspectRatio(16f / 9f)
            // Estilo Expo: todo se calcula al dibujar (deslizar no vuelve a armar la tarjeta)
            .graphicsLayer {
                val off = state.expoOffset(key)
                val f = kotlin.math.abs(off)
                val scale = 1f - EXPO_SHRINK * f
                scaleX = scale
                scaleY = scale
                // Se acerca al centro lo que encoge: el espacio entre tarjetas no crece
                translationX = -off * size.width * EXPO_SHRINK / 2f
            }
            .clip(RoundedCornerShape(18.dp))
            .background(VColors.Chip)
            .clickable(onClickLabel = "Reproducir ${v.title}", onClick = onPlay)
    ) {
        coil.compose.AsyncImage(
            model = v.thumbnail,
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        // La misma imagen en gris encima, más visible cuanto más lejos del centro
        coil.compose.AsyncImage(
            model = v.thumbnail,
            contentDescription = null,
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            colorFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(GRAY),
            modifier = Modifier.fillMaxSize().graphicsLayer { alpha = kotlin.math.abs(state.expoOffset(key)) },
        )
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = 0.45f * kotlin.math.abs(state.expoOffset(key)) }
                .background(Color.Black)
        )
        PreviewSurface(v.url)
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    0f to Color.Transparent, 0.42f to Color.Transparent,
                    0.75f to VColors.Scrim.copy(alpha = 0.74f), 1f to VColors.Scrim.copy(alpha = 0.95f),
                )
            )
        )
        Column(
            Modifier.align(Alignment.BottomStart)
                .graphicsLayer { alpha = 1f - 0.6f * kotlin.math.abs(state.expoOffset(key)) }
                .padding(start = 14.dp, end = 14.dp, bottom = 12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.AutoAwesome, null, tint = Color(0xFFFF875E), modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    pick.reason,
                    color = Color(0xFFFFB39E),
                    style = VType.Label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                v.title,
                color = Color.White,
                style = VType.Title.copy(fontSize = 17.sp, lineHeight = 22.sp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                joinDot(v.channelName, viewsText(v.views), v.uploaded, durationText(v.durationSec).ifEmpty { null }),
                color = Color(0xFFD4D8E0),
                style = VType.Meta,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(enabled = v.channelUrl != null) { v.channelUrl?.let(onChannel) },
            )
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(6.dp)
                .clip(CircleShape).background(Color(0x66000000))
        ) {
            VideoMenu(v, onChannel)
        }
    }
}

/** Cuánto encoge una tarjeta de los lados en el estilo Expo. */
private const val EXPO_SHRINK = 0.16f

private val GRAY = androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0f) }

/**
 * Dónde está la tarjeta respecto del centro del carrusel: 0 en el centro, -1 una tarjeta a la
 * izquierda, 1 una a la derecha (y más allá, igual 1). Solo lee la posición del carrusel.
 */
private fun androidx.compose.foundation.lazy.LazyListState.expoOffset(key: Any): Float {
    val info = layoutInfo
    val item = info.visibleItemsInfo.firstOrNull { it.key == key } ?: return 1f
    val center = (info.viewportStartOffset + info.viewportEndOffset) / 2f
    val itemCenter = item.offset + item.size / 2f
    return ((itemCenter - center) / (item.size + 1f)).coerceIn(-1f, 1f)
}
