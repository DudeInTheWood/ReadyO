package app.readyo.feature.player.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp

/** Thin tape-line slider shared by the song timeline and Cast volume. */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun DeckSlider(
    value: Float,
    max: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Slider(
        value = value,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        valueRange = 0f..max,
        modifier = modifier,
        thumb = { Box(Modifier.size(12.dp).background(colors.primary, CircleShape)) },
        track = {
            Box(
                Modifier.fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(colors.outlineVariant)
            ) {
                Box(
                    Modifier.fillMaxWidth((value / max).coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(colors.primary)
                )
            }
        },
    )
}
