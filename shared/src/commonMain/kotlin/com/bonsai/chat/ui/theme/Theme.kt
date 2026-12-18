package com.bonsai.chat.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes as MaterialShapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bonsai.chat.res.Res
import com.bonsai.chat.res.commissioner_medium
import com.bonsai.chat.res.commissioner_regular
import com.bonsai.chat.res.commissioner_semi_bold
import com.bonsai.chat.res.red_hat_display_bold
import com.bonsai.chat.res.red_hat_display_semi_bold
import com.bonsai.chat.res.spline_sans_mono_medium
import org.jetbrains.compose.resources.Font

/**
 * Lumi's three named faces, bundled as static instances (see
 * `shared/tools/fetch-fonts.sh`). Google Fonts ships all three as variable
 * fonts only, and Compose cannot select an instance along a `wght` axis, so the
 * weights here are pre-instantiated rather than declared.
 * License texts for all three families are kept in `shared/licenses/`.
 *
 * Two consequences of the resources API shape the design below:
 * - each accessor is an *extension on* `Res.font`, so it needs both the import
 *   and the qualified receiver; the import alone does not make the name bare;
 * - `org.jetbrains.compose.resources.Font(...)` is `@ReadOnlyComposable` (it
 *   reads the resource environment out of composition), so the families cannot
 *   be file-level constants. They are built once at the [BonsaiTheme] root and
 *   published through [LocalLumiFonts], which also carries the type scale that
 *   needs them.
 */
