package app.retilo.collector.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/** Role kolorów te same co na stronie i w aplikacji pracownika; czerwień marki tylko w znaku retilo. */
class Palette(
    val background: Color,
    val card: Color,
    val muted: Color,
    val border: Color,
    val text: Color,
    val mutedText: Color,
    val primary: Color,
    val onPrimary: Color,
    val brand: Color,
    val danger: Color,
    val tones: Map<Tone, Pair<Color, Color>>,
)

/** Znaczenie koloru: tło i tekst na nim. */
enum class Tone { PLAIN, OK, WARN, DANGER, INFO, PROMO }

private val Light = Palette(
    background = Color(0xFFF5F5F4), card = Color.White, muted = Color(0xFFE9E7E4), border = Color(0xFFDDDAD6),
    text = Color(0xFF1C1917), mutedText = Color(0xFF57524D), primary = Color(0xFF1C1917), onPrimary = Color.White,
    brand = Color(0xFFC71E2E), danger = Color(0xFFB91C1C),
    tones = mapOf(
        Tone.PLAIN to (Color(0xFFE9E7E4) to Color(0xFF1C1917)), Tone.OK to (Color(0xFFBBF7D0) to Color(0xFF14532D)),
        Tone.WARN to (Color(0xFFFDE68A) to Color(0xFF78350F)), Tone.DANGER to (Color(0xFFFECACA) to Color(0xFF7F1D1D)),
        Tone.INFO to (Color(0xFFBFDBFE) to Color(0xFF1E3A8A)), Tone.PROMO to (Color(0xFFFED7AA) to Color(0xFF7C2D12)),
    ),
)

private val Dark = Palette(
    background = Color(0xFF0C0A09), card = Color(0xFF1C1917), muted = Color(0xFF2E2A28), border = Color(0xFF3A3532),
    text = Color(0xFFF5F5F4), mutedText = Color(0xFFB5AFAA), primary = Color(0xFFF5F5F4), onPrimary = Color(0xFF1C1917),
    brand = Color(0xFFD62839), danger = Color(0xFFF87171),
    tones = mapOf(
        Tone.PLAIN to (Color(0xFF2E2A28) to Color(0xFFF5F5F4)), Tone.OK to (Color(0xFF14532D) to Color(0xFFDCFCE7)),
        Tone.WARN to (Color(0xFF78350F) to Color(0xFFFEF3C7)), Tone.DANGER to (Color(0xFF7F1D1D) to Color(0xFFFEE2E2)),
        Tone.INFO to (Color(0xFF1E3A8A) to Color(0xFFDBEAFE)), Tone.PROMO to (Color(0xFF7C2D12) to Color(0xFFFFEDD5)),
    ),
)

private val LocalPalette = staticCompositionLocalOf { Light }

val palette: Palette
    @Composable @ReadOnlyComposable
    get() = LocalPalette.current

/** Kilka rozmiarów na cały program; liczby mają równe szerokości, żeby kolumny się nie chwiały. */
object Type {
    private const val NUMBERS = "tnum"
    private val centered = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)
    private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
        fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.em,
        fontFeatureSettings = NUMBERS, lineHeightStyle = centered,
    )

    val price = style(52, 56, FontWeight.Bold, -0.03)
    val number = style(34, 40, FontWeight.Bold, -0.02)
    val quantity = style(24, 28, FontWeight.Bold, -0.01)
    val title = style(20, 26, FontWeight.SemiBold, -0.01)
    val strong = style(16, 22, FontWeight.SemiBold)
    val body = style(16, 22, FontWeight.Normal)
    val small = style(14, 19, FontWeight.Normal)
    val smallStrong = style(14, 19, FontWeight.SemiBold)
}

@Composable
fun RetiloTheme(textScale: Float, dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (dark) Dark else Light
    val scheme = if (dark) {
        darkColorScheme(
            primary = colors.primary, onPrimary = colors.onPrimary, background = colors.background, onBackground = colors.text,
            surface = colors.card, onSurface = colors.text, surfaceVariant = colors.muted, onSurfaceVariant = colors.mutedText,
            outline = colors.border, error = colors.danger,
        )
    } else {
        lightColorScheme(
            primary = colors.primary, onPrimary = colors.onPrimary, background = colors.background, onBackground = colors.text,
            surface = colors.card, onSurface = colors.text, surfaceVariant = colors.muted, onSurfaceVariant = colors.mutedText,
            outline = colors.border, error = colors.danger,
        )
    }
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalPalette provides colors,
        LocalDensity provides Density(density.density, density.fontScale * textScale),
    ) {
        MaterialTheme(colorScheme = scheme, typography = Typography(bodyLarge = Type.body, labelLarge = Type.strong)) {
            content()
        }
    }
}
