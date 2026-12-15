@file:Suppress("MagicNumber")

package io.music_assistant.client.ui.compose.home.players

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
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.UIKitView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.music_assistant.client.data.PlayerPositionTracker
import io.music_assistant.client.imageloader.rememberArtworkRequest
import io.music_assistant.client.nav.BackHandler
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.koin.mp.KoinPlatform
import platform.CoreGraphics.CGRectZero
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIColor
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import kotlin.math.round
import kotlin.math.roundToInt

actual val isSyncedVideoSupported: Boolean = true

private val IosSpotifyGreen = Color(0xFF1DB954)
private val IosSpotifyBrightGreen = Color(0xFF1ED760)
private val IosSheetBg = Color(0xFF121212)
private val IosCardBg = Color(0xFF1C1C1E)
private val IosPillBg = Color(0xFF28282B)

private val iosJson = Json { ignoreUnknownKeys = true }
private val iosHttpClient by lazy { HttpClient(Darwin) }

private data class IosVideoCandidate(
    val id: String,
    val title: String,
    val channel: String,
    val duration: String,
)

private data class IosActiveVideoData(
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
    val onClose: () -> Unit,
) {
    val trackKey: String get() = "$uri|$title|$artist"
}

private data class IosVideoUiState(
    val loading: Boolean = true,
    val videos: List<IosVideoCandidate> = emptyList(),
    val videoIndex: Int = 0,
    val videoMuted: Boolean = true,
    val isFullscreen: Boolean = false,
)

private interface IosVideoActions {
    fun toggleMute()
    fun forceResync()
    fun nextVideo()
    fun retry()
    fun enterFullscreen()
    fun exitFullscreen()
    fun closeVideo()
}

private data class IosInlineBoundsEntry(
    val token: Long,
    val rect: Rect,
)

private object IosVideoBus {
    val data = MutableStateFlow<IosActiveVideoData?>(null)
    val uiState = MutableStateFlow(IosVideoUiState())
    val inlineBounds = MutableStateFlow<IosInlineBoundsEntry?>(null)
    var webView: WKWebView? = null
    var actions: IosVideoActions? = null

    fun setInlineBounds(token: Long, rect: Rect) {
        if (rect.width > 1f && rect.height > 1f) {
            inlineBounds.value = IosInlineBoundsEntry(token, rect)
        }
    }

    fun clearInlineBounds(token: Long) {
        if (inlineBounds.value?.token == token) {
            inlineBounds.value = null
        }
    }
}

private data class IosLrcLine(
    val timeSec: Double,
    val text: String,
)

private data class IosWikiCardInfo(
    val title: String,
    val description: String,
    val extract: String,
    val thumbnail: String,
    val url: String,
    val genres: List<String> = emptyList(),
)

private data class IosRelatedTrackItem(
    val name: String,
    val artist: String,
    val album: String,
    val uri: String,
    val image: String,
)

private data class IosEnrichPayload(
    val videos: List<IosVideoCandidate> = emptyList(),
    val lrcLines: List<IosLrcLine> = emptyList(),
    val plainLyrics: String = "",
    val lyricsSource: String = "",
    val movieInfo: IosWikiCardInfo? = null,
    val songInfo: IosWikiCardInfo? = null,
    val artistInfo: IosWikiCardInfo? = null,
    val albumSectionLabel: String = "More from this Album",
    val albumTracks: List<IosRelatedTrackItem> = emptyList(),
    val artistTracks: List<IosRelatedTrackItem> = emptyList(),
)

private data class IosPanelStateInfo(
    val irAvailable: Boolean = false,
    val serverFormatLabel: String = "",
    val serverIsHiRes: Boolean = false,
)

private fun formatFixed3(value: Double): String {
    val safe = value.coerceAtLeast(0.0)
    val totalMs = round(safe * 1000.0).toLong()
    val whole = totalMs / 1000L
    val frac = (totalMs % 1000L).toString().padStart(3, '0')
    return "$whole.$frac"
}

private fun JsonObject.str(key: String): String =
    this[key]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()

private fun resolveIosImageUrl(serverBaseUrl: String, raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return ""
    if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
    val base = serverBaseUrl.trimEnd('/').ifBlank { "https://ma.bhavin.lat" }
    return if (trimmed.startsWith("/")) "$base$trimmed" else "$base/$trimmed"
}

