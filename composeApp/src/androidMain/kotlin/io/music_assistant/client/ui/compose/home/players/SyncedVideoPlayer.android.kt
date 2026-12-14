@file:Suppress("MagicNumber")

package io.music_assistant.client.ui.compose.home.players

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

actual val isSyncedVideoSupported: Boolean = true

private data class VideoCandidate(
    val id: String,
    val title: String,
    val channel: String,
    val duration: String,
)

private const val PREFS_NAME = "ma_video_offsets"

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

private suspend fun fetchVideoCandidates(
    serverBaseUrl: String,
    authToken: String?,
    uri: String,
    title: String,
    artist: String,
    album: String,
    durationSec: Int,
): List<VideoCandidate> = withContext(Dispatchers.IO) {
    // 1. Primary: Music Assistant VPS companion endpoint (/sp-panel/api/enrich)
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
            readTimeout = 10000
            if (!authToken.isNullOrBlank()) {
                setRequestProperty("Authorization", "Bearer $authToken")
            }
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode in 200..299) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val root = JSONObject(body)
                val arr = root.optJSONArray("videos")
                if (arr != null && arr.length() > 0) {
                    val out = ArrayList<VideoCandidate>(arr.length())
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id").trim()
                        if (id.length == 11) {
                            out.add(
                                VideoCandidate(
                                    id = id,
                                    title = obj.optString("title", title),
                                    channel = obj.optString("channel", ""),
                                    duration = obj.optString("duration", ""),
                                ),
                            )
                        }
                    }
                    if (out.isNotEmpty()) return@withContext out
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    // 2. Fallback: direct YouTube search HTML extraction (works on any server / if sp-panel is unreachable)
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
    var videoMuted by remember { mutableStateOf(true) } // Default: MA plays Hi-Res FLAC audio, YT video is muted
    var videoOffset by remember(trackKey) { mutableDoubleStateOf(0.0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var loadedVideoId by remember { mutableStateOf<String?>(null) }
    var htmlInitialized by remember { mutableStateOf(false) }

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

    // Continuous tight drift sync whenever MA playback position / state / mute / offset changes
    LaunchedEffect(elapsedSec, isPlaying, videoOffset, videoMuted, loadedVideoId) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (!htmlInitialized || loadedVideoId == null) return@LaunchedEffect
        val target = (elapsedSec + videoOffset).coerceAtLeast(0.0)
        wv.evaluateJavascript(
            "window.__maSync && window.__maSync(${String.format(Locale.US, "%.2f", target)}, $isPlaying, false, $videoMuted);",
            null,
        )
    }

    fun nudge(delta: Double) {
        val vid = activeVideo?.id ?: return
        val next = round((videoOffset + delta) * 100.0) / 100.0
        videoOffset = next
        saveVideoOffset(context, vid, next)
        val target = (elapsedSec + next).coerceAtLeast(0.0)
        webViewRef?.evaluateJavascript(
            "window.__maSync && window.__maSync(${String.format(Locale.US, "%.2f", target)}, $isPlaying, true, $videoMuted);",
            null,
        )
    }

    fun forceResync() {
        val target = (elapsedSec + videoOffset).coerceAtLeast(0.0)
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
                        color = Color(0xFF1DB954),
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
                        SyncPill("Retry") { retryNonce++ }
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
                .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            SyncPill(if (videoMuted) "FLAC" else "YT Audio", active = videoMuted) {
                videoMuted = !videoMuted
                forceResync()
            }
            SyncPill("−1s") { nudge(-1.0) }
            SyncPill("−.25") { nudge(-0.25) }
            Text(
                text = formatOffsetLabel(videoOffset),
                color = Color(0xFF1ED760),
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Clip,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
            SyncPill("+.25") { nudge(0.25) }
            SyncPill("+1s") { nudge(1.0) }
            SyncPill("⟳") { forceResync() }
            if (videos.size > 1) {
                SyncPill("Alt ${videoIndex + 1}/${videos.size}") {
                    videoIndex = (videoIndex + 1) % videos.size
                }
            }
            SyncPill("✕ Art") { onClose() }
        }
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
            .background(if (active) Color(0xFF1DB954) else Color(0xFF282828))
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
