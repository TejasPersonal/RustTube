package com.streamtube.app

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Rational
import android.view.OrientationEventListener
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.streamtube.app.player.PlaybackService
import com.streamtube.app.ui.ActivityHooks
import com.streamtube.app.ui.RotationExit
import com.streamtube.app.ui.StreamTubeRoot
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity(), ActivityHooks {
    private val container get() = (application as StreamTubeApp).container
    private val links = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 4)
    private val openPlayer = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
    private val openDownloads = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
    private var pip by mutableStateOf(false)
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var orientationListener: OrientationEventListener? = null
    /** Watches for the device turned upright while a landscape video is fullscreen (#488). */
    private var exitListener: OrientationEventListener? = null
    private val exitFullscreenFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private var exitPending = false
    // still upright a moment later: leave fullscreen, unless auto-rotate was switched off meanwhile
    private val exitIfUpright = Runnable {
        exitPending = false
        if (fullscreen && autoRotateOn()) {
            exitListener?.disable()
            exitFullscreenFlow.tryEmit(Unit)
        }
    }
    override val exitFullscreen get() = exitFullscreenFlow
    private var fullscreen = false
    private var pipSourceRect: android.graphics.Rect? = null

    override val isInPictureInPicture: Boolean get() = pip

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            StreamTubeRoot(container, this, links, openPlayer, openDownloads)
        }
        container.player.player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                updatePipParams()
                updateKeepScreenOn()
            }
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) = updatePipParams()
        })
        lifecycleScope.launch {
            container.player.state.collect {
                updatePipParams()
                updateKeepScreenOn()
            }
        }
        val filter = IntentFilter(ACTION_PIP)
        ContextCompat.registerReceiver(this, pipReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        val link = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)?.let { t -> Regex("https?://\\S+").find(t)?.value ?: t }
            Intent.ACTION_VIEW -> intent.dataString?.let { d ->
                if (d.startsWith("streamtube://")) android.net.Uri.parse(d).getQueryParameter("url") else d
            }
            else -> null
        }
        if (!link.isNullOrBlank()) lifecycleScope.launch { links.emit(link) }
        if (intent.getBooleanExtra(EXTRA_OPEN_PLAYER, false)) lifecycleScope.launch { openPlayer.emit(Unit) }
        if (intent.getBooleanExtra(EXTRA_OPEN_DOWNLOADS, false)) lifecycleScope.launch { openDownloads.emit(Unit) }
    }

    // ------------------------------------------------------------ media session

    override fun ensureMediaSession() {
        if (controllerFuture != null) return
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
    }

    // --------------------------------------------------------------- fullscreen

    override fun setFullscreen(on: Boolean, portraitVideo: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        orientationListener?.disable()
        exitListener?.disable()
        exitListener = null
        window.decorView.removeCallbacks(exitIfUpright)
        exitPending = false
        if (on) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            if (!portraitVideo) {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                if (autoRotateOn()) {
                    val exit = RotationExit(naturalLandscape(), startArmed = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
                    exitListener = object : OrientationEventListener(this) {
                        override fun onOrientationChanged(o: Int) {
                            if (o == ORIENTATION_UNKNOWN) return
                            if (exit.onAngle(o)) {
                                if (!exitPending) {
                                    exitPending = true
                                    window.decorView.postDelayed(exitIfUpright, 400)
                                }
                            } else {
                                window.decorView.removeCallbacks(exitIfUpright)
                                exitPending = false
                            }
                        }
                    }.takeIf { it.canDetectOrientation() }?.also { it.enable() }
                }
            }
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            // A tablet's natural orientation is landscape; forcing portrait on exit
            // would leave it stuck there until the app restarts (#454). Foldables
            // switch between phone and tablet widths, so decide from this configuration.
            val tablet = resources.configuration.smallestScreenWidthDp >= 600
            if (tablet) {
                // Skip the portrait step unconditionally: the configuration may still
                // report landscape here, and waiting for an upright tablet never ends.
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            } else if (fullscreen && resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
                // Back to portrait now; follow the sensor again once the phone is held upright,
                // so it doesn't flip straight back into fullscreen.
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
                orientationListener = object : OrientationEventListener(this) {
                    override fun onOrientationChanged(o: Int) {
                        if (o != ORIENTATION_UNKNOWN && (o <= 25 || o >= 335)) {
                            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            disable()
                        }
                    }
                }.also { if (it.canDetectOrientation()) it.enable() else requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
            } else {
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
        fullscreen = on
    }

    // ------------------------------------------------------ picture-in-picture

    private fun pipAllowed(): Boolean {
        val s = container.settings.current
        val st = container.player.state.value
        return s.autoPip && st.current != null && !st.audioOnly && container.player.player.isPlaying &&
            packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)
    }

    override fun setPipSourceRect(rect: android.graphics.Rect?) {
        if (pipSourceRect != rect) {
            pipSourceRect = rect
            updatePipParams()
        }
    }

    private fun pipParams(): PictureInPictureParams {
        val ratio = container.player.state.value.aspectRatio.coerceIn(0.42f, 2.39f)
        val playing = container.player.player.isPlaying
        val b = PictureInPictureParams.Builder()
            .setAspectRatio(Rational((ratio * 1000).toInt(), 1000))
            .setActions(
                listOf(
                    remoteAction(android.R.drawable.ic_media_rew, "Back 10 seconds", 1),
                    if (playing) remoteAction(android.R.drawable.ic_media_pause, "Pause", 2) else remoteAction(android.R.drawable.ic_media_play, "Play", 2),
                    remoteAction(android.R.drawable.ic_media_ff, "Forward 10 seconds", 3),
                )
            )
        pipSourceRect?.takeIf { !it.isEmpty }?.let { b.setSourceRectHint(it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.setAutoEnterEnabled(pipAllowed())
            b.setSeamlessResizeEnabled(true)
        }
        return b.build()
    }

    private fun remoteAction(icon: Int, title: String, code: Int): RemoteAction {
        val pi = PendingIntent.getBroadcast(
            this, code, Intent(ACTION_PIP).setPackage(packageName).putExtra(EXTRA_PIP_CONTROL, code),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return RemoteAction(Icon.createWithResource(this, icon), title, title, pi)
    }

    private fun updateKeepScreenOn() {
        val st = container.player.state.value
        val keepOn = container.player.player.isPlaying && (!st.audioOnly || pip)
        if (keepOn) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun updatePipParams() {
        runCatching { setPictureInPictureParams(pipParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && pipAllowed()) {
            runCatching { enterPictureInPictureMode(pipParams()) }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pip = isInPictureInPictureMode
        container.player.inPictureInPicture = isInPictureInPictureMode
        updateKeepScreenOn()
    }

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val m = container.player
            when (intent?.getIntExtra(EXTRA_PIP_CONTROL, 0)) {
                1 -> m.seekBy(-10_000)
                2 -> m.togglePlay()
                3 -> m.seekBy(10_000)
            }
            updatePipParams()
        }
    }

    // the rotation exit only listens while the app is on screen
    override fun onPause() {
        super.onPause()
        exitListener?.disable()
        window.decorView.removeCallbacks(exitIfUpright)
        exitPending = false
    }

    override fun onResume() {
        super.onResume()
        if (fullscreen) exitListener?.enable()
    }

    private fun autoRotateOn(): Boolean =
        runCatching { Settings.System.getInt(contentResolver, Settings.System.ACCELEROMETER_ROTATION) == 1 }.getOrDefault(false)

    /** Whether the device's 0° sensor angle is landscape (most tablets), from the display rotation. */
    private fun naturalLandscape(): Boolean {
        @Suppress("DEPRECATION")
        val rotation = windowManager.defaultDisplay.rotation
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val turned = rotation == android.view.Surface.ROTATION_90 || rotation == android.view.Surface.ROTATION_270
        return landscape != turned
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(pipReceiver) }
        orientationListener?.disable()
        exitListener?.disable()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_OPEN_PLAYER = "open_player"
        const val EXTRA_OPEN_DOWNLOADS = "open_downloads"
        private const val ACTION_PIP = "com.streamtube.app.PIP_CONTROL"
        private const val EXTRA_PIP_CONTROL = "control"
    }
}
