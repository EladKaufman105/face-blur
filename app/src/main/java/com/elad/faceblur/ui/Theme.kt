package com.elad.faceblur.ui

import com.elad.faceblur.i18n.I18n
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.AndroidFont
import android.graphics.Typeface
import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.elad.faceblur.prefs.Palette
import com.elad.faceblur.prefs.ThemeMode

/**
 * ONIT's look. The logo is a play button cut in two (video, edited), in glass: coral and violet
 * on a light tile, coral and amber on a dark one (with the theme; the app icon too). Coral is the one filled primary; each
 * group of tools has its own color (see [Feature]); shapes are rounded like clips, and the type is Allo Hebrew.
 * The values are the web's (web/src/styles.css `:root`).
 */
object Brand {
    val Coral = Color(0xFFFF4D6D)
    val Amber = Color(0xFFFFC53D)
    val Cyan = Color(0xFF3DDCFF)
    val Violet = Color(0xFF8B6CFF)
    val Ink = Color(0xFF0B0D1C)
    val InkRaised = Color(0xFF14172C)
    val Night = Color(0xFF2B1E66)
}

/**
 * What a tool works on, one per group of the editor's bar, and its color everywhere (the group, its
 * panel's tabs, its timeline lane, cards). [deep] is the same color dark enough to read on light backgrounds.
 */
enum class Feature(val color: Color, val deep: Color) {
    FACES(Color(0xFF3DDCFF), Color(0xFF00657F)),
    EDIT(Color(0xFFA3E04F), Color(0xFF446812)),
    BACKGROUND(Color(0xFF62A0FF), Color(0xFF0053D2)),
    SUBTITLES(Color(0xFFFFC53D), Color(0xFF7D5700)),
    SOUND(Color(0xFFCBA6FF), Color(0xFF6A00FF)),
}

/** True for the light color scheme. */
val ColorScheme.isLight get() = background.luminance() > 0.5f

/** The feature's color for text and icons on the current background. */
val Feature.tint: Color
    @Composable get() = if (MaterialTheme.colorScheme.isLight) deep else color

/** Text and icons on a fill of [tint]: white on the dark shade of the light theme, dark on the bright one. */
val Feature.onTint: Color
    @Composable get() = if (MaterialTheme.colorScheme.isLight) Color.White else Color(0xFF1B1B1B)

/** Done, fine (the web's `--ok`). */
val ColorScheme.ok: Color get() = if (isLight) Color(0xFF0B7A4B) else Color(0xFF4ADE9A)

/** Worth a look (the web's `--warn`). */
val ColorScheme.warn: Color get() = if (isLight) Color(0xFF9A4A00) else Color(0xFFFF9F43)

/** Accent colors of one palette, for light and dark. */
private class Accent(
    val light: Color,
    val lightContainer: Color,
    val lightOnContainer: Color,
    val dark: Color,
    val darkOn: Color,
    val darkContainer: Color,
    val darkOnContainer: Color,
)

private val Accents = mapOf(
    Palette.ONIT to Accent(Color(0xFFD92B52), Color(0xFFFFDEE5), Color(0xFF3F0013), Color(0xFFFF4D6D), Color(0xFF2A0711), Color(0xFF4A1A2C), Color(0xFFFFD9E1)),
    Palette.BLUE to Accent(Color(0xFF3355E0), Color(0xFFDEE4FF), Color(0xFF0D1A5C), Color(0xFF9DB0FF), Color(0xFF0D1A5C), Color(0xFF263C9C), Color(0xFFDEE4FF)),
    Palette.PURPLE to Accent(Color(0xFF7246D8), Color(0xFFEADDFF), Color(0xFF25005A), Color(0xFFD0BCFF), Color(0xFF3B1E7A), Color(0xFF5634A8), Color(0xFFEADDFF)),
    Palette.GREEN to Accent(Color(0xFF1F7A4D), Color(0xFFB6F2CF), Color(0xFF00210F), Color(0xFF8FD8AE), Color(0xFF00391E), Color(0xFF0D5A36), Color(0xFFB6F2CF)),
    Palette.ORANGE to Accent(Color(0xFFC2410C), Color(0xFFFFDBCC), Color(0xFF3A0B00), Color(0xFFFFB59A), Color(0xFF5A1A00), Color(0xFF8A2E06), Color(0xFFFFDBCC)),
    Palette.ROSE to Accent(Color(0xFFC2185B), Color(0xFFFFD9E2), Color(0xFF3E001D), Color(0xFFFFB1C8), Color(0xFF5E1133), Color(0xFF8E2A54), Color(0xFFFFD9E2)),
)

