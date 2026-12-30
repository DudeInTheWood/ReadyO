package app.readyo.feature.player.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.readyo.core.playback.AudioOutputController
import app.readyo.core.playback.AudioOutputState
import app.readyo.core.playback.PlayerController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PlayerViewModel(
    private val controller: PlayerController,
    private val outputs: AudioOutputController? = null,
) : ViewModel() {
    private val mutableExpanded = MutableStateFlow(false)
    private val mutableChoosingOutput = MutableStateFlow(false)
    private val outputState = outputs?.state ?: MutableStateFlow(AudioOutputState())
    private var requestedOutput: String? = null
    val uiState =
        combine(controller.state, mutableExpanded, outputState, mutableChoosingOutput) {
                playback,
                expanded,
                output,
                choosing ->
                PlayerUiState(playback, expanded && playback.item != null, output, choosing)
            }
            .stateIn(
                viewModelScope,
                SharingStarted.Eagerly,
                PlayerUiState(controller.state.value, outputs = outputState.value),
            )

    init {
        // Keep the list open while connecting so a failure is explained where it was requested.
        viewModelScope.launch {
            outputState.collect { output ->
                if (requestedOutput != null && output.connected?.id == requestedOutput) {
                    closeOutputs()
                }
            }
        }
    }

    fun onAction(action: PlayerAction) {
        when (action) {
            is PlayerAction.Select -> {
                if (action.index !in action.items.indices) return
                controller.select(action.items, action.index)
                mutableExpanded.value = true
            }
            is PlayerAction.Seek -> controller.seek(action.positionMillis)
            PlayerAction.TogglePlayback -> controller.toggle()
            PlayerAction.Previous -> controller.previous()
            PlayerAction.Next -> controller.next()
            PlayerAction.Expand -> mutableExpanded.value = controller.state.value.item != null
            PlayerAction.Collapse -> mutableExpanded.value = false
            PlayerAction.OpenOutputs -> {
                if (!outputState.value.isSupported) return
                mutableChoosingOutput.value = true
                outputs?.setDiscovering(true)
            }
            PlayerAction.CloseOutputs -> closeOutputs()
            is PlayerAction.SelectOutput -> {
                if (action.deviceId == outputState.value.connected?.id) {
                    closeOutputs()
                } else {
                    requestedOutput = action.deviceId
                    outputs?.select(action.deviceId)
                    if (action.deviceId == null) closeOutputs()
                }
            }
            is PlayerAction.SetOutputVolume -> outputs?.setVolume(action.volume.coerceIn(0f, 1f))
        }
    }

    private fun closeOutputs() {
        requestedOutput = null
        mutableChoosingOutput.value = false
        outputs?.setDiscovering(false)
    }

    override fun onCleared() {
        outputs?.setDiscovering(false)
    }
}
