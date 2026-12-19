package com.cjy.gallery.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * App-wide type scale (UI audit item 19). Six working tiers:
 * titleLarge 20sp Bold for page titles, titleMedium 16sp Bold for
 * section / dialog / sheet titles, bodyMedium 14sp body text,
 * bodySmall 13sp secondary text, labelMedium 12sp captions and
 * labelSmall 11sp badges. 9/10sp text is retired (11sp floor).
 *
 * The remaining tiers (display*, headline*, titleSmall, bodyLarge,
 * labelLarge) keep the Material 3 defaults: the app chrome does not
 * use display/headline sizes, and bodyLarge/labelLarge stay at the
 * platform defaults so M3 components (buttons, top bars) keep their
 * standard metrics.
 */
val GalleryTypography = Typography(
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 13.sp),
    labelMedium = TextStyle(fontSize = 12.sp),
    labelSmall = TextStyle(fontSize = 11.sp)
)
