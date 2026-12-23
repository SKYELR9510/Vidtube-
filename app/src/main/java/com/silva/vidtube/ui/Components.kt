package com.silva.vidtube.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.animation.core.animateFloat
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.silva.vidtube.data.ChannelItem
import com.silva.vidtube.data.Library
import com.silva.vidtube.data.VideoItem
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.Whatshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle

/** Barra superior simple (sin Scaffold anidado). */
@Composable
fun VTopBar(
    title: String? = null,
    onBack: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(VColors.Background)
            .statusBarsPadding()
            .height(56.dp)
            .padding(horizontal = VSpace.xxs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Atrás", tint = VColors.Text)
            }
        } else {
            Spacer(Modifier.width(VSpace.sm))
        }
        if (leading != null) leading()
        if (title != null) {
            Text(
                title,
                color = VColors.Text,
                style = VType.Title.copy(fontSize = 20.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = VSpace.xxs),
            )
        }
        Spacer(Modifier.weight(1f))
        actions()
    }
}

@Composable
fun Avatar(url: String?, name: String, size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(VColors.Raise),
        contentAlignment = Alignment.Center,
    ) {
        // La inicial queda debajo: se ve mientras carga la foto o si no hay foto
        Text(
            name.take(1).uppercase(),
            color = VColors.Secondary,
            fontSize = (size.value * 0.4f).sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
fun Thumbnail(video: VideoItem, modifier: Modifier = Modifier, rounded: Dp = 0.dp, smallBadge: Boolean = false) {
    Box(
        modifier
            .clip(RoundedCornerShape(rounded))
            .background(VColors.Chip)
    ) {
        AsyncImage(
            model = video.thumbnail,
            contentDescription = video.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        val progress = progressOf(video)
        val bottom = if (progress != null) 10.dp else 6.dp
        if (isMix(video)) MixBadge(smallBadge, Modifier.align(Alignment.BottomStart).padding(start = 6.dp, bottom = bottom))
        if (video.isLive) {
            LiveBadge(Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = bottom))
        } else {
            val duration = durationText(video.durationSec)
            if (duration.isNotEmpty()) {
                Text(
                    duration,
                    color = Color.White,
                    style = VType.Label.copy(fontSize = if (smallBadge) 11.sp else 12.sp),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 6.dp, bottom = bottom)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Color(0xCC07080B))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        // Barra coral con lo que ya viste del video
        if (progress != null) {
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color(0x66000000))) {
                Box(Modifier.fillMaxWidth(progress).height(4.dp).background(VColors.Coral))
            }
        }
    }
}

/** Insignia EN VIVO (la única etiqueta en mayúsculas: es la convención de la TV). */
@Composable
fun LiveBadge(modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(5.dp))
            .background(VColors.CoralFill)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(Color.White))
        Spacer(Modifier.width(4.dp))
        Text("EN VIVO", color = Color.White, style = VType.Label.copy(fontSize = 10.5.sp, letterSpacing = 0.4.sp))
    }
}

/** Parte del video que ya se vio (0..1), o null si no hay posición guardada. */
fun progressOf(video: VideoItem): Float? {
    if (video.isLive || video.durationSec <= 0) return null
    val pos = Library.position(video.url)
    if (pos <= 0) return null
    return (pos / 1000f / video.durationSec).coerceIn(0.02f, 1f)
}

/** Canal en gris claro y el resto (vistas, fecha) más apagado: se lee primero quién lo subió. */
@Composable
private fun metaLine(channel: String?, vararg rest: String?) = buildAnnotatedString {
    val tail = joinDot(*rest)
    if (!channel.isNullOrBlank()) {
        withStyle(SpanStyle(color = VColors.Secondary, fontWeight = FontWeight.Medium)) { append(channel) }
        if (tail.isNotEmpty()) append("  ·  ")
    }
    withStyle(SpanStyle(color = VColors.Muted)) { append(tail) }
}

/**
 * Por qué aparece este video en el Inicio. Ícono + texto discretos: el coral queda libre
 * para lo importante (reproducir, EN VIVO, progreso).
 */
