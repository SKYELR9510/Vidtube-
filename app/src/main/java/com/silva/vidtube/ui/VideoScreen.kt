package com.silva.vidtube.ui

import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.automirrored.outlined.PlaylistAddCheck
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.foundation.border
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.BookmarkAdded
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.ZoomInMap
import androidx.compose.material.icons.outlined.ZoomOutMap
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material3.Switch
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwitchDefaults
import com.silva.vidtube.download.Downloads
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.outlined.Close
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.silva.vidtube.data.ChannelItem
import com.silva.vidtube.data.Comment
import com.silva.vidtube.data.FeedEntry
import com.silva.vidtube.data.Library
import com.silva.vidtube.data.Repository
import com.silva.vidtube.data.VideoItem
import com.silva.vidtube.data.bestImage
import com.silva.vidtube.data.toEntry
import com.silva.vidtube.player.NowPlaying
import com.silva.vidtube.player.PlayerHolder
import org.schabi.newpipe.extractor.stream.Description
import org.schabi.newpipe.extractor.stream.StreamInfo

/** Duración larga: "2h 49min" o "12 min". */
private fun longDuration(sec: Long): String? {
    if (sec <= 0) return null
    val h = sec / 3600
    val m = (sec % 3600) / 60
    return if (h > 0) "${h}h ${m}min" else "${m.coerceAtLeast(1)} min"
}

/** Hoja de calidad: se abre desde el ⚙ del reproductor o desde la fila de acciones. */
private val qualitySheet = mutableStateOf(false)

