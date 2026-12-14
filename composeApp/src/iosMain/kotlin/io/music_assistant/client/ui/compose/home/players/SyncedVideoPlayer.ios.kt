package io.music_assistant.client.ui.compose.home.players

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

actual val isSyncedVideoSupported: Boolean = false

@Composable
actual fun SyncedVideoBox(
    modifier: Modifier,
    title: String,
    artist: String,
    album: String,
    uri: String,
    durationSec: Int,
    isPlaying: Boolean,
    elapsedSec: Double,
    serverBaseUrl: String,
    authToken: String?,
    onClose: () -> Unit,
) {
    // Synced YouTube video overlay is Android-only.
}