@Composable
fun ReasonTag(reason: String, modifier: Modifier = Modifier) {
    val warn = reason.contains("sin verificar", ignoreCase = true)
    val icon: ImageVector = when {
        warn -> Icons.Outlined.VerifiedUser
        reason.startsWith("Tendencia") -> Icons.Outlined.Whatshot
        reason.contains("suscripciones", ignoreCase = true) -> Icons.Outlined.Subscriptions
        reason.startsWith("Parecido") -> Icons.Outlined.AutoAwesome
        reason.startsWith("Porque te interesa") -> Icons.Outlined.FavoriteBorder
        else -> Icons.Outlined.Info
    }
    val tint = if (warn) VColors.Warn else VColors.Muted
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(5.dp))
        Text(reason, color = tint, style = VType.Label.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Tarjeta grande de video. */
@Composable
fun VideoCard(
    video: VideoItem,
    onClick: () -> Unit,
    onChannel: ((String) -> Unit)?,
    showChannelAvatar: Boolean = true,
    reason: String? = null,
    /** Inicio: este video puede mostrar la vista previa sin sonido. */
    preview: Boolean = false,
    /** Inicio: «No me interesa» y «No recomendar este canal». */
    onHide: (() -> Unit)? = null,
    onBlockChannel: (() -> Unit)? = null,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(top = VSpace.xxs)
    ) {
        Column(Modifier.padding(horizontal = VSpace.sm).fillMaxWidth()) {
            // Mixes y conciertos largos: pila con momentos del mismo video asomando detrás
            if (isMix(video)) MixLayers(video, 14.dp)
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                Thumbnail(video, Modifier.fillMaxSize(), rounded = 14.dp)
                if (preview) PreviewSurface(video.url)
            }
        }
        // Mismo margen izquierdo que la miniatura: el avatar queda alineado con su borde
        Row(Modifier.padding(start = VSpace.sm, top = VSpace.sm, bottom = VSpace.lg)) {
            if (showChannelAvatar) {
                Avatar(
                    video.channelAvatar,
                    video.channelName,
                    36.dp,
                    Modifier.clickable(enabled = onChannel != null && video.channelUrl != null) {
                        video.channelUrl?.let { onChannel?.invoke(it) }
                    },
                )
                Spacer(Modifier.width(VSpace.sm))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    video.title,
                    color = VColors.Text,
                    style = VType.Headline,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(VSpace.xxs))
                Text(
                    metaLine(
                        if (showChannelAvatar) video.channelName else null,
                        viewsText(video.views),
                        video.uploaded,
                    ),
                    style = VType.Meta,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (reason != null) ReasonTag(reason, Modifier.padding(top = 6.dp))
            }
            VideoMenu(video, onChannel, onHide = onHide, onBlockChannel = onBlockChannel)
        }
    }
}

/** ¿Se muestra como pila? Mixes y conciertos largos (como las listas en YouTube). */
fun isMix(video: VideoItem): Boolean = com.silva.vidtube.data.AudioCheck.isCandidate(video)

/** Alto de la pila que asoma sobre la miniatura de un mix. */
val MixStackHeight = 14.dp

/**
 * Las dos capas que asoman detrás de la miniatura de un mix. En vez de bordes lisos (YouTube),
 * muestran momentos del mismo video (las imágenes que YouTube saca de su mitad y de su final).
 */
