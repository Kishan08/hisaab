package app.hisaab.core.designsystem.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.hisaab.core.model.ThemeMode

val HisaabShapes = Shapes(
    extraSmall = RoundedCornerShape(16.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Bento tile corner radius used across cards. */
val TileShape = RoundedCornerShape(28.dp)

@Composable
fun isAppInDarkTheme(themeMode: ThemeMode): Boolean = when (themeMode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun HisaabTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val dark = isAppInDarkTheme(themeMode)
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val ctx = LocalContext.current
            if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        dark -> HisaabDarkScheme
        else -> HisaabLightScheme
    }
    // Money and category colours stay on the Hisaab palette even with dynamic colour,
    // so green/red and category identity remain consistent.
    CompositionLocalProvider(LocalHisaabColors provides if (dark) DarkExtended else LightExtended) {
        MaterialTheme(
            colorScheme = scheme,
            typography = HisaabTypography,
            shapes = HisaabShapes,
            content = content,
        )
    }
}

object HisaabThemeExt {
    val colors: HisaabExtendedColors
        @Composable @ReadOnlyComposable get() = LocalHisaabColors.current
}
