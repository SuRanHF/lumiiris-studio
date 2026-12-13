package com.bjd.iriscraft.core.designsystem

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.bjd.iriscraft.core.model.CustomThemePalette
import com.bjd.iriscraft.core.model.ThemeColorMode
import com.bjd.iriscraft.core.model.UiDesignStyle
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import io.github.robinpcrd.cupertino.theme.CupertinoTheme
import io.github.robinpcrd.cupertino.theme.darkColorScheme as cupertinoDarkColorScheme
import io.github.robinpcrd.cupertino.theme.lightColorScheme as cupertinoLightColorScheme
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme as miuixDarkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme as miuixLightColorScheme

@Immutable
data class StudioPalette(
    val background: Color,
    val cardBackground: Color,
    val surfaceElevated: Color,
    val primary: Color,
    val onPrimary: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val divider: Color,
    val canvasBackdrop: Color,
    val isDark: Boolean
)

/**
 * Stable observable state holder so toggling heavy glass blur suspension during gestures
 * or tab transitions NEVER triggers whole-tree recomposition under [StudioThemeWrapper].
 */
@Stable
class GlassSuspensionController {
    var isSuspended by mutableStateOf(false)
}

val LocalUiStyle = staticCompositionLocalOf { UiDesignStyle.CUPERTINO }
val LocalStudioPalette = staticCompositionLocalOf {
    StudioPalette(
        background = Color(0xFFF2F2F7),
        cardBackground = Color.White,
        surfaceElevated = Color(0xFFF9F9FB),
        primary = Color(0xFF007AFF),
        onPrimary = Color.White,
        textPrimary = Color(0xFF1C1C1E),
        textSecondary = Color(0xFF6E6E73),
        divider = Color(0x1F000000),
        canvasBackdrop = Color(0xFFE5E5EA),
        isDark = false
    )
}
val LocalHazeState = staticCompositionLocalOf<HazeState?> { null }
val LocalLayerBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }
val LocalGlassSuspension = staticCompositionLocalOf { GlassSuspensionController() }

/**
 * Stably attaches the single active capture modifier matching the active UI style,
 * avoiding modifier-chain rebuilds when gestures start/end.
 */
fun Modifier.studioBackdropSource(): Modifier = composed {
    val style = LocalUiStyle.current
    val backdrop = LocalLayerBackdrop.current
    val hazeState = LocalHazeState.current

    when {
        style == UiDesignStyle.LIQUID_GLASS && backdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
            this.layerBackdrop(backdrop)
        style == UiDesignStyle.CUPERTINO && hazeState != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            this.hazeSource(hazeState)
        else -> this
    }
}

@Composable
fun StudioAmbientBackdrop(modifier: Modifier = Modifier) {
    val style = LocalUiStyle.current
    val palette = LocalStudioPalette.current
    if (style == UiDesignStyle.LIQUID_GLASS) {
        val colors = if (palette.isDark) {
            listOf(Color(0xFF0B101D), Color(0xFF171E36), Color(0xFF101524))
        } else {
            listOf(Color(0xFFE3ECFD), Color(0xFFF1E7FD), Color(0xFFE1EFFC))
        }
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Brush.linearGradient(colors))
        )
    } else {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(palette.background)
        )
    }
}

