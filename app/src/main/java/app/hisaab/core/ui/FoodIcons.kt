package app.hisaab.core.ui

import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color

/**
 * Category icons Material's set doesn't have, drawn for Hisaab in the same outlined style: a 24-unit grid, 2-unit
 * round strokes. Icon() tints them like any other icon.
 */
object FoodIcons {
    /** An apple with a stem and a leaf. */
    val Fruit: ImageVector by lazy {
        outlined("Fruit") {
            // Body: two lobes meeting at the top dip and the bottom.
            moveTo(12f, 8f)
            curveTo(10.5f, 6.8f, 7.5f, 6.6f, 6f, 8.6f)
            curveTo(4.3f, 10.9f, 5f, 15.5f, 7.5f, 18.6f)
            curveTo(8.7f, 20.1f, 10.2f, 20.6f, 12f, 19.8f)
            curveTo(13.8f, 20.6f, 15.3f, 20.1f, 16.5f, 18.6f)
            curveTo(19f, 15.5f, 19.7f, 10.9f, 18f, 8.6f)
            curveTo(16.5f, 6.6f, 13.5f, 6.8f, 12f, 8f)
            close()
            // Stem.
            moveTo(12f, 8f)
            curveTo(12f, 6.2f, 11.6f, 4.6f, 10.6f, 3.4f)
            // Leaf.
            moveTo(12.4f, 5.6f)
            curveTo(13.2f, 3.8f, 15.2f, 3f, 17.2f, 3.4f)
            curveTo(16.6f, 5.2f, 14.6f, 6.2f, 12.4f, 5.6f)
            close()
        }
    }

    /** A carrot with its greens. */
    val Vegetable: ImageVector by lazy {
        outlined("Vegetable") {
            // Root, narrowing to the tip at the bottom left.
            moveTo(15.6f, 8.4f)
            curveTo(13.8f, 6.6f, 11f, 6.9f, 9.6f, 8.9f)
            lineTo(4.2f, 18.8f)
            curveTo(3.9f, 19.4f, 4.6f, 20.1f, 5.2f, 19.8f)
            lineTo(15.1f, 14.4f)
            curveTo(17.1f, 13f, 17.4f, 10.2f, 15.6f, 8.4f)
            close()
            // Ridges.
            moveTo(8.4f, 13.4f)
            lineTo(10.2f, 14.6f)
            moveTo(10.8f, 9.8f)
            lineTo(12.4f, 11.2f)
            // Greens.
            moveTo(15.6f, 8.4f)
            lineTo(19.8f, 4.2f)
            moveTo(14.8f, 7.6f)
            curveTo(14.6f, 5.8f, 15.2f, 4.2f, 16.6f, 3f)
            moveTo(16.4f, 9.2f)
            curveTo(18.2f, 9.4f, 19.8f, 8.8f, 21f, 7.4f)
        }
    }

    private fun outlined(name: String, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .path(
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = draw,
            )
            .build()
}