@Immutable
private class LumiFonts(
    val display: FontFamily,
    val body: FontFamily,
    val mono: FontFamily,
) {
    /**
     * The design system's type scale mapped onto the M3 slots so existing
     * screens pick it up. The mockups' `fontFamily` map sends
     * display/headline/title to Red Hat Display and body/label to Commissioner,
     * so the split follows the slot's role rather than its M3 name. Sizes,
     * weights and tracking are the design tokens.
     */
    val typography = Typography(
        // display-lg-mobile
        displaySmall = TextStyle(fontFamily = display, fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
        // headline-lg
        headlineSmall = TextStyle(fontFamily = display, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        // headline-md
        titleLarge = TextStyle(fontFamily = display, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp),
        // title-md
        titleMedium = TextStyle(fontFamily = display, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        titleSmall = TextStyle(fontFamily = display, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
        // body-lg / body-md
        bodyLarge = TextStyle(fontFamily = body, fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Normal),
        bodyMedium = TextStyle(fontFamily = body, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal),
        bodySmall = TextStyle(fontFamily = body, fontSize = 12.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal, letterSpacing = 0.1.sp),
        // label-lg / label-sm
        labelLarge = TextStyle(fontFamily = body, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.1.sp),
        labelMedium = TextStyle(fontFamily = body, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.2.sp),
        labelSmall = TextStyle(fontFamily = body, fontSize = 11.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
    )

    /** mono-sm: tool paths, latency, task logs, reasoning traces. */
    val monoSm = TextStyle(
        fontFamily = mono,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Medium,
    )

    /**
     * headline-md as its own slot: the voice transcript is a quoted utterance,
     * not a screen title, so borrowing M3 `titleLarge` for it reads wrong at
     * every other call site even though the metrics match.
     */
    val headlineMd = TextStyle(
        fontFamily = display,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.1).sp,
    )
}

/**
 * Falls back to the platform faces so a stray read outside [BonsaiTheme] renders
 * text instead of crashing; the real families are always provided by the theme.
 */
private val LocalLumiFonts = staticCompositionLocalOf {
    LumiFonts(FontFamily.Default, FontFamily.Default, FontFamily.Default)
}

/** Resolves the bundled faces. [Font] caches per resource, so this is cheap. */
@Composable
private fun rememberLumiFonts(): LumiFonts {
    val display = FontFamily(
        Font(Res.font.red_hat_display_semi_bold, FontWeight.SemiBold),
        Font(Res.font.red_hat_display_bold, FontWeight.Bold),
    )
    val body = FontFamily(
        Font(Res.font.commissioner_regular, FontWeight.Normal),
        Font(Res.font.commissioner_medium, FontWeight.Medium),
        Font(Res.font.commissioner_semi_bold, FontWeight.SemiBold),
    )
    val mono = FontFamily(
        Font(Res.font.spline_sans_mono_medium, FontWeight.Medium),
    )
    return remember(display, body, mono) { LumiFonts(display, body, mono) }
}

/**
 * Lumi Companion palette (stitch_local_ai_agent_assistant_ui/lumi_design_system.md):
 * warm ivory paper, espresso ink, cobalt-indigo for primary actions and
 * butter-gold for companion presence / voice warmth.
 *
 * The tonal surface-container ladder is set explicitly because the design
 * builds hierarchy from those steps instead of shadows.
 */
private val LightScheme = lightColorScheme(
    primary = Color(0xFF223576),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF3B4D8F),
    onPrimaryContainer = Color(0xFFFFFFFF),
    inversePrimary = Color(0xFFB7C4FF),
    secondary = Color(0xFF775A1C),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFDD58B),
    onSecondaryContainer = Color(0xFF412D00),
    tertiary = Color(0xFF612B09),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF7D411E),
    onTertiaryContainer = Color(0xFFFFFFFF),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFFFF8F5),
    onBackground = Color(0xFF1F1B17),
    surface = Color(0xFFFFF8F5),
    onSurface = Color(0xFF1F1B17),
    surfaceVariant = Color(0xFFE2E1EE),
    onSurfaceVariant = Color(0xFF454650),
    surfaceDim = Color(0xFFE2D8D2),
    surfaceBright = Color(0xFFFFF8F5),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFCF2EB),
    surfaceContainer = Color(0xFFF6ECE5),
    surfaceContainerHigh = Color(0xFFF1E6E0),
    surfaceContainerHighest = Color(0xFFEBE1DA),
    outline = Color(0xFF757681),
    outlineVariant = Color(0xFFC5C5D2),
    inverseSurface = Color(0xFF352F2B),
    inverseOnSurface = Color(0xFFF9EFE8),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFB7C4FF),
    onPrimary = Color(0xFF172B6C),
    primaryContainer = Color(0xFF3B4D8F),
    onPrimaryContainer = Color(0xFFFFFFFF),
    inversePrimary = Color(0xFF495B9D),
    secondary = Color(0xFFE8C179),
    onSecondary = Color(0xFF412D00),
    secondaryContainer = Color(0xFF5F4506),
    onSecondaryContainer = Color(0xFFFFDEA5),
    tertiary = Color(0xFFFFB691),
    onTertiary = Color(0xFF542101),
    tertiaryContainer = Color(0xFF7D411E),
    onTertiaryContainer = Color(0xFFFFDBCB),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF17130F),
    onBackground = Color(0xFFEBE1DA),
    surface = Color(0xFF17130F),
    onSurface = Color(0xFFEBE1DA),
    surfaceVariant = Color(0xFF454650),
    onSurfaceVariant = Color(0xFFC5C5D2),
    surfaceDim = Color(0xFF17130F),
    surfaceBright = Color(0xFF3E3834),
    surfaceContainerLowest = Color(0xFF110D0A),
    surfaceContainerLow = Color(0xFF1F1B17),
    surfaceContainer = Color(0xFF231F1B),
    surfaceContainerHigh = Color(0xFF2E2925),
    surfaceContainerHighest = Color(0xFF393430),
    outline = Color(0xFF8F909B),
    outlineVariant = Color(0xFF454650),
    inverseSurface = Color(0xFFEBE1DA),
    inverseOnSurface = Color(0xFF352F2B),
)

/**
 * Semantic task-state tokens. Material3 has no success/warning roles, and the
 * design reserves these strictly for local task execution states — never
 * decoration — so they live beside the scheme rather than in it.
 */
@Immutable
data class StatusColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
)

private val LightStatus = StatusColors(
    success = Color(0xFF1E6F4A),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFD3F4E2),
    onSuccessContainer = Color(0xFF0B3D26),
    warning = Color(0xFF9A5B00),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFFE8C2),
    onWarningContainer = Color(0xFF4D2C00),
)