@Composable
fun MixLayers(video: VideoItem, rounded: Dp) {
    val id = com.silva.vidtube.data.SponsorBlock.videoId(video.url)
    val top = RoundedCornerShape(topStart = rounded, topEnd = rounded)
    Box(
        Modifier.padding(horizontal = 18.dp).fillMaxWidth().height(MixStackHeight / 2)
            .clip(top).background(Color(0xFF3A3F4C))
    ) {
        if (id != null) AsyncImage(
            model = "https://i.ytimg.com/vi/$id/hq3.jpg", contentDescription = null,
            contentScale = ContentScale.Crop, alpha = 0.55f, modifier = Modifier.fillMaxSize(),
        )
    }
    Box(
        Modifier.padding(horizontal = 9.dp).fillMaxWidth().height(MixStackHeight / 2)
            .clip(top).background(Color(0xFF5A6070))
    ) {
        if (id != null) AsyncImage(
            model = "https://i.ytimg.com/vi/$id/hq2.jpg", contentDescription = null,
            contentScale = ContentScale.Crop, alpha = 0.8f, modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun MixBadge(small: Boolean, modifier: Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(5.dp))
            .background(Color(0xCC07080B))
            .padding(horizontal = 5.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.AutoMirrored.Filled.PlaylistPlay, null, tint = Color.White,
            modifier = Modifier.size(if (small) 13.dp else 14.dp),
        )
        Spacer(Modifier.width(3.dp))
        Text("Mix", color = Color.White, style = VType.Label.copy(fontSize = if (small) 11.sp else 12.sp))
    }
}

/** Video sin sonido encima de la miniatura (aparece cuando ya hay imagen). */
@Composable
internal fun PreviewSurface(url: String) {
    val target by com.silva.vidtube.player.PreviewPlayer.target.collectAsState()
    val showing by com.silva.vidtube.player.PreviewPlayer.showing.collectAsState()
    if (target != url) return
    val visible = showing == url
    val alpha by androidx.compose.animation.core.animateFloatAsState(if (visible) 1f else 0f, label = "preview")
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx -> android.view.TextureView(ctx).also { com.silva.vidtube.player.PreviewPlayer.attach(it) } },
        onRelease = { com.silva.vidtube.player.PreviewPlayer.detach(it) },
        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)).graphicsLayer { this.alpha = alpha },
    )
    if (visible) {
        // Bocina: activa o quita el sonido aquí mismo, sin abrir el video
        val muted by com.silva.vidtube.player.PreviewPlayer.muted.collectAsState()
        Box(
            Modifier
                .size(48.dp)
                .clickable(onClickLabel = if (muted) "Activar sonido" else "Silenciar") { com.silva.vidtube.player.PreviewPlayer.toggleMute() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (muted) Icons.Filled.VolumeOff else Icons.Filled.VolumeUp,
                if (muted) "Activar sonido" else "Silenciar",
                tint = Color.White,
                modifier = Modifier.size(32.dp).clip(CircleShape).background(Color(0x99000000)).padding(6.dp),
            )
        }
    }
}

