@file:Suppress("MagicNumber")

package io.music_assistant.client.ui.compose.home.players

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.OrientationEventListener
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import io.music_assistant.client.data.PlayerPositionTracker
import io.music_assistant.client.imageloader.rememberArtworkRequest
import io.music_assistant.client.nav.BackHandler
import io.music_assistant.client.settings.SettingsRepository
import io.music_assistant.sendspin.android.BitPerfectAudioStatus
import io.music_assistant.sendspin.android.BitPerfectSnapshot
import io.music_assistant.sendspin.api.AudioCodec
import io.music_assistant.sendspin.api.SampleRateRange
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.koin.core.context.GlobalContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.roundToLong

actual val isSyncedVideoSupported: Boolean = true

/**
 * Coordinates Activity screen orientation with [MainActivity] when Synced Video mode is open:
 * - [SENSOR_AUTO]: unlocks full sensor rotation so turning a phone sideways automatically rotates
 *   the video to landscape fullscreen (even if Android's Auto-Rotate tile is off).
 * - [FORCE_LANDSCAPE]: user tapped Fullscreen while holding the phone upright.
 * - [FORCE_PORTRAIT]: temporary hold when user tapped Exit Fullscreen while still holding sideways;
 *   automatically returns to [SENSOR_AUTO] as soon as the phone is held upright again.
 * - [NORMAL]: video is closed; MainActivity applies its normal portrait/tablet rule.
 */
enum class VideoOrientationMode {
    NORMAL,
    SENSOR_AUTO,
    FORCE_LANDSCAPE,
    FORCE_PORTRAIT,
}

object VideoOrientationController {
    val mode = MutableStateFlow(VideoOrientationMode.NORMAL)
}

private const val PREFS_NAME = "ma_video_offsets"
private const val AUDIOPHILE_PREFS = "ma_audiophile_prefs"
private const val KEY_BIT_PERFECT = "bit_perfect_enabled"
private const val KEY_PREFER_32BIT = "prefer_32bit_output"
private const val COMPACT_PHONE_MAX_SW_DP = 600

private val SpotifyGreen = Color(0xFF1DB954)
private val SpotifyBrightGreen = Color(0xFF1ED760)
private val AudiophileGold = Color(0xFFFFC107)
private val SheetBg = Color(0xFF121212)
private val CardBg = Color(0xFF1C1C1E)
private val PillBg = Color(0xFF28282B)

private data class VideoCandidate(
    val id: String,
    val title: String,
    val channel: String,
    val duration: String,
    val autoOffset: Double = 0.0,
)

private data class ActiveVideoData(
    val playerId: String,
    val positionKey: String,
    val title: String,
    val artist: String,
    val album: String,
    val uri: String,
    val durationSec: Int,
    val isPlaying: Boolean,
    val elapsedSec: Double,
    val serverBaseUrl: String,
    val authToken: String?,
    val onPlayPause: () -> Unit,
    val onNext: () -> Unit,
    val onPrevious: () -> Unit,
    val onSeekTo: (Long) -> Unit = {},
    val onClose: () -> Unit,
) {
    val trackKey: String get() = "$uri|$title|$artist"
}

private data class VideoEngineUiState(
    val loading: Boolean = true,
    val videos: List<VideoCandidate> = emptyList(),
    val videoIndex: Int = 0,
    val videoOffset: Double = 0.0,
    val videoMuted: Boolean = true,
    val driftMs: Int? = null,
    val pllRate: Double = 1.0,
    val ytState: Int = -1,
    val isFullscreen: Boolean = false,
    val zoomScale: Float = 1f,
    val webViewGen: Int = 0,
)

private interface VideoEngineActions {
    fun toggleMute()
    fun nudge(delta: Double)
    fun resetOffset()
    fun forceResync()
    fun nextVideo()
    fun retry()
    fun toggleZoomFill()
    fun enterFullscreen()
    fun exitFullscreen()
    fun closeVideo()
}

private data class InlineBoundsEntry(
    val token: Long,
    val rect: Rect,
)

private object ActiveVideoBus {
    val data = MutableStateFlow<ActiveVideoData?>(null)
    val uiState = MutableStateFlow(VideoEngineUiState())
    val inlineBounds = MutableStateFlow<InlineBoundsEntry?>(null)

    @SuppressLint("StaticFieldLeak")
    var webView: WebView? = null
    var actions: VideoEngineActions? = null

    fun setInlineBounds(token: Long, rect: Rect) {
        if (rect.width > 1f && rect.height > 1f) {
            inlineBounds.value = InlineBoundsEntry(token, rect)
        }
    }

    fun clearInlineBounds(token: Long) {
        if (inlineBounds.value?.token == token) {
            inlineBounds.value = null
        }
    }
}

private class SyncTelemetryBridge(
    private val mainHandler: Handler,
    private val onTelemetryUpdate: (driftMs: Int, rate: Double, state: Int, ytPosSec: Double) -> Unit,
    private val onUserSeekRequest: (sec: Double) -> Unit,
) {
    @JavascriptInterface
    fun onTelemetry(driftMs: Int, rate: Double, state: Int, ytPosSec: Double) {
        mainHandler.post { onTelemetryUpdate(driftMs, rate, state, ytPosSec) }
    }

    @JavascriptInterface
    fun onUserSeek(sec: Double) {
        if (!sec.isNaN() && !sec.isInfinite() && sec >= 0.0) {
            mainHandler.post { onUserSeekRequest(sec) }
        }
    }
}

private data class LrcLine(
    val timeSec: Double,
    val text: String,
)

private data class WikiCardInfo(
    val title: String,
    val description: String,
    val extract: String,
    val thumbnail: String,
    val url: String,
    val genres: List<String> = emptyList(),
)

private data class RelatedTrackItem(
    val name: String,
    val artist: String,
    val album: String,
    val uri: String,
    val image: String,
)

private data class EnrichPayload(
    val videos: List<VideoCandidate> = emptyList(),
    val lrcLines: List<LrcLine> = emptyList(),
    val plainLyrics: String = "",
    val lyricsSource: String = "",
    val movieInfo: WikiCardInfo? = null,
    val songInfo: WikiCardInfo? = null,
    val artistInfo: WikiCardInfo? = null,
    val albumSectionLabel: String = "More from this Album",
    val albumTracks: List<RelatedTrackItem> = emptyList(),
    val artistTracks: List<RelatedTrackItem> = emptyList(),
)

private data class PanelStateInfo(
    val irAvailable: Boolean = false,
    val serverFormatLabel: String = "",
    val serverIsHiRes: Boolean = false,
    val isRadio: Boolean = false,
    val radioStation: String = "",
    val liveTitle: String = "",
    val liveArtist: String = "",
    val liveElapsedSec: Double = 0.0,
    val livePlaying: Boolean = false,
    val fetchedAtMs: Long = 0L,
)

