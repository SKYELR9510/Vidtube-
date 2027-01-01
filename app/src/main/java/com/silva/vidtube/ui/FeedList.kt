package com.silva.vidtube.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.background
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import com.silva.vidtube.data.ChannelItem
import com.silva.vidtube.data.FeedEntry
import com.silva.vidtube.data.VideoItem

/** Lo que el Inicio agrega a la lista (en otras pantallas no se usa). */
class HomeTools(
    /** Fila de Shorts que se intercala en la lista. */
    val shorts: List<VideoItem> = emptyList(),
    val onShort: (VideoItem, List<VideoItem>) -> Unit = { _, _ -> },
    val onAllShorts: () -> Unit = {},
)

@Composable
fun FeedList(
    paged: Paged,
    onVideo: (VideoItem) -> Unit,
    onChannel: (String) -> Unit,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    showChannelAvatar: Boolean = true,
    emptyTitle: String = "No hay nada por aquí",
    emptySubtitle: String = "",
    header: (LazyListScope.() -> Unit)? = null,
    /** Cuántos de los primeros elementos ya se muestran en el encabezado (destacado, tendencias). */
    skip: Int = 0,
    /** Inicio: «No me interesa», fila de Shorts y vista previa sin sonido. */
    home: HomeTools? = null,
    /** Filtro en pantalla (Buscar: tipo, duración, fecha). filterKey cambia cuando cambia el filtro. */
    filter: ((FeedEntry) -> Boolean)? = null,
    filterKey: Any? = null,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val columns = videoColumns()
    // Adelantamos la información de los primeros videos: al tocarlos empiezan casi al instante
    val firstVideos = paged.items.asSequence().filterIsInstance<FeedEntry.Video>().take(2).map { it.video.url }.toList()
    LaunchedEffect(firstVideos) {
        kotlinx.coroutines.delay(800)
        // Con el celular caliente o ahorrando batería no se adelanta nada
        if (com.silva.vidtube.data.DeviceLoad.busy()) return@LaunchedEffect
        firstVideos.forEach { com.silva.vidtube.data.Repository.warm(it) }
    }
    // «No me interesa» / «No recomendar este canal» (solo en el Inicio)
    val hidden by com.silva.vidtube.data.HomePrefs.hidden.collectAsState()
    val blocked by com.silva.vidtube.data.HomePrefs.blocked.collectAsState()
    // Mixes y conciertos con el audio cortado por derechos: se revisan en segundo plano y se
    // ocultan en todas las listas. En el Inicio, un mix largo aparece recién cuando se revisó.
    val mutedAudio by com.silva.vidtube.data.AudioCheck.muted.collectAsState()
    val clearedAudio by com.silva.vidtube.data.AudioCheck.cleared.collectAsState()
    // Videos con restricción de edad (YouTube pide iniciar sesión): no se muestran en ninguna lista
    val unplayable by com.silva.vidtube.data.Unplayable.hidden.collectAsState()
    /** Lo que se acaba de quitar: deja un aviso con «Deshacer» en su lugar. */
    val justRemoved = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    // Se recalculan solo cuando cambia la lista (no en cada recomposición)
    val items = paged.items
    val shown = androidx.compose.runtime.remember(items, skip, hidden, blocked, mutedAudio, clearedAudio, unplayable, home != null, filterKey) {
        val base = items.drop(skip).filter { e -> e !is FeedEntry.Video || e.video.url !in unplayable }
        val allowed = if (home == null) base.filter { e -> e !is FeedEntry.Video || e.video.url !in mutedAudio }
        else base.filter { e ->
            e !is FeedEntry.Video || e.key in justRemoved || (
                com.silva.vidtube.data.HomePrefs.allowed(e.video, hidden, blocked) &&
                    com.silva.vidtube.data.AudioCheck.ready(e.video, mutedAudio, clearedAudio)
                )
        }
        if (filter != null) allowed.filter(filter) else allowed
    }
    // Con un filtro puesto pueden quedar pocos resultados: se piden más páginas solas (hasta 5)
    if (filter != null) {
        var autoPages by androidx.compose.runtime.remember(filterKey) { androidx.compose.runtime.mutableIntStateOf(0) }
        LaunchedEffect(filterKey, items.size, paged.loading) {
            if (shown.size < 8 && paged.canLoadMore && !paged.loading && autoPages < 5) {
                autoPages++
                paged.loadMore()
            }
        }
    }
    // Se revisan los de la lista (también los que el Inicio aún no muestra por estar sin revisar)
    LaunchedEffect(items, skip) {
        com.silva.vidtube.data.AudioCheck.enqueue(
            items.drop(skip).filterIsInstance<FeedEntry.Video>().take(40).map { it.video },
            first = true,
        )
    }
    val rows = androidx.compose.runtime.remember(shown, columns) { if (columns > 1) feedRows(shown, columns) else emptyList() }
    val shortsAt = if (columns <= 1) 5 else 2
    val previews = home != null && columns <= 1

    // Vista previa: el video que pasa por el centro se reproduce sin sonido, también mientras
    // deslizas (no hace falta detenerse). Los que vienen detrás se preparan de uno en uno.
    if (previews) {
        LaunchedEffect(state, shown) {
            androidx.compose.runtime.snapshotFlow {
                val info = state.layoutInfo
                val center = (info.viewportStartOffset + info.viewportEndOffset) / 2
                val videos = info.visibleItemsInfo.filter { (it.key as? String)?.startsWith("v:") == true }
                val mid = videos.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - center) }
                    ?.takeIf { it.offset < center && it.offset + it.size > center - it.size / 3 }
                val midKey = mid?.key as? String
                // Los siguientes: el del centro y los que están por llegar
                // (2 por adelantado: con 3 se preparaban videos que casi nunca se llegan a ver)
                val ahead = videos.filter { mid == null || it.index >= mid.index }.map { it.key as String }.take(2)
                midKey to ahead
            }.collectLatest { (key, ahead) ->
                val ok = { k: String -> k !in justRemoved }
                // Lista inicial cargando: primero lo que estás esperando
                if (paged.loading && paged.items.isEmpty()) return@collectLatest
                com.silva.vidtube.player.PreviewPlayer.prefetch(context, ahead.filter(ok).map { it.removePrefix("v:") })
                // Pausa corta: si pasas volando por encima de un video no se intenta reproducir
                kotlinx.coroutines.delay(250)
                val url = key?.takeIf(ok)?.removePrefix("v:")
                com.silva.vidtube.player.PreviewPlayer.request(context, url)
            }
        }
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        androidx.compose.runtime.DisposableEffect(lifecycle) {
            val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
                if (e == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) com.silva.vidtube.player.PreviewPlayer.release()
            }
            lifecycle.addObserver(obs)
            onDispose {
                lifecycle.removeObserver(obs)
                com.silva.vidtube.player.PreviewPlayer.stop()
            }
        }
    }

    val entryView: @Composable (FeedEntry) -> Unit = { entry ->
        val removed = justRemoved[entry.key]
        if (home != null && removed != null && entry is FeedEntry.Video) {
            RemovedNotice(removed) {
                justRemoved.remove(entry.key)
                com.silva.vidtube.data.HomePrefs.unhideVideo(entry.video.url)
                entry.video.channelUrl?.let { com.silva.vidtube.data.HomePrefs.unblockChannel(it) }
            }
        } else if (home != null && entry is FeedEntry.Video) {
            VideoCard(
                entry.video,
                onClick = { com.silva.vidtube.player.PreviewPlayer.stop(); onVideo(entry.video) },
                onChannel = onChannel,
                showChannelAvatar = showChannelAvatar,
                reason = entry.reason,
                preview = previews,
                onHide = {
                    com.silva.vidtube.player.PreviewPlayer.stop()
                    justRemoved[entry.key] = "Quitamos este video de tu Inicio."
                    com.silva.vidtube.data.HomePrefs.hideVideo(entry.video.url)
                },
                onBlockChannel = {
                    com.silva.vidtube.player.PreviewPlayer.stop()
                    val ch = entry.video.channelUrl ?: return@VideoCard
                    justRemoved[entry.key] = "Ya no te recomendaremos videos de ${entry.video.channelName}."
                    com.silva.vidtube.data.HomePrefs.blockChannel(ch, entry.video.channelName)
                },
            )
        } else {
            FeedEntryView(entry, onVideo, onChannel, showChannelAvatar)
        }
    }

    LazyColumn(modifier.fillMaxSize(), state = state) {
        header?.invoke(this)
        val shelf = home != null && home.shorts.size >= 2
        if (columns <= 1) {
            val cut = if (shelf) minOf(shortsAt, shown.size) else shown.size
            val before = shown.subList(0, cut)
            val after = shown.subList(cut, shown.size)
            itemsIndexed(before, key = { _, e -> e.key }) { i, entry ->
                if (i >= shown.size - 4 && paged.canLoadMore) LaunchedEffect(items.size) { paged.loadMore() }
                entryView(entry)
            }
            if (shelf && shown.isNotEmpty()) item("shorts_shelf") { ShortsShelf(home!!) }
            itemsIndexed(after, key = { _, e -> e.key }) { i, entry ->
                if (i + cut >= shown.size - 4 && paged.canLoadMore) LaunchedEffect(items.size) { paged.loadMore() }
                entryView(entry)
            }
        } else {
            // Tablet: cuadrícula de videos (los canales ocupan toda la fila)
            val cut = if (shelf) minOf(shortsAt, rows.size) else rows.size
            val rowView: @Composable (List<FeedEntry>) -> Unit = { row ->
                if (row.size == 1 && row[0] is FeedEntry.Channel) {
                    entryView(row[0])
                } else {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                        row.forEach { e -> Box(Modifier.weight(1f)) { entryView(e) } }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            itemsIndexed(rows.subList(0, cut), key = { _, r -> r.first().key }) { i, row ->
                if (i >= rows.size - 2 && paged.canLoadMore) LaunchedEffect(items.size) { paged.loadMore() }
                rowView(row)
            }
            if (shelf && rows.isNotEmpty()) item("shorts_shelf") { ShortsShelf(home!!) }
            itemsIndexed(rows.subList(cut, rows.size), key = { _, r -> r.first().key }) { i, row ->
                if (i + cut >= rows.size - 2 && paged.canLoadMore) LaunchedEffect(items.size) { paged.loadMore() }
                rowView(row)
            }
        }
        when {
            paged.loading && !paged.refreshing && items.isEmpty() -> item("loading") { SkeletonFeed() }
            paged.loading && !paged.refreshing -> item("loading") { LoadingView() }
            paged.error != null && items.isEmpty() -> item("error") {
                ErrorView(paged.error ?: "", onRetry = { paged.refresh() })
            }
            paged.loaded && items.isEmpty() -> item("empty") { EmptyView(emptyTitle, emptySubtitle) }
            filter != null && paged.loaded && shown.isEmpty() -> item("empty_filter") {
                EmptyView("Nada con estos filtros", "Prueba con otro filtro o quítalos.")
            }
        }
    }
}

/** Fila de Shorts del Inicio (tarjetas verticales que abren la pestaña Shorts en ese video). */
@Composable
internal fun ShortsShelf(home: HomeTools, title: String = "Shorts") {
    Column(Modifier.fillMaxWidth().padding(bottom = VSpace.md)) {
        Row(
            Modifier.fillMaxWidth().padding(start = VSpace.md, end = VSpace.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(androidx.compose.material.icons.Icons.Filled.Bolt, null, tint = VColors.Coral, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(6.dp))
            Text(title, color = VColors.Text, style = VType.Headline, modifier = Modifier.weight(1f))
            androidx.compose.material3.TextButton(onClick = home.onAllShorts) {
                Text("Ver todos", color = VColors.Secondary)
            }
        }
        androidx.compose.foundation.lazy.LazyRow(
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = VSpace.sm),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        ) {
            items(home.shorts.size, key = { "short:" + home.shorts[it].url }) { i ->
                val v = home.shorts[i]
                Box(
                    Modifier
                        .width(150.dp)
                        .aspectRatio(9f / 16f)
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                        .background(VColors.Chip)
                        .clickable { home.onShort(v, home.shorts) },
                ) {
                    coil.compose.AsyncImage(
                        model = v.thumbnail, contentDescription = v.title,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        Modifier.fillMaxSize().background(
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                0.55f to androidx.compose.ui.graphics.Color.Transparent,
                                1f to androidx.compose.ui.graphics.Color(0xCC000000),
                            )
                        )
                    )
                    Text(
                        v.title,
                        color = androidx.compose.ui.graphics.Color.White,
                        style = VType.Meta.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
                    )
                }
            }
        }
    }
}

