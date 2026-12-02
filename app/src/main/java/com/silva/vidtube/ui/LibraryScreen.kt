package com.silva.vidtube.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.HighQuality
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Subscriptions
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PictureInPicture
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silva.vidtube.data.Library
import com.silva.vidtube.data.VideoItem

val qualityOptions = listOf(1080, 720, 480, 360, 240, 144)

@Composable
fun LibraryScreen(
    onVideo: (VideoItem) -> Unit,
    onOpenList: (String) -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
    onSubs: () -> Unit = {},
    onChannel: (String) -> Unit = {},
) {
    val history by Library.history.collectAsState()
    val later by Library.watchLater.collectAsState()
    val subs by Library.subscriptions.collectAsState()
    val downloads by com.silva.vidtube.download.Downloads.tasks.collectAsState()

    Column(Modifier.fillMaxSize().background(VColors.Background)) {
        VTopBar(leading = {
            Text("Biblioteca", color = VColors.Text, style = VType.Display)
        }) {
            TopIcon(Icons.Outlined.Settings, "Configuración", onSettings)
        }
        Column(Modifier.readableWidth(960.dp).fillMaxSize().verticalScroll(rememberScrollState())) {
            // Lo tuyo en números: se entiende de un vistazo y cada cifra abre su lista
            Row(
                Modifier.padding(horizontal = VSpace.sm, vertical = VSpace.xxs).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(VSpace.xs),
            ) {
                LibraryStat(subs.size, if (subs.size == 1) "suscripción" else "suscripciones", Modifier.weight(1f), if (subs.isNotEmpty()) onSubs else null)
                LibraryStat(history.size, if (history.size == 1) "visto" else "vistos", Modifier.weight(1f)) { onOpenList("history") }
                LibraryStat(later.size, "en Mi lista", Modifier.weight(1f)) { onOpenList("later") }
            }
            Text(
                "Sin anuncios. Todo se guarda solo en tu celular.",
                color = VColors.Muted,
                style = VType.Meta,
                modifier = Modifier.padding(horizontal = VSpace.md, vertical = VSpace.xs),
            )
            // Suscripciones ahora vive aquí (la barra inferior tiene 4 pestañas)
            SectionHeader("Suscripciones", if (subs.isNotEmpty()) onSubs else null)
            if (subs.isEmpty()) {
                EmptyHint(Icons.Outlined.Subscriptions, "Entra a un canal y toca Suscribirse para verlo aquí.")
            } else {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(subs.take(30), key = { it.url }) { c ->
                        Column(
                            Modifier.width(64.dp).clickable(onClickLabel = "Abrir canal") { onChannel(c.url) },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Avatar(c.avatar, c.name, 56.dp)
                            Spacer(Modifier.height(6.dp))
                            Text(c.name, color = VColors.Secondary, style = VType.Label.copy(fontWeight = FontWeight.Medium), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            SectionHeader("Vistos hace poco", if (history.isNotEmpty()) ({ onOpenList("history") }) else null)
            if (history.isEmpty()) {
                EmptyHint(Icons.Outlined.History, "Los videos que veas aparecerán aquí.", actionLabel = "Buscar videos", onAction = onSearch)
            } else {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(history.take(20), key = { it.url }) { v ->
                        Column(Modifier.width(150.dp).clickable { onVideo(v) }) {
                            Thumbnail(v, Modifier.fillMaxWidth().aspectRatio(16f / 9f), rounded = 10.dp, smallBadge = true)
                            Text(
                                v.title,
                                color = VColors.Text,
                                style = VType.Headline.copy(fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            Text(v.channelName, color = VColors.Muted, style = VType.Meta, maxLines = 1)
                        }
                    }
                }
            }
            Spacer(Modifier.height(VSpace.lg))
            val liked by Library.liked.collectAsState()
            // Un solo grupo con divisores finos, en vez de una caja por fila
            MenuGroup {
                MenuRow(Icons.Outlined.History, "Historial", null, count = history.size) { onOpenList("history") }
                MenuDivider()
                MenuRow(Icons.Outlined.Schedule, "Ver más tarde", null, count = later.size) { onOpenList("later") }
                MenuDivider()
                MenuRow(Icons.Outlined.ThumbUp, "Videos que me gustan", null, count = liked.size) { onOpenList("liked") }
                MenuDivider()
                MenuRow(Icons.Outlined.Download, "Descargas", "Se guardan en Descargas/Vidtube", count = downloads.size) {
                    onOpenList("downloads")
                }
            }
            Spacer(Modifier.height(VSpace.sm))
            MenuGroup {
                MenuRow(Icons.Outlined.Settings, "Configuración", "Apariencia, reproducción, privacidad y más") { onSettings() }
            }
            Spacer(Modifier.height(VSpace.lg))
        }
    }

}

@Composable
private fun SectionHeader(title: String, onSeeAll: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().padding(start = VSpace.md, end = VSpace.xs, top = VSpace.md, bottom = VSpace.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = VColors.Text, style = VType.Title, modifier = Modifier.weight(1f))
        if (onSeeAll != null) {
            TextButton(onClick = onSeeAll) { Text("Ver todo", color = VColors.Secondary, fontWeight = FontWeight.Medium) }
        }
    }
}

@Composable
fun MenuRow(icon: ImageVector, title: String, subtitle: String?, count: Int? = null, onClick: (() -> Unit)?) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(enabled = onClick != null) { onClick?.invoke() }
            .heightIn(min = 60.dp)
            .padding(horizontal = VSpace.md, vertical = VSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon)
        Spacer(Modifier.width(VSpace.md))
        Column(Modifier.weight(1f)) {
            Text(title, color = VColors.Text, style = VType.Headline.copy(fontWeight = FontWeight.Medium))
            if (subtitle != null) Text(subtitle, color = VColors.Muted, style = VType.Meta, modifier = Modifier.padding(top = 1.dp))
        }
        // Cifra alineada a la derecha (cifras tabulares): se comparan las listas de un vistazo
        if (count != null) {
            Text(
                count.toString(),
                color = if (count > 0) VColors.Text else VColors.Muted,
                style = VType.Meta.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                modifier = Modifier.padding(start = VSpace.xs),
            )
        }
        if (onClick != null) {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = VColors.Muted, modifier = Modifier.padding(start = VSpace.xxs))
        }
    }
}

/** Grupo de filas sobre una superficie suave (sin bordes). */
@Composable
fun MenuGroup(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(
        Modifier
            .padding(horizontal = VSpace.sm)
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
            .background(VColors.Surface),
        content = content,
    )
}

/** Divisor que empieza después del ícono, como en los ajustes del sistema. */
@Composable
fun MenuDivider() {
    HorizontalDivider(color = VColors.Divider, thickness = 0.5.dp, modifier = Modifier.padding(start = 70.dp))
}

/** Cifra + etiqueta de la cabecera de la Biblioteca. */
@Composable
private fun LibraryStat(value: Int, label: String, modifier: Modifier = Modifier, onClick: (() -> Unit)?) {
    Column(
        modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .background(VColors.Surface)
            .clickable(enabled = onClick != null, onClickLabel = "Abrir $label") { onClick?.invoke() }
            .padding(horizontal = VSpace.sm, vertical = VSpace.sm),
    ) {
        Text(value.toString(), color = VColors.Text, style = VType.Metric)
        Text(label, color = VColors.Muted, style = VType.Meta, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Sección vacía dentro de una pantalla: qué aparecerá aquí y, si hay, cómo empezar. */
@Composable
fun EmptyHint(icon: ImageVector, text: String, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        Modifier
            .padding(horizontal = VSpace.sm)
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
            .background(VColors.Surface)
            .padding(start = VSpace.md, end = VSpace.xs, top = VSpace.sm, bottom = VSpace.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = VColors.Muted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(VSpace.sm))
        Text(text, color = VColors.Secondary, style = VType.Meta.copy(fontSize = 13.sp), modifier = Modifier.weight(1f).padding(vertical = 6.dp))
        if (actionLabel != null && onAction != null) {
            TextButton(onClick = onAction) { Text(actionLabel, color = VColors.Text, fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable
fun SwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(icon)
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = VColors.Text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = VColors.Secondary, fontSize = 12.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = VColors.Red,
            ),
        )
    }
}

/** Historial completo o Ver más tarde. */
@Composable
fun VideoListScreen(
    kind: String,
    onBack: () -> Unit,
    onVideo: (VideoItem) -> Unit,
    onChannel: (String) -> Unit,
) {
    val isHistory = kind == "history"
    val isLiked = kind == "liked"
    val list by (when {
        isHistory -> Library.history
        isLiked -> Library.liked
        else -> Library.watchLater
    }).collectAsState()
    Column(Modifier.fillMaxSize().background(VColors.Background)) {
        VTopBar(
            title = when { isHistory -> "Historial"; isLiked -> "Videos que me gustan"; else -> "Ver más tarde" },
            onBack = onBack,
        )
        if (list.isEmpty()) {
            EmptyView(
                when { isHistory -> "Tu historial está vacío"; isLiked -> "Aún no hay videos aquí"; else -> "No hay videos guardados" },
                when {
                    isHistory -> "Los videos que veas aparecerán aquí."
                    isLiked -> "Toca 👍 en un video para guardarlo aquí."
                    else -> "Usa el menú ⋮ de un video y elige \"Guardar en Ver más tarde\"."
                },
            )
        } else {
            LazyColumn(Modifier.readableWidth().fillMaxSize()) {
                items(list, key = { it.url }) { v ->
                    VideoRow(
                        v,
                        onClick = { onVideo(v) },
                        onChannel = onChannel,
                        onRemove = {
                            when {
                                isHistory -> Library.removeFromHistory(v.url)
                                isLiked -> Library.toggleLike(v)
                                else -> Library.toggleWatchLater(v)
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Ícono dentro de un cuadrito neutro (el color queda para las acciones). */
@Composable
fun IconTile(icon: ImageVector) {
    androidx.compose.foundation.layout.Box(
        Modifier
            .size(38.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(11.dp))
            .background(VColors.Raise),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = VColors.Text, modifier = Modifier.size(21.dp))
    }
}
