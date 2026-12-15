package io.music_assistant.client.ui.compose.home.players

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

expect val isSyncedVideoSupported: Boolean

/**
 * Retains which player currently has Synced Video mode open across orientation / layout swaps
 * (e.g. narrow BarWithDrawerLayout <-> wide RailLayout when rotating a phone to landscape).
 */
object SyncedVideoSession {
    private val _activePlayerId = MutableStateFlow<String?>(null)
    val activePlayerId: StateFlow<String?> = _activePlayerId.asStateFlow()

    /** Platform hook invoked synchronously on [close] to stop & tear down video immediately. */
    var onCloseImmediate: (() -> Unit)? = null

    fun open(playerId: String) {
        _activePlayerId.value = playerId
    }

    fun close() {
        if (_activePlayerId.value != null) {
            _activePlayerId.value = null
        }
        onCloseImmediate?.invoke()
    }
}

@Composable
expect fun SyncedVideoBox(
    modifier: Modifier,
    playerId: String,
    positionKey: String,
    title: String,
    artist: String,
    album: String,
    uri: String,
    durationSec: Int,
    isPlaying: Boolean,
    elapsedSec: Double,
    serverBaseUrl: String,
    authToken: String?,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeekTo: (Long) -> Unit = {},
    onClose: () -> Unit,
)

@Composable
expect fun FullscreenVideoHost()

@Composable
expect fun AudiophileStatusBadge(
    modifier: Modifier,
    onClick: () -> Unit,
)

@Composable
expect fun NowPlayingExploreSheet(
    visible: Boolean,
    initialTab: String,
    title: String,
    artist: String,
    album: String,
    uri: String,
    durationSec: Int,
    elapsedSec: Double,
    queueId: String,
    serverBaseUrl: String,
    authToken: String?,
    onSeekTo: (Long) -> Unit,
    onDismiss: () -> Unit,
)
