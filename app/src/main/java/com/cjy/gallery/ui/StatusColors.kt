package com.cjy.gallery.ui

import androidx.compose.ui.graphics.Color

/**
 * Semantic status colors that intentionally stay fixed across
 * themes (not part of the Material You dynamic scheme). Defined
 * once here so the whole app shares a single source of truth.
 * Accent/danger colors must come from MaterialTheme.colorScheme
 * (primary / error) instead of literals.
 */
object StatusColors {
    /** Favorite heart pink. */
    val FavoritePink = Color(0xFFFF4081)

    /** Connected / success green. */
    val SuccessGreen = Color(0xFF69F0AE)
}