/** Fila compacta (historial, ver más tarde). */
@Composable
fun VideoRow(
    video: VideoItem,
    onClick: () -> Unit,
    onChannel: ((String) -> Unit)?,
    onRemove: (() -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = VSpace.md, top = VSpace.xs, bottom = VSpace.xs),
    ) {
        Thumbnail(video, Modifier.width(160.dp).aspectRatio(16f / 9f), rounded = 10.dp, smallBadge = true)
        Spacer(Modifier.width(VSpace.sm))
        Column(Modifier.weight(1f).padding(top = 2.dp)) {
            Text(
                video.title,
                color = VColors.Text,
                style = VType.Headline.copy(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(VSpace.xxs))
            Text(
                metaLine(video.channelName, viewsText(video.views)),
                style = VType.Meta,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        VideoMenu(video, onChannel, onRemove)
    }
}

@Composable
fun VideoMenu(
    video: VideoItem,
    onChannel: ((String) -> Unit)?,
    onRemove: (() -> Unit)? = null,
    onHide: (() -> Unit)? = null,
    onBlockChannel: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.MoreVert, "Más opciones", tint = VColors.Secondary, modifier = Modifier.size(20.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = VColors.Raise) {
            // Se consulta al abrir el menú (no en cada tarjeta de la lista)
            val saved = remember { Library.isInWatchLater(video.url) }
            val liked = remember { Library.isLiked(video.url) }
            DropdownMenuItem(
                text = { Text(if (saved) "Quitar de Mi lista" else "Guardar en Mi lista") },
                onClick = {
                    open = false
                    val added = Library.toggleWatchLater(video)
                    Toast.makeText(
                        context,
                        if (added) "Guardado en Mi lista (Ver más tarde)" else "Quitado de Mi lista",
                        Toast.LENGTH_SHORT
                    ).show()
                },
            )
            DropdownMenuItem(
                text = { Text(if (liked) "Quitar de Me gusta" else "Agregar a Me gusta") },
                onClick = {
                    open = false
                    val added = Library.toggleLike(video)
                    Toast.makeText(context, if (added) "Agregado a Videos que me gustan" else "Quitado de Videos que me gustan", Toast.LENGTH_SHORT).show()
                },
            )
            DropdownMenuItem(
                text = { Text("Compartir") },
                onClick = {
                    open = false
                    shareUrl(context, video.title, video.url)
                },
            )
            if (onChannel != null && video.channelUrl != null) {
                DropdownMenuItem(
                    text = { Text("Ir al canal") },
                    onClick = {
                        open = false
                        onChannel(video.channelUrl)
                    },
                )
            }
            if (!video.isLive && !video.isShort) {
                val ctx = LocalContext.current
                DropdownMenuItem(
                    text = { Text("Reproducir después") },
                    onClick = {
                        open = false
                        com.silva.vidtube.player.NowPlaying.playLater(ctx, video)
                        android.widget.Toast.makeText(ctx, "Agregado a tu cola", android.widget.Toast.LENGTH_SHORT).show()
                    },
                )
            }
            if (onHide != null) {
                DropdownMenuItem(
                    text = { Text("No me interesa") },
                    onClick = { open = false; onHide() },
                )
            }
            if (onBlockChannel != null && video.channelUrl != null) {
                DropdownMenuItem(
                    text = { Text("No recomendar este canal") },
                    onClick = { open = false; onBlockChannel() },
                )
            }
            if (onRemove != null) {
                DropdownMenuItem(
                    text = { Text("Quitar de la lista") },
                    onClick = {
                        open = false
                        onRemove()
                    },
                )
            }
        }
    }
}

@Composable
fun SubscribeButton(channel: ChannelItem, modifier: Modifier = Modifier) {
    val subs by Library.subscriptions.collectAsState()
    val subscribed = remember(subs, channel.url) { Library.isSubscribed(channel.url) }
    Button(
        onClick = { Library.toggleSubscription(channel) },
        colors = ButtonDefaults.buttonColors(
            containerColor = if (subscribed) VColors.Raise else VColors.CoralFill,
            contentColor = if (subscribed) VColors.Text else Color.White,
        ),
        contentPadding = PaddingValues(horizontal = VSpace.md),
        modifier = modifier.height(36.dp),
    ) {
        if (subscribed) {
            Icon(Icons.Filled.Check, null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            if (subscribed) "Suscrito" else "Suscribirse",
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
fun ChannelResultRow(channel: ChannelItem, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = VSpace.md, vertical = VSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(channel.avatar, channel.name, 56.dp)
        Spacer(Modifier.width(VSpace.md))
        Column(Modifier.weight(1f)) {
            Text(channel.name, color = VColors.Text, style = VType.Headline, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val subs = subscribersText(channel.subscribers)
            if (subs.isNotEmpty()) Text(subs, color = VColors.Muted, style = VType.Meta)
        }
        Spacer(Modifier.width(VSpace.xs))
        SubscribeButton(channel)
    }
}

/** Cargando más (al final de una lista que ya tiene contenido). */
@Composable
fun LoadingView(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(VSpace.lg), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = VColors.Coral, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
    }
}

/**
 * Error con un título que dice qué pasó (sin conexión, verificación de YouTube…),
 * el detalle debajo y una sola acción clara.
 */
@Composable
fun ErrorView(message: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier) {
    val m = message.lowercase()
    val (icon, title) = when {
        "conexión" in m || "internet" in m -> Icons.Outlined.CloudOff to "Sin conexión"
        "verific" in m || "captcha" in m || "bot" in m -> Icons.Outlined.VerifiedUser to "YouTube pide una pausa"
        else -> Icons.Outlined.ErrorOutline to "No se pudo cargar"
    }
    Column(
        modifier.fillMaxWidth().padding(horizontal = VSpace.xl, vertical = VSpace.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        StateIcon(icon)
        Text(title, color = VColors.Text, style = VType.Title, textAlign = TextAlign.Center)
        Spacer(Modifier.height(VSpace.xs))
        // Si el mensaje solo repite el título, se cambia por qué hacer
        val detail = if (message.trim().trimEnd('.').equals("No se pudo cargar el contenido", true))
            "Puede ser la conexión o YouTube. Inténtalo de nuevo en un momento." else message
        Text(detail, color = VColors.Secondary, style = VType.Body, textAlign = TextAlign.Center)
        if (onRetry != null) {
            Spacer(Modifier.height(VSpace.lg))
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(containerColor = VColors.CoralFill, contentColor = Color.White),
                contentPadding = PaddingValues(horizontal = VSpace.lg),
                modifier = Modifier.heightIn(min = 44.dp),
            ) {
                Icon(Icons.Filled.Refresh, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(VSpace.xs))
                Text("Reintentar", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Estado vacío: qué es este lugar y, si hay, la acción que lo llena. */
@Composable
fun EmptyView(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Outlined.VideoLibrary,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = VSpace.xl, vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        StateIcon(icon)
        Text(title, color = VColors.Text, style = VType.Title, textAlign = TextAlign.Center)
        if (subtitle.isNotBlank()) {
            Spacer(Modifier.height(VSpace.xs))
            Text(subtitle, color = VColors.Secondary, style = VType.Body, textAlign = TextAlign.Center)
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(VSpace.lg))
            Button(
                onClick = onAction,
                colors = ButtonDefaults.buttonColors(containerColor = VColors.Raise, contentColor = VColors.Text),
                modifier = Modifier.heightIn(min = 44.dp),
            ) { Text(actionLabel, fontWeight = FontWeight.SemiBold) }
        }
    }
}

/** Píldora gris de acción (Compartir, Guardar, etc.). */
@Composable
fun ActionChip(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(VColors.Chip)
            .clickable(onClick = onClick)
            .heightIn(min = 36.dp)
            .padding(horizontal = 14.dp, vertical = VSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, tint = VColors.Text, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, color = VColors.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

/** Ícono de los estados vacíos y de error: neutro (el coral queda para las acciones). */
@Composable
fun StateIcon(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Box(
        Modifier.padding(bottom = VSpace.md).size(64.dp).clip(CircleShape).background(VColors.Raise),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, tint = VColors.Secondary, modifier = Modifier.size(30.dp)) }
}

/** Brillo que recorre los bloques de carga (de izquierda a derecha). */
@Composable
fun shimmerBrush(): Brush {
    val base = VColors.Chip
    val shine = if (lightTheme.value) Color(0xFFF7F8FA) else Color(0xFF252831)
    val t = rememberInfiniteTransition(label = "sk")
    val x by t.animateFloat(
        -700f, 1800f,
        infiniteRepeatable(tween(1400, easing = LinearEasing)),
        label = "x",
    )
    return Brush.linearGradient(listOf(base, shine, base), start = Offset(x, 0f), end = Offset(x + 700f, 0f))
}

/** Bloques animados mientras carga la lista (con la misma forma que las tarjetas). */
@Composable
fun SkeletonFeed(cards: Int = 3) {
    val c = shimmerBrush()
    Column(Modifier.fillMaxWidth().padding(top = VSpace.xxs)) {
        repeat(cards) {
            Box(Modifier.padding(horizontal = VSpace.sm).fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp)).background(c))
            Row(Modifier.padding(start = VSpace.md, top = VSpace.sm, end = VSpace.md, bottom = VSpace.lg)) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(c))
                Spacer(Modifier.width(VSpace.sm))
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth(0.92f).height(14.dp).clip(RoundedCornerShape(6.dp)).background(c))
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth(0.7f).height(14.dp).clip(RoundedCornerShape(6.dp)).background(c))
                    Spacer(Modifier.height(VSpace.xs))
                    Box(Modifier.fillMaxWidth(0.45f).height(11.dp).clip(RoundedCornerShape(6.dp)).background(c))
                }
            }
        }
    }
}

/** Esqueleto de filas compactas (historial, resultados de canal). */
@Composable
fun SkeletonRows(rows: Int = 6) {
    val c = shimmerBrush()
    Column(Modifier.fillMaxWidth()) {
        repeat(rows) {
            Row(Modifier.padding(horizontal = VSpace.md, vertical = VSpace.xs)) {
                Box(Modifier.width(160.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(c))
                Spacer(Modifier.width(VSpace.sm))
                Column(Modifier.weight(1f).padding(top = 2.dp)) {
                    Box(Modifier.fillMaxWidth().height(13.dp).clip(RoundedCornerShape(6.dp)).background(c))
                    Spacer(Modifier.height(6.dp))
                    Box(Modifier.fillMaxWidth(0.6f).height(13.dp).clip(RoundedCornerShape(6.dp)).background(c))
                    Spacer(Modifier.height(VSpace.xs))
                    Box(Modifier.fillMaxWidth(0.4f).height(10.dp).clip(RoundedCornerShape(6.dp)).background(c))
                }
            }
        }
    }
}

/** Esqueleto de la ficha del video mientras llega la información (título, canal, acciones, sugeridos). */
@Composable
fun SkeletonVideoDetails() {
    val c = shimmerBrush()
    Column(Modifier.fillMaxWidth().padding(top = VSpace.md)) {
        Column(Modifier.padding(horizontal = VSpace.md)) {
            Box(Modifier.fillMaxWidth(0.95f).height(18.dp).clip(RoundedCornerShape(6.dp)).background(c))
            Spacer(Modifier.height(VSpace.xs))
            Box(Modifier.fillMaxWidth(0.6f).height(18.dp).clip(RoundedCornerShape(6.dp)).background(c))
            Spacer(Modifier.height(VSpace.sm))
            Box(Modifier.fillMaxWidth(0.4f).height(12.dp).clip(RoundedCornerShape(6.dp)).background(c))
            Spacer(Modifier.height(VSpace.md))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(c))
                Spacer(Modifier.width(VSpace.sm))
                Box(Modifier.weight(1f).height(14.dp).clip(RoundedCornerShape(6.dp)).background(c))
                Spacer(Modifier.width(VSpace.lg))
                Box(Modifier.size(width = 104.dp, height = 36.dp).clip(RoundedCornerShape(50)).background(c))
            }
            Spacer(Modifier.height(VSpace.md))
            Row(horizontalArrangement = Arrangement.spacedBy(VSpace.xs)) {
                repeat(4) { Box(Modifier.size(width = 84.dp, height = 36.dp).clip(RoundedCornerShape(50)).background(c)) }
            }
        }
        Spacer(Modifier.height(VSpace.lg))
        SkeletonRows(3)
    }
}

