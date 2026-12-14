package io.music_assistant.client.ui.compose.home.players

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

expect val isSyncedVideoSupported: Boolean

@Composable
expect fun SyncedVideoBox(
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
)