/** Aviso que queda en el lugar del video quitado, con opción de deshacer. */
@Composable
private fun RemovedNotice(text: String, onUndo: () -> Unit) {
    Row(
        Modifier
            .padding(horizontal = VSpace.sm, vertical = VSpace.xs)
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .background(VColors.Surface)
            .padding(start = VSpace.md, end = VSpace.xs, top = VSpace.xs, bottom = VSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = VColors.Secondary, style = VType.Meta, modifier = Modifier.weight(1f))
        androidx.compose.material3.TextButton(onClick = onUndo) {
            Text("Deshacer", color = VColors.Text, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun FeedEntryView(entry: FeedEntry, onVideo: (VideoItem) -> Unit, onChannel: (String) -> Unit, showChannelAvatar: Boolean) {
    when (entry) {
        is FeedEntry.Video -> VideoCard(
            entry.video,
            onClick = { onVideo(entry.video) },
            onChannel = onChannel,
            showChannelAvatar = showChannelAvatar,
            reason = entry.reason,
        )
        is FeedEntry.Channel -> ChannelEntry(entry.channel, onChannel)
    }
}

/** Agrupa los videos en filas de [columns]; cada canal va en su propia fila. */
internal fun feedRows(entries: List<FeedEntry>, columns: Int): List<List<FeedEntry>> {
    val rows = ArrayList<List<FeedEntry>>()
    var current = ArrayList<FeedEntry>()
    for (e in entries) {
        if (e is FeedEntry.Channel) {
            if (current.isNotEmpty()) { rows += current; current = ArrayList() }
            rows += listOf(e)
        } else {
            current += e
            if (current.size == columns) { rows += current; current = ArrayList() }
        }
    }
    if (current.isNotEmpty()) rows += current
    return rows
}

@Composable
private fun ChannelEntry(channel: ChannelItem, onChannel: (String) -> Unit) {
    ChannelResultRow(channel) { onChannel(channel.url) }
}
