package app.hisaab.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.hisaab.R

// Manrope variable font bundled in res/font (OFL licence). No downloadable fonts: the app has no INTERNET permission.
@OptIn(ExperimentalTextApi::class)
private fun manrope(weight: FontWeight) = Font(
    resId = R.font.manrope_variable,
    weight = weight,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight.weight)),
)

val Manrope = FontFamily(
    manrope(FontWeight.Normal),
    manrope(FontWeight.Medium),
    manrope(FontWeight.SemiBold),
    manrope(FontWeight.Bold),
    manrope(FontWeight.ExtraBold),
)

private val base = Typography()

private fun TextStyle.m(weight: FontWeight, tracking: Double? = null) = copy(
    fontFamily = Manrope,
    fontWeight = weight,
    letterSpacing = tracking?.em ?: letterSpacing,
)

val HisaabTypography = Typography(
    displayLarge = base.displayLarge.m(FontWeight.ExtraBold, -0.03),
    displayMedium = base.displayMedium.m(FontWeight.ExtraBold, -0.03),
    displaySmall = base.displaySmall.m(FontWeight.ExtraBold, -0.03),
    headlineLarge = base.headlineLarge.m(FontWeight.ExtraBold, -0.02),
    headlineMedium = base.headlineMedium.m(FontWeight.ExtraBold, -0.02),
    headlineSmall = base.headlineSmall.m(FontWeight.ExtraBold, -0.02),
    titleLarge = base.titleLarge.m(FontWeight.ExtraBold, -0.01),
    titleMedium = base.titleMedium.m(FontWeight.Bold),
    titleSmall = base.titleSmall.m(FontWeight.Bold),
    bodyLarge = base.bodyLarge.m(FontWeight.Medium),
    bodyMedium = base.bodyMedium.m(FontWeight.Medium),
    bodySmall = base.bodySmall.m(FontWeight.SemiBold),
    labelLarge = base.labelLarge.m(FontWeight.Bold),
    labelMedium = base.labelMedium.m(FontWeight.Bold),
    labelSmall = base.labelSmall.m(FontWeight.Bold),
)

/** Big money figures on tiles. */
val AmountLarge = TextStyle(
    fontFamily = Manrope,
    fontWeight = FontWeight.ExtraBold,
    fontSize = 34.sp,
    letterSpacing = (-0.03).em,
)