// The spec only publishes one set; on the dark canvas the containers are
// deepened so the pairs keep their contrast instead of glowing.
private val DarkStatus = LightStatus.copy(
    success = Color(0xFF8BD7AE),
    onSuccess = Color(0xFF0B3D26),
    successContainer = Color(0xFF0F4F33),
    onSuccessContainer = Color(0xFFD3F4E2),
    warning = Color(0xFFFFB95C),
    onWarning = Color(0xFF4D2C00),
    warningContainer = Color(0xFF6B3F00),
    onWarningContainer = Color(0xFFFFE8C2),
)

private val LocalStatusColors = staticCompositionLocalOf { LightStatus }

/** Success/warning tokens for the current light/dark mode. */
val statusColors: StatusColors
    @Composable
    @ReadOnlyComposable
    get() = LocalStatusColors.current

/** Tokens with no M3 slot; read from composition, like [statusColors]. */
object LumiType {
    /** mono-sm: tool paths, latency, task logs, reasoning traces. */
    val monoSm: TextStyle
        @Composable
        @ReadOnlyComposable
        get() = LocalLumiFonts.current.monoSm

    /**
     * headline-md as its own slot: the voice transcript is a quoted utterance,
     * not a screen title, so borrowing M3 `titleLarge` for it reads wrong at
     * every other call site even though the metrics match.
     */
    val headlineMd: TextStyle
        @Composable
        @ReadOnlyComposable
        get() = LocalLumiFonts.current.headlineMd
}

/**
 * tabular-nums. The design system requires it for every timestamp, meeting
 * time, latency and memory figure, so streamed digits do not jitter the row
 * width as they tick.
 */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

/** Lumi 8dp rhythm with a 4dp half-step; screens should not invent paddings. */
object Spacing {
    val none = 0.dp
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 28.dp
    val screen = 16.dp
    val card = 16.dp
    val cardGap = 12.dp
}

/**
 * Lumi corners: cards/bubbles 16-20, nested chips 12, pills full.
 *
 * Typed as `CornerBasedShape` rather than `Shape` so [LumiMaterialShapes] can
 * hand the same values to `MaterialTheme.shapes`, whose slots are corner-based.
 */
object Shapes {
    val card: CornerBasedShape = RoundedCornerShape(20.dp)
    val section: CornerBasedShape = RoundedCornerShape(16.dp)
    val field: CornerBasedShape = RoundedCornerShape(24.dp)
    val chip: CornerBasedShape = RoundedCornerShape(12.dp)
    val pill: CornerBasedShape = RoundedCornerShape(percent = 50)
    val badge: CornerBasedShape = RoundedCornerShape(8.dp)
    val bubbleUser: CornerBasedShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 8.dp)
    val bubbleAssistant: CornerBasedShape = RoundedCornerShape(topStart = 8.dp, topEnd = 20.dp, bottomStart = 20.dp, bottomEnd = 20.dp)
    val thinking: CornerBasedShape = RoundedCornerShape(16.dp)
}

/**
 * The same corner ladder mapped onto the M3 slots, so `MaterialTheme.shapes`
 * stops handing out Material defaults to anything that reaches for it.
 * [Shapes] stays the single source of truth; this only re-exposes it.
 */
private val LumiMaterialShapes = MaterialShapes(
    extraSmall = Shapes.badge,
    small = Shapes.chip,
    medium = Shapes.section,
    large = Shapes.card,
    extraLarge = Shapes.card,
)

/** Lumi motion: 120 ms state changes, 240/160 ms surface enter/exit. */
object Motion {
    const val STATE_CHANGE_MS = 120
    const val SURFACE_ENTER_MS = 240
    const val SURFACE_EXIT_MS = 160
    val enterEasing: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val exitEasing: Easing = CubicBezierEasing(0.3f, 0f, 1f, 1f)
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
    val fonts = rememberLumiFonts()
    CompositionLocalProvider(
        LocalStatusColors provides if (darkTheme) DarkStatus else LightStatus,
        LocalLumiFonts provides fonts,
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkScheme else LightScheme,
            typography = fonts.typography,
            shapes = LumiMaterialShapes,
            content = content,
        )
    }
}