/** Swatch shown in the palette picker. */
fun paletteSwatch(p: Palette): Color = Accents[p]?.light ?: Color(0xFF6750A4)

val dynamicColorAvailable get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

private fun light(a: Accent) = lightColorScheme(
    primary = a.light,
    onPrimary = Color.White,
    primaryContainer = a.lightContainer,
    onPrimaryContainer = a.lightOnContainer,
    secondary = Color(0xFF4B3FB0),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFEFEEF7),
    onSecondaryContainer = Color(0xFF13152B),
    tertiary = Color(0xFF00657F),
    tertiaryContainer = Color(0xFFFFE8D2),
    onTertiaryContainer = Color(0xFF6A3200),
    background = Color(0xFFF7F6FB),
    onBackground = Color(0xFF13152B),
    surface = Color(0xFFF7F6FB),
    onSurface = Color(0xFF13152B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFEFEEF7),
    surfaceContainerHighest = Color(0xFFEFEEF7),
    onSurfaceVariant = Color(0xFF5A5E7A),
    outline = Color(0xFF7C809E),
    outlineVariant = Color(0xFFDAD8E8),
    error = Color(0xFFC8283A),
)

private fun dark(a: Accent) = darkColorScheme(
    primary = a.dark,
    onPrimary = a.darkOn,
    primaryContainer = a.darkContainer,
    onPrimaryContainer = a.darkOnContainer,
    secondary = Color(0xFFB7A8FF),
    onSecondary = Color(0xFF1C1250),
    secondaryContainer = Color(0xFF1B1F3A),
    onSecondaryContainer = Color(0xFFEEF0FF),
    tertiary = Color(0xFF3DDCFF),
    tertiaryContainer = Color(0xFF3A2616),
    onTertiaryContainer = Color(0xFFFFC08A),
    background = Brand.Ink,
    onBackground = Color(0xFFEEF0FF),
    surface = Brand.Ink,
    onSurface = Color(0xFFEEF0FF),
    surfaceContainerLowest = Color(0xFF080A16),
    surfaceContainerLow = Color(0xFF12152A),
    surfaceContainer = Color(0xFF12152A),
    surfaceContainerHigh = Color(0xFF1B1F3A),
    surfaceContainerHighest = Color(0xFF1B1F3A),
    onSurfaceVariant = Color(0xFFA5AACB),
    outline = Color(0xFF6B72A8),
    outlineVariant = Color(0xFF2A2F52),
    error = Color(0xFFFF7A85),
)

@Composable
private fun scheme(palette: Palette, darkMode: Boolean): ColorScheme {
    if (palette == Palette.DYNAMIC && dynamicColorAvailable) {
        val ctx = LocalContext.current
        return if (darkMode) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    }
    val a = Accents[palette] ?: Accents.getValue(Palette.ONIT)
    return if (darkMode) dark(a) else light(a)
}

/**
 * Spacing: every gap and padding is one of these (a 4 dp grid). Screens don't pick their own
 * numbers; a step that looks off is fixed here, for all of them.
 */
object Space {
    val XS: Dp = 4.dp
    val S: Dp = 8.dp
    val M: Dp = 12.dp
    val L: Dp = 16.dp
    val XL: Dp = 24.dp
    val XXL: Dp = 32.dp
    val XXXL: Dp = 48.dp
}

/** The smallest thing a finger should have to hit, whatever is drawn (a timeline handle, a dot). */
val MinTouch: Dp = 48.dp

/** Corner radii: controls (fields, chips' cousins), cards and panels, sheets. Pills are 50%. */
object Radius {
    val Control: Dp = 8.dp
    val Card: Dp = 12.dp
    val Panel: Dp = 12.dp
    val Sheet: Dp = 20.dp
}

