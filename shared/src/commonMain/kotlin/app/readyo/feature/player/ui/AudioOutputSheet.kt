package app.readyo.feature.player.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.readyo.core.designsystem.component.MicroLabel
import app.readyo.core.designsystem.component.SectionHeader
import app.readyo.core.designsystem.theme.ReadyOCassettePalette
import app.readyo.core.playback.AudioOutputKind
import app.readyo.core.playback.AudioOutputState
import app.readyo.feature.player.presentation.PlayerAction
import app.readyo.feature.player.ui.component.DeckSlider

/** Choose where the music plays: this phone, or a Cast device on the same network. */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun AudioOutputSheet(state: AudioOutputState, onAction: (PlayerAction) -> Unit) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = { onAction(PlayerAction.CloseOutputs) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        containerColor = colors.surface,
        contentColor = colors.onSurface,
        scrimColor = Color.Black.copy(alpha = 0.66f),
        dragHandle = {
            Box(
                Modifier.padding(vertical = 11.dp)
                    .width(36.dp)
                    .height(3.dp)
                    .background(colors.outline, RoundedCornerShape(4.dp))
            )
        },
    ) {
        Column(
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp)) {
                SectionHeader("Play on")
                MicroLabel("SPEAKERS AND TVS ON YOUR WI-FI")
            }
            OutputRow(
                name = "This phone",
                detail = "PHONE AUDIO",
                icon = OutputIcon.Phone,
                selected = state.connected == null && state.connectingId == null,
            ) {
                onAction(PlayerAction.SelectOutput(null))
            }
            state.devices.forEach { device ->
                val connecting = state.connectingId == device.id
                OutputRow(
                    name = device.name,
                    detail = if (connecting) "CONNECTING" else "GOOGLE CAST",
                    icon =
                        if (device.kind == AudioOutputKind.Tv) OutputIcon.Tv
                        else OutputIcon.Speaker,
                    selected = state.connected?.id == device.id,
                    connecting = connecting,
                ) {
                    onAction(PlayerAction.SelectOutput(device.id))
                }
            }
            if (state.devices.isEmpty()) {
                Text(
                    "Looking for devices. Make sure your TV or speaker is on and uses the same Wi-Fi as this phone.",
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = colors.onSurfaceVariant,
                )
            }
            state.error?.let { message ->
                Text(
                    message,
                    modifier =
                        Modifier.padding(horizontal = 4.dp, vertical = 8.dp).semantics {
                            liveRegion = LiveRegionMode.Polite
                        },
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    color = colors.error,
                )
            }
            if (state.connected != null && state.volume != null) {
                VolumeRow(state.volume, state.connected.name) {
                    onAction(PlayerAction.SetOutputVolume(it))
                }
            }
        }
    }
}

@Composable
private fun OutputRow(
    name: String,
    detail: String,
    icon: OutputIcon,
    selected: Boolean,
    connecting: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier =
            Modifier.fillMaxWidth().semantics {
                role = Role.RadioButton
                this.selected = selected
            },
        shape = RoundedCornerShape(12.dp),
        color = if (selected) colors.primaryContainer else colors.surfaceVariant,
        contentColor = colors.onSurface,
        border =
            BorderStroke(
                1.dp,
                if (selected) colors.primary else colors.outline.copy(alpha = 0.6f),
            ),
    ) {
        Row(
            Modifier.heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            OutputGlyph(icon, colors.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(
                    name,
                    fontSize = 16.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                MicroLabel(detail)
            }
            if (connecting) {
                CircularProgressIndicator(
                    Modifier.size(19.dp),
                    color = colors.primary,
                    strokeWidth = 2.dp,
                )
            } else {
                Box(
                    Modifier.width(15.dp)
                        .height(3.dp)
                        .background(
                            if (selected) ReadyOCassettePalette.keyLamp
                            else ReadyOCassettePalette.oxideTape,
                            RoundedCornerShape(2.dp),
                        )
                )
            }
        }
    }
}

@Composable
private fun VolumeRow(volume: Float, deviceName: String, onChange: (Float) -> Unit) {
    var dragged by remember { mutableStateOf<Float?>(null) }
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        MicroLabel("VOLUME")
        DeckSlider(
            value = dragged ?: volume,
            max = 1f,
            onValueChange = { dragged = it },
            // One request per gesture; each volume change is a network message to the device.
            onValueChangeFinished = {
                dragged?.let(onChange)
                dragged = null
            },
            modifier =
                Modifier.weight(1f).semantics { contentDescription = "Volume on $deviceName" },
        )
    }
}

private enum class OutputIcon {
    Phone,
    Tv,
    Speaker,
}

@Composable
private fun OutputGlyph(icon: OutputIcon, color: Color) {
    Canvas(Modifier.size(24.dp)) {
        val unit = size.width / 24f
        val stroke = Stroke(1.7f * unit)
        fun box(x: Float, y: Float, width: Float, height: Float) =
            drawRoundRect(
                color,
                Offset(x * unit, y * unit),
                Size(width * unit, height * unit),
                CornerRadius(2 * unit),
                style = stroke,
            )
        fun line(from: Float, to: Float, y: Float) =
            drawLine(color, Offset(from * unit, y * unit), Offset(to * unit, y * unit), 1.7f * unit)
        when (icon) {
            OutputIcon.Phone -> {
                box(7f, 3f, 10f, 18f)
                line(11f, 13f, 18f)
            }
            OutputIcon.Tv -> {
                box(3f, 5f, 18f, 12f)
                line(8f, 16f, 20f)
            }
            OutputIcon.Speaker -> {
                box(6f, 3f, 12f, 18f)
                drawCircle(color, 3 * unit, Offset(12 * unit, 14 * unit), style = stroke)
                drawCircle(color, 1.1f * unit, Offset(12 * unit, 7.5f * unit))
            }
        }
    }
}
