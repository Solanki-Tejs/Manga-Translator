package com.example.mangatranslator.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme = darkColorScheme(
    primary = SlateAccentDark,
    onPrimary = OnSlateAccentContainer,
    primaryContainer = SlateContainerDark,
    onPrimaryContainer = SlateAccentDark,
    secondary = SageDark,
    onSecondary = OnSageContainer,
    secondaryContainer = SageContainerDark,
    onSecondaryContainer = SageDark,
    tertiary = AmberDark,
    onTertiary = OnAmberContainer,
    tertiaryContainer = AmberContainerDark,
    onTertiaryContainer = AmberDark,
    background = DarkCanvas,
    onBackground = DarkTextPrimary,
    surface = DarkSurface,
    onSurface = DarkTextPrimary,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkTextSecondary,
    outlineVariant = CrispBorderDark
)

private val LightColorScheme = lightColorScheme(
    primary = SlateAccent,
    onPrimary = PureSurface,
    primaryContainer = SlateAccentContainer,
    onPrimaryContainer = OnSlateAccentContainer,
    secondary = SageSecondary,
    onSecondary = PureSurface,
    secondaryContainer = SageContainer,
    onSecondaryContainer = OnSageContainer,
    tertiary = AmberTertiary,
    onTertiary = PureSurface,
    tertiaryContainer = AmberContainer,
    onTertiaryContainer = OnAmberContainer,
    background = WarmBone,
    onBackground = InkBlack,
    surface = PureSurface,
    onSurface = InkBlack,
    surfaceVariant = SoftStone,
    onSurfaceVariant = MutedSlateText,
    outlineVariant = CrispBorderLight
)

@Composable
fun MangaTranslatorTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
