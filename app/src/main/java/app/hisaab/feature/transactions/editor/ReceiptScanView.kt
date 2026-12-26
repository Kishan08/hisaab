package app.hisaab.feature.transactions.editor

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp
import app.hisaab.receipt.ReceiptProgress
import app.hisaab.receipt.ocr.TextBox
import kotlin.math.atan2

/** The receipt while it's being read: a line sweeps over it until the text is found, then each line fills in as it's read. */
@Composable
internal fun ReceiptScanView(progress: ReceiptProgress?, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val found = progress?.lines.orEmpty()
    val stage = when {
        progress == null -> "Opening the image…"
        found.isEmpty() -> "Looking for text…"
        else -> "Reading the text…"
    }
    Column(
        modifier.fillMaxSize().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (progress == null) CircularProgressIndicator() else ScannedImage(progress)
        }
        Text(
            if (found.isEmpty()) stage else "Reading line ${minOf(progress!!.read + 1, found.size)} of ${found.size}",
            style = MaterialTheme.typography.titleMedium,
            // Screen readers announce each stage, not each line.
            modifier = Modifier.clearAndSetSemantics {
                contentDescription = stage
                liveRegion = LiveRegionMode.Polite
            },
        )
        Text(
            "Read on this phone. You can check everything before saving.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onStop) { Text("Stop and enter by hand") }
    }
}

@Composable
private fun ScannedImage(progress: ReceiptProgress) {
    val image = remember(progress.preview) { progress.preview.asImageBitmap() }
    val scheme = MaterialTheme.colorScheme
    // Receipts are mostly white paper, in the dark theme too.
    val ink = if (scheme.primary.luminance() < scheme.inversePrimary.luminance()) scheme.primary else scheme.inversePrimary
    val read by animateFloatAsState(progress.read.toFloat(), label = "read")
    Box(Modifier.aspectRatio(image.width.toFloat() / image.height).clip(RoundedCornerShape(12.dp))) {
        Image(image, contentDescription = "Receipt", modifier = Modifier.fillMaxSize())
        if (progress.lines.isEmpty()) {
            if (ValueAnimator.areAnimatorsEnabled()) Sweep(ink)
        } else {
            Canvas(Modifier.fillMaxSize()) {
                val scale = size.width / image.width
                progress.lines.forEachIndexed { i, line -> drawLine(line.scaled(scale), ink, done = (read - i).coerceIn(0f, 1f)) }
            }
        }
    }
}

@Composable
private fun Sweep(color: Color) {
    val position by rememberInfiniteTransition(label = "sweep").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1_400, easing = LinearEasing), RepeatMode.Reverse),
        label = "position",
    )
    Canvas(Modifier.fillMaxSize()) {
        val y = size.height * position
        val glow = 32.dp.toPx()
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, color.copy(alpha = 0.35f), Color.Transparent), startY = y - glow, endY = y + glow),
            topLeft = Offset(0f, y - glow),
            size = Size(size.width, glow * 2),
        )
        drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 2.dp.toPx())
    }
}

/** [done] goes from 0, only found, to 1, read. */
private fun DrawScope.drawLine(line: TextBox, color: Color, done: Float) {
    val centre = Offset(line.centreX, line.centreY)
    val box = Size(line.width, line.height)
    val corner = Offset(centre.x - box.width / 2, centre.y - box.height / 2)
    val round = CornerRadius(3.dp.toPx())
    rotate(Math.toDegrees(atan2(line.sin, line.cos).toDouble()).toFloat(), centre) {
        drawRoundRect(color.copy(alpha = 0.25f * done), corner, box, round)
        drawRoundRect(color.copy(alpha = 0.35f + 0.65f * done), corner, box, round, style = Stroke(1.dp.toPx()))
    }
}
