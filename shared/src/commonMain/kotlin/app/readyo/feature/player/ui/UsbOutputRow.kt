package app.readyo.feature.player.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.readyo.core.designsystem.component.MicroLabel
import app.readyo.core.playback.OutputPath
import app.readyo.core.playback.UsbOutputState
import app.readyo.core.playback.UsbSupport
import app.readyo.feature.player.presentation.PlayerAction

/** Shows where audio really goes while a USB DAC is connected, and switches direct output. */
@Composable
internal fun UsbOutputRow(output: UsbOutputState, onAction: (PlayerAction) -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    val usable =
        output.support == UsbSupport.BitPerfect || output.support == UsbSupport.RateMatching
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                output.dacName,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            MicroLabel(usbOutputLabel(output))
        }
        Switch(
            checked = output.enabled && usable,
            enabled = usable,
            onCheckedChange = { enabled ->
                if (enabled && output.support == UsbSupport.BitPerfect) confirming = true
                else onAction(PlayerAction.SetUsbDirect(enabled))
            },
            modifier = Modifier.semantics { contentDescription = "Direct USB output" },
        )
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Turn your DAC down first") },
            text = {
                Text(
                    "Direct output skips Android's volume control, so music may start at full volume. Lower the volume on your DAC or amp before you continue. Sounds from other apps may not play through the DAC while this is on.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onAction(PlayerAction.SetUsbDirect(true))
                    }
                ) {
                    Text("Turn on")
                }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
}

internal fun usbOutputLabel(output: UsbOutputState): String {
    val rate = output.sampleRate.let { if (it % 1000 == 0) "${it / 1000}" else "${it / 1000.0}" }
    return when (output.path) {
        OutputPath.BitPerfect -> "BIT-PERFECT · $rate kHz · ${output.bits}-bit"
        OutputPath.Direct -> "UNMIXED · $rate kHz · reduced to ${minOf(output.bits, 24)}-bit"
        OutputPath.RateMatched -> "MATCHED RATE · $rate kHz · Android mixer"
        OutputPath.System ->
            when (output.support) {
                UsbSupport.NeedsNewerAndroid -> "Direct output needs Android 14"
                UsbSupport.Unsupported -> "This phone doesn't offer direct output"
                else -> "ANDROID MIXER · may be resampled"
            }
    }
}
