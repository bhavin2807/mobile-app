package io.music_assistant.sendspin.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.Looper
import co.touchlab.kermit.Logger
import io.music_assistant.sendspin.api.AudioSink
import io.music_assistant.sendspin.api.MonotonicClock
import io.music_assistant.sendspin.api.MonotonicFrameCounter
import io.music_assistant.sendspin.api.SinkEvent
import io.music_assistant.sendspin.api.SinkFormat
import io.music_assistant.sendspin.api.SinkHandle
import io.music_assistant.sendspin.api.SinkPosition
import io.music_assistant.sendspin.api.SteppedHeadTracker
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * [AudioSink] over [AudioTrack]. Every [open] builds a fresh track: audio
 * routing goes stale silently while paused (Bluetooth, Android Auto), and a
 * rebuild makes that bug class impossible by construction.
 *
 * Interruptions are reported, not handled: focus loss, an incoming call, or
 * unplugged headphones kill the handle (every later [SinkHandle.write] returns
 * -1) and emit [SinkEvent.FocusLost]; the player ends the stream, the app
 * pauses the server, and the next stream opens a new track. Ducking is the
 * track's own gain.
 *
 * The sink, not the track, owns the audio focus: one request, so one focus client for every
 * track. A rebuild asks again as the client that already holds the focus, which leaves the focus
 * stack as it is. A release between two tracks makes Android Auto take the car focus back, and
 * the new track then loses it (#1448). So a closed track gives the focus back after
 * [FOCUS_RELEASE_GRACE_MS], and only if no track opened in that time. All focus work runs on the
 * main thread, in the order of the open and close calls, so it needs no lock.
 *
 * Position feedback is the playback head only. [AudioTrack.getTimestamp] sits
 * behind the head by the output latency and is unavailable or stale for the
 * first few hundred ms of a fresh track, so mixing the two sources moves the
 * scheduler's queue estimate by that latency on every switch. Do not add it
 * back as a fallback. The head moves in mixer-period steps, so
 * [SteppedHeadTracker] stamps each reading with the time the head last moved.
 */
public class AudioTrackSink(
    context: Context,
    private val clock: MonotonicClock,
) : AudioSink {
    private val logger = Logger.withTag("Sendspin.AudioTrackSink")
    private val context = context.applicationContext
    private val audioManager = this.context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    /** Main thread only: the track that gets the focus changes; null between a close and the next open. */
    private var current: Handle? = null

    private val focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(MEDIA_ATTRIBUTES)
        .setOnAudioFocusChangeListener({ change -> current?.onFocusChange(change) }, mainHandler)
        .build()
    private val abandonFocus = Runnable { audioManager.abandonAudioFocusRequest(focusRequest) }

    init {
        val prefs = this.context.getSharedPreferences("ma_audiophile_prefs", Context.MODE_PRIVATE)
        if (prefs.contains("bit_perfect_enabled")) {
            BitPerfectAudioStatus.setBitPerfectEnabled(prefs.getBoolean("bit_perfect_enabled", true))
        }
    }

    override fun open(format: SinkFormat): SinkHandle {
        require(format.isPcm) { "AudioTrackSink plays PCM only, got ${format.codec}" }
        val channelMask = when (format.channels) {
            1 -> AudioFormat.CHANNEL_OUT_MONO
            2 -> AudioFormat.CHANNEL_OUT_STEREO
            else -> throw IllegalArgumentException("unsupported channel count ${format.channels}")
        }
        val encoding = when {
            format.bitDepth == 16 -> AudioFormat.ENCODING_PCM_16BIT
            format.bitDepth == 24 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> AudioFormat.ENCODING_PCM_24BIT_PACKED
            else -> throw IllegalArgumentException(
                "unsupported bit depth ${format.bitDepth} on API ${Build.VERSION.SDK_INT}",
            )
        }
        val minBuffer = AudioTrack.getMinBufferSize(format.sampleRate, channelMask, encoding)
        check(minBuffer > 0) { "audio configuration not supported by the device ($minBuffer)" }

        val audioFormat = AudioFormat.Builder()
            .setSampleRate(format.sampleRate)
            .setChannelMask(channelMask)
            .setEncoding(encoding)
            .build()

        // Android 14+ (API 34+): request hardware bit-perfect mixer bypass on connected USB DACs.
        var bitPerfectDevice: AudioDeviceInfo? = null
        var bitPerfectActive = false
        var bitPerfectNote = "Android AudioTrack (${format.bitDepth}-bit / ${format.sampleRate / 1000.0} kHz)"
        val bpEnabled = BitPerfectAudioStatus.state.value.bitPerfectEnabled
        if (bpEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val usbDevices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { dev ->
                dev.type == AudioDeviceInfo.TYPE_USB_DEVICE || dev.type == AudioDeviceInfo.TYPE_USB_HEADSET
            }
            for (usb in usbDevices) {
                val supported = runCatching { audioManager.getSupportedMixerAttributes(usb) }.getOrDefault(emptyList())
                val match = supported.firstOrNull { attrs ->
                    attrs.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT &&
                        attrs.format.sampleRate == format.sampleRate &&
                        attrs.format.encoding == encoding &&
                        attrs.format.channelMask == channelMask
                }
                if (match != null) {
                    val ok = runCatching {
                        audioManager.setPreferredMixerAttributes(MEDIA_ATTRIBUTES, usb, match)
                    }.getOrDefault(false)
                    if (ok) {
                        bitPerfectDevice = usb
                        bitPerfectActive = true
                        bitPerfectNote = "Hardware Bit-Perfect active on ${usb.productName} (AudioFlinger bypassed)"
                        logger.i { "Bit-Perfect USB DAC engaged: ${usb.productName} @ ${format.sampleRate}Hz ${format.bitDepth}bit" }
                        break
                    }
                }
            }
            if (!bitPerfectActive && usbDevices.isNotEmpty()) {
                val usbName = usbDevices.first().productName?.toString().orEmpty().ifBlank { "USB DAC" }
                bitPerfectNote = "USB DAC ($usbName) did not expose bit-perfect for ${format.sampleRate}Hz/${format.bitDepth}bit — using native PCM"
            } else if (!bitPerfectActive) {
                bitPerfectNote = "Hi-Res PCM active (plug in a USB-C DAC on Android 14+ for hardware Bit-Perfect)"
            }
        } else if (!bpEnabled) {
            bitPerfectNote = "Bit-Perfect USB DAC disabled by user — using Android AudioMixer"
        }

        val track = AudioTrack.Builder()
            .setAudioAttributes(MEDIA_ATTRIBUTES)
            .setAudioFormat(audioFormat)
            // 4x minimum absorbs scheduling jitter while keeping the steady-state fill low.
            .setBufferSizeInBytes(minBuffer * BUFFER_MULTIPLIER)
            .setTransferMode(AudioTrack.MODE_STREAM)
            // Not LOW_LATENCY: aptX Adaptive "Auto-adjust" switches codec profile on every foreground
            // change of a low-latency track, which pauses playback (#1141). The extra mixer delay is
            // unmeasured (latencyMicros = null), a constant offset that matters only for grouping.
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE)
            .build()
        if (track.state != AudioTrack.STATE_INITIALIZED) {
            track.release()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                bitPerfectDevice?.let { dev ->
                    runCatching { audioManager.clearPreferredMixerAttributes(MEDIA_ATTRIBUTES, dev) }
                }
            }
            error("AudioTrack failed to initialize")
        }
        bitPerfectDevice?.let { dev ->
            runCatching { track.setPreferredDevice(dev) }
            runCatching { track.setVolume(1f) }
        }
        // The default start threshold is the whole buffer: hundreds of ms of pure latency.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { track.setStartThresholdInFrames(1) }
        }
        track.play()
        val initialDev = bitPerfectDevice ?: track.routedDevice
        BitPerfectAudioStatus.update { cur ->
            cur.copy(
                isBitPerfectActive = bitPerfectActive,
                deviceName = initialDev?.productName?.toString().orEmpty().ifBlank { "Android Output" },
                deviceType = audioDeviceTypeLabel(initialDev?.type),
                sampleRateHz = format.sampleRate,
                bitDepth = format.bitDepth,
                channels = format.channels,
                statusNote = bitPerfectNote,
            )
        }
        logger.i {
            "AudioTrack opened: ${format.sampleRate}Hz ${format.channels}ch ${format.bitDepth}bit, " +
                "buffer ${minBuffer * BUFFER_MULTIPLIER}, bitPerfect=$bitPerfectActive, performanceMode=${track.performanceMode}"
        }
        return Handle(track, format, bitPerfectDevice, bitPerfectActive)
    }

    private fun audioDeviceTypeLabel(type: Int?): String = when (type) {
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB DAC"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired"
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
        else -> "Audio Out"
    }

    private inner class Handle(
        private val track: AudioTrack,
        private val format: SinkFormat,
        private val bitPerfectDevice: AudioDeviceInfo?,
        private val bitPerfectActive: Boolean,
    ) : SinkHandle {
        private val sinkEvents = MutableSharedFlow<SinkEvent>(extraBufferCapacity = 8)

        /** The head position wraps at 32 bits. */
        private val frames = MonotonicFrameCounter()
        private val head = SteppedHeadTracker(format.sampleRate)
        private val interruption = SinkInterruption()

        override val events: Flow<SinkEvent> = sinkEvents
        override val latencyMicros: Long? = null

        fun onFocusChange(change: Int) {
            logger.i { "Audio focus change: $change" }
            when (change) {
                AudioManager.AUDIOFOCUS_GAIN -> {
                    runCatching { track.setVolume(1f) }
                    if (interruption.focusGained()) sinkEvents.tryEmit(SinkEvent.FocusRegained)
                }

                AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                    interruption.focusLost(transient = change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
                    silence()
                }

                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> runCatching { track.setVolume(DUCK_GAIN) }
            }
        }

        // Headphones unplugged or Bluetooth gone: the output is no longer what the user hears.
        private val noisyReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY) return
                interruption.outputGone()
                silence()
            }
        }

        // Some Bluetooth and Android Auto routings deliver no focus loss on a call, so the end of
        // call mode can be the only sign that the call is over.
        private val modeListener = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            AudioManager.OnModeChangedListener { mode ->
                logger.i { "Audio mode change: $mode" }
                when (mode) {
                    AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION -> {
                        interruption.callStarted()
                        silence()
                    }

                    AudioManager.MODE_NORMAL -> if (interruption.callEnded()) {
                        sinkEvents.tryEmit(SinkEvent.FocusRegained)
                    }
                }
            }
        } else {
            null
        }

        // Fires once with the initial device, then on every reroute, including a track the system rebuilds.
        private val routingListener = AudioRouting.OnRoutingChangedListener { router ->
            val device = router.routedDevice
            logger.i { "AudioTrack routed to ${device?.productName} type=${device?.type} id=${device?.id}" }
            BitPerfectAudioStatus.update { cur ->
                cur.copy(
                    isBitPerfectActive = bitPerfectActive && device?.id == bitPerfectDevice?.id,
                    deviceName = device?.productName?.toString().orEmpty().ifBlank { cur.deviceName },
                    deviceType = audioDeviceTypeLabel(device?.type),
                )
            }
            sinkEvents.tryEmit(SinkEvent.RouteChanged)
        }

        init {
            track.addOnRoutingChangedListener(routingListener, null)
            mainHandler.post { acquireFocus(this@Handle) }
            context.registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                modeListener?.let { runCatching { audioManager.addOnModeChangedListener(context.mainExecutor, it) } }
            }
        }

        // Mute, never pause, from this thread: a write blocked on a paused track never returns,
        // and the audio thread must stay free to end the stream and apply the app's hold.
        private fun silence() {
            runCatching { track.setVolume(0f) }
            sinkEvents.tryEmit(SinkEvent.FocusLost)
        }

        override fun write(pcm: ByteArray, offset: Int, length: Int): Int {
            val written = try {
                track.write(pcm, offset, length)
            } catch (e: IllegalStateException) {
                logger.w(e) { "AudioTrack write on a released track" }
                return -1
            }
            return when {
                written < 0 -> {
                    logger.w { "AudioTrack write error $written" }
                    -1
                }

                // A stopped or paused track accepts nothing; the contract has no zero.
                written == 0 -> -1
                else -> written
            }
        }

        override fun pause() {
            runCatching { track.pause() }
        }

        override fun resume() {
            runCatching { track.play() }
        }

        override fun flush() {
            runCatching { track.flush() }
            frames.reset()
            head.reset()
        }

        override fun position(): SinkPosition =
            head.position(frames.extend(track.playbackHeadPosition.toLong()), clock.nowMicros())

        override fun underrunCount(): Int = runCatching { track.underrunCount }.getOrDefault(0)

        override fun close() {
            track.removeOnRoutingChangedListener(routingListener)
            runCatching { context.unregisterReceiver(noisyReceiver) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                modeListener?.let { runCatching { audioManager.removeOnModeChangedListener(it) } }
            }
            runCatching {
                track.pause()
                track.flush()
                track.stop()
            }
            track.release()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                bitPerfectDevice?.let { dev ->
                    runCatching { audioManager.clearPreferredMixerAttributes(MEDIA_ATTRIBUTES, dev) }
                }
            }
            mainHandler.post { releaseFocus(this@Handle) }
            logger.i { "AudioTrack closed (${format.sampleRate}Hz)" }
        }
    }

    /** Main thread: [handle] gets the focus changes, and a pending release of the focus is cancelled. */
    private fun acquireFocus(handle: Handle) {
        mainHandler.removeCallbacks(abandonFocus)
        current = handle
        val granted = audioManager.requestAudioFocus(focusRequest) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!granted) logger.w { "Audio focus not granted; playing anyway" }
    }

    /** Main thread: gives the focus back after the grace period, unless a newer track holds it. */
    private fun releaseFocus(handle: Handle) {
        if (current !== handle) return
        current = null
        mainHandler.postDelayed(abandonFocus, FOCUS_RELEASE_GRACE_MS)
    }

    private companion object {
        const val BUFFER_MULTIPLIER = 4
        const val FOCUS_RELEASE_GRACE_MS = 1_000L
        const val DUCK_GAIN = 0.2f
        val MEDIA_ATTRIBUTES: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()
    }
}
