package com.streamtube.app.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.Immutable
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.streamtube.app.data.LibraryRepository
import com.streamtube.app.data.YouTubeRepository
import com.streamtube.app.data.account.WatchReporter
import com.streamtube.app.data.model.VideoDetails
import com.streamtube.app.data.model.VideoItem
import com.streamtube.app.data.prefs.K
import com.streamtube.app.data.prefs.SegmentAction
import com.streamtube.app.data.prefs.SettingsRepository
import com.streamtube.app.data.services.Segment
import com.streamtube.app.data.services.SponsorBlock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.min

@Immutable
data class QualityOption(val height: Int, val fps: Int, val label: String)

@Immutable
data class TrackOption(val id: String, val label: String, val language: String?)

@Immutable
data class PlayerState(
    val current: VideoItem? = null,
    val details: VideoDetails? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val isPlaying: Boolean = false,
    val buffering: Boolean = false,
    val ended: Boolean = false,
    val speed: Float = 1f,
    val loop: Boolean = false,
    val audioOnly: Boolean = false,
    val queue: List<VideoItem> = emptyList(),
    val queueIndex: Int = 0,
    val queueTitle: String? = null,
    val qualities: List<QualityOption> = emptyList(),
    val selectedQuality: Int = 0,
    val playingQuality: Int = 0,
    val audioTracks: List<TrackOption> = emptyList(),
    val selectedAudio: String? = null,
    val captions: List<TrackOption> = emptyList(),
    val selectedCaption: String? = null,
    val segments: List<Segment> = emptyList(),
    val skipPrompt: Segment? = null,
    val aspectRatio: Float = 16f / 9f,
    val sleepAt: Long = 0,
    val sleepAtEnd: Boolean = false,
    /** Playing a downloaded file instead of a YouTube stream. */
    val offline: Boolean = false,
    /** Seconds until autoplay moves on to Up next (0: no countdown). */
    val autoplayIn: Int = 0,
) {
    val hasNext: Boolean get() = queueIndex < queue.lastIndex || (details?.related?.any { it is VideoItem } == true)
    val hasPrevious: Boolean get() = queueIndex > 0
    val upNext: VideoItem? get() = queue.getOrNull(queueIndex + 1) ?: details?.related?.filterIsInstance<VideoItem>()?.firstOrNull { !it.isLive }
}

@Immutable
data class Progress(val positionMs: Long = 0, val durationMs: Long = 0, val bufferedMs: Long = 0)

sealed interface PlayerEvent {
    data class Skipped(val segment: Segment, val fromMs: Long) : PlayerEvent
    data class Message(val text: String) : PlayerEvent
}

/**
 * Owns the app's single ExoPlayer: loading videos, the play queue, quality / audio /
 * caption choices, SponsorBlock skipping, resume positions and history.
 * The watch page, mini player, notification and picture-in-picture all show this player.
 */
private const val AUTOPLAY_SECONDS = 5

class PlayerManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val yt: YouTubeRepository,
    private val library: LibraryRepository,
    private val settings: SettingsRepository,
    private val sponsorBlock: SponsorBlock,
    private val reporter: WatchReporter? = null,
) {
    val trackSelector = DefaultTrackSelector(context)

    val player: ExoPlayer = ExoPlayer.Builder(context, DefaultRenderersFactory(context).setEnableDecoderFallback(true))
        .setTrackSelector(trackSelector)
        .setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 50_000, 1_000, 2_000)
                .build()
        )
        .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
        .setHandleAudioBecomingNoisy(true)
        .setWakeMode(C.WAKE_MODE_NETWORK)
        .setSeekBackIncrementMs(10_000)
        .setSeekForwardIncrementMs(10_000)
        .build()

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()

    private val _events = MutableSharedFlow<PlayerEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<PlayerEvent> = _events

    /** Set by the activity: while in picture-in-picture the app counts as visible. */
    @Volatile var inPictureInPicture = false

    private var loadJob: Job? = null
    private var tickJob: Job? = null
    private var skippedThisView = mutableSetOf<String>()
    private var recordedHistory = false
    private var retriedAfterError = false
    private var pendingQualityApply = false
    private var lastSavedAt = 0L

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(isPlaying = isPlaying) }
                if (isPlaying) startTicker() else savePosition()
                // A pause by the user (not buffering or the end) goes to the account's history at once.
                if (!isPlaying && player.playbackState == Player.STATE_READY && !player.playWhenReady) {
                    reporter?.progress(seconds(player.currentPosition), playing = false)
                }
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK) reporter?.seeked(seconds(newPosition.positionMs))
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _state.update {
                    it.copy(buffering = playbackState == Player.STATE_BUFFERING, ended = playbackState == Player.STATE_ENDED)
                }
                if (playbackState == Player.STATE_READY) {
                    retriedAfterError = false
                    if (!recordedHistory) {
                        recordedHistory = true
                        _state.value.details?.let { d ->
                            scope.launch { library.recordWatch(d.toVideoItem()) }
                            reporter?.begin(d.id, seconds(player.currentPosition), d.durationSec.toDouble())
                        }
                    }
                }
                if (playbackState == Player.STATE_ENDED) onEnded()
                updateProgress()
            }

            override fun onTracksChanged(tracks: Tracks) = readTracks(tracks)

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    val ratio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                    _state.update { it.copy(aspectRatio = ratio, playingQuality = min(videoSize.width, videoSize.height)) }
                }
            }

            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                _state.update { it.copy(speed = playbackParameters.speed) }
            }

            override fun onPlayerError(error: PlaybackException) = handleError(error)
        })

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                if (!_state.value.audioOnly) {
                    trackSelector.parameters = trackSelector.buildUponParameters()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
                        .build()
                }
            }

            override fun onStop(owner: LifecycleOwner) {
                savePosition()
                val s = settings.current
                if (!inPictureInPicture && !s.backgroundPlay && player.isPlaying) {
                    player.pause()
                } else if (!inPictureInPicture && s.backgroundPlay) {
                    // Drop video decoding while playing in the background so audio stays smooth and saves battery.
                    trackSelector.parameters = trackSelector.buildUponParameters()
                        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
                        .build()
                }
            }
        })
        applyTrackPreferences()
    }

    // ------------------------------------------------------------------ loading

    /** Plays [video]. With [queue], plays through it; otherwise the related videos follow. */
    fun play(video: VideoItem, queue: List<VideoItem>? = null, queueTitle: String? = null, startMs: Long? = null) {
        val q = queue?.takeIf { it.isNotEmpty() } ?: listOf(video)
        val index = q.indexOfFirst { it.id == video.id }.coerceAtLeast(0)
        _state.update { it.copy(queue = q, queueIndex = index, queueTitle = if (queue != null) queueTitle else null) }
        load(video, startMs)
    }

    fun playQueueIndex(index: Int) {
        val q = _state.value.queue
        if (index !in q.indices) return
        _state.update { it.copy(queueIndex = index) }
        load(q[index], null)
    }

    fun addToQueue(video: VideoItem, next: Boolean) {
        _state.update { s ->
            if (s.current == null) return@update s
            val q = s.queue.toMutableList()
            q.removeAll { it.id == video.id && it.id != s.current.id }
            val at = if (next) (s.queueIndex + 1).coerceAtMost(q.size) else q.size
            q.add(at, video)
            s.copy(queue = q)
        }
        if (_state.value.current == null) play(video)
    }

    fun removeFromQueue(index: Int) {
        _state.update { s ->
            if (index == s.queueIndex || index !in s.queue.indices) return@update s
            val q = s.queue.toMutableList().apply { removeAt(index) }
            s.copy(queue = q, queueIndex = if (index < s.queueIndex) s.queueIndex - 1 else s.queueIndex)
        }
    }

    fun moveInQueue(from: Int, to: Int) {
        _state.update { s ->
            if (from !in s.queue.indices || to !in s.queue.indices) return@update s
            val q = s.queue.toMutableList()
            val item = q.removeAt(from)
            q.add(to, item)
            val cur = s.current?.id
            s.copy(queue = q, queueIndex = q.indexOfFirst { it.id == cur }.coerceAtLeast(0))
        }
    }

    /** Plays a downloaded file. Details (comments, related) still load from YouTube when online. */
    fun playOffline(video: VideoItem, uri: android.net.Uri) {
        savePosition()
        finishReport()
        loadJob?.cancel()
        skippedThisView = mutableSetOf()
        recordedHistory = false
        pendingQualityApply = false
        retriedAfterError = true
        val stub = VideoDetails(
            id = video.id, title = video.title, description = "", descriptionIsHtml = false,
            channelName = video.channelName, channelUrl = video.channelUrl, channelAvatar = video.channelAvatar,
            channelSubscribers = -1, channelVerified = false, viewCount = -1, likeCount = -1,
            uploadedText = null, uploadedAt = null, durationSec = video.durationSec, thumbnail = video.thumbnail,
            isLive = false, isShort = false, hlsUrl = null, dashUrl = null, videoStreams = emptyList(),
            audioStreams = emptyList(), muxedStreams = emptyList(), chapters = emptyList(), captions = emptyList(),
            storyboards = emptyList(), related = emptyList(), tags = emptyList(), category = null, license = null, ageLimit = 0,
        )
        _state.update {
            PlayerState(
                current = video, details = stub, queue = listOf(video), offline = true, speed = it.speed,
                aspectRatio = 16f / 9f,
            )
        }
        _progress.value = Progress(durationMs = video.durationSec * 1000)
        val meta = androidx.media3.common.MediaMetadata.Builder()
            .setTitle(video.title)
            .setArtist(video.channelName)
            .setDisplayTitle(video.title)
            .apply { if (video.thumbnail.isNotBlank()) setArtworkUri(android.net.Uri.parse(video.thumbnail)) }
            .build()
        player.stop()
        player.setMediaItem(androidx.media3.common.MediaItem.Builder().setUri(uri).setMediaId(video.id).setMediaMetadata(meta).build())
        player.repeatMode = Player.REPEAT_MODE_OFF
        player.prepare()
        player.playWhenReady = true
        loadJob = scope.launch {
            val start = library.resumePosition(video.id).takeIf { it > 5_000 }
            if (start != null) player.seekTo(start)
            // Fill in description, chapters and comments when the network allows it.
            runCatching { yt.video(video.id) }.onSuccess { d ->
                if (_state.value.current?.id == video.id) _state.update {
                    it.copy(details = d.copy(videoStreams = emptyList(), audioStreams = emptyList(), muxedStreams = emptyList(), storyboards = emptyList()), current = mergeItem(video, d))
                }
            }
        }
    }

    private fun load(video: VideoItem, startMs: Long?) {
        cancelAutoplay()
        savePosition()
        // A retry of the same video goes on with the same report.
        if (video.id != _state.value.current?.id) finishReport()
        loadJob?.cancel()
        skippedThisView = mutableSetOf()
        recordedHistory = false
        pendingQualityApply = true
        val s = settings.current
        _state.update {
            it.copy(
                current = video, details = null, loading = true, error = null, ended = false, offline = false,
                segments = emptyList(), skipPrompt = null, qualities = emptyList(), captions = emptyList(),
                audioTracks = emptyList(), aspectRatio = 16f / 9f, playingQuality = 0,
                audioOnly = s.audioOnly, loop = it.loop || (s.loop && it.current == null),
                selectedQuality = defaultQuality(),
            )
        }
        player.stop()
        player.clearMediaItems()
        _progress.value = Progress(durationMs = video.durationSec * 1000)
        loadJob = scope.launch {
            try {
                val details = yt.video(video.id)
                val sbJob = if (s.sbEnabled && !details.isLive) scope.launch { loadSegments(details.id) } else null
                _state.update { it.copy(details = details, current = mergeItem(video, details)) }
                val start = startMs?.takeIf { it > 0 }
                    ?: if (s.resumePlayback && !details.isLive) library.resumePosition(details.id).takeIf {
                        it > 5_000 && (details.durationSec == 0L || it < details.durationSec * 1000 - 15_000)
                    } ?: 0L else 0L
                prepare(details, start)
                applySpeed(details.channelUrl)
                sbJob?.join()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _state.update { it.copy(loading = false, error = friendlyError(e)) }
            }
        }
    }

    private fun mergeItem(v: VideoItem, d: VideoDetails) = d.toVideoItem().copy(
        thumbnail = v.thumbnail.ifBlank { d.thumbnail },
        channelAvatar = d.channelAvatar ?: v.channelAvatar,
    )

    private fun prepare(details: VideoDetails, startMs: Long) {
        val source = MediaSources.build(details, _state.value.audioOnly)
        player.setMediaSource(source, startMs)
        player.repeatMode = if (_state.value.loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        player.prepare()
        player.playWhenReady = true
        _state.update { it.copy(loading = false) }
    }

    private suspend fun loadSegments(id: String) {
        val s = settings.current
        val segs = runCatching { sponsorBlock.segments(s.sbServer, id) }.getOrDefault(emptyList())
        val minMs = (s.sbMinDuration * 1000).toLong()
        val visible = segs.filter { seg ->
            s.sbAction(seg.category) != SegmentAction.Off && (seg.isHighlight || seg.durationMs >= minMs)
        }
        if (_state.value.details?.id == id) _state.update { it.copy(segments = visible) }
    }

    private suspend fun applySpeed(channelUrl: String) {
        val s = settings.current
        val speed = (if (s.rememberSpeedPerChannel) settings.channelSpeed(channelUrl) else null) ?: s.defaultSpeed
        player.setPlaybackSpeed(speed)
    }

    fun retry() {
        val cur = _state.value.current ?: return
        val pos = player.currentPosition.takeIf { it > 0 }
        scope.launch {
            runCatching { yt.video(cur.id, forceRefresh = true) }
            load(cur, pos)
        }
    }

    private fun handleError(error: PlaybackException) {
        val d = _state.value.details
        // Stream URLs expire, and YouTube sometimes rejects one: refetch once and continue.
        if (d != null && !retriedAfterError && !_state.value.offline) {
            retriedAfterError = true
            val pos = player.currentPosition
            scope.launch {
                try {
                    val fresh = yt.video(d.id, forceRefresh = true)
                    _state.update { it.copy(details = fresh) }
                    prepare(fresh, pos)
                } catch (e: Exception) {
                    _state.update { it.copy(error = friendlyError(e)) }
                }
            }
            return
        }
        _state.update { it.copy(error = error.localizedMessage ?: "Playback failed (${error.errorCodeName})", loading = false) }
    }

    private fun friendlyError(e: Throwable): String {
        val name = e::class.java.simpleName
        val msg = e.message.orEmpty()
        return when {
            name.contains("AgeRestricted") -> "This video is age-restricted. The Android app can't play age-restricted videos yet, even when you're signed in."
            name.contains("Private") -> "This video is private."
            name.contains("Geographic") -> "This video isn't available in your country."
            name.contains("ReCaptcha") || msg.contains("bot", true) -> "YouTube asked to confirm you're not a bot. Try again in a little while, or switch networks."
            name.contains("ContentNotAvailable") -> msg.ifBlank { "This video is unavailable." }
            e is java.io.IOException -> "Couldn't reach YouTube. Check your connection."
            else -> msg.ifBlank { "Something went wrong loading this video." }
        }
    }

    // ------------------------------------------------------------- transport

    fun togglePlay() {
        if (player.playbackState == Player.STATE_ENDED) { cancelAutoplay(); player.seekTo(0); player.play(); return }
        if (player.isPlaying) player.pause() else {
            if (player.playbackState == Player.STATE_IDLE && _state.value.details != null) player.prepare()
            player.play()
        }
    }

    fun seekTo(ms: Long) {
        cancelAutoplay()
        player.seekTo(ms.coerceAtLeast(0))
        updateProgress()
        _state.update { it.copy(skipPrompt = null) }
    }

    fun seekBy(deltaMs: Long) {
        val dur = player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
        seekTo((player.currentPosition + deltaMs).coerceIn(0, dur))
    }

    fun next() {
        val s = _state.value
        if (s.queueIndex < s.queue.lastIndex) { playQueueIndex(s.queueIndex + 1); return }
        val nextVideo = s.upNext ?: return
        _state.update { it.copy(queue = it.queue + nextVideo, queueIndex = it.queue.size) }
        load(nextVideo, null)
    }

    fun previous() {
        if (player.currentPosition > 3_000 || _state.value.queueIndex == 0) { seekTo(0); return }
        playQueueIndex(_state.value.queueIndex - 1)
    }

    private fun onEnded() {
        savePosition(finished = true)
        finishReport()
        val s = _state.value
        if (s.sleepAtEnd) { _state.update { it.copy(sleepAtEnd = false) }; return }
        if (s.loop) return
        // A queue or playlist goes straight on; Up next counts down first, like YouTube, and can be cancelled.
        if (s.queueIndex < s.queue.lastIndex) { next(); return }
        if (!settings.current.autoplayNext || s.upNext == null) return
        autoplayJob?.cancel()
        autoplayJob = scope.launch {
            for (left in AUTOPLAY_SECONDS downTo 1) {
                _state.update { it.copy(autoplayIn = left) }
                kotlinx.coroutines.delay(1000)
            }
            _state.update { it.copy(autoplayIn = 0) }
            next()
        }
    }

    private var autoplayJob: kotlinx.coroutines.Job? = null

    /** Stops the Up next countdown (Cancel, a seek, or another video). */
    fun cancelAutoplay() {
        autoplayJob?.cancel()
        autoplayJob = null
        if (_state.value.autoplayIn != 0) _state.update { it.copy(autoplayIn = 0) }
    }

    /** Plays Up next now instead of waiting for the countdown. */
    fun playUpNext() {
        cancelAutoplay()
        next()
    }

    fun setSpeed(speed: Float) {
        player.setPlaybackSpeed(speed)
        val ch = _state.value.details?.channelUrl
        if (settings.current.rememberSpeedPerChannel && !ch.isNullOrBlank()) scope.launch { settings.setChannelSpeed(ch, speed) }
    }

    fun setLoop(loop: Boolean) {
        player.repeatMode = if (loop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        _state.update { it.copy(loop = loop) }
    }

    fun setAudioOnly(audioOnly: Boolean) {
        val d = _state.value.details ?: run { _state.update { it.copy(audioOnly = audioOnly) }; return }
        if (d.isLive) return
        val pos = player.currentPosition
        val playing = player.playWhenReady
        _state.update { it.copy(audioOnly = audioOnly) }
        pendingQualityApply = true
        prepare(d, pos)
        player.playWhenReady = playing
    }

    fun setSleepTimer(minutes: Int) {
        _state.update { it.copy(sleepAt = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0, sleepAtEnd = minutes == -1) }
        if (minutes != 0) startTicker()
    }

    fun stop() {
        cancelAutoplay()
        savePosition()
        finishReport()
        loadJob?.cancel()
        player.stop()
        player.clearMediaItems()
        _state.value = PlayerState()
        _progress.value = Progress()
    }

    // -------------------------------------------------------------- tracks

    private fun defaultQuality(): Int {
        val s = settings.current
        if (s.rememberQuality && s.lastQuality > 0) return s.lastQuality
        return if (isMetered()) s.qualityMobile else s.qualityWifi
    }

    private fun isMetered(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** Applies codec, audio-language and caption preferences from Settings to the selector. */
    fun applyTrackPreferences() {
        val s = settings.current
        val mimes = when (s.preferredCodec) {
            "av1" -> arrayOf(MimeTypes.VIDEO_AV1, MimeTypes.VIDEO_VP9, MimeTypes.VIDEO_H264)
            "vp9" -> arrayOf(MimeTypes.VIDEO_VP9, MimeTypes.VIDEO_H264)
            "h264" -> arrayOf(MimeTypes.VIDEO_H264)
            else -> emptyArray()
        }
        val captionLang = s.captionLanguage.ifBlank { java.util.Locale.getDefault().language }
        trackSelector.setParameters(
            trackSelector.buildUponParameters()
                .setPreferredVideoMimeTypes(*mimes)
                .setPreferredAudioRoleFlags(if (s.forceOriginalAudio) C.ROLE_FLAG_MAIN else 0)
                .setPreferredTextLanguage(captionLang)
                .setPreferredTextRoleFlags(C.ROLE_FLAG_SUBTITLE)
                .setSelectUndeterminedTextLanguage(false)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, !s.captionsByDefault && _state.value.selectedCaption == null)
                .setAllowVideoMixedMimeTypeAdaptiveness(false)
                .setExceedRendererCapabilitiesIfNecessary(false)
        )
    }

    private fun readTracks(tracks: Tracks) {
        val qualities = mutableMapOf<Int, QualityOption>()
        val audio = mutableListOf<TrackOption>()
        val text = mutableListOf<TrackOption>()
        var selectedAudio: String? = null
        var selectedText: String? = null
        for (g in tracks.groups) {
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                val f = g.getTrackFormat(i)
                when (g.type) {
                    C.TRACK_TYPE_VIDEO -> {
                        val q = min(f.width, f.height)
                        if (q > 0) {
                            val fps = f.frameRate.takeIf { it > 0 }?.toInt() ?: 30
                            val prev = qualities[q]
                            if (prev == null || prev.fps < fps) qualities[q] = QualityOption(q, fps, DashManifest.qualityLabel(q, fps))
                        }
                    }
                    C.TRACK_TYPE_AUDIO -> if (i == 0) {
                        val id = g.mediaTrackGroup.id
                        audio += TrackOption(id, audioLabel(f), f.language)
                        if (g.isSelected) selectedAudio = id
                    }
                    C.TRACK_TYPE_TEXT -> {
                        val id = g.mediaTrackGroup.id
                        text += TrackOption(id, f.label ?: f.language ?: "Captions", f.language)
                        if (g.isTrackSelected(i)) selectedText = id
                    }
                }
            }
        }
        _state.update {
            it.copy(
                qualities = qualities.values.sortedByDescending { q -> q.height },
                audioTracks = audio.distinctBy { a -> a.label },
                selectedAudio = selectedAudio,
                captions = text,
                selectedCaption = selectedText,
            )
        }
        if (pendingQualityApply && qualities.isNotEmpty()) {
            pendingQualityApply = false
            applyQuality(_state.value.selectedQuality, remember = false)
        }
    }

    private fun audioLabel(f: Format): String {
        val name = f.label ?: f.language?.let { java.util.Locale.forLanguageTag(it).displayName } ?: "Default"
        return when {
            f.roleFlags and C.ROLE_FLAG_MAIN != 0 -> "$name (original)"
            f.roleFlags and C.ROLE_FLAG_DESCRIBES_VIDEO != 0 -> "$name (descriptive)"
            else -> name
        }
    }

    /** [height] 0 means automatic: adaptive within the available qualities. */
    fun applyQuality(height: Int, remember: Boolean = true) {
        _state.update { it.copy(selectedQuality = height) }
        val params = trackSelector.buildUponParameters().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        if (height > 0) {
            val groups = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
            // Highest quality not above the request, in the group the selector prefers.
            val candidates = groups.sortedByDescending { it.isSelected }.flatMap { g ->
                (0 until g.length).filter { g.isTrackSupported(it) }.map { i -> Triple(g, i, g.getTrackFormat(i)) }
            }
            val pick = candidates.filter { min(it.third.width, it.third.height) <= height }
                .maxByOrNull { min(it.third.width, it.third.height) * 10 + (if (it.first.isSelected) 1 else 0) }
                ?: candidates.minByOrNull { min(it.third.width, it.third.height) }
            if (pick != null) params.addOverride(TrackSelectionOverride(pick.first.mediaTrackGroup, pick.second))
        }
        trackSelector.setParameters(params)
        if (remember && settings.current.rememberQuality) scope.launch { settings.set(K.lastQuality, height) }
    }

    fun selectAudio(id: String) {
        val g = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.mediaTrackGroup.id == id } ?: return
        trackSelector.setParameters(
            trackSelector.buildUponParameters().clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .addOverride(TrackSelectionOverride(g.mediaTrackGroup, 0))
        )
    }

    /** [id] null turns captions off. */
    fun selectCaption(id: String?) {
        val p = trackSelector.buildUponParameters().clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (id == null) {
            p.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            _state.update { it.copy(selectedCaption = null) }
        } else {
            val g = player.currentTracks.groups.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.mediaTrackGroup.id == id }
            p.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            if (g != null) p.addOverride(TrackSelectionOverride(g.mediaTrackGroup, 0))
        }
        trackSelector.setParameters(p)
    }

    // ------------------------------------------------------- SponsorBlock

    fun skipPrompted() {
        val seg = _state.value.skipPrompt ?: return
        skippedThisView += seg.uuid
        if (seg.isHighlight) seekTo(seg.startMs) else {
            val from = player.currentPosition
            seekTo(seg.endMs)
            _events.tryEmit(PlayerEvent.Skipped(seg, from))
        }
        _state.update { it.copy(skipPrompt = null) }
    }

    fun dismissSkipPrompt() {
        _state.value.skipPrompt?.let { skippedThisView += it.uuid }
        _state.update { it.copy(skipPrompt = null) }
    }

    fun undoSkip(event: PlayerEvent.Skipped) {
        player.seekTo(event.fromMs)
    }

    private fun checkSegments(pos: Long) {
        val s = settings.current
        if (!s.sbEnabled) return
        val st = _state.value
        var prompt: Segment? = null
        for (seg in st.segments) {
            val action = s.sbAction(seg.category)
            if (seg.isHighlight) {
                if (action != SegmentAction.Off && pos < 15_000 && seg.uuid !in skippedThisView && seg.startMs > pos + 5_000) prompt = seg
                continue
            }
            if (pos < seg.startMs || pos >= seg.endMs - 300) continue
            if (seg.uuid in skippedThisView) continue
            when (action) {
                SegmentAction.Skip -> {
                    skippedThisView += seg.uuid
                    val dur = player.duration
                    val target = if (dur != C.TIME_UNSET && seg.endMs >= dur - 500) dur else seg.endMs
                    player.seekTo(target)
                    if (s.sbShowToast) _events.tryEmit(PlayerEvent.Skipped(seg, pos))
                    scope.launch { sponsorBlock.reportSkip(s.sbServer, seg.uuid) }
                    return
                }
                SegmentAction.Ask -> prompt = seg
                else -> Unit
            }
        }
        if (prompt != st.skipPrompt) _state.update { it.copy(skipPrompt = prompt) }
    }

    // ---------------------------------------------------------------- ticker

    private fun startTicker() {
        if (tickJob?.isActive == true) return
        tickJob = scope.launch {
            while (isActive) {
                updateProgress()
                val st = _state.value
                if (player.isPlaying) {
                    checkSegments(player.currentPosition)
                    reporter?.progress(seconds(player.currentPosition), playing = true)
                    if (System.currentTimeMillis() - lastSavedAt > 5_000) savePosition()
                }
                if (st.sleepAt in 1..System.currentTimeMillis()) {
                    player.pause()
                    _state.update { it.copy(sleepAt = 0) }
                    _events.tryEmit(PlayerEvent.Message("Sleep timer: playback paused"))
                }
                if (!player.isPlaying && st.sleepAt == 0L) break
                delay(200)
            }
        }
    }

    fun updateProgress() {
        val dur = player.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: ((_state.value.details?.durationSec ?: 0) * 1000)
        _progress.value = Progress(player.currentPosition.coerceAtLeast(0), dur, player.bufferedPosition)
    }

    private fun seconds(ms: Long) = ms.coerceAtLeast(0) / 1000.0

    /** The last report to the account's history for the video being left. */
    private fun finishReport() {
        if (_state.value.current != null) reporter?.finish(seconds(player.currentPosition))
    }

    private fun savePosition(finished: Boolean = false) {
        val d = _state.value.details ?: return
        if (d.isLive) return
        val pos = if (finished) 0L else player.currentPosition
        if (pos <= 0 && !finished) return
        lastSavedAt = System.currentTimeMillis()
        scope.launch { library.savePosition(d.id, pos) }
    }
}