/**
 * Motion, in ms: swapping content (a fade only), changing state (a toggle, a selection) and
 * opening a panel. Nothing slides the layout around.
 */
object Motion {
    const val CONTENT = 100
    const val STATE = 180
    const val PANEL = 260
}

private val Shapes = Shapes(
    extraSmall = RoundedCornerShape(Radius.Control),
    small = RoundedCornerShape(Radius.Control),
    medium = RoundedCornerShape(Radius.Card),
    large = RoundedCornerShape(Radius.Card),
    extraLarge = RoundedCornerShape(Radius.Sheet),
)

/**
 * Allo Hebrew (Allo by Josh Puckett with a Hebrew set built to its rules; OFL; variable) for all
 * text, using its axes:
 * - optical size (opsz 9..32) follows each style's text size, as the font intends: small text
 *   gets the open spacing of its small-size design, headings the tighter display one;
 * - roundness (ROND): headings and titles fully round, in step with the app's pill buttons and
 *   rounded timeline bars; running text at the font's default, crisper at small sizes;
 * - weight per style, as before.
 */
@OptIn(ExperimentalTextApi::class)
@Composable
private fun typography(): Typography {
    val assets = LocalContext.current.assets
    // Read here so the type follows a change of language: its font for Allo's missing letters, and cursive joining.
    val lang = I18n.lang
    return remember(assets, lang) {
        val families = HashMap<Pair<Int, Int>, FontFamily>()
        fun allo(opsz: Int, round: Int) = families.getOrPut(opsz to round) {
            val extra = lang.uiFont
            runCatching {
                if (extra != null) return@runCatching alloWithFallback(extra, opsz, round)
                FontFamily(
                    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold, FontWeight.Black).map {
                        Font(
                            "fonts/allo_hebrew.ttf", assets, weight = it,
                            variationSettings = FontVariation.Settings(
                                FontVariation.weight(it.weight),
                                FontVariation.Setting("opsz", opsz.toFloat()),
                                FontVariation.Setting("ROND", round.toFloat()),
                            ),
                        )
                    },
                )
            }.getOrDefault(FontFamily.Default)
        }
        val base = Typography()
        fun TextStyle.r(weight: FontWeight? = null, spacing: Float? = null, round: Int = 50) = copy(
            fontFamily = allo(fontSize.value.toInt().coerceIn(9, 32), round),
            fontWeight = weight ?: fontWeight,
            letterSpacing = if (lang.joinedLetters) 0.sp else spacing?.sp ?: letterSpacing,
        )
        // Lines of about the same length: no last line with one word alone. (Not bodyLarge: text fields use it, and their lines would
        // move while typing.)
        fun TextStyle.even() = copy(lineBreak = LineBreak(LineBreak.Strategy.Balanced, LineBreak.Strictness.Normal, LineBreak.WordBreak.Default))
        Typography(
            displayLarge = base.displayLarge.r(FontWeight.Black, -1f, 100),
            displayMedium = base.displayMedium.r(FontWeight.Black, -0.5f, 100),
            displaySmall = base.displaySmall.r(FontWeight.ExtraBold, -0.5f, 100),
            headlineLarge = base.headlineLarge.r(FontWeight.ExtraBold, -0.5f, 100),
            // The six steps of the scale (see [AppType]); the other slots are rarely used.
            headlineMedium = base.headlineMedium.r(FontWeight.SemiBold, -0.25f, 100),
            headlineSmall = base.headlineSmall.r(FontWeight.Bold, round = 100),
            titleLarge = base.titleLarge.copy(fontSize = 20.sp, lineHeight = 28.sp).r(FontWeight.SemiBold, 0f, 100),
            titleMedium = base.titleMedium.r(FontWeight.SemiBold, 0f).even(),
            titleSmall = base.titleSmall.r(FontWeight.SemiBold, 0f).even(),
            bodyLarge = base.bodyLarge.r(spacing = 0f),
            bodyMedium = base.bodyMedium.r(spacing = 0f).even(),
            bodySmall = base.bodySmall.r(spacing = 0f).even(),
            labelLarge = base.labelLarge.r(FontWeight.SemiBold, 0f),
            labelMedium = base.labelMedium.r(FontWeight.Medium, 0f),
            labelSmall = base.labelSmall.r(FontWeight.Normal, 0f),
        )
    }
}

