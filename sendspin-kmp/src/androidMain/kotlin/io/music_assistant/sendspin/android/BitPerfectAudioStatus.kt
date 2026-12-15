package io.music_assistant.sendspin.android

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Live hardware audio output & Android 14+ USB DAC Bit-Perfect (up to 32-bit / 192 kHz)
 * status exposed by [AudioTrackSink].
 */
public data class BitPerfectSnapshot(
    val bitPerfectEnabled: Boolean = true,
    val prefer32BitOutput: Boolean = true,
    val isBitPerfectActive: Boolean = false,
    val deviceName: String = "",
    val deviceType: String = "",
    val sampleRateHz: Int = 0,
    val sourceBitDepth: Int = 0,
    val bitDepth: Int = 0,
    val channels: Int = 2,
    val statusNote: String = "Ready for 32-bit / 192 kHz Bit-Perfect playback",
)

public object BitPerfectAudioStatus {
    private val _state = MutableStateFlow(BitPerfectSnapshot())
    public val state: StateFlow<BitPerfectSnapshot> = _state.asStateFlow()

    public fun setBitPerfectEnabled(enabled: Boolean) {
        _state.update { it.copy(bitPerfectEnabled = enabled) }
    }

    public fun setPrefer32BitOutput(enabled: Boolean) {
        _state.update { it.copy(prefer32BitOutput = enabled) }
    }

    internal fun update(transform: (BitPerfectSnapshot) -> BitPerfectSnapshot) {
        _state.update(transform)
    }
}