private fun estimateAudioOutputLatencySec(context: Context): Double {
    return runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 0.0
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val hasWiredOrUsb = outs.any {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                it.type == AudioDeviceInfo.TYPE_USB_DEVICE ||
                it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
        val hasBt = outs.any {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
        }
        when {
            hasWiredOrUsb -> 0.02
            hasBt -> 0.18
            else -> 0.0
        }
    }.getOrDefault(0.0)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun loadSavedOffset(context: Context, videoId: String, fallbackAuto: Double = 0.0): Double {
    if (videoId.isBlank()) return fallbackAuto
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return if (prefs.contains(videoId)) prefs.getFloat(videoId, 0f).toDouble() else fallbackAuto
}

private fun saveVideoOffset(context: Context, videoId: String, offsetSec: Double) {
    if (videoId.isBlank()) return
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val rounded = round(offsetSec * 100.0) / 100.0
    prefs.edit().putFloat(videoId, rounded.toFloat()).apply()
}

private fun clearSavedOffset(context: Context, videoId: String) {
    if (videoId.isBlank()) return
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().remove(videoId).apply()
}

private fun formatOffsetLabel(offsetSec: Double): String {
    val r = round(offsetSec * 100.0) / 100.0
    val sign = if (r > 0) "+" else ""
    val num = if (r == round(r)) {
        String.format(Locale.US, "%.0f", r)
    } else {
        String.format(Locale.US, "%.2f", r).trimEnd('0')
    }
    return "${sign}${num}s"
}

private fun formatSampleRate(hz: Int): String {
    if (hz <= 0) return ""
    val khz = hz / 1000.0
    return if (khz == round(khz)) {
        String.format(Locale.US, "%.0fk", khz)
    } else {
        String.format(Locale.US, "%.1fk", khz)
    }
}

private fun resolveImageUrl(serverBaseUrl: String, raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return ""
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
    val base = serverBaseUrl.trimEnd('/').ifBlank { "https://ma.bhavin.lat" }
    return if (trimmed.startsWith("/")) "$base$trimmed" else "$base/$trimmed"
}

private fun parseLrc(raw: String): List<LrcLine> {
    if (raw.isBlank()) return emptyList()
    val tagRegex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?]""")
    val out = ArrayList<LrcLine>()
    for (line in raw.lines()) {
        val matches = tagRegex.findAll(line).toList()
        if (matches.isEmpty()) continue
        val text = line.replace(tagRegex, "").trim()
        if (text.isBlank()) continue
        for (m in matches) {
            val min = m.groupValues[1].toIntOrNull() ?: continue
            val sec = m.groupValues[2].toIntOrNull() ?: continue
            val fracStr = m.groupValues[3]
            val frac = when (fracStr.length) {
                0 -> 0.0
                1 -> (fracStr.toDoubleOrNull() ?: 0.0) / 10.0
                2 -> (fracStr.toDoubleOrNull() ?: 0.0) / 100.0
                else -> (fracStr.take(3).toDoubleOrNull() ?: 0.0) / 1000.0
            }
            out.add(LrcLine(min * 60.0 + sec + frac, text))
        }
    }
    return out.sortedBy { it.timeSec }
}

private fun parseWikiCard(obj: JSONObject?): WikiCardInfo? {
    if (obj == null) return null
    val title = obj.optString("title").trim()
    val extract = obj.optString("extract").trim()
    if (title.isBlank() && extract.isBlank()) return null
    val genresArr = obj.optJSONArray("genres")
    val genres = ArrayList<String>()
    if (genresArr != null) {
        for (i in 0 until genresArr.length()) {
            val g = genresArr.optString(i).trim()
            if (g.isNotBlank()) genres.add(g)
        }
    }
    return WikiCardInfo(
        title = title,
        description = obj.optString("description").trim(),
        extract = extract,
        thumbnail = obj.optString("thumbnail").trim(),
        url = obj.optString("url").trim(),
        genres = genres,
    )
}

private fun parseTrackList(root: JSONObject, key: String, serverBaseUrl: String): List<RelatedTrackItem> {
    val arr = root.optJSONArray(key) ?: return emptyList()
    val out = ArrayList<RelatedTrackItem>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val uri = o.optString("uri").trim()
        val name = o.optString("name").trim()
        if (uri.isBlank() || name.isBlank()) continue
        out.add(
            RelatedTrackItem(
                name = name,
                artist = o.optString("artist_str").trim(),
                album = o.optString("album").trim(),
                uri = uri,
                image = resolveImageUrl(serverBaseUrl, o.optString("image")),
            ),
        )
    }
    return out
}

private suspend fun fetchEnrichPayload(
    serverBaseUrl: String,
    authToken: String?,
    uri: String,
    title: String,
    artist: String,
    album: String,
    durationSec: Int,
): EnrichPayload = withContext(Dispatchers.IO) {
    runCatching {
        val base = serverBaseUrl.trimEnd('/').ifBlank { "https://ma.bhavin.lat" }
        val qs = buildString {
            append("uri=").append(URLEncoder.encode(uri, "UTF-8"))
            append("&title=").append(URLEncoder.encode(title, "UTF-8"))
            append("&artists=").append(URLEncoder.encode(artist, "UTF-8"))
            append("&album=").append(URLEncoder.encode(album, "UTF-8"))
            append("&duration=").append(durationSec)
        }
        val conn = (URL("$base/sp-panel/api/enrich?$qs").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 12000
            if (!authToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $authToken")
            }
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val root = JSONObject(body)

                val vids = ArrayList<VideoCandidate>()
                val arr = root.optJSONArray("videos")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id").trim()
                        if (id.length == 11) {
                            vids.add(
                                VideoCandidate(
                                    id = id,
                                    title = obj.optString("title", title),
                                    channel = obj.optString("channel", ""),
                                    duration = obj.optString("duration", ""),
                                    autoOffset = obj.optDouble("auto_offset", 0.0).takeIf { !it.isNaN() && !it.isInfinite() } ?: 0.0,
                                ),
                            )
                        }
                    }
                }

                val lyricsObj = root.optJSONObject("lyrics")
                val lrcRaw = lyricsObj?.optString("lrc").orEmpty()
                val plainRaw = lyricsObj?.optString("plain").orEmpty()
                val lyricsSrc = lyricsObj?.optString("source").orEmpty()

                return@withContext EnrichPayload(
                    videos = vids,
                    lrcLines = parseLrc(lrcRaw),
                    plainLyrics = plainRaw,
                    lyricsSource = lyricsSrc,
                    movieInfo = parseWikiCard(root.optJSONObject("movie_info")),
                    songInfo = parseWikiCard(root.optJSONObject("song_info")),
                    artistInfo = parseWikiCard(root.optJSONObject("artist_info")),
                    albumSectionLabel = root.optString("album_section_label")
                        .ifBlank { "More from this Album" },
                    albumTracks = parseTrackList(root, "album_tracks", base),
                    artistTracks = parseTrackList(root, "artist_tracks", base),
                )
            }
        } finally {
            conn.disconnect()
        }
    }
    EnrichPayload()
}

private suspend fun fetchPanelState(
    serverBaseUrl: String,
    authToken: String?,
    playerId: String,
): PanelStateInfo = withContext(Dispatchers.IO) {
    runCatching {
        val base = serverBaseUrl.trimEnd('/').ifBlank { "https://ma.bhavin.lat" }
        val qs = if (playerId.isNotBlank()) "?player_id=${URLEncoder.encode(playerId, "UTF-8")}" else ""
        val conn = (URL("$base/sp-panel/api/state$qs").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5000
            readTimeout = 8000
            if (!authToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $authToken")
            }
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode in 200..299) {
                val root = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val ir = root.optBoolean("ir_available", false)
                val np = root.optJSONObject("now_playing")
                val fmt = np?.optJSONObject("audio_format")
                val artsArr = np?.optJSONArray("artists")
                val parsedArtist = buildList {
                    if (artsArr != null) {
                        for (i in 0 until artsArr.length()) {
                            val n = artsArr.optJSONObject(i)?.optString("name").orEmpty().trim()
                            if (n.isNotEmpty()) add(n)
                        }
                    }
                }.joinToString(", ")
                return@withContext PanelStateInfo(
                    irAvailable = ir,
                    serverFormatLabel = fmt?.optString("label").orEmpty(),
                    serverIsHiRes = fmt?.optBoolean("is_hires", false) ?: false,
                    isRadio = np?.optBoolean("is_radio", false) ?: false,
                    radioStation = np?.optString("radio_station").orEmpty(),
                    liveTitle = np?.optString("title").orEmpty(),
                    liveArtist = parsedArtist,
                    liveElapsedSec = np?.optDouble("elapsed", 0.0)?.takeIf { !it.isNaN() } ?: 0.0,
                    livePlaying = np?.optString("state").equals("playing", ignoreCase = true),
                    fetchedAtMs = System.currentTimeMillis(),
                )
            }
        } finally {
            conn.disconnect()
        }
    }
    PanelStateInfo()
}

private suspend fun postPanelPlay(
    serverBaseUrl: String,
    authToken: String?,
    queueId: String,
    uri: String,
    option: String,
): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val base = serverBaseUrl.trimEnd('/').ifBlank { "https://ma.bhavin.lat" }
        val payload = JSONObject().apply {
            put("queue_id", queueId)
            put("uri", uri)
            put("option", option)
        }.toString()
        val conn = (URL("$base/sp-panel/api/play").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 6000
            readTimeout = 8000
            setRequestProperty("Content-Type", "application/json")
            if (!authToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $authToken")
            }
        }
        try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            conn.responseCode in 200..299
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)
}

private suspend fun postPanelIr(
    serverBaseUrl: String,
    authToken: String?,
    script: String,
    repeat: Int = 1,
): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val base = serverBaseUrl.trimEnd('/').ifBlank { "https://ma.bhavin.lat" }
        val payload = JSONObject().apply {
            put("script", script)
            put("repeat", repeat)
        }.toString()
        val conn = (URL("$base/sp-panel/api/ir").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 6000
            readTimeout = 8000
            setRequestProperty("Content-Type", "application/json")
            if (!authToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $authToken")
            }
        }
        try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            conn.responseCode in 200..299
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(false)
}

private suspend fun fetchVideoCandidates(
    serverBaseUrl: String,
    authToken: String?,
    uri: String,
    title: String,
    artist: String,
    album: String,
    durationSec: Int,
): List<VideoCandidate> = withContext(Dispatchers.IO) {
    val enriched = fetchEnrichPayload(
        serverBaseUrl = serverBaseUrl,
        authToken = authToken,
        uri = uri,
        title = title,
        artist = artist,
        album = album,
        durationSec = durationSec,
    )
    if (enriched.videos.isNotEmpty()) return@withContext enriched.videos

    // Fallback: direct YouTube search HTML extraction (works on any server / if sp-panel is unreachable)
    runCatching {
        val q = "$artist $title official music video".trim()
        val encoded = URLEncoder.encode(q, "UTF-8")
        val conn = (URL("https://www.youtube.com/results?search_query=$encoded").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 10000
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            )
            setRequestProperty("Accept-Language", "en-US,en;q=0.9")
        }
        try {
            if (conn.responseCode in 200..299) {
                val html = conn.inputStream.bufferedReader().use { it.readText() }
                val regex = Regex(""""videoId":"([A-Za-z0-9_-]{11})"""")
                val seen = LinkedHashSet<String>()
                for (m in regex.findAll(html)) {
                    seen.add(m.groupValues[1])
                    if (seen.size >= 5) break
                }
                if (seen.isNotEmpty()) {
                    return@withContext seen.map { vid ->
                        VideoCandidate(id = vid, title = title, channel = "YouTube", duration = "")
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    emptyList()
}

/**
 * Dual-stage sub-200ms PLL sync engine inside the YouTube IFrame WebView:
 * 1. Projects exact audio master time continuously at 50ms (20 Hz) via performance.now().
 * 2. Smooths YouTube iframe's ~250ms infoDelivery currentTime ticks to remove staircase jitter.
 * 3. Stage 1 (|err| > 0.85s): self-calibrating compensated hard seek (learns seekLatencyEst).
 * 4. Stage 2 (0.055s < |err| <= 0.85s, muted FLAC mode): smooth zero-rebuffer playback-rate
 *    micro-servo (1.5x / 1.25x / 0.75x / 0.5x) locking tightly within ±35-60ms (< 0.06s)!
 * 5. Reports live drift telemetry back to Android UI via window.__maBridge.onTelemetry().
 */
private fun buildYouTubeEmbedHtml(
    videoId: String,
    startSec: Double,
    muted: Boolean,
    isPlaying: Boolean,
    origin: String,
): String {
    val safeId = videoId.replace(Regex("[^A-Za-z0-9_-]"), "")
    val safeOrigin = origin.replace("'", "")
    val startFormatted = String.format(Locale.US, "%.3f", startSec.coerceAtLeast(0.0))
    return """
        <!DOCTYPE html>
        <html>
        <head>
        <meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no">
        <style>
          html, body { margin:0; padding:0; width:100%; height:100%; background:#000; overflow:hidden; }
          #player { position:fixed; inset:0; width:100%; height:100%; }
        </style>
        </head>
        <body>
        <div id="player"></div>
        <script>
          var ytPlayer = null;
          var ytReady = false;
          var destroyed = false;
          var inBackground = false;
          var pllTimer = null;
          var currentVid = '$safeId';

          // Monotonic audio master clock anchor
          var anchorTarget = $startFormatted;
          var anchorPerfMs = performance.now();
          var anchorPlaying = $isPlaying;
          var anchorMuted = $muted;
          var anchorSeeking = false;

          // PLL servo & adaptive seek calibration state
          var availRates = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 2];
          var curRate = 1.0;
          var seekLatencyEst = 0.26;
          var lastHardSeekMs = 0;
          var seekCalibPending = false;
          var highDriftSinceMs = 0;

          // Throttled play-kick, stall/buffering recovery & user-skip state
          var lastRawYtTime = -1;
          var lastRawWallMs = 0;
          var lastTelemetryMs = 0;
          var lastUnfreezeMs = 0;
          var lastPlayKickMs = 0;
          var bufferingSinceMs = 0;
          var stalledReloadCount = 0;
          var userSeekGraceUntilMs = 0;
          var ytDesiredPlay = (!$muted && $isPlaying);
          var wasPlayingBeforeBg = false;
          var lastResumeFromBgMs = 0;

          function getExpectedTarget(nowMs) {
            if (!anchorPlaying || anchorSeeking) return Math.max(0, anchorTarget);
            return Math.max(0, anchorTarget + (nowMs - anchorPerfMs) / 1000.0);
          }

          function pickRate(desired) {
            if (!availRates || !availRates.length) return desired;
            var best = 1.0;
            var bestDiff = 999;
            for (var i = 0; i < availRates.length; i++) {
              var r = availRates[i];
              var d = Math.abs(r - desired);
              if (d < bestDiff) { bestDiff = d; best = r; }
            }
            return best;
          }

          function setYtRate(rate) {
            var target = pickRate(rate);
            if (Math.abs(target - curRate) < 0.01) return;
            try {
              ytPlayer.setPlaybackRate(target);
              curRate = target;
            } catch (e) {}
          }

          // Throttled playVideo() prevents hammering YouTube 20x/sec (which deadlocks WebView HTML5 video)
          function kickPlay(nowMs, force) {
            if (destroyed || inBackground || !ytReady || !ytPlayer) return;
            if (!force && (nowMs - lastPlayKickMs) < 750) return;
            lastPlayKickMs = nowMs;
            try {
              if (anchorMuted) {
                if (!ytPlayer.isMuted || !ytPlayer.isMuted()) ytPlayer.mute();
              } else {
                if (ytPlayer.isMuted && ytPlayer.isMuted()) ytPlayer.unMute();
              }
              ytPlayer.playVideo();
            } catch (e) {}
          }

          function reloadAtPos(posSec, nowMs) {
            try {
              setYtRate(1.0);
              if (anchorMuted) ytPlayer.mute(); else ytPlayer.unMute();
              var p = Math.max(0, posSec);
              ytPlayer.loadVideoById({ videoId: currentVid, startSeconds: p });
              lastHardSeekMs = nowMs;
              lastUnfreezeMs = nowMs;
              lastPlayKickMs = nowMs;
              bufferingSinceMs = 0;
              lastRawYtTime = -1;
              lastRawWallMs = nowMs;
              stalledReloadCount = 0;
            } catch (e) {}
          }

          function hardSeekTo(target, nowMs, shouldPlay) {
            setYtRate(1.0);
            var wantPlay = (shouldPlay !== undefined) ? !!shouldPlay : (anchorMuted ? anchorPlaying : ytDesiredPlay);
            var seekPos = Math.max(0, target + (wantPlay ? seekLatencyEst : 0));
            try {
              if (anchorMuted) ytPlayer.mute(); else ytPlayer.unMute();
              ytPlayer.seekTo(seekPos, true);
              lastHardSeekMs = nowMs;
              seekCalibPending = (anchorMuted && wantPlay);
              highDriftSinceMs = 0;
              bufferingSinceMs = 0;
              lastRawYtTime = -1;
              lastRawWallMs = nowMs;
              if (wantPlay) {
                kickPlay(nowMs, true);
                setTimeout(function() {
                  if (destroyed || inBackground || !ytReady || !ytPlayer) return;
                  var stillWant = anchorMuted ? anchorPlaying : ytDesiredPlay;
                  if (stillWant && ytPlayer.getPlayerState() !== 1) {
                    kickPlay(performance.now(), true);
                  }
                }, 420);
              }
            } catch (e) {}
          }

          function emitTelemetry(nowMs, driftMsVal, rateVal, stVal, ytPos) {
            if ((nowMs - lastTelemetryMs) < 220) return;
            lastTelemetryMs = nowMs;
            if (window.__maBridge) {
              var safePos = (typeof ytPos === 'number' && !isNaN(ytPos)) ? ytPos : 0;
              window.__maBridge.onTelemetry(driftMsVal, rateVal, stVal, safePos);
            }
          }

          function pllTick() {
            if (destroyed || inBackground || !ytReady || !ytPlayer) return;
            try {
              var nowMs = performance.now();
              var st = ytPlayer.getPlayerState();
              var curYt = ytPlayer.getCurrentTime();
              if (typeof curYt !== 'number' || isNaN(curYt)) curYt = anchorTarget;

              // YT Audio mode (unmuted): YouTube owns AudioFocus and plays freely at 1.0x.
              // Recover automatically from seeks, buffering stalls, and returning from background.
              if (!anchorMuted) {
                setYtRate(1.0);
                if (ytPlayer.isMuted && ytPlayer.isMuted()) ytPlayer.unMute();
                if (st === 1) {
                  bufferingSinceMs = 0;
                  if (lastRawYtTime >= 0 && Math.abs(curYt - lastRawYtTime) > 2.0) {
                    // User scrubbed/skipped inside YT Audio mode — keep playing smoothly!
                    ytDesiredPlay = true;
                    lastRawYtTime = curYt;
                    lastRawWallMs = nowMs;
                    stalledReloadCount = 0;
                  } else if (curYt !== lastRawYtTime) {
                    lastRawYtTime = curYt;
                    lastRawWallMs = nowMs;
                    stalledReloadCount = 0;
                  } else if (lastRawWallMs > 0 && (nowMs - lastRawWallMs) > 1200 && (nowMs - lastUnfreezeMs) > 2500) {
                    lastUnfreezeMs = nowMs;
                    stalledReloadCount++;
                    if (stalledReloadCount >= 2) {
                      reloadAtPos(curYt + 0.1, nowMs);
                    } else {
                      hardSeekTo(curYt + 0.08, nowMs, true);
                    }
                  }
                } else if (st === 3) {
                  if (bufferingSinceMs === 0) bufferingSinceMs = nowMs;
                  else if ((nowMs - bufferingSinceMs) > 2800 && (nowMs - lastUnfreezeMs) > 2600) {
                    lastUnfreezeMs = nowMs;
                    stalledReloadCount++;
                    if (stalledReloadCount >= 2) {
                      reloadAtPos(curYt + 0.1, nowMs);
                    } else {
                      hardSeekTo(curYt + 0.08, nowMs, true);
                    }
                  }
                } else if (ytDesiredPlay && (st === 2 || st === 5 || st === -1)) {
                  // Auto-resume if a seek or background return transiently left YT paused
                  if ((nowMs - lastHardSeekMs) < 2200 || (nowMs - lastResumeFromBgMs) < 2800) {
                    kickPlay(nowMs, false);
                  }
                }
                emitTelemetry(nowMs, 0, 1.0, st, curYt);
                return;
              }

              // FLAC mode (muted YouTube video locked < 0.2s to MA master audio clock)
              var target = getExpectedTarget(nowMs);
              if (!ytPlayer.isMuted || !ytPlayer.isMuted()) ytPlayer.mute();

              if (!anchorPlaying) {
                setYtRate(1.0);
                bufferingSinceMs = 0;
                if (st === 1) ytPlayer.pauseVideo();
                if (Math.abs(target - curYt) > 0.25 && (nowMs - lastHardSeekMs) > 800) {
                  hardSeekTo(target, nowMs, false);
                }
                emitTelemetry(nowMs, Math.round((target - curYt) * 1000), 1.0, st, curYt);
                return;
              }

              // Playing mode (FLAC master)
              if (st !== 1) {
                highDriftSinceMs = 0;
                if (st === 2 || st === 5 || st === -1) {
                  kickPlay(nowMs, false);
                }
                if (bufferingSinceMs === 0) {
                  bufferingSinceMs = nowMs;
                } else if ((nowMs - bufferingSinceMs) > 2800 && (nowMs - lastUnfreezeMs) > 2600) {
                  lastUnfreezeMs = nowMs;
                  stalledReloadCount++;
                  if (stalledReloadCount >= 2) {
                    // Reset wedged Chromium MediaCodec surface cleanly at exact live audio time
                    reloadAtPos(target, nowMs);
                  } else {
                    hardSeekTo(target, nowMs, true);
                  }
                }
                emitTelemetry(nowMs, 0, curRate, st, curYt);
                return;
              }

              // st === 1 (playing)
              bufferingSinceMs = 0;
              var raw = curYt;
              var sinceSeek = nowMs - lastHardSeekMs;

              // Detect deliberate user skip inside YouTube (e.g. double-tap +/-10s or timeline drag)
              if (lastRawYtTime >= 0 && sinceSeek > 1300 && nowMs > userSeekGraceUntilMs) {
                var wallDt = Math.max(0, (nowMs - lastRawWallMs) / 1000.0);
                var expectedAdvance = wallDt * curRate;
                var actualDelta = raw - lastRawYtTime;
                if (Math.abs(actualDelta - expectedAdvance) > 2.2) {
                  anchorTarget = Math.max(0, raw);
                  anchorPerfMs = nowMs;
                  userSeekGraceUntilMs = nowMs + 2400;
                  lastRawYtTime = raw;
                  lastRawWallMs = nowMs;
                  highDriftSinceMs = 0;
                  stalledReloadCount = 0;
                  setYtRate(1.0);
                  if (window.__maBridge) window.__maBridge.onUserSeek(Math.max(0, raw));
                  emitTelemetry(nowMs, 0, 1.0, st, raw);
                  return;
                }
              }

              var freshSample = (raw !== lastRawYtTime);
              if (freshSample) {
                lastRawYtTime = raw;
                lastRawWallMs = nowMs;
                stalledReloadCount = 0;
              } else if (lastRawWallMs > 0 && (nowMs - lastRawWallMs) > 1150 && (nowMs - lastUnfreezeMs) > 2400) {
                // Self-heal frozen video frame (after seek, orientation flip, or background switch)
                lastUnfreezeMs = nowMs;
                stalledReloadCount++;
                if (stalledReloadCount >= 2) {
                  reloadAtPos(target, nowMs);
                } else {
                  hardSeekTo(target, nowMs, true);
                }
                return;
              }

              // Hold steady during user-initiated skip grace window or MA seek confirmation
              if (nowMs < userSeekGraceUntilMs || anchorSeeking) {
                setYtRate(1.0);
                emitTelemetry(nowMs, 0, 1.0, st, raw);
                return;
              }

              var dt = Math.min(0.32, Math.max(0, (nowMs - lastRawWallMs) / 1000.0));
              var smoothCur = raw + dt * curRate;
              var err = target - smoothCur; // + video behind audio, - video ahead of audio
              var absErr = Math.abs(err);

              // Auto-calibrate seek latency once playback stabilizes after a hard seek
              if (seekCalibPending && freshSample && sinceSeek >= 380 && sinceSeek <= 1200) {
                seekCalibPending = false;
                if (absErr < 1.2) {
                  seekLatencyEst = Math.max(0.0, Math.min(0.85, seekLatencyEst + err * 0.45));
                }
              }

              // Stage 1: Large jump -> compensated hard seek (always resumes playback!)
              if (absErr > 0.85 && sinceSeek > 1200) {
                hardSeekTo(target, nowMs, true);
              } else {
                // Stage 2: Zero-rebuffer PLL playback-rate micro-servo (locks < 0.055s!)
                if (curRate > 1.0 && err <= 0.025) {
                  setYtRate(1.0);
                  highDriftSinceMs = 0;
                } else if (curRate < 1.0 && err >= -0.025) {
                  setYtRate(1.0);
                  highDriftSinceMs = 0;
                } else if (freshSample && sinceSeek > 280) {
                  if (err > 0.42) {
                    setYtRate(1.5);
                  } else if (err > 0.055) {
                    setYtRate(1.25);
                  } else if (err < -0.42) {
                    setYtRate(0.5);
                  } else if (err < -0.055) {
                    setYtRate(0.75);
                  } else if (absErr <= 0.035) {
                    setYtRate(1.0);
                  }

                  // Safety fallback if video ignores setPlaybackRate
                  if (absErr > 0.24) {
                    if (highDriftSinceMs === 0) highDriftSinceMs = nowMs;
                    else if ((nowMs - highDriftSinceMs) > 2600 && sinceSeek > 1500) {
                      hardSeekTo(target, nowMs, true);
                    }
                  } else {
                    highDriftSinceMs = 0;
                  }
                }
              }

              emitTelemetry(nowMs, Math.round(err * 1000), curRate, st, raw);
            } catch (e) {}
          }

          window.__maOnResize = function() {
            if (destroyed || !ytReady || !ytPlayer) return;
            try {
              var nowMs = performance.now();
              if (typeof ytPlayer.setSize === 'function') {
                ytPlayer.setSize(window.innerWidth, window.innerHeight);
              }
              var st = ytPlayer.getPlayerState();
              var wantPlay = anchorMuted ? anchorPlaying : ytDesiredPlay;
              if (wantPlay && st !== 1 && st !== 3) {
                kickPlay(nowMs, true);
              } else if (st === 1) {
                lastRawWallMs = nowMs;
              }
            } catch (e) {}
          };

          window.__maSetBg = function(bg) {
            inBackground = !!bg;
            if (!ytReady || !ytPlayer || destroyed) return;
            try {
              var nowMs = performance.now();
              if (inBackground) {
                var st = ytPlayer.getPlayerState();
                wasPlayingBeforeBg = (st === 1 || st === 3 || anchorPlaying || ytDesiredPlay);
                setYtRate(1.0);
                ytPlayer.pauseVideo();
              } else {
                lastResumeFromBgMs = nowMs;
                bufferingSinceMs = 0;
                stalledReloadCount = 0;
                lastRawYtTime = -1;
                lastRawWallMs = nowMs;
                var shouldResume = anchorMuted ? anchorPlaying : (wasPlayingBeforeBg || ytDesiredPlay);
                if (!anchorMuted && shouldResume) ytDesiredPlay = true;
                if (shouldResume) {
                  // Wake Chromium's hardware MediaCodec surface cleanly after background resume
                  setTimeout(function() {
                    if (destroyed || inBackground || !ytReady || !ytPlayer) return;
                    var tNow = performance.now();
                    var pos = anchorMuted ? getExpectedTarget(tNow) : (ytPlayer.getCurrentTime() || anchorTarget);
                    hardSeekTo(pos + 0.05, tNow, true);
                  }, 200);
                } else {
                  pllTick();
                }
              }
            } catch (e) {}
          };

          window.__maDestroy = function() {
            destroyed = true;
            if (pllTimer !== null) {
              clearInterval(pllTimer);
              pllTimer = null;
            }
            try {
              if (ytPlayer) {
                ytPlayer.pauseVideo();
                ytPlayer.stopVideo();
                ytPlayer.destroy();
                ytPlayer = null;
              }
            } catch (e) {}
          };

          window.__maAnchor = function(target, playing, force, muted, seeking) {
            if (destroyed) return;
            var nowMs = performance.now();
            var prevMuted = anchorMuted;
            // Respect user-initiated video skip grace window unless forced
            if (!force && nowMs < userSeekGraceUntilMs && muted) {
              anchorPlaying = !!playing;
              anchorSeeking = !!seeking;
              return;
            }
            anchorTarget = Math.max(0, target);
            anchorPerfMs = nowMs;
            anchorPlaying = !!playing;
            anchorMuted = !!muted;
            anchorSeeking = !!seeking;
            if (!ytReady || !ytPlayer) return;
            try {
              if (!anchorMuted) {
                // Switched into YT Audio mode (or already in YT Audio): unmute & play freely!
                setYtRate(1.0);
                ytPlayer.unMute();
                if (prevMuted || force) {
                  ytDesiredPlay = true;
                  stalledReloadCount = 0;
                  if (force) {
                    hardSeekTo(anchorTarget, nowMs, true);
                  } else {
                    kickPlay(nowMs, true);
                  }
                }
                return;
              }
              ytPlayer.mute();
              if (force || !prevMuted) {
                stalledReloadCount = 0;
                var cur = ytPlayer.getCurrentTime() || 0;
                if (Math.abs(anchorTarget - cur) > 0.35 || !anchorPlaying) {
                  hardSeekTo(anchorTarget, nowMs, anchorPlaying);
                } else if (anchorPlaying) {
                  kickPlay(nowMs, true);
                }
              }
              pllTick();
            } catch (e) {}
          };

          window.__maLoadVideo = function(vid, target, playing, muted) {
            if (!vid) return;
            var nowMs = performance.now();
            currentVid = vid;
            anchorTarget = Math.max(0, target);
            anchorPerfMs = nowMs;
            anchorPlaying = !!playing;
            anchorMuted = !!muted;
            anchorSeeking = false;
            ytDesiredPlay = (!muted && !!playing);
            lastRawYtTime = -1;
            lastRawWallMs = nowMs;
            highDriftSinceMs = 0;
            bufferingSinceMs = 0;
            stalledReloadCount = 0;
            userSeekGraceUntilMs = 0;
            if (!ytReady || !ytPlayer) return;
            try {
              setYtRate(1.0);
              if (anchorMuted) ytPlayer.mute(); else ytPlayer.unMute();
              var startPos = Math.max(0, anchorTarget + (anchorPlaying ? seekLatencyEst : 0));
              ytPlayer.loadVideoById({ videoId: vid, startSeconds: startPos });
              lastHardSeekMs = nowMs;
              lastPlayKickMs = nowMs;
              seekCalibPending = anchorPlaying;
              if (!anchorPlaying) {
                setTimeout(function() { try { ytPlayer.pauseVideo(); } catch(e) {} }, 400);
              }
            } catch (e) {}
          };

          function onYouTubeIframeAPIReady() {
            ytPlayer = new YT.Player('player', {
              width: '100%',
              height: '100%',
              videoId: currentVid,
              playerVars: {
                autoplay: ${if (isPlaying) 1 else 0},
                mute: ${if (muted) 1 else 0},
                playsinline: 1,
                rel: 0,
                modestbranding: 1,
                controls: 1,
                fs: 1,
                enablejsapi: 1,
                start: ${startSec.toInt().coerceAtLeast(0)},
                origin: '$safeOrigin'
              },
              events: {
                onReady: function() {
                  ytReady = true;
                  try {
                    var rates = ytPlayer.getAvailablePlaybackRates();
                    if (rates && rates.length) availRates = rates;
                  } catch (e) {}
                  var nowMs = performance.now();
                  var t = getExpectedTarget(nowMs);
                  if (anchorMuted) ytPlayer.mute(); else ytPlayer.unMute();
                  hardSeekTo(t, nowMs, anchorPlaying);
                  if (pllTimer !== null) clearInterval(pllTimer);
                  pllTimer = setInterval(pllTick, 50);
                },
                onStateChange: function(ev) {
                  if (destroyed || inBackground) {
                    if (ev.data === 1) { try { ytPlayer.pauseVideo(); } catch(e) {} }
                    return;
                  }
                  var nowMs = performance.now();
                  if (ev.data === 1) {
                    bufferingSinceMs = 0;
                    stalledReloadCount = 0;
                    if (anchorMuted) {
                      try { ytPlayer.mute(); } catch(e) {}
                    } else {
                      ytDesiredPlay = true;
                    }
                    pllTick();
                  } else if (ev.data === 2 && !anchorMuted) {
                    // Only treat as intentional pause in YT Audio if not right after a seek/resume
                    if ((nowMs - lastHardSeekMs) > 1800 && (nowMs - lastResumeFromBgMs) > 2500) {
                      ytDesiredPlay = false;
                    }
                  }
                }
              }
            });
          }
        </script>
        <script src="https://www.youtube.com/iframe_api"></script>
        </body>
        </html>
    """.trimIndent()
}

private fun attachSharedWebView(container: FrameLayout) {
    val wv = ActiveVideoBus.webView ?: return
    if (wv.parent !== container) {
        (wv.parent as? ViewGroup)?.removeView(wv)
        container.removeAllViews()
        container.addView(
            wv,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        wv.requestLayout()
    }
}

/**
 * Wraps the live YouTube [WebView] with native 2-finger pinch-to-zoom (1.0x -> 2.2x)
 * using hardware GPU scaling so users can zoom past the camera notch/punch-hole in
 * landscape fullscreen while single-finger taps pass cleanly to YouTube controls.
 */
private class PinchZoomFrameLayout(
    context: Context,
    private val onZoomChanged: (Float) -> Unit,
) : FrameLayout(context) {
    var zoomEnabled: Boolean = false
    var currentZoom: Float = 1f
        private set
    private var pinching = false

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                if (!zoomEnabled) return false
                pinching = true
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                if (!zoomEnabled) return false
                val next = (currentZoom * detector.scaleFactor).coerceIn(1f, 2.2f)
                applyZoom(next, notify = true)
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                pinching = false
                if (currentZoom < 1.07f) {
                    applyZoom(1f, notify = true)
                }
            }
        },
    )

    fun setZoomExternal(scale: Float) {
        applyZoom(scale.coerceIn(1f, 2.2f), notify = false)
    }

    private fun applyZoom(scale: Float, notify: Boolean) {
        currentZoom = scale
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            child.scaleX = scale
            child.scaleY = scale
        }
        if (notify) onZoomChanged(scale)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (zoomEnabled) {
            scaleDetector.onTouchEvent(ev)
            if (ev.pointerCount >= 2 || pinching) {
                // Cancel in-flight single-finger tap on WebView so pinch never scrubs/pauses video
                val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
                return true
            }
        }
        return super.dispatchTouchEvent(ev)
    }
}

private fun detachSharedWebView(container: FrameLayout) {
    val wv = ActiveVideoBus.webView ?: return
    if (wv.parent === container) {
        container.removeView(wv)
    }
}

private fun destroySharedWebView() {
    ActiveVideoBus.webView?.let { wv ->
        runCatching { wv.evaluateJavascript("window.__maDestroy && window.__maDestroy();", null) }
        runCatching { wv.onPause() }
        (wv.parent as? ViewGroup)?.removeView(wv)
        runCatching { wv.removeJavascriptInterface("__maBridge") }
        wv.stopLoading()
        wv.loadUrl("about:blank")
        wv.destroy()
    }
    ActiveVideoBus.webView = null
}

private var nextBoxToken = 1L

/**
 * Inline slot inside [FullPlayerItem]. Publishes live track metadata + root-relative video bounds
 * to [ActiveVideoBus]. The single persistent [WebView] lives inside [FullscreenVideoHost] and is
 * positioned cleanly over this box when inline (or expanded to fillMaxSize when landscape/fullscreen),
 * so rotating or exiting fullscreen NEVER detaches or reloads the YouTube player.
 */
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
    onSeekTo: (Long) -> Unit,
    onClose: () -> Unit,
) {
    val uiState by ActiveVideoBus.uiState.collectAsStateWithLifecycle()
    val boxToken = remember { nextBoxToken++ }

    SideEffect {
        if (SyncedVideoSession.activePlayerId.value == playerId) {
            ActiveVideoBus.data.value = ActiveVideoData(
                playerId = playerId,
                positionKey = positionKey,
                title = title,
                artist = artist,
                album = album,
                uri = uri,
                durationSec = durationSec,
                isPlaying = isPlaying,
                elapsedSec = elapsedSec,
                serverBaseUrl = serverBaseUrl,
                authToken = authToken,
                onPlayPause = onPlayPause,
                onNext = onNext,
                onPrevious = onPrevious,
                onSeekTo = onSeekTo,
                onClose = onClose,
            )
        }
    }

    DisposableEffect(boxToken) {
        onDispose {
            ActiveVideoBus.clearInlineBounds(boxToken)
        }
    }

    val activeVideo = uiState.videos.getOrNull(uiState.videoIndex)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                        ActiveVideoBus.setInlineBounds(boxToken, coords.boundsInRoot())
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            when {
                uiState.isFullscreen -> {
                    Text(
                        text = "Playing in Landscape Fullscreen…",
                        color = Color(0xFF888888),
                        fontSize = 12.sp,
                    )
                }

                activeVideo != null -> {
                    // Single persistent WebView in FullscreenVideoHost renders right over these bounds.
                    Spacer(Modifier.fillMaxSize())
                }

                uiState.loading -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            color = SpotifyGreen,
                            modifier = Modifier.size(32.dp),
                            strokeWidth = 3.dp,
                        )
                        Text(
                            text = "Finding synced video…",
                            color = Color(0xFFCCCCCC),
                            fontSize = 12.sp,
                        )
                    }
                }

                else -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(16.dp),
                    ) {
                        Text(
                            text = "No YouTube video found",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SyncPill("Retry") { ActiveVideoBus.actions?.retry() }
                            SyncPill("Show Art", active = true) { ActiveVideoBus.actions?.closeVideo() }
                        }
                    }
                }
            }
        }

        if (!uiState.isFullscreen) {
            VideoSyncControlBar(
                uiState = uiState,
                isPlaying = isPlaying,
                isFullscreen = false,
                onPlayPause = onPlayPause,
                onNext = onNext,
                onPrevious = onPrevious,
                onHideControls = null,
            )
        }
    }
}

/**
 * Root-level video engine & edge-to-edge fullscreen landscape overlay mounted in [App].
 * Lives ABOVE [AdaptiveNavigationBarLayout] and owns ONE persistent [AndroidView]/[WebView]
 * that never detaches across Portrait <-> Landscape transitions (only resizes/repositions),
 * guaranteeing zero reload, zero video restart on exit, and < 0.2s PLL AV sync.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
actual fun FullscreenVideoHost() {
    val activePlayerId by SyncedVideoSession.activePlayerId.collectAsStateWithLifecycle()
    val activeData by ActiveVideoBus.data.collectAsStateWithLifecycle()
    val inlineBoundsEntry by ActiveVideoBus.inlineBounds.collectAsStateWithLifecycle()

    // Register synchronous teardown so closing mini player / collapsing / Back stops WebView immediately
    DisposableEffect(Unit) {
        SyncedVideoSession.onCloseImmediate = {
            VideoOrientationController.mode.value = VideoOrientationMode.NORMAL
            destroySharedWebView()
            ActiveVideoBus.data.value = null
            ActiveVideoBus.inlineBounds.value = null
            ActiveVideoBus.actions = null
            ActiveVideoBus.uiState.value = VideoEngineUiState()
        }
        onDispose {
            SyncedVideoSession.onCloseImmediate = null
            VideoOrientationController.mode.value = VideoOrientationMode.NORMAL
            destroySharedWebView()
        }
    }

    if (activePlayerId == null) {
        return
    }

    val data = activeData ?: return
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val hostScope = rememberCoroutineScope()
    val positionTracker = remember {
        runCatching { GlobalContext.getOrNull()?.getOrNull<PlayerPositionTracker>() }.getOrNull()
    }

    val isCompactPhone = configuration.smallestScreenWidthDp <= COMPACT_PHONE_MAX_SW_DP
    val isDeviceLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val latestDeviceLandscape by rememberUpdatedState(isDeviceLandscape)

    var manualFullscreen by remember { mutableStateOf(false) }
    var portraitHold by remember { mutableStateOf(false) }
    var wasPhysicallyLandscape by remember { mutableStateOf(false) }
    var controlsHidden by remember { mutableStateOf(false) }
    var zoomScale by remember { mutableFloatStateOf(1f) }
    var zoomHudNonce by remember { mutableIntStateOf(0) }
    var showZoomHud by remember { mutableStateOf(false) }
    var wasMaPlayingBeforeYtAudio by remember { mutableStateOf(false) }
    var lastValidInlineRect by remember { mutableStateOf<Rect?>(null) }

    val isFullscreen = manualFullscreen || (isCompactPhone && isDeviceLandscape && !portraitHold)

    LaunchedEffect(inlineBoundsEntry) {
        val r = inlineBoundsEntry?.rect
        if (r != null && r.width > 10f && r.height > 10f) {
            lastValidInlineRect = r
        }
    }

    LaunchedEffect(isFullscreen) {
        if (!isFullscreen) {
            zoomScale = 1f
            showZoomHud = false
        }
    }

    LaunchedEffect(zoomHudNonce) {
        if (zoomHudNonce > 0) {
            showZoomHud = true
            delay(1600L)
            showZoomHud = false
        }
    }

    var videos by remember(data.trackKey) { mutableStateOf<List<VideoCandidate>>(emptyList()) }
    var loading by remember(data.trackKey) { mutableStateOf(true) }
    var retryNonce by remember(data.trackKey) { mutableIntStateOf(0) }
    var videoIndex by remember(data.trackKey) { mutableIntStateOf(0) }
    var videoMuted by remember { mutableStateOf(true) }
    var videoOffset by remember(data.trackKey) { mutableDoubleStateOf(0.0) }
    var htmlInitialized by remember { mutableStateOf(false) }
    var loadedVideoId by remember { mutableStateOf<String?>(null) }
    var webViewGen by remember { mutableIntStateOf(0) }
    var driftMs by remember { mutableStateOf<Int?>(null) }
    var pllRate by remember { mutableDoubleStateOf(1.0) }
    var ytState by remember { mutableIntStateOf(-1) }
    var lastYtPosSec by remember { mutableDoubleStateOf(0.0) }

    val activeVideo = videos.getOrNull(videoIndex)
    val originUrl = remember(data.serverBaseUrl) {
        data.serverBaseUrl.trimEnd('/').takeIf { it.startsWith("https://") } ?: "https://ma.bhavin.lat"
    }

    fun currentAudioClock(): Triple<Double, Boolean, Boolean> {
        val pos = positionTracker?.effectiveSec(data.positionKey) ?: data.elapsedSec
        val seeking = positionTracker?.isFrozenUntilConfirmed(data.positionKey) == true
        // Keep playing=data.isPlaying even while Sendspin seek confirms so YouTube NEVER pauses mid-seek!
        return Triple(pos, data.isPlaying, seeking)
    }

    fun pushAnchorJs(
        force: Boolean,
        overrideOffset: Double = videoOffset,
        overrideMuted: Boolean = videoMuted,
        overridePlaying: Boolean? = null,
        overrideTargetSec: Double? = null,
    ) {
        val wv = ActiveVideoBus.webView ?: return
        if (!htmlInitialized || loadedVideoId == null) return
        val (audioPos, isMaPlaying, isSeeking) = currentAudioClock()
        val effPlaying = overridePlaying ?: isMaPlaying
        val btCompSec = if (overrideMuted) estimateAudioOutputLatencySec(context) else 0.0
        val target = (overrideTargetSec ?: (audioPos + overrideOffset - btCompSec)).coerceAtLeast(0.0)
        wv.evaluateJavascript(
            "window.__maAnchor && window.__maAnchor(${String.format(Locale.US, "%.3f", target)}, $effPlaying, $force, $overrideMuted, $isSeeking);",
            null,
        )
    }

    fun exitFullscreenInternal() {
        manualFullscreen = false
        wasPhysicallyLandscape = false
        controlsHidden = false
        if (isCompactPhone && isDeviceLandscape) {
            portraitHold = true
        }
    }

    fun enterFullscreenInternal() {
        portraitHold = false
        manualFullscreen = true
        controlsHidden = false
    }

    // Pause WebView cleanly when app is backgrounded/exited so video never plays in background
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            val wv = ActiveVideoBus.webView ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    wv.evaluateJavascript("window.__maSetBg && window.__maSetBg(true);", null)
                    wv.onPause()
                }

                Lifecycle.Event.ON_START -> {
                    if (SyncedVideoSession.activePlayerId.value != null) {
                        wv.onResume()
                        wv.evaluateJavascript("window.__maSetBg && window.__maSetBg(false);", null)
                        pushAnchorJs(force = false)
                    }
                }

                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Bind orientation mode cleanly for MainActivity
    LaunchedEffect(manualFullscreen, portraitHold, isCompactPhone) {
        VideoOrientationController.mode.value = when {
            manualFullscreen -> VideoOrientationMode.FORCE_LANDSCAPE
            portraitHold -> VideoOrientationMode.FORCE_PORTRAIT
            isCompactPhone -> VideoOrientationMode.SENSOR_AUTO
            else -> VideoOrientationMode.NORMAL
        }
    }

    // Physical accelerometer listener (YouTube-style smart auto-exit & portraitHold unlock)
    DisposableEffect(context) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val isUpright = orientation <= 28 || orientation >= 332
                val isSideways = orientation in 62..118 || orientation in 242..298
                if (isSideways) {
                    if (manualFullscreen) wasPhysicallyLandscape = true
                } else if (isUpright) {
                    if (portraitHold && !latestDeviceLandscape) {
                        portraitHold = false
                    }
                    if (manualFullscreen && wasPhysicallyLandscape) {
                        manualFullscreen = false
                        wasPhysicallyLandscape = false
                    }
                }
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose {
            listener.disable()
            VideoOrientationController.mode.value = VideoOrientationMode.NORMAL
            destroySharedWebView()
            ActiveVideoBus.actions = null
        }
    }

    // Immersive system bar hide/restore + notch cutout bypass when fullscreen
    DisposableEffect(isFullscreen) {
        val window = context.findActivity()?.window
        if (isFullscreen && window != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
            }
            val controller = WindowCompat.getInsetsController(window, view)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (isFullscreen && window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Wake Chromium surface & trigger YouTube iframe resize after orientation / fullscreen flip
    LaunchedEffect(isFullscreen, configuration.orientation, webViewGen) {
        val wv = ActiveVideoBus.webView ?: return@LaunchedEffect
        wv.onResume()
        wv.requestLayout()
        wv.invalidate()
        delay(140L)
        wv.evaluateJavascript("window.__maOnResize && window.__maOnResize();", null)
    }

    val currentUiState = VideoEngineUiState(
        loading = loading,
        videos = videos,
        videoIndex = videoIndex,
        videoOffset = videoOffset,
        videoMuted = videoMuted,
        driftMs = driftMs,
        pllRate = pllRate,
        ytState = ytState,
        isFullscreen = isFullscreen,
        zoomScale = zoomScale,
        webViewGen = webViewGen,
    )

    // Expose actions to both inline & fullscreen bars
    SideEffect {
        ActiveVideoBus.actions = object : VideoEngineActions {
            override fun toggleMute() {
                val nextMuted = !videoMuted
                if (!nextMuted) {
                    // Switching FLAC -> YT Audio: remember if MA was playing so we can resume later
                    wasMaPlayingBeforeYtAudio = data.isPlaying
                    videoMuted = false
                    pushAnchorJs(force = false, overrideMuted = false, overridePlaying = true)
                } else {
                    // Switching YT Audio -> FLAC: mute YouTube FIRST (keeps video playing!),
                    // let Android AudioManager release WebView AudioFocus (160ms), then resume MA
                    // and seek MA to where the user watched/skipped in YT Audio mode.
                    val resumeFromYt = lastYtPosSec.takeIf { it > 0.5 }
                    val shouldResumeMa = wasMaPlayingBeforeYtAudio || ytState == 1 || ytState == 3
                    videoMuted = true
                    wasMaPlayingBeforeYtAudio = false
                    pushAnchorJs(
                        force = false,
                        overrideMuted = true,
                        overridePlaying = shouldResumeMa || data.isPlaying,
                        overrideTargetSec = resumeFromYt,
                    )
                    hostScope.launch {
                        delay(160L)
                        val latest = ActiveVideoBus.data.value ?: return@launch
                        if (shouldResumeMa && !latest.isPlaying) {
                            latest.onPlayPause()
                        }
                        if (resumeFromYt != null) {
                            val maPos = positionTracker?.effectiveSec(latest.positionKey) ?: latest.elapsedSec
                            val desiredAudioSec = (resumeFromYt - videoOffset).coerceAtLeast(0.0)
                            if (abs(desiredAudioSec - maPos) > 2.0) {
                                delay(160L)
                                latest.onSeekTo(desiredAudioSec.roundToLong().coerceAtLeast(0L))
                            }
                        }
                    }
                }
            }

            override fun nudge(delta: Double) {
                val vid = activeVideo?.id ?: return
                val next = round((videoOffset + delta) * 100.0) / 100.0
                videoOffset = next
                saveVideoOffset(context, vid, next)
                pushAnchorJs(force = abs(delta) >= 0.8, overrideOffset = next)
            }

            override fun resetOffset() {
                val vid = activeVideo?.id ?: return
                val auto = activeVideo?.autoOffset ?: 0.0
                videoOffset = auto
                clearSavedOffset(context, vid)
                pushAnchorJs(force = true, overrideOffset = auto)
            }

            override fun forceResync() {
                pushAnchorJs(force = true)
            }

            override fun nextVideo() {
                if (videos.isNotEmpty()) {
                    videoIndex = (videoIndex + 1) % videos.size
                }
            }

            override fun retry() {
                retryNonce++
            }

            override fun toggleZoomFill() {
                zoomScale = if (zoomScale > 1.08f) 1f else 1.35f
                zoomHudNonce++
            }

            override fun enterFullscreen() = enterFullscreenInternal()
            override fun exitFullscreen() = exitFullscreenInternal()
            override fun closeVideo() {
                manualFullscreen = false
                portraitHold = false
                zoomScale = 1f
                VideoOrientationController.mode.value = VideoOrientationMode.NORMAL
                SyncedVideoSession.close()
                data.onClose()
            }
        }

        ActiveVideoBus.uiState.value = currentUiState
    }

    // Fetch candidate YouTube videos for current track
    LaunchedEffect(data.trackKey, retryNonce) {
        loading = true
        val fetched = fetchVideoCandidates(
            serverBaseUrl = data.serverBaseUrl,
            authToken = data.authToken,
            uri = data.uri,
            title = data.title,
            artist = data.artist,
            album = data.album,
            durationSec = data.durationSec,
        )
        videos = fetched
        videoIndex = 0
        videoOffset = fetched.firstOrNull()?.let { loadSavedOffset(context, it.id, it.autoOffset) } ?: 0.0
        loading = false
    }

    // Create shared WebView once & load / swap videos with zero recreation
    LaunchedEffect(activeVideo?.id) {
        val vid = activeVideo?.id ?: return@LaunchedEffect
        videoOffset = loadSavedOffset(context, vid, activeVideo.autoOffset)
        val (audioPos, effPlaying, _) = currentAudioClock()
        val btCompSec = if (videoMuted) estimateAudioOutputLatencySec(context) else 0.0
        val startTarget = (audioPos + videoOffset - btCompSec).coerceAtLeast(0.0)

        var wv = ActiveVideoBus.webView
        if (wv == null) {
            val bridge = SyncTelemetryBridge(
                mainHandler = mainHandler,
                onTelemetryUpdate = { dMs, r, st, ytPos ->
                    driftMs = dMs
                    pllRate = r
                    ytState = st
                    if (ytPos > 0.0) lastYtPosSec = ytPos
                },
                onUserSeekRequest = { ytSec ->
                    val latest = ActiveVideoBus.data.value ?: return@SyncTelemetryBridge
                    val audioSec = (ytSec - videoOffset).coerceAtLeast(0.0).roundToLong()
                    latest.onSeekTo(audioSec)
                },
            )
            wv = WebView(context).apply {
                setBackgroundColor(AndroidColor.BLACK)
                keepScreenOn = true
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                addJavascriptInterface(bridge, "__maBridge")
                webChromeClient = object : WebChromeClient() {
                    override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                        callback?.onCustomViewHidden()
                        enterFullscreenInternal()
                    }

                    override fun onHideCustomView() {
                        exitFullscreenInternal()
                    }
                }
                webViewClient = WebViewClient()
            }
            ActiveVideoBus.webView = wv
            htmlInitialized = false
            loadedVideoId = null
            webViewGen++
        }

        if (!htmlInitialized) {
            val html = buildYouTubeEmbedHtml(
                videoId = vid,
                startSec = startTarget,
                muted = videoMuted,
                isPlaying = effPlaying,
                origin = originUrl,
            )
            wv.loadDataWithBaseURL(originUrl, html, "text/html", "utf-8", null)
            htmlInitialized = true
            loadedVideoId = vid
        } else if (loadedVideoId != vid) {
            val safeId = vid.replace(Regex("[^A-Za-z0-9_-]"), "")
            wv.evaluateJavascript(
                "window.__maLoadVideo && window.__maLoadVideo('$safeId', ${String.format(Locale.US, "%.3f", startTarget)}, $effPlaying, $videoMuted);",
                null,
            )
            loadedVideoId = vid
        }
    }

    // High-precision master clock pump:
    // 1. Subscribes directly to PlayerPositionTracker.observeAnchor(positionKey) for ~1ms reaction
    //    on seeks, pauses, track changes, and Sendspin confirmPlaying() releases.
    // 2. Pumps 250ms exact wall-interpolated heartbeats so JS PLL stays locked < 50ms.
    LaunchedEffect(data.positionKey, data.isPlaying, videoOffset, videoMuted, loadedVideoId, htmlInitialized) {
        if (!htmlInitialized || loadedVideoId == null) return@LaunchedEffect
        pushAnchorJs(force = false)

        if (positionTracker != null) {
            launch {
                positionTracker.observeAnchor(data.positionKey).collect {
                    pushAnchorJs(force = false)
                }
            }
        }
        while (isActive) {
            delay(250L)
            pushAnchorJs(force = false)
        }
    }

    // Fallback sync whenever Compose-level elapsedSec updates (e.g., if positionTracker unavailable)
    LaunchedEffect(data.elapsedSec) {
        if (positionTracker == null && htmlInitialized && loadedVideoId != null) {
            pushAnchorJs(force = false)
        }
    }

    BackHandler(enabled = isFullscreen) {
        exitFullscreenInternal()
    }

    // Single persistent WebView container: NEVER detaches/reparents and NEVER collapses to 0x0px
    // during orientation transitions (which freezes Chromium's hardware MediaCodec decoder).
    val inlineRect = inlineBoundsEntry?.rect ?: lastValidInlineRect
    val webViewModifier = when {
        isFullscreen -> Modifier.fillMaxSize()
        inlineRect != null -> Modifier
            .offset { IntOffset(inlineRect.left.roundToInt(), inlineRect.top.roundToInt()) }
            .size(
                width = with(density) { inlineRect.width.toDp() },
                height = with(density) { inlineRect.height.toDp() },
            )

        else -> Modifier.size(1.dp)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (isFullscreen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
            )
        }

        if (activeVideo != null) {
            AndroidView(
                modifier = webViewModifier,
                factory = { ctx ->
                    PinchZoomFrameLayout(ctx) { newScale ->
                        zoomScale = newScale
                        zoomHudNonce++
                    }.apply {
                        setBackgroundColor(AndroidColor.BLACK)
                        clipChildren = true
                        zoomEnabled = isFullscreen
                        attachSharedWebView(this)
                        setZoomExternal(if (isFullscreen) zoomScale else 1f)
                    }
                },
                update = { frame ->
                    frame.zoomEnabled = isFullscreen
                    if (webViewGen >= 0) {
                        attachSharedWebView(frame)
                    }
                    val targetZoom = if (isFullscreen) zoomScale else 1f
                    if (abs(frame.currentZoom - targetZoom) > 0.005f) {
                        frame.setZoomExternal(targetZoom)
                    }
                },
                onRelease = { frame ->
                    detachSharedWebView(frame)
                },
            )
        } else if (isFullscreen) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (loading) {
                    CircularProgressIndicator(color = SpotifyGreen)
                } else {
                    Text(text = "No YouTube video found", color = Color.White, fontSize = 14.sp)
                }
            }
        }

        if (isFullscreen && showZoomHud) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 18.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color.Black.copy(alpha = 0.76f))
                    .border(1.dp, Color.White.copy(alpha = 0.25f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                val zoomTxt = if (zoomScale > 1.05f) {
                    "Zoomed to fill • ${String.format(Locale.US, "%.2f", zoomScale)}×"
                } else {
                    "Original • 1.0×"
                }
                Text(
                    text = zoomTxt,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        if (isFullscreen) {
            if (controlsHidden) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(14.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.Black.copy(alpha = 0.68f))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
                        .clickable { controlsHidden = false }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SyncTelemetryDot(driftMs = driftMs, pllRate = pllRate, ytState = ytState)
                    Text(
                        text = "⚙ Controls",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            } else {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.78f)),
                ) {
                    VideoSyncControlBar(
                        uiState = currentUiState,
                        isPlaying = data.isPlaying,
                        isFullscreen = true,
                        onPlayPause = data.onPlayPause,
                        onNext = data.onNext,
                        onPrevious = data.onPrevious,
                        onHideControls = { controlsHidden = true },
                    )
                }
            }
        }
    }
}

@Composable
private fun SyncTelemetryDot(
    driftMs: Int?,
    pllRate: Double,
    ytState: Int,
) {
    val absMs = driftMs?.let { abs(it) }
    val color = when {
        ytState != 1 || absMs == null -> Color(0xFF9E9EA6)
        absMs < 180 -> SpotifyBrightGreen
        absMs < 450 -> AudiophileGold
        else -> Color(0xFFFF6B57)
    }
    val rateMark = if (ytState == 1 && abs(pllRate - 1.0) > 0.02) "⚡" else ""
    val label = when {
        ytState != 1 || absMs == null -> "● Sync…"
        else -> "● ${absMs}ms$rateMark"
    }
    Text(
        text = label,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
    )
}

@Composable
private fun VideoSyncControlBar(
    uiState: VideoEngineUiState,
    isPlaying: Boolean,
    isFullscreen: Boolean,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onHideControls: (() -> Unit)?,
) {
    val actions = ActiveVideoBus.actions
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isFullscreen) Color.Transparent else Color(0xFF141414))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = if (isFullscreen) 8.dp else 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (isFullscreen) {
            SyncPill("⏮") { onPrevious() }
            SyncPill(if (isPlaying) "⏸" else "▶", active = isPlaying) { onPlayPause() }
            SyncPill("⏭") { onNext() }
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF1E1E22))
                .clickable { actions?.forceResync() }
                .padding(horizontal = 6.dp, vertical = 4.dp),
        ) {
            SyncTelemetryDot(
                driftMs = uiState.driftMs,
                pllRate = uiState.pllRate,
                ytState = uiState.ytState,
            )
        }
        SyncPill(if (uiState.videoMuted) "FLAC" else "YT Audio", active = uiState.videoMuted) {
            actions?.toggleMute()
        }
        SyncPill("⟳") { actions?.forceResync() }
        if (uiState.videos.size > 1) {
            SyncPill("Alt ${uiState.videoIndex + 1}/${uiState.videos.size}") {
                actions?.nextVideo()
            }
        }
        if (isFullscreen) {
            val isZoomed = uiState.zoomScale > 1.08f
            SyncPill(if (isZoomed) "🔍 Fit" else "🔍 Fill", active = isZoomed) {
                actions?.toggleZoomFill()
            }
            onHideControls?.let { hide ->
                SyncPill("▾ Hide") { hide() }
            }
            SyncPill("✕ Exit Full", active = true) { actions?.exitFullscreen() }
        } else {
            SyncPill("⛶ Full") { actions?.enterFullscreen() }
        }
        SyncPill("✕ Art") { actions?.closeVideo() }
    }
}

@Composable
actual fun AudiophileStatusBadge(
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val snap by BitPerfectAudioStatus.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences(AUDIOPHILE_PREFS, Context.MODE_PRIVATE)
        if (prefs.contains(KEY_BIT_PERFECT)) {
            BitPerfectAudioStatus.setBitPerfectEnabled(prefs.getBoolean(KEY_BIT_PERFECT, true))
        }
        if (prefs.contains(KEY_PREFER_32BIT)) {
            BitPerfectAudioStatus.setPrefer32BitOutput(prefs.getBoolean(KEY_PREFER_32BIT, true))
        }
    }

    val isHiRes = snap.bitDepth >= 24 || snap.sampleRateHz > 48_000
    val rateStr = formatSampleRate(snap.sampleRateHz)
    val label = when {
        snap.isBitPerfectActive -> "✦ BIT-PERFECT · ${snap.bitDepth}b/$rateStr"
        snap.sampleRateHz > 0 && isHiRes -> "✦ HI-RES · ${snap.bitDepth}b/$rateStr"
        snap.sampleRateHz > 0 -> "FLAC · ${snap.bitDepth}b/$rateStr"
        else -> "✦ DAC · 32b/192k"
    }
    val accent = when {
        snap.isBitPerfectActive -> AudiophileGold
        isHiRes -> SpotifyBrightGreen
        else -> Color(0xFFD0D0D5)
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color.Black.copy(alpha = 0.74f))
            .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            color = accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    if (!visible) return

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val looksLikeRadio = uri.contains(":radio/") || uri.startsWith("radio") || durationSec <= 0

    var selectedTab by remember(initialTab, visible) { mutableStateOf(initialTab) }
    var panelState by remember(queueId) { mutableStateOf(PanelStateInfo()) }
    var feedbackBanner by remember { mutableStateOf<String?>(null) }
    val bpSnapshot by BitPerfectAudioStatus.state.collectAsStateWithLifecycle()
    val videoUiState by ActiveVideoBus.uiState.collectAsStateWithLifecycle()

    // Poll /sp-panel/api/state live when on Radio so live ICY stream_title song changes & elapsed stay synced
    LaunchedEffect(queueId, serverBaseUrl, looksLikeRadio, visible) {
        while (isActive && visible) {
            panelState = fetchPanelState(
                serverBaseUrl = serverBaseUrl,
                authToken = authToken,
                playerId = queueId,
            )
            if (!looksLikeRadio && !panelState.isRadio) break
            delay(4000L)
        }
    }

    val isRadioActive = looksLikeRadio || panelState.isRadio
    val effTitle = if (isRadioActive && panelState.liveTitle.isNotBlank()) panelState.liveTitle else title
    val effArtist = if (isRadioActive && panelState.liveArtist.isNotBlank()) panelState.liveArtist else artist
    val effUri = if (isRadioActive) "" else uri
    val trackKey = "$effUri|$effTitle|$effArtist"

    // Live 250ms ticking elapsed clock for Radio synced lyrics
    var radioLiveElapsed by remember(trackKey) { mutableDoubleStateOf(panelState.liveElapsedSec) }
    LaunchedEffect(isRadioActive, panelState.fetchedAtMs, panelState.liveElapsedSec, panelState.livePlaying) {
        if (!isRadioActive) return@LaunchedEffect
        while (isActive) {
            val dt = if (panelState.livePlaying && panelState.fetchedAtMs > 0L) {
                ((System.currentTimeMillis() - panelState.fetchedAtMs).coerceAtLeast(0L)) / 1000.0
            } else {
                0.0
            }
            radioLiveElapsed = (panelState.liveElapsedSec + dt).coerceAtLeast(0.0)
            delay(250L)
        }
    }
    val displayElapsedSec = if (isRadioActive) radioLiveElapsed else elapsedSec

    var enrich by remember(trackKey) { mutableStateOf<EnrichPayload?>(null) }
    var enrichLoading by remember(trackKey) { mutableStateOf(true) }

    LaunchedEffect(trackKey) {
        enrichLoading = true
        enrich = fetchEnrichPayload(
            serverBaseUrl = serverBaseUrl,
            authToken = authToken,
            uri = effUri,
            title = effTitle,
            artist = effArtist,
            album = if (isRadioActive) "" else album,
            durationSec = if (isRadioActive) 0 else durationSec,
        )
        enrichLoading = false
    }

    fun playRelatedTrack(track: RelatedTrackItem, option: String) {
        scope.launch {
            val ok = postPanelPlay(
                serverBaseUrl = serverBaseUrl,
                authToken = authToken,
                queueId = queueId,
                uri = track.uri,
                option = option,
            )
            feedbackBanner = if (ok) {
                if (option == "next") "Queued next: ${track.name}" else "Playing: ${track.name}"
            } else {
                "Could not queue track"
            }
        }
    }

    fun sendIr(script: String, label: String, repeat: Int = 1) {
        scope.launch {
            feedbackBanner = "Sending $label…"
            val ok = postPanelIr(
                serverBaseUrl = serverBaseUrl,
                authToken = authToken,
                script = script,
                repeat = repeat,
            )
            feedbackBanner = if (ok) "Sent: $label" else "IR failed (check login/admin)"
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SheetBg,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = effTitle.ifBlank { "Now Playing" },
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitleText = buildList {
                if (effArtist.isNotBlank()) add(effArtist)
                if (isRadioActive && panelState.radioStation.isNotBlank()) {
                    add("📻 ${panelState.radioStation}")
                } else if (album.isNotBlank()) {
                    add(album)
                }
            }.joinToString(" • ")
            if (subtitleText.isNotBlank()) {
                Text(
                    text = subtitleText,
                    color = Color(0xFFB3B3B3),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }

            Spacer(Modifier.height(12.dp))

            val tabs = buildList {
                add("lyrics" to "Lyrics")
                add("story" to "Song & Movie")
                add("artist" to "Artist")
                add("audiophile" to "Audiophile DAC")
                if (panelState.irAvailable) {
                    add("ir" to "IR Amp")
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for ((id, label) in tabs) {
                    val active = selectedTab == id
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (active) SpotifyGreen else PillBg)
                            .clickable { selectedTab = id }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = label,
                            color = if (active) Color.Black else Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (feedbackBanner != null) {
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(SpotifyGreen.copy(alpha = 0.16f))
                        .border(1.dp, SpotifyGreen.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = feedbackBanner.orEmpty(),
                        color = SpotifyBrightGreen,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when (selectedTab) {
                    "lyrics" -> LyricsTabContent(
                        loading = enrichLoading,
                        payload = enrich,
                        elapsedSec = displayElapsedSec,
                        onSeekTo = onSeekTo,
                    )

                    "story" -> StoryTabContent(
                        loading = enrichLoading,
                        payload = enrich,
                        onOpenUrl = { url -> openExternalUrl(context, url) },
                        onPlay = { t -> playRelatedTrack(t, "play") },
                        onQueueNext = { t -> playRelatedTrack(t, "next") },
                    )

                    "artist" -> ArtistTabContent(
                        loading = enrichLoading,
                        payload = enrich,
                        onOpenUrl = { url -> openExternalUrl(context, url) },
                        onPlay = { t -> playRelatedTrack(t, "play") },
                        onQueueNext = { t -> playRelatedTrack(t, "next") },
                    )

                    "audiophile" -> AudiophileTabContent(
                        snapshot = bpSnapshot,
                        serverFormatLabel = panelState.serverFormatLabel,
                        serverIsHiRes = panelState.serverIsHiRes,
                        videoUiState = videoUiState,
                        onToggleBitPerfect = { enabled ->
                            context.getSharedPreferences(AUDIOPHILE_PREFS, Context.MODE_PRIVATE)
                                .edit()
                                .putBoolean(KEY_BIT_PERFECT, enabled)
                                .apply()
                            BitPerfectAudioStatus.setBitPerfectEnabled(enabled)
                            feedbackBanner = if (enabled) {
                                "Bit-Perfect USB DAC enabled (applies on next track or pause/play)"
                            } else {
                                "Bit-Perfect USB DAC disabled — using Android mixer"
                            }
                        },
                        onToggle32Bit = { enabled ->
                            context.getSharedPreferences(AUDIOPHILE_PREFS, Context.MODE_PRIVATE)
                                .edit()
                                .putBoolean(KEY_PREFER_32BIT, enabled)
                                .apply()
                            BitPerfectAudioStatus.setPrefer32BitOutput(enabled)
                            feedbackBanner = if (enabled) {
                                "32-bit / 192 kHz Bit-Exact PCM output enabled"
                            } else {
                                "Using native 16/24-bit PCM container"
                            }
                        },
                        onSelectCodec = { codec ->
                            val repo = runCatching { GlobalContext.getOrNull()?.getOrNull<SettingsRepository>() }.getOrNull()
                            if (repo != null) {
                                val cur = repo.sendspinPlayerSettings.value
                                repo.setSendspinPlayerSettings(
                                    cur.copy(
                                        codecPreference = codec,
                                        bitDepth = if (codec == AudioCodec.OPUS) {
                                            SettingsRepository.BIT_DEPTH_DEFAULT
                                        } else {
                                            SettingsRepository.BIT_DEPTH_ULTRA
                                        },
                                        sampleRates = if (codec == AudioCodec.OPUS) {
                                            SampleRateRange.STANDARD
                                        } else {
                                            SampleRateRange.HIGH
                                        },
                                    ),
                                )
                                feedbackBanner = when (codec) {
                                    AudioCodec.PCM -> "Switched to 32-bit / 192 kHz Uncompressed PCM"
                                    AudioCodec.FLAC -> "Switched to Lossless FLAC (24→32-bit / 192 kHz)"
                                    AudioCodec.OPUS -> "Switched to Low-Bandwidth Opus"
                                }
                            }
                        },
                    )

                    "ir" -> IrRemoteTabContent(
                        onSendIr = { script, label, repeat -> sendIr(script, label, repeat) },
                    )
                }
            }
        }
    }
}

@Composable
private fun LyricsTabContent(
    loading: Boolean,
    payload: EnrichPayload?,
    elapsedSec: Double,
    onSeekTo: (Long) -> Unit,
) {
    if (loading && payload == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = SpotifyGreen)
        }
        return
    }
    val lrc = payload?.lrcLines.orEmpty()
    val plain = payload?.plainLyrics.orEmpty()

    if (lrc.isNotEmpty()) {
        val activeIdx = remember(lrc, elapsedSec) {
            var idx = -1
            for (i in lrc.indices) {
                if (lrc[i].timeSec <= elapsedSec + 0.35) idx = i else break
            }
            idx
        }
        val listState = rememberLazyListState()
        LaunchedEffect(activeIdx) {
            if (activeIdx >= 0) {
                listState.animateScrollToItem((activeIdx - 2).coerceAtLeast(0))
            }
        }
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Synced Karaoke • Tap any line to seek",
                    color = SpotifyBrightGreen,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                if (!payload?.lyricsSource.isNullOrBlank()) {
                    Text(
                        text = payload?.lyricsSource.orEmpty(),
                        color = Color(0xFF888888),
                        fontSize = 11.sp,
                    )
                }
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xFF1A2820), Color(0xFF141416)),
                        ),
                    )
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(lrc) { idx, line ->
                    val isCurrent = idx == activeIdx
                    val isPast = idx < activeIdx
                    Text(
                        text = line.text,
                        color = when {
                            isCurrent -> Color.White
                            isPast -> Color(0xFF8FA899)
                            else -> Color(0xFF77777E)
                        },
                        fontSize = if (isCurrent) 22.sp else 17.sp,
                        lineHeight = if (isCurrent) 29.sp else 24.sp,
                        fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.SemiBold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isCurrent) SpotifyGreen.copy(alpha = 0.14f) else Color.Transparent)
                            .clickable { onSeekTo(line.timeSec.toLong().coerceAtLeast(0L)) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
                item { Spacer(Modifier.height(48.dp)) }
            }
        }
    } else if (plain.isNotBlank()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(14.dp))
                .background(CardBg)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text(
                text = plain,
                color = Color(0xFFEAEAEA),
                fontSize = 16.sp,
                lineHeight = 25.sp,
            )
            Spacer(Modifier.height(32.dp))
        }
    } else {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                text = "No lyrics found for this track.",
                color = Color(0xFF999999),
                fontSize = 14.sp,
            )
        }
    }
}

@Composable
private fun StoryTabContent(
    loading: Boolean,
    payload: EnrichPayload?,
    onOpenUrl: (String) -> Unit,
    onPlay: (RelatedTrackItem) -> Unit,
    onQueueNext: (RelatedTrackItem) -> Unit,
) {
    if (loading && payload == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = SpotifyGreen)
        }
        return
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        payload?.movieInfo?.let { movie ->
            WikiCardView(badge = "MOVIE / SOUNDTRACK", info = movie, onOpenUrl = onOpenUrl)
        }
        payload?.songInfo?.let { song ->
            WikiCardView(badge = "ABOUT THIS SONG", info = song, onOpenUrl = onOpenUrl)
        }
        val tracks = payload?.albumTracks.orEmpty()
        if (tracks.isNotEmpty()) {
            SectionHeading(payload?.albumSectionLabel ?: "More from this Album")
            for (t in tracks) {
                RelatedTrackRow(track = t, onPlay = { onPlay(t) }, onQueueNext = { onQueueNext(t) })
            }
        }
        if (payload?.movieInfo == null && payload?.songInfo == null && tracks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 36.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "No movie or song story available for this track.",
                    color = Color(0xFF999999),
                    fontSize = 14.sp,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArtistTabContent(
    loading: Boolean,
    payload: EnrichPayload?,
    onOpenUrl: (String) -> Unit,
    onPlay: (RelatedTrackItem) -> Unit,
    onQueueNext: (RelatedTrackItem) -> Unit,
) {
    if (loading && payload == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = SpotifyGreen)
        }
        return
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        payload?.artistInfo?.let { artist ->
            WikiCardView(badge = "ABOUT THE ARTIST", info = artist, onOpenUrl = onOpenUrl)
            if (artist.genres.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (g in artist.genres.take(10)) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(PillBg)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(text = g, color = Color(0xFFDADADE), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        val tracks = payload?.artistTracks.orEmpty()
        if (tracks.isNotEmpty()) {
            SectionHeading("More from this Artist")
            for (t in tracks) {
                RelatedTrackRow(track = t, onPlay = { onPlay(t) }, onQueueNext = { onQueueNext(t) })
            }
        }
        if (payload?.artistInfo == null && tracks.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 36.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "No artist profile available for this track.",
                    color = Color(0xFF999999),
                    fontSize = 14.sp,
                )
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun AudiophileTabContent(
    snapshot: BitPerfectSnapshot,
    serverFormatLabel: String,
    serverIsHiRes: Boolean,
    videoUiState: VideoEngineUiState,
    onToggleBitPerfect: (Boolean) -> Unit,
    onToggle32Bit: (Boolean) -> Unit,
    onSelectCodec: (AudioCodec) -> Unit,
) {
    val isAndroid14Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
    val bannerColor = if (snapshot.isBitPerfectActive) AudiophileGold else SpotifyBrightGreen
    val settingsRepo = remember {
        runCatching { GlobalContext.getOrNull()?.getOrNull<SettingsRepository>() }.getOrNull()
    }
    val sendspinSettings = settingsRepo?.sendspinPlayerSettings?.collectAsStateWithLifecycle()?.value

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            bannerColor.copy(alpha = 0.22f),
                            CardBg,
                        ),
                    ),
                )
                .border(1.dp, bannerColor.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = if (snapshot.isBitPerfectActive) {
                    "✦ HARDWARE BIT-PERFECT ACTIVE"
                } else {
                    "✦ 32-BIT / 192 kHz HI-RES ENGINE"
                },
                color = bannerColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp,
            )
            Text(
                text = if (snapshot.sampleRateHz > 0) {
                    "${snapshot.bitDepth}-bit / ${formatSampleRate(snapshot.sampleRateHz)}Hz PCM • ${snapshot.channels}ch"
                } else if (serverFormatLabel.isNotBlank()) {
                    "Source: $serverFormatLabel${if (serverIsHiRes) " (Hi-Res)" else ""}"
                } else {
                    "Ready for 32-bit / 192 kHz Bit-Perfect PCM"
                },
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = snapshot.statusNote,
                color = Color(0xFFCCCCCC),
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }

        // Toggle 1: Hardware USB DAC Bit-Perfect
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardBg)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Bit-Perfect USB DAC Output",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (isAndroid14Plus) {
                        "Uses Android 14+ MIXER_BEHAVIOR_BIT_PERFECT (32-bit / 24-bit / 16-bit up to 192 kHz) to bypass AudioFlinger on USB-C DACs."
                    } else {
                        "Android ${Build.VERSION.RELEASE} detected — Android 14+ is required for USB mixer bypass; 32-bit / 192 kHz Hi-Res PCM is still active."
                    },
                    color = Color(0xFFA0A0A8),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
            Switch(
                checked = snapshot.bitPerfectEnabled,
                onCheckedChange = onToggleBitPerfect,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.Black,
                    checkedTrackColor = AudiophileGold,
                ),
            )
        }

        // Toggle 2: 32-bit / 192 kHz Bit-Exact Container Output
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardBg)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = "Hi-Res 32-bit / 192 kHz Output",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Outputs bit-exact S32_LE (32-bit integer PCM, zero rounding/dither) up to 192 kHz — unlocks hardware bit-perfect on ESS/AKM/Cirrus 32-bit USB DACs.",
                    color = Color(0xFFA0A0A8),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
            Switch(
                checked = snapshot.prefer32BitOutput,
                onCheckedChange = onToggle32Bit,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.Black,
                    checkedTrackColor = SpotifyBrightGreen,
                ),
            )
        }

        // 1-Tap Audiophile Stream Codec Selector
        if (sendspinSettings != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(CardBg)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "SENDSPIN STREAM FORMAT (UP TO 192 kHz)",
                    color = Color(0xFF8E8E96),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val options = listOf(
                        AudioCodec.PCM to "PCM 32b/192k",
                        AudioCodec.FLAC to "FLAC Lossless",
                        AudioCodec.OPUS to "Opus Low-BW",
                    )
                    for ((codec, label) in options) {
                        val active = sendspinSettings.codecPreference == codec
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) AudiophileGold else PillBg)
                                .clickable { onSelectCodec(codec) }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = label,
                                color = if (active) Color.Black else Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(CardBg)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "SIGNAL PATH",
                color = Color(0xFF8E8E96),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 1.sp,
            )
            SignalRow("Output Device", snapshot.deviceName.ifBlank { "Waiting for local playback" })
            HorizontalDivider(color = Color(0xFF2A2A2E))
            SignalRow("Output Route", snapshot.deviceType.ifBlank { "—" })
            HorizontalDivider(color = Color(0xFF2A2A2E))
            SignalRow(
                "Local DAC Stream",
                if (snapshot.sampleRateHz > 0) {
                    val src = if (snapshot.sourceBitDepth > 0 && snapshot.sourceBitDepth != snapshot.bitDepth) {
                        "${snapshot.sourceBitDepth}→${snapshot.bitDepth}-bit"
                    } else {
                        "${snapshot.bitDepth}-bit"
                    }
                    "$src • ${snapshot.sampleRateHz} Hz • ${snapshot.channels}ch"
                } else {
                    "Idle (select This Phone player)"
                },
            )
            if (serverFormatLabel.isNotBlank()) {
                HorizontalDivider(color = Color(0xFF2A2A2E))
                SignalRow("Server Source", serverFormatLabel)
            }
            HorizontalDivider(color = Color(0xFF2A2A2E))
            SignalRow("Hi-Res Engine", "32-bit PCM • 44.1 / 48 / 88.2 / 96 / 176.4 / 192 kHz")
            HorizontalDivider(color = Color(0xFF2A2A2E))
            SignalRow("Android API", "API ${Build.VERSION.SDK_INT} (Android ${Build.VERSION.RELEASE})")
        }

        if (videoUiState.videos.isNotEmpty()) {
            val activeVid = videoUiState.videos.getOrNull(videoUiState.videoIndex)
            val actions = ActiveVideoBus.actions
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(CardBg)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "VIDEO ↔ AUDIO SYNC OFFSET",
                        color = Color(0xFF8E8E96),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp,
                    )
                    Text(
                        text = formatOffsetLabel(videoUiState.videoOffset),
                        color = SpotifyBrightGreen,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (activeVid != null && activeVid.autoOffset > 0.1) {
                    Text(
                        text = "SponsorBlock auto-intro offset detected: ${formatOffsetLabel(activeVid.autoOffset)} (Bluetooth latency auto-compensated)",
                        color = Color(0xFFA0A0A8),
                        fontSize = 11.sp,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val steps = listOf(
                        "-1s" to -1.0,
                        "-0.2s" to -0.2,
                        "Auto" to null,
                        "+0.2s" to 0.2,
                        "+1s" to 1.0,
                    )
                    for ((lbl, delta) in steps) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (delta == null) SpotifyGreen else PillBg)
                                .clickable {
                                    if (delta == null) actions?.resetOffset()
                                    else actions?.nudge(delta)
                                }
                                .padding(vertical = 9.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = lbl,
                                color = if (delta == null) Color.Black else Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SignalRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, color = Color(0xFFA0A0A8), fontSize = 13.sp)
        Text(
            text = value,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

@Composable
private fun IrRemoteTabContent(
    onSendIr: (script: String, label: String, repeat: Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SectionHeading("Azatom Amplifier")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IrButton("Power ON", Color(0xFF1DB954), Color.Black, Modifier.weight(1f)) {
                onSendIr("azatom_on", "Amp ON", 1)
            }
            IrButton("Power OFF", Color(0xFFD9383A), Color.White, Modifier.weight(1f)) {
                onSendIr("azatom_off", "Amp OFF", 1)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IrButton("Vol −", PillBg, Color.White, Modifier.weight(1f)) {
                onSendIr("azatom_volume_down", "Vol −", 1)
            }
            IrButton("Mute", PillBg, Color.White, Modifier.weight(1f)) {
                onSendIr("azatom_mute", "Mute", 1)
            }
            IrButton("Vol +", PillBg, Color.White, Modifier.weight(1f)) {
                onSendIr("azatom_volume_up", "Vol +", 1)
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IrButton("Vol −3", PillBg, Color.White, Modifier.weight(1f)) {
                onSendIr("azatom_volume_down", "Vol −3", 3)
            }
            IrButton("Source", Color(0xFF3A3A40), Color.White, Modifier.weight(1f)) {
                onSendIr("azatom_source", "Source", 1)
            }
            IrButton("Vol +3", PillBg, Color.White, Modifier.weight(1f)) {
                onSendIr("azatom_volume_up", "Vol +3", 3)
            }
        }

        Spacer(Modifier.height(6.dp))
        SectionHeading("ViewSonic Projector")
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IrButton("Projector ON", Color(0xFF1DB954), Color.Black, Modifier.weight(1f)) {
                onSendIr("viewsonic_on", "Projector ON", 1)
            }
            IrButton("Projector OFF", Color(0xFFD9383A), Color.White, Modifier.weight(1f)) {
                onSendIr("viewsonic_off", "Projector OFF", 1)
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun IrButton(
    label: String,
    bg: Color,
    fg: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = label, color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun WikiCardView(
    badge: String,
    info: WikiCardInfo,
    onOpenUrl: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardBg)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = badge,
            color = SpotifyBrightGreen,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (info.thumbnail.isNotBlank()) {
                AsyncImage(
                    model = rememberArtworkRequest(info.thumbnail),
                    contentDescription = info.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF2A2A2E)),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = info.title,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (info.description.isNotBlank()) {
                    Text(
                        text = info.description,
                        color = Color(0xFFA0A0A8),
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (info.extract.isNotBlank()) {
            Text(
                text = info.extract,
                color = Color(0xFFDADADE),
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
        }
        if (info.url.isNotBlank()) {
            Text(
                text = "Read full article on Wikipedia ↗",
                color = SpotifyBrightGreen,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable { onOpenUrl(info.url) },
            )
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        color = Color.White,
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 4.dp),
    )
}

@Composable
private fun RelatedTrackRow(
    track: RelatedTrackItem,
    onPlay: () -> Unit,
    onQueueNext: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CardBg)
            .clickable(onClick = onPlay)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (track.image.isNotBlank()) {
            AsyncImage(
                model = rememberArtworkRequest(track.image),
                contentDescription = track.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF2A2A2E)),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF2A2A2E)),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = "♫", color = SpotifyBrightGreen, fontSize = 16.sp)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.name,
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (track.artist.isNotBlank()) {
                Text(
                    text = track.artist,
                    color = Color(0xFFA0A0A8),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(SpotifyGreen)
                .clickable(onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "▶", color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(2.dp))
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(PillBg)
                .clickable(onClick = onQueueNext),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "+", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

private fun openExternalUrl(context: Context, url: String) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}

@Composable
private fun SyncPill(
    label: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) SpotifyGreen else PillBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (active) Color.Black else Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}
