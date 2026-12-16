package com.bonsai.chat.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Bonsai palette. Deliberately jade/amber rather than the Material default
 * purple: the app is about a pruned on-device model, so the accent reads
 * organic, and amber is reserved for "cost/attention" (metered download,
 * oversized model) while error stays red.
 *
 * Only standard M3 roles are set; the remainder keep their scheme defaults so
 * the tonal surfaces stay internally consistent across Material3 upgrades.
 */
private val LightScheme = lightColorScheme(
    primary = Color(0xFF1B6846),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFBFF0D3),
    onPrimaryContainer = Color(0xFF00210F),
    secondary = Color(0xFF4B6455),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFCDE9D6),
    onSecondaryContainer = Color(0xFF082015),
    tertiary = Color(0xFF8A5100),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDDB3),
    onTertiaryContainer = Color(0xFF2C1700),
    error = Color(0xFFB3261E),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DEDC),
    onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFF5FBF4),
    onBackground = Color(0xFF171D19),
    surface = Color(0xFFF5FBF4),
    onSurface = Color(0xFF171D19),
    surfaceVariant = Color(0xFFDCE5DC),
    onSurfaceVariant = Color(0xFF404941),
    outline = Color(0xFF707971),
    outlineVariant = Color(0xFFC0C9C0),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF84D6A6),
    onPrimary = Color(0xFF003824),
    primaryContainer = Color(0xFF005135),
    onPrimaryContainer = Color(0xFFBFF0D3),
    secondary = Color(0xFFB1CCB9),
    onSecondary = Color(0xFF1D3528),
    secondaryContainer = Color(0xFF334B3C),
    onSecondaryContainer = Color(0xFFCDE9D6),
    tertiary = Color(0xFFF2B96B),
    onTertiary = Color(0xFF492A00),
    tertiaryContainer = Color(0xFF683D00),
    onTertiaryContainer = Color(0xFFFFDDB3),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    background = Color(0xFF0E1512),
    onBackground = Color(0xFFDEE4DD),
    surface = Color(0xFF0E1512),
    onSurface = Color(0xFFDEE4DD),
    surfaceVariant = Color(0xFF404941),
    onSurfaceVariant = Color(0xFFC0C9C0),
    outline = Color(0xFF8A938A),
    outlineVariant = Color(0xFF404941),
)

/**
 * Tightened copy of the M3 defaults: the stock headline tracking looks loose
 * at chat sizes, and body text needs more line height to stay readable when
 * the system font scale is pushed to accessibility sizes.
 */
private val BonsaiTypography = Typography().copy(
    displaySmall = TextStyle(
        fontSize = 40.sp,
        lineHeight = 44.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = (-0.5).sp,
    ),
    headlineSmall = TextStyle(
        fontSize = 24.sp,
        lineHeight = 30.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = TextStyle(
        fontSize = 19.sp,
        lineHeight = 25.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.1).sp,
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        lineHeight = 22.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.1.sp,
    ),
    titleSmall = TextStyle(
        fontSize = 14.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.1.sp,
    ),
    bodyLarge = TextStyle(
        fontSize = 16.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = 0.15.sp,
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = 0.2.sp,
    ),
    bodySmall = TextStyle(
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Normal,
        letterSpacing = 0.2.sp,
    ),
    labelLarge = TextStyle(
        fontSize = 14.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.4.sp,
    ),
    labelSmall = TextStyle(
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.5.sp,
    ),
)

/** One 4dp-based rhythm for the whole app; screens should not invent paddings. */
object Spacing {
    val none = 0.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 20.dp
    val xxl = 28.dp
    val screen = 20.dp
    val card = 16.dp
    val cardGap = 12.dp
}

/** Shared corner language: cards 20, controls fully rounded, bubbles 20/6. */
object Shapes {
    val card: Shape = RoundedCornerShape(20.dp)
    val section: Shape = RoundedCornerShape(18.dp)
    val field: Shape = RoundedCornerShape(26.dp)
    val chip: Shape = RoundedCornerShape(9.dp)
    val bubbleUser: Shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 6.dp)
    val bubbleAssistant: Shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 6.dp, bottomEnd = 20.dp)
    val thinking: Shape = RoundedCornerShape(14.dp)
}

/**
 * Opaque blend of [this] over [background] at [alpha].
 *
 * Use this instead of `Color.copy(alpha = …)` for any container that also
 * carries elevation: a translucent Card fill lets its own `Modifier.shadow`
 * paint through the content, which on Skia shows up as a dark ring hugging the
 * border plus a hard diagonal artefact at one corner.
 */
fun Color.blendOver(background: Color, alpha: Float): Color = Color(
    red = red * alpha + background.red * (1f - alpha),
    green = green * alpha + background.green * (1f - alpha),
    blue = blue * alpha + background.blue * (1f - alpha),
    alpha = 1f,
)

@Composable
fun BonsaiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = BonsaiTypography,
        content = content,
    )
}
