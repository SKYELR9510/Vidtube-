package com.silva.vidtube.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChildCare
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Newspaper
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.SportsSoccer
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.silva.vidtube.data.ChannelItem
import com.silva.vidtube.data.FeedEntry
import com.silva.vidtube.data.Library
import com.silva.vidtube.data.LiveCheck
import com.silva.vidtube.data.PagedResult
import com.silva.vidtube.data.PanelChannel
import com.silva.vidtube.data.PanelLinks
import com.silva.vidtube.data.PanelTitle
import com.silva.vidtube.data.Repository
import com.silva.vidtube.data.VideoItem
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

// Secciones del Inicio completo (24 dic 2026): Novedades de tus canales, Top 10 de hoy,
// En vivo ahora, Películas y series de tu panel, Lo guardaste para después y Explorar categorías.
// Cada una usa datos que Vidtube ya tenía, sale solo si trae algo y se pide al llegar a ella.

/** Novedades de tus canales: lo último de tus suscripciones (sin Shorts ni directos). */
suspend fun loadSubsRow(): PagedResult {
    Library.awaitLoaded()
    val subs = Library.subscriptions.value.take(60)
    if (subs.isEmpty()) return PagedResult(emptyList(), null)
    val list = Repository.subscriptionFeed(subs).filter { !it.isShort && !it.isLive }
    return PagedResult(list.map { FeedEntry.Video(it, "De tus suscripciones") }, null)
}

/** En vivo ahora: directos de tus canales primero y después los directos del momento. */
suspend fun loadLiveRow(): PagedResult = coroutineScope {
    Library.awaitLoaded()
    val subs = Library.subscriptions.value.take(60)
    val mine = async {
        if (subs.isEmpty()) emptyList()
        else runCatching { Repository.subscriptionFeed(subs).filter { it.isLive } }.getOrDefault(emptyList())
    }
    val general = async { runCatching { Repository.kiosk("live").items }.getOrDefault(emptyList()) }
    val out = mine.await().map { FeedEntry.Video(it, "En vivo de tus canales") } +
        general.await().filter { it is FeedEntry.Video && it.video.isLive }
    PagedResult(out.distinctBy { it.key }, null)
}

/** «Ver todo» de Lo guardaste para después. */
fun watchLaterResult(): PagedResult =
    PagedResult(Library.watchLater.value.map { FeedEntry.Video(it, "En tu lista") }, null)

/** País de las tendencias, para el título del Top 10 (Vidtube siempre pide las de Perú). */
fun trendCountryName(): String = "Perú"