private fun parseIosLrc(raw: String): List<IosLrcLine> {
    if (raw.isBlank()) return emptyList()
    val tagRegex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?]""")
    val out = ArrayList<IosLrcLine>()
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
            out.add(IosLrcLine(min * 60.0 + sec + frac, text))
        }
    }
    return out.sortedBy { it.timeSec }
}

private fun parseIosWikiCard(obj: JsonObject?): IosWikiCardInfo? {
    if (obj == null) return null
    val title = obj.str("title")
    val extract = obj.str("extract")
    if (title.isBlank() && extract.isBlank()) return null
    val genres = runCatching {
        obj["genres"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotBlank) }
    }.getOrNull().orEmpty()
    return IosWikiCardInfo(
        title = title,
        description = obj.str("description"),
        extract = extract,
        thumbnail = obj.str("thumbnail"),
        url = obj.str("url"),
        genres = genres,
    )
}

private fun parseIosTrackList(root: JsonObject, key: String, serverBaseUrl: String): List<IosRelatedTrackItem> {
    val arr = runCatching { root[key]?.jsonArray }.getOrNull() ?: return emptyList()
    val out = ArrayList<IosRelatedTrackItem>(arr.size)
    for (el in arr) {
        val o = runCatching { el.jsonObject }.getOrNull() ?: continue
        val uri = o.str("uri")
        val name = o.str("name")
        if (uri.isBlank() || name.isBlank()) continue
        out.add(
            IosRelatedTrackItem(
                name = name,
                artist = o.str("artist_str"),
                album = o.str("album"),
                uri = uri,
                image = resolveIosImageUrl(serverBaseUrl, o.str("image")),
            ),
        )
    }
    return out
}

private suspend fun fetchIosEnrichPayload(
    serverBaseUrl: String,
    authToken: String?,
    uri: String,
    title: String,
    artist: String,
    album: String,
    durationSec: Int,
): IosEnrichPayload = withContext(Dispatchers.IO) {
    runCatching {
        val base = serverBaseUrl.trimEnd('/').ifBlank { "https://ma.bhavin.lat" }
        val qs = buildString {
            append("uri=").append(uri.encodeURLParameter())
            append("&title=").append(title.encodeURLParameter())
            append("&artists=").append(artist.encodeURLParameter())
            append("&album=").append(album.encodeURLParameter())
            append("&duration=").append(durationSec)
        }
        val resp = iosHttpClient.get("$base/sp-panel/api/enrich?$qs") {
            if (!authToken.isNullOrBlank()) header(HttpHeaders.Authorization, "Bearer $authToken")
            header(HttpHeaders.Accept, "application/json")
        }
        if (resp.status.isSuccess()) {
            val root = iosJson.parseToJsonElement(resp.bodyAsText()).jsonObject
            val vids = ArrayList<IosVideoCandidate>()
            runCatching { root["videos"]?.jsonArray }.getOrNull()?.forEach { el ->
                val obj = runCatching { el.jsonObject }.getOrNull() ?: return@forEach
                val id = obj.str("id")
                if (id.length == 11) {
                    vids.add(
                        IosVideoCandidate(
                            id = id,
                            title = obj.str("title").ifBlank { title },
                            channel = obj.str("channel"),
                            duration = obj.str("duration"),
                        ),
                    )
                }
            }
            val lyricsObj = runCatching { root["lyrics"]?.jsonObject }.getOrNull()
            return@withContext IosEnrichPayload(
                videos = vids,
                lrcLines = parseIosLrc(lyricsObj?.str("lrc").orEmpty()),
                plainLyrics = lyricsObj?.str("plain").orEmpty(),
                lyricsSource = lyricsObj?.str("source").orEmpty(),
                movieInfo = parseIosWikiCard(runCatching { root["movie_info"]?.jsonObject }.getOrNull()),
                songInfo = parseIosWikiCard(runCatching { root["song_info"]?.jsonObject }.getOrNull()),
                artistInfo = parseIosWikiCard(runCatching { root["artist_info"]?.jsonObject }.getOrNull()),
                albumSectionLabel = root.str("album_section_label").ifBlank { "More from this Album" },
                albumTracks = parseIosTrackList(root, "album_tracks", base),
                artistTracks = parseIosTrackList(root, "artist_tracks", base),
            )
        }
    }
    IosEnrichPayload()
}

private suspend fun fetchIosVideoCandidates(
    serverBaseUrl: String,
    authToken: String?,
    uri: String,
    title: String,
    artist: String,
    album: String,
    durationSec: Int,
): List<IosVideoCandidate> = withContext(Dispatchers.IO) {
    val enriched = fetchIosEnrichPayload(serverBaseUrl, authToken, uri, title, artist, album, durationSec)
    if (enriched.videos.isNotEmpty()) return@withContext enriched.videos

    runCatching {
        val q = "$artist $title official music video".trim().encodeURLParameter()
        val resp = iosHttpClient.get("https://www.youtube.com/results?search_query=$q") {
            header(HttpHeaders.AcceptLanguage, "en-US,en;q=0.9")
        }
        if (resp.status.isSuccess()) {
            val html = resp.bodyAsText()
            val regex = Regex(""""videoId":"([A-Za-z0-9_-]{11})"""")
            val seen = LinkedHashSet<String>()
            for (m in regex.findAll(html)) {
                seen.add(m.groupValues[1])
                if (seen.size >= 5) break
            }
            if (seen.isNotEmpty()) {
                return@withContext seen.map { vid ->
                    IosVideoCandidate(id = vid, title = title, channel = "YouTube", duration = "")
                }
            }
        }
    }
    emptyList()
}

private suspend fun fetchIosPanelState(
    serverBaseUrl: String,
    authToken: String?,
    playerId: String,
): IosPanelStateInfo = withContext(Dispatchers.IO) {
    runCatching {
        val base = serverBaseUrl.trimEnd('/').ifBlank { "https://ma.bhavin.lat" }
        val qs = if (playerId.isNotBlank()) "?player_id=${playerId.encodeURLParameter()}" else ""
        val resp = iosHttpClient.get("$base/sp-panel/api/state$qs") {
            if (!authToken.isNullOrBlank()) header(HttpHeaders.Authorization, "Bearer $authToken")
            header(HttpHeaders.Accept, "application/json")
        }
        if (resp.status.isSuccess()) {
            val root = iosJson.parseToJsonElement(resp.bodyAsText()).jsonObject
            val ir = root["ir_available"]?.jsonPrimitive?.booleanOrNull ?: false
            val fmt = runCatching { root["now_playing"]?.jsonObject?.get("audio_format")?.jsonObject }.getOrNull()
            return@withContext IosPanelStateInfo(
                irAvailable = ir,
                serverFormatLabel = fmt?.str("label").orEmpty(),
                serverIsHiRes = fmt?.get("is_hires")?.jsonPrimitive?.booleanOrNull ?: false,
            )
        }
    }
    IosPanelStateInfo()
}

private suspend fun postIosPanelPlay(
    serverBaseUrl: String,
    authToken: String?,
    queueId: String,
    uri: String,
    option: String,
): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val base = serverBaseUrl.trimEnd('/').ifBlank { "https://ma.bhavin.lat" }
        val payload = buildJsonObject {
            put("queue_id", queueId)
            put("uri", uri)
            put("option", option)
        }.toString()
        val resp = iosHttpClient.post("$base/sp-panel/api/play") {
            contentType(ContentType.Application.Json)
            if (!authToken.isNullOrBlank()) header(HttpHeaders.Authorization, "Bearer $authToken")
            setBody(payload)
        }
        resp.status.isSuccess()
    }.getOrDefault(false)
}

private suspend fun postIosPanelIr(
    serverBaseUrl: String,
    authToken: String?,
    script: String,
    repeat: Int = 1,
): Boolean = withContext(Dispatchers.IO) {
    runCatching {
        val base = serverBaseUrl.trimEnd('/').ifBlank { "https://ma.bhavin.lat" }
        val payload = buildJsonObject {
            put("script", script)
            put("repeat", repeat)
        }.toString()
        val resp = iosHttpClient.post("$base/sp-panel/api/ir") {
            contentType(ContentType.Application.Json)
            if (!authToken.isNullOrBlank()) header(HttpHeaders.Authorization, "Bearer $authToken")
            setBody(payload)
        }
        resp.status.isSuccess()
    }.getOrDefault(false)
}

private fun buildIosYouTubeHtml(
    videoId: String,
    startSec: Double,
    muted: Boolean,
    isPlaying: Boolean,
    origin: String,
): String {
    val safeId = videoId.replace(Regex("[^A-Za-z0-9_-]"), "")
    val safeOrigin = origin.replace("'", "")
    val startFormatted = formatFixed3(startSec)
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
          var pllTimer = null;
          var currentVid = '$safeId';

          var anchorTarget = $startFormatted;
          var anchorPerfMs = performance.now();
          var anchorPlaying = $isPlaying;
          var anchorMuted = $muted;

          var availRates = [0.25, 0.5, 0.75, 1, 1.25, 1.5, 2];
          var curRate = 1.0;
          var seekLatencyEst = 0.26;
          var lastHardSeekMs = 0;
          var seekCalibPending = false;
          var highDriftSinceMs = 0;
          var lastRawYtTime = -1;
          var lastRawWallMs = 0;

          function getExpectedTarget(nowMs) {
            if (!anchorPlaying) return Math.max(0, anchorTarget);
            return Math.max(0, anchorTarget + (nowMs - anchorPerfMs) / 1000.0);
          }

          function pickRate(desired) {
            if (!availRates || !availRates.length) return desired;
            var best = 1.0, bestDiff = 999;
            for (var i = 0; i < availRates.length; i++) {
              var d = Math.abs(availRates[i] - desired);
              if (d < bestDiff) { bestDiff = d; best = availRates[i]; }
            }
            return best;
          }

          function setYtRate(rate) {
            var t = pickRate(rate);
            if (Math.abs(t - curRate) < 0.01) return;
            try { ytPlayer.setPlaybackRate(t); curRate = t; } catch (e) {}
          }

          function hardSeekTo(target, nowMs) {
            setYtRate(1.0);
            try {
              ytPlayer.seekTo(Math.max(0, target + (anchorPlaying ? seekLatencyEst : 0)), true);
              lastHardSeekMs = nowMs;
              seekCalibPending = anchorPlaying;
              highDriftSinceMs = 0;
              lastRawYtTime = -1;
            } catch (e) {}
          }

          function pllTick() {
            if (destroyed || !ytReady || !ytPlayer) return;
            try {
              var nowMs = performance.now();
              var target = getExpectedTarget(nowMs);
              var st = ytPlayer.getPlayerState();
              if (anchorMuted) { if (!ytPlayer.isMuted || !ytPlayer.isMuted()) ytPlayer.mute(); }
              else { if (ytPlayer.isMuted && ytPlayer.isMuted()) ytPlayer.unMute(); }

              if (!anchorPlaying) {
                setYtRate(1.0);
                if (st === 1) ytPlayer.pauseVideo();
                return;
              }
              if (st !== 1 && st !== 3) ytPlayer.playVideo();
              if (st !== 1) return;

              var raw = ytPlayer.getCurrentTime();
              if (typeof raw !== 'number' || isNaN(raw)) return;
              var fresh = (raw !== lastRawYtTime);
              if (fresh) { lastRawYtTime = raw; lastRawWallMs = nowMs; }
              var dt = Math.min(0.32, Math.max(0, (nowMs - lastRawWallMs) / 1000.0));
              var err = target - (raw + dt * curRate);
              var absErr = Math.abs(err);
              var sinceSeek = nowMs - lastHardSeekMs;

              if (seekCalibPending && fresh && sinceSeek >= 380 && sinceSeek <= 1200) {
                seekCalibPending = false;
                if (absErr < 1.2) seekLatencyEst = Math.max(0.0, Math.min(0.85, seekLatencyEst + err * 0.45));
              }

              if (absErr > 0.85 && sinceSeek > 1100) {
                hardSeekTo(target, nowMs);
              } else if (anchorMuted) {
                if (curRate > 1.0 && err <= 0.025) { setYtRate(1.0); highDriftSinceMs = 0; }
                else if (curRate < 1.0 && err >= -0.025) { setYtRate(1.0); highDriftSinceMs = 0; }
                else if (fresh && sinceSeek > 280) {
                  if (err > 0.42) setYtRate(1.5);
                  else if (err > 0.055) setYtRate(1.25);
                  else if (err < -0.42) setYtRate(0.5);
                  else if (err < -0.055) setYtRate(0.75);
                  else if (absErr <= 0.035) setYtRate(1.0);

                  if (absErr > 0.24) {
                    if (highDriftSinceMs === 0) highDriftSinceMs = nowMs;
                    else if ((nowMs - highDriftSinceMs) > 2600 && sinceSeek > 1500) hardSeekTo(target, nowMs);
                  } else {
                    highDriftSinceMs = 0;
                  }
                }
              } else {
                setYtRate(1.0);
                if (absErr > 0.40 && sinceSeek > 1800) hardSeekTo(target, nowMs);
              }
            } catch (e) {}
          }

          window.__maDestroy = function() {
            destroyed = true;
            if (pllTimer !== null) { clearInterval(pllTimer); pllTimer = null; }
            try { if (ytPlayer) { ytPlayer.pauseVideo(); ytPlayer.stopVideo(); ytPlayer.destroy(); ytPlayer = null; } } catch (e) {}
          };

          window.__maAnchor = function(target, playing, force, muted) {
            if (destroyed) return;
            var nowMs = performance.now();
            anchorTarget = Math.max(0, target);
            anchorPerfMs = nowMs;
            anchorPlaying = !!playing;
            anchorMuted = !!muted;
            if (!ytReady || !ytPlayer) return;
            try {
              if (anchorMuted) ytPlayer.mute(); else ytPlayer.unMute();
              if (force) {
                var cur = ytPlayer.getCurrentTime() || 0;
                if (Math.abs(anchorTarget - cur) > 0.35 || !anchorPlaying) hardSeekTo(anchorTarget, nowMs);
              }
              pllTick();
            } catch (e) {}
          };

          window.__maLoadVideo = function(vid, target, playing, muted) {
            if (!vid || destroyed) return;
            var nowMs = performance.now();
            currentVid = vid;
            anchorTarget = Math.max(0, target);
            anchorPerfMs = nowMs;
            anchorPlaying = !!playing;
            anchorMuted = !!muted;
            lastRawYtTime = -1;
            highDriftSinceMs = 0;
            if (!ytReady || !ytPlayer) return;
            try {
              setYtRate(1.0);
              if (anchorMuted) ytPlayer.mute(); else ytPlayer.unMute();
              ytPlayer.loadVideoById({ videoId: vid, startSeconds: Math.max(0, anchorTarget + (anchorPlaying ? seekLatencyEst : 0)) });
              lastHardSeekMs = nowMs;
              seekCalibPending = anchorPlaying;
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
                start: ${startSec.toInt().coerceAtLeast(0)},
                origin: '$safeOrigin'
              },
              events: {
                onReady: function() {
                  ytReady = true;
                  try { var r = ytPlayer.getAvailablePlaybackRates(); if (r && r.length) availRates = r; } catch (e) {}
                  var nowMs = performance.now();
                  if (anchorMuted) ytPlayer.mute(); else ytPlayer.unMute();
                  hardSeekTo(getExpectedTarget(nowMs), nowMs);
                  if (anchorPlaying && !destroyed) ytPlayer.playVideo();
                  if (pllTimer !== null) clearInterval(pllTimer);
                  pllTimer = setInterval(pllTick, 50);
                },
                onStateChange: function(ev) {
                  if (destroyed) { if (ev.data === 1) { try { ytPlayer.pauseVideo(); } catch(e) {} } return; }
                  if (ev.data === 1) { if (anchorMuted) { try { ytPlayer.mute(); } catch(e) {} } pllTick(); }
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

private fun destroyIosWebView() {
    IosVideoBus.webView?.let { wv ->
        wv.evaluateJavaScript("window.__maDestroy && window.__maDestroy();", completionHandler = null)
        wv.stopLoading()
        wv.loadHTMLString("", baseURL = null)
    }
    IosVideoBus.webView = null
}

private var nextIosBoxToken = 1L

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
    val uiState by IosVideoBus.uiState.collectAsStateWithLifecycle()
    val boxToken = remember { nextIosBoxToken++ }

    SideEffect {
        if (SyncedVideoSession.activePlayerId.value == playerId) {
            IosVideoBus.data.value = IosActiveVideoData(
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
                onClose = onClose,
            )
        }
    }

    DisposableEffect(boxToken) {
        onDispose { IosVideoBus.clearInlineBounds(boxToken) }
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
                        IosVideoBus.setInlineBounds(boxToken, coords.boundsInRoot())
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            when {
                uiState.isFullscreen -> {
                    Text(text = "Playing in Fullscreen…", color = Color(0xFF888888), fontSize = 12.sp)
                }

                activeVideo != null -> Spacer(Modifier.fillMaxSize())

                uiState.loading -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CircularProgressIndicator(
                            color = IosSpotifyGreen,
                            modifier = Modifier.size(32.dp),
                            strokeWidth = 3.dp,
                        )
                        Text(text = "Finding synced video…", color = Color(0xFFCCCCCC), fontSize = 12.sp)
                    }
                }

                else -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(16.dp),
                    ) {
                        Text(text = "No YouTube video found", color = Color.White, fontSize = 13.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            IosSyncPill("Retry") { IosVideoBus.actions?.retry() }
                            IosSyncPill("Show Art", active = true) { IosVideoBus.actions?.closeVideo() }
                        }
                    }
                }
            }
        }

        if (!uiState.isFullscreen) {
            IosVideoControlBar(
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

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun FullscreenVideoHost() {
    val activePlayerId by SyncedVideoSession.activePlayerId.collectAsStateWithLifecycle()
    val activeData by IosVideoBus.data.collectAsStateWithLifecycle()
    val inlineBoundsEntry by IosVideoBus.inlineBounds.collectAsStateWithLifecycle()

    DisposableEffect(Unit) {
        SyncedVideoSession.onCloseImmediate = {
            destroyIosWebView()
            IosVideoBus.data.value = null
            IosVideoBus.inlineBounds.value = null
            IosVideoBus.actions = null
            IosVideoBus.uiState.value = IosVideoUiState()
        }
        onDispose {
            SyncedVideoSession.onCloseImmediate = null
            destroyIosWebView()
        }
    }

    if (activePlayerId == null) return
    val data = activeData ?: return
    val density = LocalDensity.current
    val positionTracker = remember {
        runCatching { KoinPlatform.getKoin().getOrNull<PlayerPositionTracker>() }.getOrNull()
    }

    var isFullscreen by remember { mutableStateOf(false) }
    var controlsHidden by remember { mutableStateOf(false) }
    var videos by remember(data.trackKey) { mutableStateOf<List<IosVideoCandidate>>(emptyList()) }
    var loading by remember(data.trackKey) { mutableStateOf(true) }
    var retryNonce by remember(data.trackKey) { mutableIntStateOf(0) }
    var videoIndex by remember(data.trackKey) { mutableIntStateOf(0) }
    var videoMuted by remember { mutableStateOf(true) }
    var htmlInitialized by remember { mutableStateOf(false) }
    var loadedVideoId by remember { mutableStateOf<String?>(null) }

    val activeVideo = videos.getOrNull(videoIndex)
    val originUrl = remember(data.serverBaseUrl) {
        data.serverBaseUrl.trimEnd('/').takeIf { it.startsWith("https://") } ?: "https://ma.bhavin.lat"
    }

    fun currentPosAndPlaying(): Pair<Double, Boolean> {
        val pos = positionTracker?.effectiveSec(data.positionKey) ?: data.elapsedSec
        val frozen = positionTracker?.isFrozenUntilConfirmed(data.positionKey) == true
        return pos to (data.isPlaying && !frozen)
    }

    fun pushAnchorJs(force: Boolean, overrideMuted: Boolean = videoMuted) {
        val wv = IosVideoBus.webView ?: return
        if (!htmlInitialized || loadedVideoId == null) return
        val (pos, playing) = currentPosAndPlaying()
        wv.evaluateJavaScript(
            "window.__maAnchor && window.__maAnchor(${formatFixed3(pos)}, $playing, $force, $overrideMuted);",
            completionHandler = null,
        )
    }

    val currentUiState = IosVideoUiState(
        loading = loading,
        videos = videos,
        videoIndex = videoIndex,
        videoMuted = videoMuted,
        isFullscreen = isFullscreen,
    )

    SideEffect {
        IosVideoBus.actions = object : IosVideoActions {
            override fun toggleMute() {
                val next = !videoMuted
                videoMuted = next
                pushAnchorJs(force = false, overrideMuted = next)
            }

            override fun forceResync() = pushAnchorJs(force = true)

            override fun nextVideo() {
                if (videos.isNotEmpty()) videoIndex = (videoIndex + 1) % videos.size
            }

            override fun retry() {
                retryNonce++
            }

            override fun enterFullscreen() {
                isFullscreen = true
                controlsHidden = false
            }

            override fun exitFullscreen() {
                isFullscreen = false
                controlsHidden = false
            }

            override fun closeVideo() {
                isFullscreen = false
                SyncedVideoSession.close()
                data.onClose()
            }
        }
        IosVideoBus.uiState.value = currentUiState
    }

    LaunchedEffect(data.trackKey, retryNonce) {
        loading = true
        videos = fetchIosVideoCandidates(
            serverBaseUrl = data.serverBaseUrl,
            authToken = data.authToken,
            uri = data.uri,
            title = data.title,
            artist = data.artist,
            album = data.album,
            durationSec = data.durationSec,
        )
        videoIndex = 0
        loading = false
    }

    LaunchedEffect(activeVideo?.id) {
        val vid = activeVideo?.id ?: return@LaunchedEffect
        val wv = IosVideoBus.webView ?: return@LaunchedEffect
        val (pos, playing) = currentPosAndPlaying()
        if (!htmlInitialized) {
            val html = buildIosYouTubeHtml(vid, pos, videoMuted, playing, originUrl)
            wv.loadHTMLString(html, baseURL = NSURL.URLWithString(originUrl))
            htmlInitialized = true
            loadedVideoId = vid
        } else if (loadedVideoId != vid) {
            val safeId = vid.replace(Regex("[^A-Za-z0-9_-]"), "")
            wv.evaluateJavaScript(
                "window.__maLoadVideo && window.__maLoadVideo('$safeId', ${formatFixed3(pos)}, $playing, $videoMuted);",
                completionHandler = null,
            )
            loadedVideoId = vid
        }
    }

    LaunchedEffect(data.positionKey, data.isPlaying, videoMuted, loadedVideoId, htmlInitialized) {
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

    BackHandler(enabled = isFullscreen) {
        isFullscreen = false
        controlsHidden = false
    }

    val inlineRect = inlineBoundsEntry?.rect
    val webViewModifier = when {
        isFullscreen -> Modifier.fillMaxSize()
        inlineRect != null -> Modifier
            .offset { IntOffset(inlineRect.left.roundToInt(), inlineRect.top.roundToInt()) }
            .size(
                width = with(density) { inlineRect.width.toDp() },
                height = with(density) { inlineRect.height.toDp() },
            )
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))

        else -> Modifier.size(0.dp)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        if (isFullscreen) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black))
        }

        if (activeVideo != null) {
            UIKitView(
                modifier = webViewModifier,
                factory = {
                    val cfg = WKWebViewConfiguration().apply {
                        allowsInlineMediaPlayback = true
                        allowsPictureInPictureMediaPlayback = true
                        // WKAudiovisualMediaTypeNone = 0uL (allows autoplay without user gesture)
                        mediaTypesRequiringUserActionForPlayback = 0uL
                    }
                    val wv = WKWebView(frame = CGRectZero.readValue(), configuration = cfg).apply {
                        opaque = true
                        backgroundColor = UIColor.blackColor
                        scrollView.scrollEnabled = false
                        scrollView.backgroundColor = UIColor.blackColor
                    }
                    IosVideoBus.webView = wv
                    val (pos, playing) = currentPosAndPlaying()
                    val html = buildIosYouTubeHtml(activeVideo.id, pos, videoMuted, playing, originUrl)
                    wv.loadHTMLString(html, baseURL = NSURL.URLWithString(originUrl))
                    htmlInitialized = true
                    loadedVideoId = activeVideo.id
                    wv
                },
            )
        } else if (isFullscreen) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (loading) CircularProgressIndicator(color = IosSpotifyGreen)
                else Text(text = "No YouTube video found", color = Color.White, fontSize = 14.sp)
            }
        }

        if (isFullscreen) {
            if (controlsHidden) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(14.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.Black.copy(alpha = 0.68f))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
                        .clickable { controlsHidden = false }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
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
                    IosVideoControlBar(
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
private fun IosVideoControlBar(
    uiState: IosVideoUiState,
    isPlaying: Boolean,
    isFullscreen: Boolean,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onHideControls: (() -> Unit)?,
) {
    val actions = IosVideoBus.actions
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isFullscreen) Color.Transparent else Color(0xFF141414))
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = if (isFullscreen) 10.dp else 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (isFullscreen) {
            IosSyncPill("⏮") { onPrevious() }
            IosSyncPill(if (isPlaying) "⏸" else "▶", active = isPlaying) { onPlayPause() }
            IosSyncPill("⏭") { onNext() }
        }
        IosSyncPill(if (uiState.videoMuted) "FLAC" else "YT Audio", active = uiState.videoMuted) {
            actions?.toggleMute()
        }
        IosSyncPill("⟳") { actions?.forceResync() }
        if (uiState.videos.size > 1) {
            IosSyncPill("Alt ${uiState.videoIndex + 1}/${uiState.videos.size}") {
                actions?.nextVideo()
            }
        }
        if (isFullscreen) {
            onHideControls?.let { hide -> IosSyncPill("▾ Hide") { hide() } }
            IosSyncPill("✕ Exit Full", active = true) { actions?.exitFullscreen() }
        } else {
            IosSyncPill("⛶ Full") { actions?.enterFullscreen() }
        }
        IosSyncPill("✕ Art") { actions?.closeVideo() }
    }
}

@Composable
actual fun AudiophileStatusBadge(
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color.Black.copy(alpha = 0.74f))
            .border(1.dp, IosSpotifyBrightGreen.copy(alpha = 0.65f), RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = "✦ HI-RES · 24b/192k",
            color = IosSpotifyBrightGreen,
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

    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val trackKey = "$uri|$title|$artist"

    var selectedTab by remember(initialTab, visible) { mutableStateOf(initialTab) }
    var enrich by remember(trackKey) { mutableStateOf<IosEnrichPayload?>(null) }
    var enrichLoading by remember(trackKey) { mutableStateOf(true) }
    var panelState by remember(queueId) { mutableStateOf(IosPanelStateInfo()) }
    var feedbackBanner by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(trackKey) {
        enrichLoading = true
        enrich = fetchIosEnrichPayload(serverBaseUrl, authToken, uri, title, artist, album, durationSec)
        enrichLoading = false
    }

    LaunchedEffect(queueId, serverBaseUrl) {
        panelState = fetchIosPanelState(serverBaseUrl, authToken, queueId)
    }

    fun playRelated(track: IosRelatedTrackItem, option: String) {
        scope.launch {
            val ok = postIosPanelPlay(serverBaseUrl, authToken, queueId, track.uri, option)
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
            val ok = postIosPanelIr(serverBaseUrl, authToken, script, repeat)
            feedbackBanner = if (ok) "Sent: $label" else "IR failed (check login/admin)"
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = IosSheetBg,
        contentColor = Color.White,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.86f)
                .padding(horizontal = 16.dp),
        ) {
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

            val tabs = buildList {
                add("lyrics" to "Lyrics")
                add("story" to "Song & Movie")
                add("artist" to "Artist")
                add("audiophile" to "Audiophile DAC")
                if (panelState.irAvailable) add("ir" to "IR Amp")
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
                            .background(if (active) IosSpotifyGreen else IosPillBg)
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
                        .background(IosSpotifyGreen.copy(alpha = 0.16f))
                        .border(1.dp, IosSpotifyGreen.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = feedbackBanner.orEmpty(),
                        color = IosSpotifyBrightGreen,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            Spacer(Modifier.height(12.dp))

            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                when (selectedTab) {
                    "lyrics" -> IosLyricsTab(enrichLoading, enrich, elapsedSec, onSeekTo)
                    "story" -> IosStoryTab(
                        loading = enrichLoading,
                        payload = enrich,
                        onOpenUrl = ::openIosUrl,
                        onPlay = { playRelated(it, "play") },
                        onQueueNext = { playRelated(it, "next") },
                    )

                    "artist" -> IosArtistTab(
                        loading = enrichLoading,
                        payload = enrich,
                        onOpenUrl = ::openIosUrl,
                        onPlay = { playRelated(it, "play") },
                        onQueueNext = { playRelated(it, "next") },
                    )

                    "audiophile" -> IosAudiophileTab(panelState)
                    "ir" -> IosIrRemoteTab { s, l, r -> sendIr(s, l, r) }
                }
            }
        }
    }
}

@Composable
private fun IosLyricsTab(
    loading: Boolean,
    payload: IosEnrichPayload?,
    elapsedSec: Double,
    onSeekTo: (Long) -> Unit,
) {
    if (loading && payload == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = IosSpotifyGreen)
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
            if (activeIdx >= 0) listState.animateScrollToItem((activeIdx - 2).coerceAtLeast(0))
        }
        Column(modifier = Modifier.fillMaxSize()) {
            Text(
                text = "Synced Karaoke • Tap any line to seek",
                color = IosSpotifyBrightGreen,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Brush.verticalGradient(listOf(Color(0xFF1A2820), Color(0xFF141416))))
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(lrc) { idx, line ->
                    val cur = idx == activeIdx
                    Text(
                        text = line.text,
                        color = when {
                            cur -> Color.White
                            idx < activeIdx -> Color(0xFF8FA899)
                            else -> Color(0xFF77777E)
                        },
                        fontSize = if (cur) 22.sp else 17.sp,
                        lineHeight = if (cur) 29.sp else 24.sp,
                        fontWeight = if (cur) FontWeight.ExtraBold else FontWeight.SemiBold,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (cur) IosSpotifyGreen.copy(alpha = 0.14f) else Color.Transparent)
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
                .background(IosCardBg)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text(text = plain, color = Color(0xFFEAEAEA), fontSize = 16.sp, lineHeight = 25.sp)
            Spacer(Modifier.height(32.dp))
        }
    } else {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(text = "No lyrics found for this track.", color = Color(0xFF999999), fontSize = 14.sp)
        }
    }
}

@Composable
private fun IosStoryTab(
    loading: Boolean,
    payload: IosEnrichPayload?,
    onOpenUrl: (String) -> Unit,
    onPlay: (IosRelatedTrackItem) -> Unit,
    onQueueNext: (IosRelatedTrackItem) -> Unit,
) {
    if (loading && payload == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = IosSpotifyGreen)
        }
        return
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        payload?.movieInfo?.let { IosWikiCard("MOVIE / SOUNDTRACK", it, onOpenUrl) }
        payload?.songInfo?.let { IosWikiCard("ABOUT THIS SONG", it, onOpenUrl) }
        val tracks = payload?.albumTracks.orEmpty()
        if (tracks.isNotEmpty()) {
            Text(
                text = payload?.albumSectionLabel ?: "More from this Album",
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            tracks.forEach { t -> IosRelatedTrackRow(t, { onPlay(t) }, { onQueueNext(t) }) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IosArtistTab(
    loading: Boolean,
    payload: IosEnrichPayload?,
    onOpenUrl: (String) -> Unit,
    onPlay: (IosRelatedTrackItem) -> Unit,
    onQueueNext: (IosRelatedTrackItem) -> Unit,
) {
    if (loading && payload == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = IosSpotifyGreen)
        }
        return
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        payload?.artistInfo?.let { artist ->
            IosWikiCard("ABOUT THE ARTIST", artist, onOpenUrl)
            if (artist.genres.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    artist.genres.take(10).forEach { g ->
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(IosPillBg)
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
            Text(text = "More from this Artist", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            tracks.forEach { t -> IosRelatedTrackRow(t, { onPlay(t) }, { onQueueNext(t) }) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun IosAudiophileTab(panelState: IosPanelStateInfo) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(Brush.horizontalGradient(listOf(IosSpotifyBrightGreen.copy(alpha = 0.22f), IosCardBg)))
                .border(1.dp, IosSpotifyBrightGreen.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = "✦ COREAUDIO HI-RES ENGINE",
                color = IosSpotifyBrightGreen,
                fontSize = 12.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Text(
                text = "24-bit / up to 192 kHz Lossless PCM",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = "iOS CoreAudio automatically switches connected Lightning/USB-C DACs to native sample rate without resampling.",
                color = Color(0xFFCCCCCC),
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
        }
        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(IosCardBg).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (panelState.serverFormatLabel.isNotBlank()) {
                IosSignalRow("Server Source", panelState.serverFormatLabel)
                HorizontalDivider(color = Color(0xFF2A2A2E))
            }
            IosSignalRow("Sendspin PCM", "24-bit • 44.1 / 48 / 88.2 / 96 / 176.4 / 192 kHz")
            HorizontalDivider(color = Color(0xFF2A2A2E))
            IosSignalRow("Output Engine", "iOS CoreAudio AudioQueue (USB DAC Bit-Exact)")
        }
    }
}

@Composable
private fun IosSignalRow(label: String, value: String) {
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
private fun IosIrRemoteTab(onSendIr: (String, String, Int) -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = "Azatom Amplifier", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IosIrBtn("Power ON", Color(0xFF1DB954), Color.Black, Modifier.weight(1f)) { onSendIr("azatom_on", "Amp ON", 1) }
            IosIrBtn("Power OFF", Color(0xFFD9383A), Color.White, Modifier.weight(1f)) { onSendIr("azatom_off", "Amp OFF", 1) }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IosIrBtn("Vol −", IosPillBg, Color.White, Modifier.weight(1f)) { onSendIr("azatom_volume_down", "Vol −", 1) }
            IosIrBtn("Mute", IosPillBg, Color.White, Modifier.weight(1f)) { onSendIr("azatom_mute", "Mute", 1) }
            IosIrBtn("Vol +", IosPillBg, Color.White, Modifier.weight(1f)) { onSendIr("azatom_volume_up", "Vol +", 1) }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IosIrBtn("Vol −3", IosPillBg, Color.White, Modifier.weight(1f)) { onSendIr("azatom_volume_down", "Vol −3", 3) }
            IosIrBtn("Source", Color(0xFF3A3A40), Color.White, Modifier.weight(1f)) { onSendIr("azatom_source", "Source", 1) }
            IosIrBtn("Vol +3", IosPillBg, Color.White, Modifier.weight(1f)) { onSendIr("azatom_volume_up", "Vol +3", 3) }
        }
        Text(text = "ViewSonic Projector", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IosIrBtn("Projector ON", Color(0xFF1DB954), Color.Black, Modifier.weight(1f)) { onSendIr("viewsonic_on", "Projector ON", 1) }
            IosIrBtn("Projector OFF", Color(0xFFD9383A), Color.White, Modifier.weight(1f)) { onSendIr("viewsonic_off", "Projector OFF", 1) }
        }
    }
}

@Composable
private fun IosIrBtn(label: String, bg: Color, fg: Color, modifier: Modifier, onClick: () -> Unit) {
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
private fun IosWikiCard(badge: String, info: IosWikiCardInfo, onOpenUrl: (String) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(IosCardBg).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(text = badge, color = IosSpotifyBrightGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (info.thumbnail.isNotBlank()) {
                AsyncImage(
                    model = rememberArtworkRequest(info.thumbnail),
                    contentDescription = info.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF2A2A2E)),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(text = info.title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                if (info.description.isNotBlank()) {
                    Text(text = info.description, color = Color(0xFFA0A0A8), fontSize = 12.sp, maxLines = 2)
                }
            }
        }
        if (info.extract.isNotBlank()) {
            Text(text = info.extract, color = Color(0xFFDADADE), fontSize = 13.sp, lineHeight = 19.sp)
        }
        if (info.url.isNotBlank()) {
            Text(
                text = "Read full article on Wikipedia ↗",
                color = IosSpotifyBrightGreen,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable { onOpenUrl(info.url) },
            )
        }
    }
}

@Composable
private fun IosRelatedTrackRow(
    track: IosRelatedTrackItem,
    onPlay: () -> Unit,
    onQueueNext: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(IosCardBg)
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
                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2A2A2E)),
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(text = track.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (track.artist.isNotBlank()) {
                Text(text = track.artist, color = Color(0xFFA0A0A8), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Box(
            modifier = Modifier.size(34.dp).clip(CircleShape).background(IosSpotifyGreen).clickable(onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "▶", color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(2.dp))
        Box(
            modifier = Modifier.size(34.dp).clip(CircleShape).background(IosPillBg).clickable(onClick = onQueueNext),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = "+", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

private fun openIosUrl(url: String) {
    val nsUrl = NSURL.URLWithString(url) ?: return
    UIApplication.sharedApplication.openURL(nsUrl, options = emptyMap<Any?, Any>(), completionHandler = null)
}

@Composable
private fun IosSyncPill(
    label: String,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) IosSpotifyGreen else IosPillBg)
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
