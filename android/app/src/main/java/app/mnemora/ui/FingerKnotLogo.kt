package app.mnemora.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Exact Study 1 · Finger knot mark ported directly from RemembranceStringLogo.tsx (viewBox 0 0 64 64).
 * Studies 2 and 3, the logo chooser, and logo downloads are intentionally excluded.
 */
@Composable
fun FingerKnotLogo(
    size: Dp = 32.dp,
    color: Color = MaterialTheme.colorScheme.primary,
    knockoutColor: Color = MaterialTheme.colorScheme.background,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val sx = this.size.width / 64f
        val sy = this.size.height / 64f
        val scale = minOf(sx, sy)

        val archLeft = Path().apply {
            moveTo(11f * sx, 45f * sy)
            cubicTo(11f * sx, 30f * sy, 15f * sx, 19f * sy, 22f * sx, 20f * sy)
            cubicTo(28f * sx, 21f * sy, 29f * sx, 36f * sy, 30f * sx, 43f * sy)
        }
        val knockout = Path().apply {
            moveTo(25f * sx, 32f * sy)
            cubicTo(30f * sx, 28f * sy, 37f * sx, 28f * sy, 42f * sx, 32f * sy)
        }
        val archRight = Path().apply {
            moveTo(30f * sx, 43f * sy)
            cubicTo(31f * sx, 31f * sy, 36f * sx, 18f * sy, 43f * sx, 19f * sy)
            cubicTo(50f * sx, 20f * sy, 51f * sx, 32f * sy, 49f * sx, 41f * sy)
            cubicTo(48f * sx, 48f * sy, 54f * sx, 51f * sy, 58f * sx, 46f * sy)
        }
        val crossTie = Path().apply {
            moveTo(12f * sx, 38f * sy)
            cubicTo(20f * sx, 28f * sy, 44f * sx, 26f * sy, 52f * sx, 35f * sy)
        }

        drawPath(archLeft, color, style = Stroke(5.8f * scale, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(knockout, knockoutColor, style = Stroke(10.2f * scale, cap = StrokeCap.Round))
        drawPath(archRight, color, style = Stroke(5.8f * scale, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawPath(crossTie, color, style = Stroke(5.2f * scale, cap = StrokeCap.Round))
    }
}
