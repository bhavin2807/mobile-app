@file:Suppress("MagicNumber")

package io.music_assistant.client.ui.compose.home.players

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import io.music_assistant.client.imageloader.rememberArtworkRequest
import io.music_assistant.sendspin.android.BitPerfectAudioStatus
import io.music_assistant.sendspin.android.BitPerfectSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

actual val isSyncedVideoSupported: Boolean = true

private const val PREFS_NAME = "ma_video_offsets"
private const val AUDIOPHILE_PREFS = "ma_audiophile_prefs"
private const val KEY_BIT_PERFECT = "bit_perfect_enabled"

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
)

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
)

private fun loadSavedOffset(context: Context, videoId: String): Double {
    if (videoId.isBlank()) return 0.0
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return prefs.getFloat(videoId, 0f).toDouble()
}

private fun saveVideoOffset(context: Context, videoId: String, offsetSec: Double) {
    if (videoId.isBlank()) return
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val rounded = round(offsetSec * 100.0) / 100.0
    prefs.edit().apply {
        if (abs(rounded) < 0.01) remove(videoId) else putFloat(videoId, rounded.toFloat())
    }.apply()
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
                val fmt = root.optJSONObject("now_playing")?.optJSONObject("audio_format")
                return@withContext PanelStateInfo(
                    irAvailable = ir,
                    serverFormatLabel = fmt?.optString("label").orEmpty(),
                    serverIsHiRes = fmt?.optBoolean("is_hires", false) ?: false,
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

private fun buildYouTubeEmbedHtml(
    videoId: String,
    startSec: Int,
    muted: Boolean,
    isPlaying: Boolean,
    origin: String,
): String {
    val safeId = videoId.replace(Regex("[^A-Za-z0-9_-]"), "")
    val safeOrigin = origin.replace("'", "")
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
          var currentVid = '$safeId';
          var lastSeekMs = 0;
          var pending = { target: $startSec, playing: $isPlaying, muted: $muted, force: true };

          function applySync(target, playing, force, muted) {
            pending = { target: target, playing: playing, muted: muted, force: force };
            if (!ytReady || !ytPlayer) return;
            try {
              if (muted) ytPlayer.mute(); else ytPlayer.unMute();
              var st = ytPlayer.getPlayerState();
              if (playing && st !== 1 && st !== 3) {
                ytPlayer.playVideo();
              } else if (!playing && st === 1) {
                ytPlayer.pauseVideo();
              }
              var now = Date.now();
              if (force || (playing && st === 1 && (now - lastSeekMs) > 1800)) {
                var cur = ytPlayer.getCurrentTime() || 0;
                if (force || Math.abs(cur - target) > 0.55) {
                  var seekPos = Math.max(0, target + (playing ? 0.15 : 0));
                  ytPlayer.seekTo(seekPos, true);
                  lastSeekMs = now;
                }
              }
            } catch (e) {}
          }

          window.__maSync = function(target, playing, force, muted) {
            applySync(target, playing, force, muted);
          };

          window.__maLoadVideo = function(vid, target, playing, muted) {
            if (!vid) return;
            currentVid = vid;
            pending = { target: target, playing: playing, muted: muted, force: true };
            if (!ytReady || !ytPlayer) return;
            try {
              if (muted) ytPlayer.mute(); else ytPlayer.unMute();
              ytPlayer.loadVideoById({ videoId: vid, startSeconds: Math.max(0, target) });
              lastSeekMs = Date.now();
              if (!playing) {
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
                enablejsapi: 1,
                start: $startSec,
                origin: '$safeOrigin'
              },
              events: {
                onReady: function() {
                  ytReady = true;
                  applySync(pending.target, pending.playing, true, pending.muted);
                },
                onStateChange: function(ev) {
                  if (ev.data === 1 && pending.muted) {
                    try { ytPlayer.mute(); } catch(e) {}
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

@SuppressLint("SetJavaScriptEnabled")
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
    val context = LocalContext.current
    val trackKey = "$uri|$title|$artist"

    var videos by remember(trackKey) { mutableStateOf<List<VideoCandidate>>(emptyList()) }
    var loading by remember(trackKey) { mutableStateOf(true) }
    var retryNonce by remember(trackKey) { mutableIntStateOf(0) }
    var videoIndex by remember(trackKey) { mutableIntStateOf(0) }
    var videoMuted by remember { mutableStateOf(true) }
    var videoOffset by remember(trackKey) { mutableDoubleStateOf(0.0) }
    var fullscreen by remember { mutableStateOf(false) }

    val activeVideo = videos.getOrNull(videoIndex)
    val originUrl = remember(serverBaseUrl) {
        serverBaseUrl.trimEnd('/').takeIf { it.startsWith("https://") } ?: "https://ma.bhavin.lat"
    }

    LaunchedEffect(trackKey, retryNonce) {
        loading = true
        val fetched = fetchVideoCandidates(
            serverBaseUrl = serverBaseUrl,
            authToken = authToken,
            uri = uri,
            title = title,
            artist = artist,
            album = album,
            durationSec = durationSec,
        )
        videos = fetched
        videoIndex = 0
        videoOffset = fetched.firstOrNull()?.let { loadSavedOffset(context, it.id) } ?: 0.0
        loading = false
    }

    LaunchedEffect(activeVideo?.id) {
        val vid = activeVideo?.id ?: return@LaunchedEffect
        videoOffset = loadSavedOffset(context, vid)
    }

    fun updateOffset(delta: Double) {
        val vid = activeVideo?.id ?: return
        val next = round((videoOffset + delta) * 100.0) / 100.0
        videoOffset = next
        saveVideoOffset(context, vid, next)
    }

    if (fullscreen) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Playing in Fullscreen…",
                color = Color(0xFFAAAAAA),
                fontSize = 13.sp,
            )
        }
        Dialog(
            onDismissRequest = { fullscreen = false },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            SyncedVideoPlayerSurface(
                modifier = Modifier.fillMaxSize(),
                activeVideo = activeVideo,
                loading = loading,
                videoCount = videos.size,
                videoIndex = videoIndex,
                videoMuted = videoMuted,
                videoOffset = videoOffset,
                isPlaying = isPlaying,
                elapsedSec = elapsedSec,
                originUrl = originUrl,
                isFullscreen = true,
                onToggleMute = { videoMuted = !videoMuted },
                onNudge = { updateOffset(it) },
                onNextVideo = { if (videos.isNotEmpty()) videoIndex = (videoIndex + 1) % videos.size },
                onRetry = { retryNonce++ },
                onToggleFullscreen = { fullscreen = false },
                onClose = {
                    fullscreen = false
                    onClose()
                },
            )
        }
    } else {
        SyncedVideoPlayerSurface(
            modifier = modifier,
            activeVideo = activeVideo,
            loading = loading,
            videoCount = videos.size,
            videoIndex = videoIndex,
            videoMuted = videoMuted,
            videoOffset = videoOffset,
            isPlaying = isPlaying,
            elapsedSec = elapsedSec,
            originUrl = originUrl,
            isFullscreen = false,
            onToggleMute = { videoMuted = !videoMuted },
            onNudge = { updateOffset(it) },
            onNextVideo = { if (videos.isNotEmpty()) videoIndex = (videoIndex + 1) % videos.size },
            onRetry = { retryNonce++ },
            onToggleFullscreen = { fullscreen = true },
            onClose = onClose,
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SyncedVideoPlayerSurface(
    modifier: Modifier,
    activeVideo: VideoCandidate?,
    loading: Boolean,
    videoCount: Int,
    videoIndex: Int,
    videoMuted: Boolean,
    videoOffset: Double,
    isPlaying: Boolean,
    elapsedSec: Double,
    originUrl: String,
    isFullscreen: Boolean,
    onToggleMute: () -> Unit,
    onNudge: (Double) -> Unit,
    onNextVideo: () -> Unit,
    onRetry: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onClose: () -> Unit,
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var loadedVideoId by remember { mutableStateOf<String?>(null) }
    var htmlInitialized by remember { mutableStateOf(false) }

    LaunchedEffect(activeVideo?.id) {
        val vid = activeVideo?.id ?: return@LaunchedEffect
        val wv = webViewRef ?: return@LaunchedEffect
        val startTarget = (elapsedSec + videoOffset).coerceAtLeast(0.0)
        if (!htmlInitialized) {
            val html = buildYouTubeEmbedHtml(
                videoId = vid,
                startSec = startTarget.toInt(),
                muted = videoMuted,
                isPlaying = isPlaying,
                origin = originUrl,
            )
            wv.loadDataWithBaseURL(originUrl, html, "text/html", "utf-8", null)
            htmlInitialized = true
            loadedVideoId = vid
        } else if (loadedVideoId != vid) {
            val safeId = vid.replace(Regex("[^A-Za-z0-9_-]"), "")
            wv.evaluateJavascript(
                "window.__maLoadVideo && window.__maLoadVideo('$safeId', ${String.format(Locale.US, "%.2f", startTarget)}, $isPlaying, $videoMuted);",
                null,
            )
            loadedVideoId = vid
        }
    }

    LaunchedEffect(elapsedSec, isPlaying, videoOffset, videoMuted, loadedVideoId) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!htmlInitialized || loadedVideoId == null) return@LaunchedEffect
        val target = (elapsedSec + videoOffset).coerceAtLeast(0.0)
        wv.evaluateJavascript(
            "window.__maSync && window.__maSync(${String.format(Locale.US, "%.2f", target)}, $isPlaying, false, $videoMuted);",
            null,
        )
    }

    fun forceResync(extraDelta: Double = 0.0) {
        val target = (elapsedSec + videoOffset + extraDelta).coerceAtLeast(0.0)
        webViewRef?.evaluateJavascript(
            "window.__maSync && window.__maSync(${String.format(Locale.US, "%.2f", target)}, $isPlaying, true, $videoMuted);",
            null,
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            if (activeVideo != null) {
                DisposableEffect(Unit) {
                    onDispose {
                        webViewRef?.let { wv ->
                            wv.stopLoading()
                            wv.loadUrl("about:blank")
                            wv.destroy()
                        }
                        webViewRef = null
                        htmlInitialized = false
                        loadedVideoId = null
                    }
                }
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            setBackgroundColor(AndroidColor.BLACK)
                            keepScreenOn = true
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            webChromeClient = WebChromeClient()
                            webViewClient = WebViewClient()
                            webViewRef = this
                            val startTarget = (elapsedSec + videoOffset).coerceAtLeast(0.0)
                            val html = buildYouTubeEmbedHtml(
                                videoId = activeVideo.id,
                                startSec = startTarget.toInt(),
                                muted = videoMuted,
                                isPlaying = isPlaying,
                                origin = originUrl,
                            )
                            loadDataWithBaseURL(originUrl, html, "text/html", "utf-8", null)
                            htmlInitialized = true
                            loadedVideoId = activeVideo.id
                        }
                    },
                )
            } else if (loading) {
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
            } else {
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
                        SyncPill("Retry") { onRetry() }
                        SyncPill("Show Art", active = true) { onClose() }
                    }
                }
            }
        }

        // Compact native sync & control strip below the video
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF141414))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = if (isFullscreen) 10.dp else 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SyncPill(if (videoMuted) "FLAC" else "YT Audio", active = videoMuted) {
                onToggleMute()
                forceResync()
            }
            SyncPill("−5s") {
                onNudge(-5.0)
                forceResync(-5.0)
            }
            SyncPill("−1s") {
                onNudge(-1.0)
                forceResync(-1.0)
            }
            SyncPill("−.25") {
                onNudge(-0.25)
                forceResync(-0.25)
            }
            Text(
                text = formatOffsetLabel(videoOffset),
                color = SpotifyBrightGreen,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Clip,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
            SyncPill("+.25") {
                onNudge(0.25)
                forceResync(0.25)
            }
            SyncPill("+1s") {
                onNudge(1.0)
                forceResync(1.0)
            }
            SyncPill("+5s") {
                onNudge(5.0)
                forceResync(5.0)
            }
            SyncPill("⟳") { forceResync() }
            if (videoCount > 1) {
                SyncPill("Alt ${videoIndex + 1}/$videoCount") { onNextVideo() }
            }
            SyncPill(if (isFullscreen) "✕ Exit Full" else "⛶ Full", active = isFullscreen) {
                onToggleFullscreen()
            }
            SyncPill("✕ Art") { onClose() }
        }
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
    }

    val isHiRes = snap.bitDepth >= 24 || snap.sampleRateHz > 48_000
    val rateStr = formatSampleRate(snap.sampleRateHz)
    val label = when {
        snap.isBitPerfectActive -> "✦ BIT-PERFECT · ${snap.bitDepth}b/$rateStr"
        snap.sampleRateHz > 0 && isHiRes -> "✦ HI-RES · ${snap.bitDepth}b/$rateStr"
        snap.sampleRateHz > 0 -> "FLAC · ${snap.bitDepth}b/$rateStr"
        else -> "✦ DAC · Hi-Res"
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
    val trackKey = "$uri|$title|$artist"

    var selectedTab by remember(initialTab, visible) { mutableStateOf(initialTab) }
    var enrich by remember(trackKey) { mutableStateOf<EnrichPayload?>(null) }
    var enrichLoading by remember(trackKey) { mutableStateOf(true) }
    var panelState by remember(queueId) { mutableStateOf(PanelStateInfo()) }
    var feedbackBanner by remember { mutableStateOf<String?>(null) }
    val bpSnapshot by BitPerfectAudioStatus.state.collectAsStateWithLifecycle()

    LaunchedEffect(trackKey) {
        enrichLoading = true
        enrich = fetchEnrichPayload(
            serverBaseUrl = serverBaseUrl,
            authToken = authToken,
            uri = uri,
            title = title,
            artist = artist,
            album = album,
            durationSec = durationSec,
        )
        enrichLoading = false
    }

    LaunchedEffect(queueId, serverBaseUrl) {
        panelState = fetchPanelState(
            serverBaseUrl = serverBaseUrl,
            authToken = authToken,
            playerId = queueId,
        )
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
            // Header
            Text(
                text = title.ifBlank { "Now Playing" },
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (artist.isNotBlank() || album.isNotBlank()) {
                Text(
                    text = listOf(artist, album).filter { it.isNotBlank() }.joinToString(" • "),
                    color = Color(0xFFB3B3B3),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }

            Spacer(Modifier.height(12.dp))

            // Spotify/Wavio-style pill tab strip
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

            // Tab body
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                when (selectedTab) {
                    "lyrics" -> LyricsTabContent(
                        loading = enrichLoading,
                        payload = enrich,
                        elapsedSec = elapsedSec,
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
    onToggleBitPerfect: (Boolean) -> Unit,
) {
    val isAndroid14Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
    val bannerColor = if (snapshot.isBitPerfectActive) AudiophileGold else SpotifyBrightGreen

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Live Signal Path hero banner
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
                    "✦ AUDIOPHILE HI-RES ENGINE"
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
                    "Ready for 24-bit / up to 192 kHz Lossless PCM"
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

        // Toggle card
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
                        "Uses Android 14+ MIXER_BEHAVIOR_BIT_PERFECT to bypass AudioFlinger resampling on supported USB-C DACs."
                    } else {
                        "Android ${Build.VERSION.RELEASE} detected — Android 14+ is required for hardware mixer bypass; 24-bit Hi-Res PCM is still active."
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

        // Signal chain details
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
                    "${snapshot.bitDepth}-bit • ${snapshot.sampleRateHz} Hz • ${snapshot.channels}ch"
                } else {
                    "Idle (select This Phone player)"
                },
            )
            if (serverFormatLabel.isNotBlank()) {
                HorizontalDivider(color = Color(0xFF2A2A2E))
                SignalRow("Server Source", serverFormatLabel)
            }
            HorizontalDivider(color = Color(0xFF2A2A2E))
            SignalRow("Sendspin Defaults", "24-bit PCM • 44.1 / 48 / 88.2 / 96 / 176.4 / 192 kHz")
            HorizontalDivider(color = Color(0xFF2A2A2E))
            SignalRow("Android API", "API ${Build.VERSION.SDK_INT} (Android ${Build.VERSION.RELEASE})")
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
