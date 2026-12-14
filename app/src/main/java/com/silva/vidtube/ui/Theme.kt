package com.silva.vidtube.ui

import android.app.Activity
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.core.view.WindowCompat
import com.silva.vidtube.R
import com.silva.vidtube.data.Library

/** true = modo claro. Lo cambia Configuración › Apariencia. */
internal val lightTheme = mutableStateOf(false)

/**
 * Colores de Vidtube. Cambian solos entre oscuro (predeterminado) y claro:
 * cada pantalla que los usa se redibuja al cambiar de modo.
 */
object VColors {
    private val light get() = lightTheme.value

    // "Sala a oscuras": la interfaz es neutra y se retira; el color lo ponen las miniaturas.
    // El coral se reserva para lo que importa: acción principal, EN VIVO, progreso y pestaña activa.
    val Background get() = if (light) Color(0xFFF5F6F8) else Color(0xFF0C0D11)
    /** Superficie base de hojas, menús y tarjetas sin imagen. */
    val Surface get() = if (light) Color(0xFFFFFFFF) else Color(0xFF16181E)
    val Card get() = if (light) Color(0xFFFFFFFF) else Color(0xFF16181E)
    /** Un escalón más arriba que Surface (elementos presionables sobre superficie). */
    val Raise get() = if (light) Color(0xFFEFF1F4) else Color(0xFF1E2128)
    /** Barra inferior y mini reproductor. */
    val NavBar get() = if (light) Color(0xFFFFFFFF) else Color(0xFF111217)
    val Chip get() = if (light) Color(0xFFEBEDF1) else Color(0xFF1A1C22)
    val ChipSelected get() = Text
    val Text get() = if (light) Color(0xFF111319) else Color(0xFFF2F3F6)
    val Secondary get() = if (light) Color(0xFF4E5461) else Color(0xFFB0B5C0)
    // Claro: un poco más oscuro para pasar 4,5:1 también sobre los chips
    val Muted get() = if (light) Color(0xFF646A76) else Color(0xFF8C929E)
    /** Divisores casi invisibles: separan sin dibujar cajas. */
    val Divider get() = if (light) Color(0xFFE3E5EA) else Color(0xFF22252D)
    /** Verde de estado (descargado, conectado, guardado). */
    val Ok get() = if (light) Color(0xFF16855A) else Color(0xFF45C795)
    /** Ámbar de aviso (canal sin verificar, señal inestable). */
    val Warn get() = if (light) Color(0xFF9A6100) else Color(0xFFF2B85A)
    val Silver get() = Color(0xFFB4B9C4)
    /** Velo oscuro para leer texto sobre miniaturas. */
    val Scrim = Color(0xFF07080B)

    /**
     * Coral como texto, ícono o línea sobre el fondo. En modo claro va más oscuro:
     * el coral brillante sobre blanco no se lee (3,2:1).
     */
    val Coral get() = if (light) Color(0xFFC8243F) else Color(0xFFFF405B)
    val Coral2 = Color(0xFFFF875E)
    /**
     * Coral para rellenos que llevan texto blanco encima (Suscribirse, EN VIVO, Reintentar,
     * pestaña activa). El blanco sobre el coral brillante no llega a 4,5:1; sobre este, sí.
     */
    val CoralFill get() = if (light) Color(0xFFC8243F) else Color(0xFFD92E48)
    // Nombres anteriores (se usan en toda la app): ahora son el coral
    val Red get() = Coral
    val RedDeep = Color(0xFFD92E48)
    val RedGlow = Color(0x40FF405B)

    /** Botón principal: coral con un toque del coral secundario (sutil). */
    val RedGradient get() = Brush.linearGradient(listOf(CoralFill, Color(0xFFE8394F)))
    val CoralGradient get() = RedGradient
}

/** Escala de espacios (múltiplos de 4): lo único que se usa para márgenes y separaciones nuevas. */
object VSpace {
    val xxs = 4.dp
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 24.dp
    val xl = 32.dp
    val xxl = 48.dp
}

/**
 * Escala tipográfica (razón ~1,2). Los números van con cifras tabulares para que duraciones,
 * contadores y fechas queden alineados en columna.
 */
object VType {
    private val tabular = "tnum"
    /** Título de pantalla (Biblioteca, Explorar…). */
    val Display = TextStyle(fontSize = 26.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
    /** Título de sección. */
    val Title = TextStyle(fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp)
    /** Título de tarjeta de video. */
    val Headline = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
    val Body = TextStyle(fontSize = 14.sp, lineHeight = 20.sp)
    /** Canal, vistas, fecha. */
    val Meta = TextStyle(fontSize = 12.5.sp, lineHeight = 17.sp, fontFeatureSettings = tabular)
    /** Etiquetas pequeñas (motivo, insignias). */
    val Label = TextStyle(fontSize = 11.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = tabular)
    /** Métricas grandes (contadores de la Biblioteca). */
    val Metric = TextStyle(fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = tabular, letterSpacing = (-0.3).sp)
}

@Composable
fun VidtubeTheme(content: @Composable () -> Unit) {
    val settings by Library.settings.collectAsState()
    LaunchedEffect(settings.lightMode) { lightTheme.value = settings.lightMode }
    val light = lightTheme.value

    // Íconos de la barra de estado oscuros en modo claro
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = light
                isAppearanceLightNavigationBars = light
            }
        }
    }

    val scheme = if (light) lightColorScheme(
        primary = VColors.CoralFill,
        onPrimary = Color.White,
        secondary = VColors.Text,
        background = VColors.Background,
        onBackground = VColors.Text,
        surface = VColors.Background,
        onSurface = VColors.Text,
        surfaceVariant = VColors.Chip,
        onSurfaceVariant = VColors.Secondary,
        surfaceContainer = VColors.Surface,
        surfaceContainerHigh = VColors.Surface,
        surfaceContainerLow = VColors.Background,
        outline = VColors.Divider,
    ) else darkColorScheme(
        primary = VColors.CoralFill,
        onPrimary = Color.White,
        secondary = VColors.Text,
        background = VColors.Background,
        onBackground = VColors.Text,
        surface = VColors.Background,
        onSurface = VColors.Text,
        surfaceVariant = VColors.Chip,
        onSurfaceVariant = VColors.Secondary,
        surfaceContainer = VColors.Surface,
        surfaceContainerHigh = VColors.Surface,
        surfaceContainerLow = VColors.Background,
        outline = VColors.Divider,
    )
    MaterialTheme(
        colorScheme = scheme,
        // Menús, diálogos y hojas con las mismas esquinas que el resto de la app
        shapes = androidx.compose.material3.Shapes(
            extraSmall = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
            small = androidx.compose.foundation.shape.RoundedCornerShape(10.dp),
            medium = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
            large = androidx.compose.foundation.shape.RoundedCornerShape(20.dp),
            extraLarge = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
        ),
        content = content,
    )
}

/** Logo de Vidtube (símbolo + nombre); en modo claro usa la versión con texto oscuro. */
@Composable
fun VidtubeLogo(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(if (lightTheme.value) R.drawable.vidtube_wordmark_light else R.drawable.vidtube_wordmark),
        contentDescription = "Vidtube",
        contentScale = ContentScale.Fit,
        modifier = modifier.height(30.dp),
    )
}
