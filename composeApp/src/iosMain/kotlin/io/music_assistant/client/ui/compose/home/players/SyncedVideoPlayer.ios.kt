package io.music_assistant.client.ui.compose.home.players

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

actual val isSyncedVideoSupported: Boolean = false

@Composable
actual fun SyncedVideoBox(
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
    onClose: () -> Unit,
) {
    // Synced YouTube video overlay is Android-only.
}

@Composable
actual fun FullscreenVideoHost() {
    // Fullscreen landscape synced video host is Android-only.
}

@Composable
actual fun AudiophileStatusBadge(
    modifier: Modifier,
    onClick: () -> Unit,
) {
    // Hardware USB DAC Bit-Perfect badge is Android-only.
}

@Composable
actual fun NowPlayingExploreSheet(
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
) {
    // Rich Spotify/Wavio Now Playing explore sheet is Android-only.
}
