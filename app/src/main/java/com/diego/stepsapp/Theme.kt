package com.diego.stepsapp

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Gruvbox-inspired design tokens: warm neutrals for surfaces, restrained accents. */
object LightTokens {

    // Warm light neutrals (cream / tan) — gruvbox light0/light0_soft/light1/light2
    val Cream = Color(0xFFFBF1C7)
    val CreamDim = Color(0xFFF2E5BC)
    val Tan = Color(0xFFEBDBB2)
    val TanDeep = Color(0xFFD5C4A1)

    // Warm dark neutrals (charcoal) — gruvbox dark0_soft/dark1/dark2/dark3
    val Charcoal = Color(0xFF1D2021)
    val CharcoalSoft = Color(0xFF32302F)
    val CharcoalRaised = Color(0xFF3C3836)
    val GrayMuted = Color(0xFF504945)
    val GraySoft = Color(0xFF665C54)

    // Ink
    val InkStrong = Color(0xFF282828)
    val InkSoft = Color(0xFF665C54)
    val PaperStrong = Color(0xFFEBDBB2)
    val PaperSoft = Color(0xFFBDAE93)

    // Accents
    val Aqua = Color(0xFF427B58)
    val AquaBright = Color(0xFF8EC07C)
    val Blue = Color(0xFF076678)
    val BlueBright = Color(0xFF83A598)
    val Orange = Color(0xFFAF3A03)
    val OrangeBright = Color(0xFFFE8019)
    val Red = Color(0xFF9D0006)
    val RedBright = Color(0xFFFB4934)
}

private val LightColors: ColorScheme = lightColorScheme(
    primary = LightTokens.Aqua,
    onPrimary = LightTokens.Cream,
    secondary = LightTokens.Blue,
    onSecondary = LightTokens.Cream,
    tertiary = LightTokens.Orange,
    onTertiary = LightTokens.Cream,
    background = LightTokens.Cream,
    onBackground = LightTokens.InkStrong,
    surface = LightTokens.Cream,
    onSurface = LightTokens.InkStrong,
    surfaceVariant = LightTokens.CreamDim,
    onSurfaceVariant = LightTokens.InkSoft,
    surfaceContainer = LightTokens.CreamDim,
    surfaceContainerHigh = LightTokens.Tan,
    outline = LightTokens.TanDeep,
    error = LightTokens.Red,
    onError = LightTokens.Cream,
)

private val DarkColors: ColorScheme = darkColorScheme(
    primary = LightTokens.AquaBright,
    onPrimary = LightTokens.Charcoal,
    secondary = LightTokens.BlueBright,
    onSecondary = LightTokens.Charcoal,
    tertiary = LightTokens.OrangeBright,
    onTertiary = LightTokens.Charcoal,
    background = LightTokens.CharcoalSoft,
    onBackground = LightTokens.PaperStrong,
    surface = LightTokens.CharcoalSoft,
    onSurface = LightTokens.PaperStrong,
    surfaceVariant = LightTokens.CharcoalRaised,
    onSurfaceVariant = LightTokens.PaperSoft,
    surfaceContainer = LightTokens.CharcoalRaised,
    surfaceContainerHigh = LightTokens.GrayMuted,
    outline = LightTokens.GraySoft,
    error = LightTokens.RedBright,
    onError = LightTokens.Charcoal,
)

/** Follows system light/dark. */
@Composable
fun LightAppsTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}

val SelawikFontFamily = FontFamily(
    Font(R.font.selawik_light, FontWeight.Light),
    Font(R.font.selawik_regular, FontWeight.Normal),
)

val WordmarkStyle = TextStyle(
    fontFamily = SelawikFontFamily,
    fontWeight = FontWeight.Light,
    fontSize = 56.sp,
    lineHeight = 62.sp,
    letterSpacing = (-0.5).sp,
)

private const val INACTIVE_ALPHA = 0.35f
private val MIN_TOUCH_TARGET = 48.dp

@Composable
fun WordmarkTabs(
    words: List<String>,
    activeIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val baseColor = LocalContentColor.current
    BoxWithConstraints(modifier) {
        val gap = 16.dp
        val measurer = rememberTextMeasurer()
        val gapPx = with(LocalDensity.current) { gap.toPx() }
        // Narrow screens and large fonts: shrink the words to one line, never wrap mid-word.
        val fit = remember(words, constraints.maxWidth, gapPx, measurer) {
            val natural = words.sumOf { measurer.measure(it, WordmarkStyle, maxLines = 1).size.width } +
                gapPx * (words.size - 1)
            if (constraints.hasBoundedWidth && natural > constraints.maxWidth) constraints.maxWidth / natural * 0.98f else 1f
        }
        val style = if (fit == 1f) WordmarkStyle else WordmarkStyle.copy(
            fontSize = WordmarkStyle.fontSize * fit,
            lineHeight = WordmarkStyle.lineHeight * fit,
            letterSpacing = WordmarkStyle.letterSpacing * fit,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(gap * fit),
        ) {
            words.forEachIndexed { index, word ->
                val interactionSource = remember { MutableInteractionSource() }
                val pressed by interactionSource.collectIsPressedAsState()
                val scale by animateFloatAsState(if (pressed) 0.94f else 1f, tween(90), label = "wordmarkPress")
                val color by animateColorAsState(
                    if (index == activeIndex) baseColor else baseColor.copy(alpha = INACTIVE_ALPHA),
                    tween(180),
                    label = "wordmarkAlpha",
                )
                Text(
                    text = word,
                    style = style,
                    maxLines = 1,
                    softWrap = false,
                    color = color,
                    modifier = Modifier
                        .defaultMinSize(minHeight = MIN_TOUCH_TARGET)
                        .graphicsLayer { scaleX = scale; scaleY = scale }
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                        ) { if (index != activeIndex) onSelect(index) }
                        .padding(vertical = 4.dp),
                )
            }
        }
    }
}
