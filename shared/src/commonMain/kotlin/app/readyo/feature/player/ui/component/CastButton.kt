package app.readyo.feature.player.ui.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.readyo.core.designsystem.theme.ReadyOCassettePalette

/** Lit like the transport keys while another device is playing. */
@Composable
internal fun CastButton(castingTo: String?, onClick: () -> Unit) {
    val light by
        animateFloatAsState(if (castingTo != null) 1f else 0f, tween(420), label = "Cast lamp")
    val colors = MaterialTheme.colorScheme
    val materials = ReadyOCassettePalette
    Surface(
        onClick = onClick,
        modifier =
            Modifier.size(48.dp).padding(2.dp).semantics {
                contentDescription =
                    if (castingTo != null) "Casting to $castingTo. Choose where to play"
                    else "Cast. Choose where to play"
            },
        shape = RoundedCornerShape(10.dp),
        color = colors.surface,
        border = BorderStroke(1.dp, lerp(colors.outline, materials.keyAmberTop, light)),
    ) {
        Box(
            Modifier.fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to lerp(colors.surface, materials.keyAmberTop, light),
                        0.38f to lerp(colors.surface, materials.keyAmberMiddle, light),
                        1f to lerp(colors.surface, materials.keyAmberBottom, light),
                    )
                ),
            contentAlignment = Alignment.Center,
        ) {
            CastGlyph(
                lerp(colors.onSurface, materials.keyLegendLit, light),
                connected = castingTo != null,
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
internal fun CastGlyph(color: Color, connected: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val unit = size.width / 24f
        val stroke = Stroke(1.8f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        val corner = 1.5f * unit
        val screen =
            Path().apply {
                moveTo(3 * unit, 8 * unit)
                lineTo(3 * unit, 5 * unit + corner)
                quadraticTo(3 * unit, 5 * unit, 3 * unit + corner, 5 * unit)
                lineTo(21 * unit - corner, 5 * unit)
                quadraticTo(21 * unit, 5 * unit, 21 * unit, 5 * unit + corner)
                lineTo(21 * unit, 19 * unit - corner)
                quadraticTo(21 * unit, 19 * unit, 21 * unit - corner, 19 * unit)
                lineTo(14 * unit, 19 * unit)
            }
        drawPath(screen, color, style = stroke)
        for (radius in listOf(4f, 7.5f)) {
            drawArc(
                color,
                startAngle = -90f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = Offset((3 - radius) * unit, (19 - radius) * unit),
                size = Size(radius * 2 * unit, radius * 2 * unit),
                style = stroke,
            )
        }
        drawCircle(color, 1.2f * unit, Offset(3.6f * unit, 18.4f * unit))
        if (connected) {
            val picture =
                Path().apply {
                    moveTo(7 * unit, 7.5f * unit)
                    lineTo(18 * unit, 7.5f * unit)
                    lineTo(18 * unit, 16.5f * unit)
                    lineTo(13.8f * unit, 16.5f * unit)
                    quadraticTo(12.2f * unit, 11.4f * unit, 7 * unit, 9.9f * unit)
                    close()
                }
            drawPath(picture, color)
        }
    }
}