/**
 * The type scale: six steps, each a slot of the Material typography above (Allo Hebrew,
 * its optical size following the text size).
 */
object AppType {
    /** 28/36, semibold: the home screen's title, big numbers. */
    val Display: TextStyle @Composable get() = MaterialTheme.typography.headlineMedium
    /** 20/28, semibold: a screen's or a sheet's title. */
    val Title: TextStyle @Composable get() = MaterialTheme.typography.titleLarge
    /** 16/24, semibold: a panel's title, a section. */
    val Heading: TextStyle @Composable get() = MaterialTheme.typography.titleMedium
    /** 14/20: running text. */
    val Body: TextStyle @Composable get() = MaterialTheme.typography.bodyMedium
    /** 12/16, medium: buttons, tool names, chips. */
    val Label: TextStyle @Composable get() = MaterialTheme.typography.labelMedium
    /** 11/16: notes and values. */
    val Caption: TextStyle @Composable get() = MaterialTheme.typography.labelSmall
}

/**
 * Digits of one width (Allo's tabular figures): times, percents and sizes keep still while they
 * change, during playback and export.
 */
fun TextStyle.tnum(): TextStyle = copy(fontFeatureSettings = "tnum")

@Composable
fun FaceBlurTheme(
    mode: ThemeMode = ThemeMode.DARK,
    palette: Palette = Palette.ONIT,
    content: @Composable () -> Unit,
) {
    val darkMode = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    OnitTheme(scheme(palette, darkMode), content)
}

/** The editor is always dark, like video editors: the footage is what should stand out. */
@Composable
fun EditorTheme(palette: Palette = Palette.ONIT, content: @Composable () -> Unit) {
    OnitTheme(scheme(palette, true), content)
}

/** The colours, the type and the shapes. Text and icons that name no colour are the theme's, also on a screen with no Surface around it (Material's own default there is black). */
@Composable
private fun OnitTheme(colors: ColorScheme, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = typography(), shapes = Shapes) {
        CompositionLocalProvider(LocalContentColor provides colors.onBackground, content = content)
    }
}

private val UI_WEIGHTS = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold, FontWeight.ExtraBold, FontWeight.Black)

/**
 * Allo with a second font behind it for the letters it doesn't have (Arabic): each letter comes from the first font that has it, so
 * Latin and digits stay Allo. Compose can't chain two families, so each weight is one Android typeface with the fallback inside.
 */
@OptIn(ExperimentalTextApi::class)
private fun alloWithFallback(extra: String, opsz: Int, round: Int): FontFamily =
    FontFamily(UI_WEIGHTS.map { FallbackFont(it, extra, opsz, round) })

@OptIn(ExperimentalTextApi::class)
private class FallbackFont(override val weight: FontWeight, val extra: String, val opsz: Int, val round: Int) :
    AndroidFont(FontLoadingStrategy.Blocking, FallbackLoader, FontVariation.Settings()) {
    override val style: FontStyle = FontStyle.Normal
}

private object FallbackLoader : AndroidFont.TypefaceLoader {
    override fun loadBlocking(context: Context, font: AndroidFont): Typeface {
        val f = font as FallbackFont
        val w = f.weight.weight
        fun family(path: String, axes: String) = android.graphics.fonts.FontFamily.Builder(
            android.graphics.fonts.Font.Builder(context.assets, path).setWeight(w).setFontVariationSettings(axes).build(),
        ).build()
        return Typeface.CustomFallbackBuilder(family("fonts/allo_hebrew.ttf", "'wght' $w, 'opsz' ${f.opsz}, 'ROND' ${f.round}"))
            .addCustomFallback(family(f.extra, "'wght' $w"))
            .setStyle(android.graphics.fonts.FontStyle(w, android.graphics.fonts.FontStyle.FONT_SLANT_UPRIGHT))
            .setSystemFallback("sans-serif")
            .build()
    }

    override suspend fun awaitLoad(context: Context, font: AndroidFont): Typeface = loadBlocking(context, font)
}