fun Context.findActivity(): Activity? {
    var c = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** Pantalla del video abierto (reproductor arriba, detalles y relacionados abajo). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoScreen(
    state: NowPlaying.State,
    onChannel: (String) -> Unit,
) {
    val context = LocalContext.current
    val activity = context.findActivity()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var fullscreenRequested by rememberSaveable { mutableStateOf(false) }
    // En celular girar a horizontal = pantalla completa; en tablet se usa el botón
    val tablet = isTablet()
    val fullscreen = fullscreenRequested || (isLandscape && !tablet)
    val wide = Adaptive.twoPane(LocalConfiguration.current.screenWidthDp)
    val playerState = rememberPlayerUiState()

    // La pantalla encendida mientras se reproduce la maneja PlayerSurface (normal, pantalla completa y Shorts)

    fun toggleFullscreen() {
        if (fullscreen) {
            fullscreenRequested = false
            activity?.requestedOrientation =
                if (tablet) ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        } else {
            fullscreenRequested = true
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    // «Ver película» pide abrir directo en pantalla completa
    val wantFull by NowPlaying.wantFullscreen.collectAsState()
    LaunchedEffect(wantFull) {
        if (wantFull) {
            NowPlaying.wantFullscreen.value = false
            if (!fullscreen) toggleFullscreen()
        }
    }

    // Ocultar barras del sistema en pantalla completa
    DisposableEffect(fullscreen) {
        val window = activity?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            if (fullscreen) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {}
    }
    DisposableEffect(Unit) {
        onDispose {
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            activity?.window?.let {
                WindowCompat.getInsetsController(it, it.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    BackHandler {
        if (fullscreen) toggleFullscreen() else NowPlaying.minimize()
    }

    val upNext by NowPlaying.upNext.collectAsState()
    val badge = if (state.qualities.isNotEmpty()) qualityBadge(state.quality) else null
    // Ajustes del video (calidad, velocidad, silencios): para todo lo que no sea un directo
    val onQuality: (() -> Unit)? = if (!state.video.isLive && state.info != null) ({ qualitySheet.value = true }) else null

    if (fullscreen) {
        var zoom by rememberSaveable { mutableStateOf(false) }
        var showInfo by remember { mutableStateOf(false) }
        val info = state.info
        val likedList by Library.liked.collectAsState()
        val liked = likedList.any { it.url == state.video.url }
        val dislikedSet by Library.disliked.collectAsState()
        val disliked = state.video.url in dislikedSet
        val savedList by Library.watchLater.collectAsState()
        val saved = savedList.any { it.url == state.video.url }
        // Canal • duración • año
        val cinemaSubtitle = joinDot(
            state.video.channelName.ifBlank { info?.uploaderName },
            longDuration(info?.duration ?: state.video.durationSec),
            runCatching { info?.uploadDate?.offsetDateTime()?.year?.toString() }.getOrNull(),
        ).replace(" · ", " • ")
        // Modo cine: solo el video y los controles flotantes
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            PlayerSurface(Modifier.fillMaxSize(), useController = false, zoom = zoom)
            PlayerControls(
                fullscreen = true,
                title = state.video.title,
                qualityLabel = badge,
                onClose = { toggleFullscreen() },
                onFullscreen = { toggleFullscreen() },
                onQuality = onQuality,
                onPrevious = { NowPlaying.playPrevious(context) },
                onNext = if (upNext != null) ({ NowPlaying.playNext(context) }) else null,
                zoom = zoom,
                onZoom = { zoom = it },
                modifier = Modifier.fillMaxSize(),
                subtitle = cinemaSubtitle,
                onTitleClick = if (info != null) ({ showInfo = true }) else null,
                next = upNext,
                actions = {
                    // 👍 158 K | 👎
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(Color(0x33FFFFFF))
                            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(50)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier.clickable { Library.toggleLike(state.video) }
                                .padding(start = 18.dp, end = 12.dp, top = 9.dp, bottom = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp, "Me gusta",
                                tint = if (liked) VColors.Red else Color.White, modifier = Modifier.size(22.dp),
                            )
                            val likes = info?.likeCount ?: -1
                            if (likes >= 0) {
                                Spacer(Modifier.width(10.dp))
                                Text(compactNumber(likes + if (liked) 1 else 0), color = Color.White, style = VType.Headline, fontWeight = FontWeight.Medium)
                            }
                        }
                        Box(Modifier.width(1.dp).height(24.dp).background(Color(0x55FFFFFF)))
                        Box(
                            Modifier.clickable {
                                Library.toggleDislike(state.video)
                            }.padding(start = 12.dp, end = 18.dp, top = 9.dp, bottom = 9.dp)
                        ) {
                            Icon(
                                if (disliked) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown, "No me gusta",
                                tint = if (disliked) VColors.Red else Color.White, modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                    GlassPill(Icons.Outlined.Share, "Compartir") { shareUrl(context, state.video.title, state.video.url) }
                    GlassPill(
                        if (saved) Icons.AutoMirrored.Outlined.PlaylistAddCheck else Icons.AutoMirrored.Outlined.PlaylistAdd,
                        if (saved) "En tu lista" else "Agregar a lista",
                        tint = if (saved) VColors.Red else Color.White,
                    ) {
                        val added = Library.toggleWatchLater(state.video)
                        Toast.makeText(
                            context,
                            if (added) "Agregado a Ver más tarde" else "Quitado de Ver más tarde",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                },
            )
            val err = playerState.error
            // Mientras se recupera solo, no se muestra el error
            val recovering by NowPlaying.recovering.collectAsState()
            if (err != null && !state.loading && !recovering) ErrorOverlay(err) { NowPlaying.retry(context) }
        }
        if (qualitySheet.value) QualitySheet(state)
        if (showInfo && info != null) {
            ModalBottomSheet(
                onDismissRequest = { showInfo = false },
                sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = VColors.Surface,
            ) { DescriptionSheet(state.video, info) }
        }
        return
    }

    // Deslizar el video hacia abajo lo minimiza (sigue sonando en miniatura abajo)
    val dragScope = androidx.compose.runtime.rememberCoroutineScope()
    val dragY = remember { androidx.compose.animation.core.Animatable(0f) }
    // Modo ambiente: el fondo toma un brillo suave del color de la miniatura del video
    val ambientTarget by androidx.compose.runtime.produceState(Color.Transparent, state.video.thumbnail) {
        value = ambientColorOf(context, state.video.thumbnail) ?: Color.Transparent
    }
    val ambient by androidx.compose.animation.animateColorAsState(
        ambientTarget, androidx.compose.animation.core.tween(700), label = "ambiente",
    )
    val ambientAlpha = if (lightTheme.value) 0.16f else 0.34f
    Column(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                translationY = dragY.value
                val f = (dragY.value / size.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
                alpha = 1f - f * 0.6f
                scaleX = 1f - f * 0.15f
                scaleY = 1f - f * 0.15f
            }
            .background(VColors.Background)
            .background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    0f to ambient.copy(alpha = ambient.alpha * ambientAlpha),
                    0.55f to Color.Transparent,
                )
            )
            .statusBarsPadding()
    ) {
        val playerBox: @Composable () -> Unit = {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .background(Color.Black)
                .pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragEnd = {
                            dragScope.launch {
                                if (dragY.value > size.height * 0.6f) {
                                    NowPlaying.minimize()
                                    dragY.snapTo(0f)
                                } else {
                                    dragY.animateTo(0f)
                                }
                            }
                        },
                        onDragCancel = { dragScope.launch { dragY.animateTo(0f) } },
                    ) { change, amount ->
                        change.consume()
                        dragScope.launch { dragY.snapTo((dragY.value + amount).coerceAtLeast(0f)) }
                    }
                }
        ) {
            PlayerSurface(Modifier.fillMaxSize(), useController = false)
            PlayerControls(
                fullscreen = false,
                title = state.video.title,
                qualityLabel = badge,
                onClose = { NowPlaying.minimize() },
                onFullscreen = { toggleFullscreen() },
                onQuality = onQuality,
                onPrevious = { NowPlaying.playPrevious(context) },
                onNext = if (upNext != null) ({ NowPlaying.playNext(context) }) else null,
                modifier = Modifier.fillMaxSize(),
            )
            val err = playerState.error
            val recovering by NowPlaying.recovering.collectAsState()
            if (err != null && !state.loading && !recovering) {
                ErrorOverlay(err) { NowPlaying.retry(context) }
            }
        }

        }
        val details: @Composable () -> Unit = {
        when {
            state.loading -> SkeletonVideoDetails()
            state.error != null -> ErrorView(state.error, onRetry = { NowPlaying.retry(context) })
            state.info != null -> VideoDetails(state, state.info, onChannel, showRelated = !wide)
            else -> DirectLinkDetails(state.video)
        }
        }
        if (wide) {
            // Pantalla ancha (tablet horizontal): video y detalles a la izquierda, sugeridos a la derecha
            Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxSize()) {
                    playerBox()
                    details()
                }
                val info = state.info
                if (info != null && !state.loading) {
                    RelatedPane(info, onChannel, Modifier.width(400.dp).fillMaxSize())
                }
            }
        } else {
            playerBox()
            details()
        }
    }
}

/**
 * Sugeridos del video sin los mixes y conciertos con partes calladas por derechos de autor.
 * Un mix largo aparece recién cuando se revisó (se revisan primero los de esta lista).
 */
@Composable
private fun rememberRelated(info: StreamInfo): List<com.silva.vidtube.data.VideoItem> {
    val all = remember(info) {
        info.relatedItems.mapNotNull { it.toEntry() }.filterIsInstance<FeedEntry.Video>().map { it.video }
    }
    LaunchedEffect(all) { com.silva.vidtube.data.AudioCheck.enqueue(all.take(20), first = true) }
    val muted by com.silva.vidtube.data.AudioCheck.muted.collectAsState()
    val cleared by com.silva.vidtube.data.AudioCheck.cleared.collectAsState()
    val unplayable by com.silva.vidtube.data.Unplayable.hidden.collectAsState()
    return remember(all, muted, cleared, unplayable) {
        all.filter { it.url !in unplayable && com.silva.vidtube.data.AudioCheck.ready(it, muted, cleared) }
    }
}

/** Columna de sugeridos junto al video (pantallas anchas). */
@Composable
private fun RelatedPane(info: StreamInfo, onChannel: (String) -> Unit, modifier: Modifier) {
    val context = LocalContext.current
    val related = rememberRelated(info)
    LazyColumn(modifier) {
        item("t") {
            Text(
                "A continuación",
                color = VColors.Text, style = VType.Headline, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 14.dp, top = 10.dp, bottom = 8.dp),
            )
        }
        // Columna lateral angosta: filas compactas (miniatura a la izquierda), como en YouTube
        items(related, key = { "side:" + it.url }) { v ->
            VideoRow(v, onClick = { NowPlaying.open(context, v) }, onChannel = onChannel)
        }
        item("bottom") { Spacer(Modifier.navigationBarsPadding().height(16.dp)) }
    }
}

@Composable
private fun ErrorOverlay(message: String, onRetry: () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(Color(0xCC090B12)).clickable(onClick = onRetry),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(message, color = Color.White, style = VType.Meta)
            Spacer(Modifier.height(8.dp))
            Text("Toca para reintentar", color = VColors.Secondary, style = VType.Meta)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoDetails(state: NowPlaying.State, info: StreamInfo, onChannel: (String) -> Unit, showRelated: Boolean = true) {
    val context = LocalContext.current
    val video = state.video
    var showDescription by remember { mutableStateOf(false) }
    var showComments by remember { mutableStateOf(false) }
    var showDownload by remember { mutableStateOf(false) }
    val settings by Library.settings.collectAsState()
    val upNext by NowPlaying.upNext.collectAsState()
    val watchLater by Library.watchLater.collectAsState()
    val saved = watchLater.any { it.url == video.url }

    var comments by remember(video.url) { mutableStateOf<List<Comment>?>(null) }
    var commentCount by remember(video.url) { mutableStateOf(-1) }
    // Si no cargan (conexión o YouTube) se dice así y se puede reintentar; no es lo mismo que «desactivados»
    var commentsFailed by remember(video.url) { mutableStateOf(false) }
    var commentsTry by remember(video.url) { mutableStateOf(0) }
    val snack = remember { SnackbarHostState() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    /** Aviso abajo con «Deshacer» (reemplaza a los Toast, que no se pueden revertir). */
    fun showNotice(message: String, undo: (() -> Unit)? = null) {
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            val r = snack.showSnackbar(message, actionLabel = if (undo != null) "Deshacer" else null, duration = SnackbarDuration.Short)
            if (r == SnackbarResult.ActionPerformed) undo?.invoke()
        }
    }
    LaunchedEffect(video.url, commentsTry) {
        // Primero que arranque el video: los comentarios no compiten con él por la conexión
        kotlinx.coroutines.withTimeoutOrNull(3_000) {
            while (com.silva.vidtube.player.PlayerHolder.playerOrNull?.playbackState != com.google.android.exoplayer2.Player.STATE_READY) {
                kotlinx.coroutines.delay(150)
            }
        }
        runCatching { Repository.comments(video.url) }
            .onSuccess { (list, count) ->
                comments = list
                commentCount = count
            }
            .onFailure { comments = emptyList(); commentsFailed = true }
    }

    val related = rememberRelated(info)
    val channel = ChannelItem(
        url = info.uploaderUrl ?: "",
        name = info.uploaderName ?: "",
        avatar = bestImage(info.uploaderAvatars, 68),
        subscribers = info.uploaderSubscriberCount,
    )

    val cols = videoColumns()
    Box(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.fillMaxSize()) {
        item("title") {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clickable { showDescription = true }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Text(
                    video.title,
                    color = VColors.Text,
                    style = VType.Title,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                // «...más» en el color del texto: se nota que la línea abre la descripción
                Text(
                    androidx.compose.ui.text.buildAnnotatedString {
                        append(joinDot(viewsText(video.views), video.uploaded))
                        append("  ")
                        pushStyle(androidx.compose.ui.text.SpanStyle(color = VColors.Text, fontWeight = FontWeight.SemiBold))
                        append("...más")
                        pop()
                    },
                    color = VColors.Secondary,
                    style = VType.Meta,
                )
            }
        }
        item("channel") {
            // Sin caja: la fila del canal va directo sobre el fondo, como el título
            Row(
                Modifier
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(enabled = channel.url.isNotEmpty()) { onChannel(channel.url) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Avatar(channel.avatar, channel.name, 42.dp)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            channel.name,
                            color = VColors.Text,
                            style = VType.Headline,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subs = compactSubs(channel.subscribers)
                        if (subs.isNotEmpty()) Text(subs, color = VColors.Secondary, style = VType.Meta)
                    }
                }
                if (channel.url.isNotEmpty()) SubscribeButton(channel)
            }
        }
        item("actions") {
            val likedList by Library.liked.collectAsState()
            val liked = likedList.any { it.url == video.url }
            val dislikedSet by Library.disliked.collectAsState()
            val disliked = video.url in dislikedSet
            LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item {
                    // Me gusta | No me gusta en una sola píldora
                    Row(
                        Modifier.clip(RoundedCornerShape(50)).background(VColors.Chip),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier.clickable {
                                val added = Library.toggleLike(video)
                                showNotice(if (added) "Agregado a Videos que me gustan" else "Quitado de Videos que me gustan") {
                                    Library.toggleLike(video)
                                }
                            }.padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                if (liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp, "Me gusta",
                                tint = if (liked) VColors.Red else VColors.Text, modifier = Modifier.size(18.dp),
                            )
                            if (info.likeCount >= 0) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    compactNumber(info.likeCount + if (liked) 1 else 0),
                                    color = VColors.Text, style = VType.Meta, fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                        Box(Modifier.width(1.dp).height(20.dp).background(VColors.Divider))
                        Box(
                            Modifier.clickable { Library.toggleDislike(video) }.padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 8.dp)
                        ) {
                            Icon(
                                if (disliked) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown, "No me gusta",
                                tint = if (disliked) VColors.Red else VColors.Text, modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
                item {
                    ActionChip("Compartir", Icons.Outlined.Share) { shareUrl(context, video.title, video.url) }
                }
                if (!video.isLive) {
                    item { ActionChip("Descargar", Icons.Outlined.Download) { showDownload = true } }
                }
                item {
                    ActionChip(
                        if (saved) "Guardado" else "Guardar",
                        if (saved) Icons.Outlined.BookmarkAdded else Icons.Outlined.BookmarkBorder,
                    ) {
                        val added = Library.toggleWatchLater(video)
                        showNotice(if (added) "Guardado en Ver más tarde" else "Quitado de Ver más tarde") {
                            Library.toggleWatchLater(video)
                        }
                    }
                }
                if (state.qualities.isNotEmpty() && !video.isLive) {
                    item {
                        ActionChip("Calidad ${state.quality}p", Icons.Outlined.Settings) { qualitySheet.value = true }
                    }
                }
            }
        }
        val chapterList = com.silva.vidtube.player.Chapters.from(info)
        if (chapterList.isNotEmpty()) {
            item("chapters") { ChaptersRow(chapterList, video.thumbnail) }
        }
        item("comments") {
            CommentsTeaser(comments, commentCount, commentsFailed) {
                if (commentsFailed) { comments = null; commentsFailed = false; commentsTry++ }
                else if (!comments.isNullOrEmpty()) showComments = true
            }
        }
        item("upnext") {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Reproducción automática", color = VColors.Text, style = VType.Body, fontWeight = FontWeight.Medium)
                    val next = upNext
                    Text(
                        when {
                            !settings.autoplay -> "Desactivada"
                            next != null -> "A continuación: ${next.title}"
                            else -> "No hay un video siguiente para este"
                        },
                        color = VColors.Secondary,
                        style = VType.Meta,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (upNext != null) {
                    IconButton(onClick = { NowPlaying.playNext(context) }) {
                        Icon(Icons.Outlined.SkipNext, "Siguiente", tint = VColors.Text)
                    }
                }
                Switch(
                    checked = settings.autoplay,
                    onCheckedChange = { v -> Library.updateSettings { it.copy(autoplay = v) } },
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = VColors.Red),
                )
            }
        }
        item("queue") { QueueSection(onChannel) }
        if (showRelated) {
            if (cols <= 1) {
                items(related, key = { "rel:" + it.url }) { v ->
                    VideoCard(v, onClick = { NowPlaying.open(context, v) }, onChannel = onChannel)
                }
            } else {
                // Tablet vertical: sugeridos en cuadrícula
                items(related.chunked(cols), key = { "rel:" + it.first().url }) { row ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                        row.forEach { v ->
                            Box(Modifier.weight(1f)) { VideoCard(v, onClick = { NowPlaying.open(context, v) }, onChannel = onChannel) }
                        }
                        repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
        item("bottom") { Spacer(Modifier.navigationBarsPadding().height(16.dp)) }
    }
    SnackbarHost(snack, Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) { data ->
        Snackbar(data, containerColor = VColors.Raise, contentColor = VColors.Text, actionColor = VColors.Coral)
    }
    }

    if (showDescription) {
        ModalBottomSheet(
            onDismissRequest = { showDescription = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = VColors.Surface,
        ) {
            DescriptionSheet(video, info)
        }
    }
    if (showComments) {
        ModalBottomSheet(
            onDismissRequest = { showComments = false },
            containerColor = VColors.Surface,
        ) {
            CommentsList(comments.orEmpty(), commentCount)
        }
    }
    if (showDownload) {
        val options = remember(info) { Downloads.options(info) }
        ModalBottomSheet(
            onDismissRequest = { showDownload = false },
            containerColor = VColors.Surface,
        ) {
            Column(Modifier.padding(bottom = 24.dp)) {
                Text(
                    "Descargar",
                    color = VColors.Text,
                    style = VType.Headline,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                if (options.isEmpty()) {
                    Text(
                        "Este video no tiene formatos descargables.",
                        color = VColors.Secondary,
                        style = VType.Body,
                        modifier = Modifier.padding(20.dp),
                    )
                }
                options.forEach { opt ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                Downloads.enqueue(context, info, opt)
                                showDownload = false
                                showNotice("Descargando… lo encuentras en Biblioteca › Descargas")
                            }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (opt.isAudioOnly) Icons.Outlined.MusicNote else Icons.Outlined.Movie,
                            null,
                            tint = VColors.Text,
                            modifier = Modifier.size(22.dp),
                        )
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(opt.label, color = VColors.Text, style = VType.Body)
                            Text(opt.detail, color = VColors.Secondary, style = VType.Meta)
                        }
                    }
                }
            }
        }
    }
    if (qualitySheet.value) QualitySheet(state)
}

/**
 * Tu cola: se arma sola con lo relacionado a lo que ves y nunca se acaba.
 * Tocar un video lo reproduce ya; la X lo quita. «Reproducir después» (menú ⋮) agrega los tuyos primero.
 */
@Composable
private fun QueueSection(onChannel: (String) -> Unit) {
    val context = LocalContext.current
    val queue by com.silva.vidtube.player.AutoQueue.items.collectAsState()
    var expanded by rememberSaveable { mutableStateOf(false) }
    if (queue.isEmpty()) return
    val shown = if (expanded) queue else queue.take(3)
    Column(
        Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth()
            .clip(RoundedCornerShape(16.dp)).background(VColors.Card).padding(vertical = 8.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Tu cola", color = VColors.Text, style = VType.Headline, fontWeight = FontWeight.Bold)
                Text("Se llena sola con lo que estás viendo · ${queue.size} videos", color = VColors.Secondary, style = VType.Meta)
            }
            if (queue.any { !it.mine }) {
                TextButton(onClick = { com.silva.vidtube.player.AutoQueue.clearAuto() }) {
                    Text("Rehacer", color = VColors.Secondary, style = VType.Meta)
                }
            }
        }
        shown.forEachIndexed { i, e ->
            Row(
                Modifier.fillMaxWidth()
                    .clickable {
                        // Se abre justo el que tocaste (la cola sigue desde él)
                        com.silva.vidtube.player.AutoQueue.moveToFront(e.video.url)
                        NowPlaying.open(context, e.video, expand = false)
                    }
                    .padding(start = 14.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(112.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(VColors.Chip)) {
                    coil.compose.AsyncImage(
                        model = e.video.thumbnail, contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                    )
                    if (i == 0) Text(
                        "Sigue", color = Color.White, style = VType.Label, fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.TopStart).padding(4.dp).clip(RoundedCornerShape(6.dp))
                            .background(VColors.CoralFill).padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.video.title, color = VColors.Text, style = VType.Meta, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        (if (e.mine) "Agregado por ti · " else "") + e.video.channelName,
                        color = VColors.Secondary, style = VType.Meta, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = { com.silva.vidtube.player.AutoQueue.remove(e.video.url) }) {
                    Icon(Icons.Outlined.Close, "Quitar de la cola", tint = VColors.Secondary, modifier = Modifier.size(20.dp))
                }
            }
        }
        if (queue.size > 3) {
            TextButton(onClick = { expanded = !expanded }, modifier = Modifier.padding(start = 6.dp)) {
                Text(if (expanded) "Ver menos" else "Ver toda la cola (${queue.size})", color = VColors.Text, style = VType.Meta)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QualitySheet(state: NowPlaying.State) {
    val context = LocalContext.current
    ModalBottomSheet(
        onDismissRequest = { qualitySheet.value = false },
        containerColor = VColors.Surface,
    ) {
        Column(Modifier.padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
            // Velocidad: se recuerda para el canal de este video
            val speed by NowPlaying.speed.collectAsState()
            val skipSilence by com.silva.vidtube.data.PlaybackPrefs.skipSilence.collectAsState()
            Text(
                "Velocidad",
                color = VColors.Text, style = VType.Headline, fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                com.silva.vidtube.data.PlaybackPrefs.SPEEDS.forEach { sp ->
                    val on = sp == speed
                    Text(
                        com.silva.vidtube.data.PlaybackPrefs.label(sp),
                        color = if (on) VColors.Background else VColors.Text,
                        style = VType.Body, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.clip(RoundedCornerShape(50))
                            .background(if (on) VColors.Text else VColors.Chip)
                            .clickable { NowPlaying.setSpeed(sp) }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
            }
            Text(
                if (state.video.channelName.isNotBlank()) "Se recuerda para ${state.video.channelName}: la próxima vez sus videos empiezan a esta velocidad."
                else "Se recuerda para este canal.",
                color = VColors.Secondary, style = VType.Meta,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            Row(
                Modifier.fillMaxWidth().clickable { NowPlaying.setSkipSilence(!skipSilence) }
                    .padding(horizontal = 20.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Saltar silencios", color = VColors.Text, style = VType.Body)
                    Text("Acelera las pausas largas (ideal para clases y podcasts)", color = VColors.Secondary, style = VType.Meta)
                }
                Switch(
                    checked = skipSilence, onCheckedChange = { NowPlaying.setSkipSilence(it) },
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = VColors.Red),
                )
            }
            if (state.qualities.isNotEmpty()) Text(
                "Calidad del video",
                color = VColors.Text,
                style = VType.Headline,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
            )
            state.qualities.forEach { q ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            NowPlaying.setQuality(context, q)
                            qualitySheet.value = false
                        }
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                ) {
                    Text(
                        "${q}p" + if (q == state.quality) "  ✓" else "",
                        color = if (q == state.quality) VColors.Red else VColors.Text,
                        style = VType.Body,
                    )
                }
            }
        }
    }
}

private fun compactSubs(n: Long) = if (n < 0) "" else compactNumber(n) + " suscriptores"

@Composable
private fun CommentsTeaser(comments: List<Comment>?, count: Int, failed: Boolean, onClick: () -> Unit) {
    // Sin caja: separado por divisores finos, como el resto de la página
    HorizontalDivider(color = VColors.Divider, modifier = Modifier.padding(horizontal = 12.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Comentarios", color = VColors.Text, style = VType.Headline, fontWeight = FontWeight.SemiBold)
            if (count > 0) {
                Spacer(Modifier.width(8.dp))
                Text(compactNumber(count.toLong()), color = VColors.Secondary, style = VType.Meta)
            }
        }
        Spacer(Modifier.height(8.dp))
        when {
            comments == null -> Text("Cargando…", color = VColors.Secondary, style = VType.Meta)
            failed -> Text("No se pudieron cargar. Toca para reintentar.", color = VColors.Secondary, style = VType.Meta)
            comments.isEmpty() -> Text(
                if (count == -1) "Los comentarios están desactivados." else "No hay comentarios.",
                color = VColors.Secondary,
                style = VType.Meta,
            )
            else -> {
                val c = comments.first()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(c.avatar, c.author, 24.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(c.text, color = VColors.Text, style = VType.Meta, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    HorizontalDivider(color = VColors.Divider, modifier = Modifier.padding(horizontal = 12.dp))
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun CommentsList(comments: List<Comment>, count: Int) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            if (count > 0) "Comentarios · ${compactNumber(count.toLong())}" else "Comentarios",
            color = VColors.Text,
            style = VType.Headline,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        HorizontalDivider(color = VColors.Divider)
        LazyColumn(Modifier.fillMaxWidth()) {
            items(comments) { c ->
                Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Avatar(c.avatar, c.author, 32.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        if (c.pinned) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.PushPin, null, tint = VColors.Secondary, modifier = Modifier.size(12.dp))
                                Text(" Fijado", color = VColors.Secondary, style = VType.Label)
                            }
                        }
                        Text(joinDot(c.author, c.date), color = VColors.Secondary, style = VType.Meta)
                        Spacer(Modifier.height(2.dp))
                        Text(c.text, color = VColors.Text, style = VType.Body)
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.ThumbUp, null, tint = VColors.Secondary, modifier = Modifier.size(14.dp))
                            Text(" ${c.likes}", color = VColors.Secondary, style = VType.Meta)
                            if (c.replies > 0) {
                                Text(
                                    "   ${c.replies} respuestas",
                                    color = VColors.Coral2,
                                    style = VType.Meta,
                                )
                            }
                        }
                    }
                }
            }
            item { Spacer(Modifier.navigationBarsPadding().height(24.dp)) }
        }
    }
}

@Composable
private fun DescriptionSheet(video: VideoItem, info: StreamInfo) {
    val desc = info.description
    val text = remember(desc) {
        if (desc.type() == Description.Type.HTML) {
            AnnotatedString.fromHtml(
                desc.content(),
                linkStyles = TextLinkStyles(style = SpanStyle(color = VColors.Coral2)),
            )
        } else {
            AnnotatedString(desc.content())
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .navigationBarsPadding()
    ) {
        Text("Descripción", color = VColors.Text, style = VType.Title, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text(video.title, color = VColors.Text, style = VType.Headline, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            if (info.likeCount >= 0) Stat(compactNumber(info.likeCount), "Me gusta")
            if (info.viewCount >= 0) Stat(compactNumber(info.viewCount), "Vistas")
            Stat(video.uploaded ?: "", "Publicado")
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text,
            color = VColors.Text,
            style = VType.Body,
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(VColors.Chip)
                .padding(12.dp)
                .fillMaxWidth(),
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Stat(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, color = VColors.Text, style = VType.Headline, fontWeight = FontWeight.Bold)
        Text(label, color = VColors.Secondary, style = VType.Meta)
    }
}

/** Barra del mini reproductor sobre el menú inferior. */
@Composable
fun MiniPlayer(state: NowPlaying.State) {
    val context = LocalContext.current
    val ui = rememberPlayerUiState()
    // Mini reproductor en tarjeta, acoplado sobre la barra inferior
    Column(
        Modifier
            .fillMaxWidth()
            .background(VColors.NavBar)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .background(VColors.Raise)
            .border(1.dp, VColors.Divider, androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
    ) {
        LinearProgressIndicator(
            progress = { ui.progress },
            color = VColors.Coral,
            trackColor = Color.Transparent,
            modifier = Modifier.fillMaxWidth().height(2.dp),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .height(58.dp)
                .clickable { NowPlaying.expand() },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.padding(start = 6.dp).width(92.dp).height(52.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(Color.Black)
            ) {
                // En el mini reproductor uno está navegando: la pantalla se apaga sola como siempre
                PlayerSurface(Modifier.fillMaxSize(), useController = false, keepAwake = false)
            }
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(
                    state.video.title.ifBlank { "Cargando…" },
                    color = VColors.Text,
                    style = VType.Meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    state.video.channelName,
                    color = VColors.Secondary,
                    style = VType.Meta,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = {
                val p = PlayerHolder.player(context)
                if (p.isPlaying) p.pause() else p.play()
            }) {
                Icon(
                    if (ui.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    if (ui.isPlaying) "Pausar" else "Reproducir",
                    tint = VColors.Text,
                )
            }
            IconButton(onClick = { NowPlaying.close(context) }) {
                Icon(Icons.Filled.Close, "Cerrar", tint = VColors.Text)
            }
        }
    }
}


/**
 * Color "ambiente" de un video: promedio de la miniatura (en pequeño), con el brillo y la
 * saturación ajustados para que se vea como una luz suave y no como una mancha.
 */
internal suspend fun ambientColorOf(context: Context, url: String?): Color? {
    if (url.isNullOrBlank()) return null
    return runCatching {
        val request = coil.request.ImageRequest.Builder(context)
            .data(url)
            .size(24)
            .allowHardware(false)
            .build()
        val result = coil.Coil.imageLoader(context).execute(request) as? coil.request.SuccessResult ?: return null
        val bmp = (result.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return null
        var r = 0L; var g = 0L; var b = 0L; var n = 0L
        for (y in 0 until bmp.height) for (x in 0 until bmp.width) {
            val c = bmp.getPixel(x, y)
            r += android.graphics.Color.red(c); g += android.graphics.Color.green(c); b += android.graphics.Color.blue(c); n++
        }
        if (n == 0L) return null
        val hsv = FloatArray(3)
        android.graphics.Color.RGBToHSV((r / n).toInt(), (g / n).toInt(), (b / n).toInt(), hsv)
        hsv[1] = (hsv[1] * 1.3f).coerceIn(0.25f, 0.8f)
        hsv[2] = 0.75f
        Color(android.graphics.Color.HSVToColor(hsv))
    }.getOrNull()
}

/** Fila de capítulos: tocar uno salta a ese momento. Resalta el que se está viendo. */
@Composable
private fun ChaptersRow(chapters: List<com.silva.vidtube.player.Chapter>, fallbackThumb: String?) {
    val context = LocalContext.current
    val player = remember { com.silva.vidtube.player.PlayerHolder.player(context) }
    var pos by remember { mutableStateOf(0L) }
    LaunchedEffect(player) {
        // El capítulo actual cambia cada varios minutos: con revisar cada 3 s sobra
        while (true) { pos = player.currentPosition; kotlinx.coroutines.delay(3_000) }
    }
    val currentStart = com.silva.vidtube.player.Chapters.at(chapters, pos)?.startMs
    Column(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp)) {
        Text(
            "Capítulos", color = VColors.Text, style = VType.Headline, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(chapters, key = { it.startMs }) { ch ->
                val active = ch.startMs == currentStart
                Column(
                    Modifier.width(150.dp).clip(RoundedCornerShape(10.dp))
                        .clickable(onClickLabel = "Ir a ${ch.title}") { player.seekTo(ch.startMs); pos = ch.startMs }
                ) {
                    coil.compose.AsyncImage(
                        model = ch.preview ?: fallbackThumb,
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(VColors.Card)
                            .then(if (active) Modifier.border(2.dp, VColors.Coral, RoundedCornerShape(10.dp)) else Modifier),
                    )
                    Text(
                        "${chapterClock(ch.startMs)} · ${ch.title}",
                        color = if (active) VColors.Text else VColors.Secondary,
                        style = VType.Meta,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp, start = 2.dp, end = 2.dp),
                    )
                }
            }
        }
    }
}

private fun chapterClock(ms: Long): String {
    val t = ms / 1000
    val h = t / 3600; val m = (t % 3600) / 60; val sec = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}

/** Información de un video de enlace propio o del panel: solo el nombre, sin mostrar enlaces. */
@Composable
private fun DirectLinkDetails(video: VideoItem) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
        Text(video.title, color = VColors.Text, style = VType.Title, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        if (video.isLive) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(VColors.Coral))
                Spacer(Modifier.width(6.dp))
                Text("EN VIVO", color = VColors.Coral, style = VType.Meta, fontWeight = FontWeight.Bold)
            }
        } else if (video.channelName.isNotBlank() && video.channelName != video.title &&
            !Regex("^[a-z0-9.-]+\\.[a-z]{2,}$", RegexOption.IGNORE_CASE).matches(video.channelName)
        ) {
            Text(video.channelName, color = VColors.Secondary, style = VType.Meta)
        }
    }
}
