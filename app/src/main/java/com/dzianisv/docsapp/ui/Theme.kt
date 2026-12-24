package com.dzianisv.docsapp.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarItemColors
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Shapes
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dzianisv.docsapp.R

/**
 * Hand-drawn wireframe style (Den, 2026-12-24): the app looks like a UI
 * sketched with a black pen on white paper — Balsamiq-like. Strictly
 * black on white: no filled color surfaces, no shadows, controls are
 * black outline boxes with white fill; the one inverted element is the
 * primary action (black fill, white text, like a box filled in with a
 * marker). Paper is paper, so the theme is always light.
 *
 * This overrides the app-builder skill's stock-palette rule for this
 * app — Den ordered the style explicitly.
 */
val Ink = Color(0xFF111111)
val PaperWhite = Color(0xFFFFFFFF)
val PencilGray = Color(0xFF5A5A5A)
val HairlineGray = Color(0xFFBDBDBD)
val PaperShade = Color(0xFFF4F4F4)

/** The sketch outline used by buttons, cards and the signature sheet. */
val SketchBorder = BorderStroke(2.dp, Ink)
val SketchBorderThin = BorderStroke(1.5.dp, Ink)

private val SketchScheme = lightColorScheme(
    primary = Ink,
    onPrimary = PaperWhite,
    primaryContainer = Ink,
    onPrimaryContainer = PaperWhite,
    secondary = PencilGray,
    onSecondary = PaperWhite,
    secondaryContainer = Ink,
    onSecondaryContainer = PaperWhite,
    tertiary = PencilGray,
    onTertiary = PaperWhite,
    tertiaryContainer = PaperShade,
    onTertiaryContainer = Ink,
    background = PaperWhite,
    onBackground = Ink,
    surface = PaperWhite,
    onSurface = Ink,
    surfaceVariant = PaperShade,
    onSurfaceVariant = PencilGray,
    surfaceContainerLowest = PaperWhite,
    surfaceContainerLow = PaperWhite,
    surfaceContainer = PaperWhite,
    surfaceContainerHigh = PaperWhite,
    surfaceContainerHighest = PaperWhite,
    surfaceDim = PaperShade,
    surfaceBright = PaperWhite,
    surfaceTint = Ink,
    outline = Ink,
    outlineVariant = HairlineGray,
    error = Ink,
    onError = PaperWhite,
    errorContainer = PaperShade,
    onErrorContainer = Ink,
    inverseSurface = Ink,
    inverseOnSurface = PaperWhite,
    inversePrimary = PaperWhite,
    scrim = Ink
)

/** Patrick Hand (Google Fonts, OFL) — bundled, no runtime download. */
val HandFont = FontFamily(Font(R.font.patrick_hand))

private fun hand(style: TextStyle) = style.copy(fontFamily = HandFont)

private val DefaultType = Typography()

private val SketchTypography = Typography(
    displayLarge = hand(DefaultType.displayLarge),
    displayMedium = hand(DefaultType.displayMedium),
    displaySmall = hand(DefaultType.displaySmall),
    headlineLarge = hand(DefaultType.headlineLarge),
    headlineMedium = hand(DefaultType.headlineMedium),
    headlineSmall = hand(DefaultType.headlineSmall),
    titleLarge = hand(DefaultType.titleLarge),
    titleMedium = hand(DefaultType.titleMedium),
    titleSmall = hand(DefaultType.titleSmall),
    bodyLarge = hand(DefaultType.bodyLarge),
    bodyMedium = hand(DefaultType.bodyMedium),
    bodySmall = hand(DefaultType.bodySmall),
    // Section labels read like typed labels on the wireframe.
    labelLarge = hand(DefaultType.labelLarge).copy(letterSpacing = 1.sp),
    labelMedium = hand(DefaultType.labelMedium),
    labelSmall = hand(DefaultType.labelSmall)
)

private val SketchShapes = Shapes(
    extraSmall = RoundedCornerShape(3.dp),
    small = RoundedCornerShape(4.dp),
    medium = RoundedCornerShape(6.dp),
    large = RoundedCornerShape(8.dp),
    extraLarge = RoundedCornerShape(10.dp)
)

@Composable
fun DocsAppTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = SketchScheme,
        typography = SketchTypography,
        shapes = SketchShapes,
        content = content
    )
}

/** White bar, black title — a strip of paper taped to the top. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun sketchTopAppBarColors(): TopAppBarColors = TopAppBarDefaults.topAppBarColors(
    containerColor = PaperWhite,
    scrolledContainerColor = PaperWhite,
    titleContentColor = Ink,
    navigationIconContentColor = Ink,
    actionIconContentColor = Ink
)

/** Selected tab: black marker fill with a white icon; unselected: ink outline style. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun sketchNavItemColors(): NavigationBarItemColors = NavigationBarItemDefaults.colors(
    selectedIconColor = PaperWhite,
    selectedTextColor = Ink,
    indicatorColor = Ink,
    unselectedIconColor = Ink,
    unselectedTextColor = Ink
)

/** Selected chip: black fill, white text. Unselected: white with a black outline. */
@Composable
fun sketchChipColors() = FilterChipDefaults.filterChipColors(
    containerColor = PaperWhite,
    labelColor = Ink,
    iconColor = Ink,
    selectedContainerColor = Ink,
    selectedLabelColor = PaperWhite,
    selectedLeadingIconColor = PaperWhite,
    disabledContainerColor = PaperWhite,
    disabledLabelColor = PencilGray
)

@Composable
fun sketchChipBorder() = FilterChipDefaults.filterChipBorder(
    enabled = true,
    selected = false,
    borderColor = Ink,
    selectedBorderColor = Ink,
    borderWidth = 1.5.dp,
    selectedBorderWidth = 2.dp
)