/** Fila de avatares de tus canales (abre el canal). */
@Composable
fun SubsAvatarsRow(subs: List<ChannelItem>, onChannel: (String) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.padding(bottom = VSpace.sm),
    ) {
        items(subs, key = { it.url }) { c ->
            Column(
                Modifier.width(64.dp).clip(RoundedCornerShape(12.dp))
                    .clickable(onClickLabel = "Abrir ${c.name}") { onChannel(c.url) },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                AsyncImage(
                    model = c.avatar, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.size(52.dp).clip(CircleShape).background(VColors.Chip)
                        .border(2.dp, VColors.Coral, CircleShape),
                )
                Text(
                    c.name, color = VColors.Secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/** Top 10: número grande con borde junto a cada miniatura (estilo ranking). */
@Composable
fun RankedShelf(videos: List<VideoItem>, onVideo: (VideoItem) -> Unit, onChannel: (String) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        itemsIndexed(videos, key = { _, v -> v.url }) { i, v ->
            // El número va a la izquierda, centrado con la miniatura y con su ancho propio
            // (el 10 entra entero); el título queda debajo de la miniatura, sin taparse
            Row(
                Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = "Reproducir ${v.title}") { onVideo(v) },
                verticalAlignment = Alignment.Top,
            ) {
                Box(Modifier.height(99.dp).padding(end = 6.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "${i + 1}",
                        style = TextStyle(
                            fontSize = 64.sp, lineHeight = 64.sp, fontWeight = FontWeight.Bold,
                            letterSpacing = (-2).sp, color = VColors.Muted,
                            drawStyle = Stroke(width = 4f, join = StrokeJoin.Round, cap = StrokeCap.Round),
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Column(Modifier.width(176.dp)) {
                    Thumbnail(v, Modifier.fillMaxWidth().height(99.dp), rounded = 12.dp, smallBadge = true)
                    Text(
                        v.title, color = VColors.Text, style = VType.Headline.copy(fontSize = 13.sp, lineHeight = 17.sp),
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = VSpace.xs),
                    )
                    Text(
                        v.channelName, color = VColors.Muted, style = VType.Meta, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(enabled = v.channelUrl != null) { v.channelUrl?.let(onChannel) },
                    )
                }
            }
        }
    }
}

/** Películas y series completas de YouTube (sin tráileres): se usan si tu panel aún no tiene títulos. */
suspend fun loadMoviesRow(): PagedResult = coroutineScope {
    val m = async { runCatching { loadChip("c:peliculas").items }.getOrDefault(emptyList()) }
    val s = async { runCatching { loadChip("c:series").items }.getOrDefault(emptyList()) }
    val a = ArrayDeque(m.await()); val b = ArrayDeque(s.await())
    val out = ArrayList<FeedEntry>()
    while (a.isNotEmpty() || b.isNotEmpty()) { a.removeFirstOrNull()?.let { out += it }; b.removeFirstOrNull()?.let { out += it } }
    PagedResult(out.distinctBy { it.key }, null)
}

/**
 * Canales de TV abierta del panel para «En vivo ahora»: tus favoritos y los nacionales primero.
 * Solo revisa los que muestra (a lo más 12) y oculta los que no tienen señal.
 */
@Composable
fun PanelLiveRow(onVideo: (VideoItem) -> Unit) {
    val context = LocalContext.current
    val panel by PanelLinks.channels.collectAsState()
    LaunchedEffect(Unit) { PanelLinks.refresh() }
    if (panel.isEmpty()) return
    val favs = remember { TvFavorites.load(context) }
    val pick = remember(panel, favs) {
        panel.sortedBy { if (it.key in favs) 0 else if (it.national) 1 else 2 }.take(12)
    }
    val live = remember { mutableStateMapOf<String, Boolean>().apply { putAll(TvLiveCache.live) } }
    val yt = remember { mutableStateMapOf<String, VideoItem?>().apply { putAll(TvLiveCache.ytLive) } }
    LaunchedEffect(pick) {
        if (TvLiveCache.isFresh()) return@LaunchedEffect
        val gate = Semaphore(4)
        coroutineScope {
            pick.forEach { c ->
                launch {
                    gate.withPermit {
                        val v = c.youtube?.let { Repository.channelLive(it) }
                        if (c.youtube != null) yt[c.youtube] = v
                        live[c.key] = v != null ||
                            (listOf(c.url) + c.backups).filter { it.isNotBlank() }.any { LiveCheck.isUp(it) }
                    }
                }
            }
        }
    }
    val shown = pick.filter { live[it.key] != false }.sortedBy { if (live[it.key] == true) 0 else 1 }
    if (shown.isEmpty()) return
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(bottom = VSpace.md),
    ) {
        items(shown, key = { it.key + it.url }) { c ->
            ChannelTile(c, live[c.key] == true, context) { openPanelChannel(c, c.youtube?.let { yt[it] }, context, onVideo) }
        }
    }
}

@Composable
private fun ChannelTile(c: PanelChannel, isLive: Boolean, context: Context, onPlay: () -> Unit) {
    Column(Modifier.width(150.dp).clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = "Ver ${c.name}", onClick = onPlay)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)).background(VColors.Raise),
        ) {
            val img = c.cover ?: c.logo
            if (img != null) {
                AsyncImage(
                    model = img, contentDescription = null,
                    contentScale = if (c.cover != null) ContentScale.Crop else ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(if (c.cover != null) 0.dp else 14.dp),
                )
            } else {
                Text(
                    c.name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold,
                    maxLines = 2, textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(8.dp),
                )
            }
            if (isLive) LiveBadge(Modifier.align(Alignment.TopStart).padding(6.dp))
        }
        Text(
            c.name, color = VColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp, start = 2.dp),
        )
        Text(c.category, color = VColors.Muted, style = VType.Meta, maxLines = 1, modifier = Modifier.padding(start = 2.dp))
    }
}

