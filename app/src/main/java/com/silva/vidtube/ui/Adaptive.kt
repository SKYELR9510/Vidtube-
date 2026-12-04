package com.silva.vidtube.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Tamaños de pantalla: celular, tablet y pantallas grandes (tablet horizontal, Chromebook…).
 * Así la app se acomoda a cada equipo en lugar de estirar todo a lo ancho.
 */
object Adaptive {
    /**
     * Cuántas columnas de videos caben en [widthDp]. Como máximo 3: en pantallas anchas de baja
     * densidad (radio del carro, tablet horizontal) 4 columnas dejan las tarjetas muy chicas.
     */
    const val MAX_COLUMNS = 3

    fun columnsFor(widthDp: Int): Int = when {
        widthDp >= 900 -> MAX_COLUMNS
        widthDp >= 600 -> 2
        else -> 1
    }

    /** Tablet o pantalla grande (el lado más corto mide 600 dp o más). */
    fun isTablet(smallestWidthDp: Int): Boolean = smallestWidthDp >= 600

    /** Ancho suficiente para mostrar el video y la lista de sugeridos lado a lado. */
    fun twoPane(widthDp: Int): Boolean = widthDp >= 900

    /**
     * Ancho de cada tarjeta en las filas que se deslizan (Seguir viendo, Tendencias…):
     * en pantallas anchas caben 3 y se asoma la siguiente; en celular, el tamaño de siempre.
     */
    fun shelfCardWidth(widthDp: Int, phoneWidth: Int): Int =
        if (widthDp < 900) phoneWidth
        // 12 dp de margen a cada lado y 12 dp entre tarjetas; 3,2 tarjetas visibles
        else ((widthDp - 24 - 12 * 3) / 3.2f).toInt()
}

@Composable
fun videoColumns(): Int = Adaptive.columnsFor(LocalConfiguration.current.screenWidthDp)

@Composable
fun isTablet(): Boolean = Adaptive.isTablet(LocalConfiguration.current.smallestScreenWidthDp)

/** Contenido de lectura (fichas, ajustes, listas): centrado y con un ancho máximo cómodo. */
fun Modifier.readableWidth(max: Dp = 840.dp): Modifier =
    fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = max)