@Composable
fun StudioThemeWrapper(
    uiStyle: UiDesignStyle,
    colorMode: ThemeColorMode,
    customPaletteEnabled: Boolean = false,
    activeCustomPalette: CustomThemePalette? = null,
    glassSuspension: GlassSuspensionController = remember { GlassSuspensionController() },
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val isDark = when (colorMode) {
        ThemeColorMode.SYSTEM -> systemDark
        ThemeColorMode.LIGHT -> false
        ThemeColorMode.PRO_DARK -> true
    }

    val context = LocalContext.current
    val hazeState = rememberHazeState()
    val layerBackdrop = rememberLayerBackdrop()

    val palette = remember(uiStyle, isDark, context, customPaletteEnabled, activeCustomPalette) {
        val base = when (uiStyle) {
            UiDesignStyle.CUPERTINO -> if (isDark) {
                StudioPalette(
                    background = Color(0xFF000000),
                    cardBackground = Color(0xFF1C1C1E),
                    surfaceElevated = Color(0xFF2C2C2E),
                    primary = Color(0xFF0A84FF),
                    onPrimary = Color.White,
                    textPrimary = Color(0xFFFFFFFF),
                    textSecondary = Color(0xFF8E8E93),
                    divider = Color(0x33FFFFFF),
                    canvasBackdrop = Color(0xFF0E0E10),
                    isDark = true
                )
            } else {
                StudioPalette(
                    background = Color(0xFFF2F2F7),
                    cardBackground = Color.White,
                    surfaceElevated = Color(0xFFE5E5EA),
                    primary = Color(0xFF007AFF),
                    onPrimary = Color.White,
                    textPrimary = Color(0xFF000000),
                    textSecondary = Color(0xFF8E8E93),
                    divider = Color(0x1F000000),
                    canvasBackdrop = Color(0xFFE5E5EA),
                    isDark = false
                )
            }

            UiDesignStyle.MIUIX -> if (isDark) {
                StudioPalette(
                    background = Color(0xFF101114),
                    cardBackground = Color(0xFF1D1F24),
                    surfaceElevated = Color(0xFF282B32),
                    primary = Color(0xFF3482FF),
                    onPrimary = Color.White,
                    textPrimary = Color(0xFFF5F6FA),
                    textSecondary = Color(0xFF9399A6),
                    divider = Color(0x22FFFFFF),
                    canvasBackdrop = Color(0xFF0A0B0D),
                    isDark = true
                )
            } else {
                StudioPalette(
                    background = Color(0xFFF7F7F7),
                    cardBackground = Color.White,
                    surfaceElevated = Color(0xFFEFF0F3),
                    primary = Color(0xFF3482FF),
                    onPrimary = Color.White,
                    textPrimary = Color(0xFF191B1F),
                    textSecondary = Color(0xFF6B707B),
                    divider = Color(0x12000000),
                    canvasBackdrop = Color(0xFFECEEF2),
                    isDark = false
                )
            }

            UiDesignStyle.LIQUID_GLASS -> if (isDark) {
                StudioPalette(
                    background = Color(0xFF0E1322),
                    cardBackground = Color(0x881A2238),
                    surfaceElevated = Color(0x9925304D),
                    primary = Color(0xFF64D2FF),
                    onPrimary = Color(0xFF061320),
                    textPrimary = Color(0xFFF4F7FF),
                    textSecondary = Color(0xFFA2B0CC),
                    divider = Color(0x38FFFFFF),
                    canvasBackdrop = Color(0xFF090D16),
                    isDark = true
                )
            } else {
                StudioPalette(
                    background = Color(0xFFE9EFFC),
                    cardBackground = Color(0xB8FFFFFF),
                    surfaceElevated = Color(0xCCFFFFFF),
                    primary = Color(0xFF5856D6),
                    onPrimary = Color.White,
                    textPrimary = Color(0xFF121828),
                    textSecondary = Color(0xFF5A657E),
                    divider = Color(0x55FFFFFF),
                    canvasBackdrop = Color(0xFFDCE5F5),
                    isDark = false
                )
            }

            UiDesignStyle.MATERIAL_EXPRESSIVE -> {
                val m3Scheme = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
                } else {
                    if (isDark) darkColorScheme(primary = Color(0xFFCBB6FF))
                    else lightColorScheme(primary = Color(0xFF6750A4))
                }
                StudioPalette(
                    background = if (isDark) Color(0xFF141218) else m3Scheme.surfaceContainerLowest,
                    cardBackground = if (isDark) Color(0xFF211F26) else m3Scheme.surfaceContainerLow,
                    surfaceElevated = if (isDark) Color(0xFF2B2930) else m3Scheme.surfaceContainerHigh,
                    primary = m3Scheme.primary,
                    onPrimary = m3Scheme.onPrimary,
                    textPrimary = m3Scheme.onSurface,
                    textSecondary = m3Scheme.onSurfaceVariant,
                    divider = m3Scheme.outlineVariant,
                    canvasBackdrop = if (isDark) Color(0xFF0E0C12) else m3Scheme.surfaceContainer,
                    isDark = isDark
                )
            }
        }
        val customAccent = if (customPaletteEnabled && activeCustomPalette != null) {
            runCatching { Color(android.graphics.Color.parseColor(activeCustomPalette.accentHex)) }.getOrNull()
        } else null
        if (customAccent != null) {
            val lum = 0.299f * customAccent.red + 0.587f * customAccent.green + 0.114f * customAccent.blue
            base.copy(
                primary = customAccent,
                onPrimary = if (lum > 0.62f) Color(0xFF111827) else Color.White
            )
        } else base
    }

    val materialScheme = remember(uiStyle, isDark, palette) {
        when {
            uiStyle == UiDesignStyle.MATERIAL_EXPRESSIVE && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !customPaletteEnabled -> {
                if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }
            isDark -> darkColorScheme(
                primary = palette.primary,
                onPrimary = palette.onPrimary,
                background = palette.background,
                surface = palette.cardBackground,
                surfaceVariant = palette.surfaceElevated,
                onSurface = palette.textPrimary,
                onSurfaceVariant = palette.textSecondary
            )
            else -> lightColorScheme(
                primary = palette.primary,
                onPrimary = palette.onPrimary,
                background = palette.background,
                surface = palette.cardBackground,
                surfaceVariant = palette.surfaceElevated,
                onSurface = palette.textPrimary,
                onSurfaceVariant = palette.textSecondary
            )
        }
    }

    CompositionLocalProvider(
        LocalUiStyle provides uiStyle,
        LocalStudioPalette provides palette,
        LocalHazeState provides hazeState,
        LocalLayerBackdrop provides layerBackdrop,
        LocalGlassSuspension provides glassSuspension
    ) {
        MaterialTheme(colorScheme = materialScheme) {
            when (uiStyle) {
                UiDesignStyle.CUPERTINO -> {
                    CupertinoTheme(
                        colorScheme = if (isDark) cupertinoDarkColorScheme(accent = palette.primary) else cupertinoLightColorScheme(accent = palette.primary)
                    ) {
                        content()
                    }
                }
                UiDesignStyle.MIUIX -> {
                    MiuixTheme(
                        colors = if (isDark) miuixDarkColorScheme() else miuixLightColorScheme()
                    ) {
                        content()
                    }
                }
                else -> content()
            }
        }
    }
}
