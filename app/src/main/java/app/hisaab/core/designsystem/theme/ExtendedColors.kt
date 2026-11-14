package app.hisaab.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** A tile colour pair: [container] is the tile background, [content] the icon/accent on it. */
@Immutable
data class TonePair(val container: Color, val content: Color)

enum class CategoryTone { GREEN, ORANGE, VIOLET, BLUE, YELLOW, PINK, TEAL, RED, SLATE }

/**
 * Semantic money colours plus the category palette. Category colours are stable keys
 * (stored on the category) so a category looks the same everywhere, in both themes.
 */
@Immutable
data class HisaabExtendedColors(
    val income: Color,
    val expense: Color,
    val neutralAmount: Color,
    val incomeTone: TonePair,
    val expenseTone: TonePair,
    val warningTone: TonePair,
    val categoryTones: Map<CategoryTone, TonePair>,
) {
    fun tone(key: CategoryTone): TonePair = categoryTones.getValue(key)
}

internal val LightExtended = HisaabExtendedColors(
    income = Color(0xFF1E7A45),
    expense = Color(0xFFB42318),
    neutralAmount = Color(0xFF3E3A55),
    incomeTone = TonePair(Color(0xFFDDF1E6), Color(0xFF1E6B48)),
    expenseTone = TonePair(Color(0xFFFDE3E0), Color(0xFFB42318)),
    warningTone = TonePair(Color(0xFFFFF0C7), Color(0xFF6B4E00)),
    categoryTones = mapOf(
        CategoryTone.GREEN to TonePair(Color(0xFFDDF1E6), Color(0xFF1E6B48)),
        CategoryTone.ORANGE to TonePair(Color(0xFFFDE7D6), Color(0xFFA84E12)),
        CategoryTone.VIOLET to TonePair(Color(0xFFE8E3FF), Color(0xFF4B3BC9)),
        CategoryTone.BLUE to TonePair(Color(0xFFDCEEFA), Color(0xFF1F6390)),
        CategoryTone.YELLOW to TonePair(Color(0xFFFFF0C7), Color(0xFF7A5A00)),
        CategoryTone.PINK to TonePair(Color(0xFFFCE1EC), Color(0xFFA3245A)),
        CategoryTone.TEAL to TonePair(Color(0xFFD3F1EC), Color(0xFF0B6B5E)),
        CategoryTone.RED to TonePair(Color(0xFFFDE3E0), Color(0xFFA8321F)),
        CategoryTone.SLATE to TonePair(Color(0xFFE6E4EE), Color(0xFF4A4760)),
    ),
)

internal val DarkExtended = HisaabExtendedColors(
    income = Color(0xFF7BD9A2),
    expense = Color(0xFFFF9A8C),
    neutralAmount = Color(0xFFCFCAE2),
    incomeTone = TonePair(Color(0xFF1C3A2A), Color(0xFF8FDCB0)),
    expenseTone = TonePair(Color(0xFF41201C), Color(0xFFFFA89C)),
    warningTone = TonePair(Color(0xFF3B3010), Color(0xFFF5D27A)),
    categoryTones = mapOf(
        CategoryTone.GREEN to TonePair(Color(0xFF1C3A2A), Color(0xFF8FDCB0)),
        CategoryTone.ORANGE to TonePair(Color(0xFF412A18), Color(0xFFFFB98A)),
        CategoryTone.VIOLET to TonePair(Color(0xFF2C2556), Color(0xFFC6BFFF)),
        CategoryTone.BLUE to TonePair(Color(0xFF16324A), Color(0xFF94CBF2)),
        CategoryTone.YELLOW to TonePair(Color(0xFF3B3010), Color(0xFFF5D27A)),
        CategoryTone.PINK to TonePair(Color(0xFF42192C), Color(0xFFFFA8C8)),
        CategoryTone.TEAL to TonePair(Color(0xFF113A35), Color(0xFF86DDCF)),
        CategoryTone.RED to TonePair(Color(0xFF41201C), Color(0xFFFFA89C)),
        CategoryTone.SLATE to TonePair(Color(0xFF2A2838), Color(0xFFC8C4DA)),
    ),
)

val LocalHisaabColors = staticCompositionLocalOf { LightExtended }