/** Películas y series de tu panel, lo último agregado primero (el panel ya las manda en ese orden). */
@Composable
fun PanelTitlesRow(titles: List<PanelTitle>, onMovie: (Long, Boolean) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(titles, key = { (if (it.tv) "s" else "m") + it.tmdbId }) { t ->
            PosterCard(t.asMovie(), width = 108.dp) { onMovie(t.tmdbId, t.tv) }
        }
    }
}

// ---------- Grupo 2 del Inicio completo (25 dic 2026): Música para ti, Porque te gusta…,
// Noticias de hoy y la fila de temporada ----------

/** Fila especial según la fecha en Lima (Navidad, Año Nuevo, Fiestas Patrias…). */
data class Season(val title: String, val subtitle: String, val query: String)

fun seasonFor(month: Int, day: Int): Season? = when {
    month == 12 && day <= 25 -> Season("Especial de Navidad", "Villancicos, películas y más para estas fiestas", "especial de navidad")
    (month == 12 && day >= 26) || (month == 1 && day <= 6) ->
        Season("Especial de Año Nuevo", "Música y fiesta para recibir el año", "mix año nuevo fiesta")
    month == 2 && day in 7..14 -> Season("Especial de San Valentín", "Canciones de amor para este día", "canciones de amor san valentín")
    month == 5 && day <= 14 -> Season("Especial del Día de la Madre", "Canciones y homenajes para mamá", "canciones para el día de la madre")
    month == 7 && day in 15..29 -> Season("Especial de Fiestas Patrias", "Música criolla y lo mejor del Perú", "fiestas patrias perú música criolla")
    month == 10 && day in 20..31 -> Season("Especial de Halloween", "Terror y misterio para estos días", "halloween terror")
    else -> null
}

fun seasonNow(): Season? {
    val d = java.time.LocalDate.now(java.time.ZoneId.of("America/Lima"))
    return seasonFor(d.monthValue, d.dayOfMonth)
}

/** Lo reciente del tema (y si hay poco, la búsqueda normal). */
suspend fun freshOrSearch(query: String, maxAgeDays: Long): PagedResult {
    val fresh = runCatching { Repository.freshSearch(query, maxAgeDays = maxAgeDays) }.getOrNull()
    return if (fresh == null || fresh.items.size < 8) Repository.search(query) else fresh
}

/** Lo más sonado en Perú (tendencias de música). */
suspend fun loadMusicRow(): PagedResult = Repository.kiosk("trending_music")

/** Noticias de hoy (la categoría Noticias: de los últimos días). */
suspend fun loadNewsRow(): PagedResult = loadChip("c:noticias")

private val MUSIC_WORDS = Regex(
    "(?i)official (music )?video|video oficial|videoclip|lyric|letra|audio oficial|official audio|\\bmix\\b|" +
        "remix|vevo|- topic|cumbia|salsa|reggaet|bachata|balada|rock|huayno|criolla|karaoke|ac[uú]stic",
)

/** ¿Parece música? (para «Escuchar de nuevo»). */
fun looksLikeMusic(v: VideoItem): Boolean =
    !v.isShort && !v.isLive && (isMix(v) || MUSIC_WORDS.containsMatchIn(v.title) || MUSIC_WORDS.containsMatchIn(v.channelName))