/** Esqueleto del encabezado de un canal (portada, foto, nombre) y sus primeros videos. */
@Composable
fun SkeletonChannel() {
    val c = shimmerBrush()
    Column(Modifier.fillMaxWidth()) {
        Box(Modifier.padding(horizontal = VSpace.sm).fillMaxWidth().aspectRatio(6f).clip(RoundedCornerShape(14.dp)).background(c))
        Row(Modifier.padding(VSpace.md), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(c))
            Spacer(Modifier.width(VSpace.md))
            Column(Modifier.weight(1f)) {
                Box(Modifier.fillMaxWidth(0.6f).height(18.dp).clip(RoundedCornerShape(6.dp)).background(c))
                Spacer(Modifier.height(VSpace.xs))
                Box(Modifier.fillMaxWidth(0.35f).height(12.dp).clip(RoundedCornerShape(6.dp)).background(c))
            }
        }
        SkeletonFeed(2)
    }
}

/** Esqueleto de una cuadrícula de Shorts (3 columnas, verticales). */
@Composable
fun SkeletonShorts(rows: Int = 2) {
    val c = shimmerBrush()
    Column(Modifier.fillMaxWidth().padding(horizontal = VSpace.sm, vertical = VSpace.xxs), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(rows) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(3) { Box(Modifier.weight(1f).aspectRatio(9f / 16f).clip(RoundedCornerShape(10.dp)).background(c)) }
            }
        }
    }
}
