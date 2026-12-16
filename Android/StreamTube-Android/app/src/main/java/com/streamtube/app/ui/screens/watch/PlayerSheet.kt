package com.streamtube.app.ui.screens.watch

import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.flow.first
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.shadow
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.C
import com.streamtube.app.player.PlayerManager
import com.streamtube.app.ui.LocalContainer
import com.streamtube.app.ui.LocalSettings
import com.streamtube.app.ui.components.rememberBranding
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Where the player sheet is: 1 = full watch page, 0 = mini player above the bottom bar. */
@Stable
class PlayerSheetState {
    val progress = SheetProgress(1f)
    var fullscreen by mutableStateOf(false)
    var panel by mutableStateOf<WatchPanel?>(null)
    /** How far the expanded player is being pulled up towards fullscreen, 0..1. */
    var pullUp by mutableFloatStateOf(0f)
    /** How far the mini player is being swiped down to close, 0..1. */
    var dismiss by mutableFloatStateOf(0f)
    /** Fullscreen: how far the video is being swiped, as a share of its height (down > 0). */
    var fsPull by mutableFloatStateOf(0f)

    // The floating mini player (YouTube's style): where it is, in px, and how big.
    var floatX by mutableFloatStateOf(Float.NaN)
    var floatY by mutableFloatStateOf(Float.NaN)
    /** The floating player's width as a share of the screen's. */
    var floatScale by mutableFloatStateOf(0.5f)
    /** -1 / 1 while the floating player is tucked into the left / right edge, else 0. */
    var tucked by mutableIntStateOf(0)

    suspend fun expand(velocity: Float = 0f) = progress.animateTo(1f, velocity)
    suspend fun collapse(velocity: Float = 0f) {
        fullscreen = false
        progress.animateTo(0f, velocity)
    }
}

/**
 * The sheet's position. Drags change it synchronously on the gesture's frame (no coroutine per
 * event, which used to race the settle animation and leave the player stuck mid-screen), and a
 * drag always cancels a running animation first.
 */
@Stable
class SheetProgress(initial: Float) {
    var value by mutableFloatStateOf(initial)
        private set
    var targetValue by mutableFloatStateOf(initial)
        private set
    private val mutex = androidx.compose.foundation.MutatorMutex()

    /** Stops any animation so the finger owns the sheet. */
    suspend fun stop() = mutex.mutate(androidx.compose.foundation.MutatePriority.UserInput) { targetValue = value }

    /** Moves by [delta] (in progress units) if no animation is running; returns what didn't fit. */
    fun dragBy(delta: Float): Float {
        var left = delta
        mutex.tryMutate {
            val next = (value + delta).coerceIn(0f, 1f)
            left = delta - (next - value)
            value = next
            targetValue = next
        }
        return left
    }

    suspend fun snapTo(v: Float) = mutex.mutate { value = v; targetValue = v }

    suspend fun animateTo(target: Float, velocity: Float = 0f) = mutex.mutate {
        targetValue = target
        androidx.compose.animation.core.animate(value, target, velocity, spring(dampingRatio = 0.88f, stiffness = 900f)) { v, _ -> value = v }
    }
}

@Composable
fun PlayerSheet(
    manager: PlayerManager,
    sheet: PlayerSheetState,
    bottomBarHeight: Dp,
    onDownload: () -> Unit,
    onSave: () -> Unit,
    onClosed: () -> Unit,
    onPipRectChanged: (android.graphics.Rect?) -> Unit = {},
) {
    val c = LocalContainer.current
    val settings = LocalSettings.current
    val vm: WatchViewModel = viewModel { WatchViewModel(c) }
    val state by manager.state.collectAsState()
    val current = state.current ?: return
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var showSettings by remember { mutableStateOf(false) }
    var zoom by remember { mutableStateOf(false) }
    var stats by remember { mutableStateOf(false) }
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val onLink = rememberLinkHandler(manager) { sheet.panel = null }

    BackHandler(enabled = sheet.progress.targetValue > 0.5f) {
        when {
            sheet.panel != null -> sheet.panel = null
            sheet.fullscreen -> sheet.fullscreen = false
            else -> scope.launch { sheet.collapse() }
        }
    }

    // The layout switches to (or from) fullscreen once the screen has turned, not before: switching
    // first stretched the video over the upright screen and then rotated it, a jump at each end.
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val landscape by rememberUpdatedState(config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)
    val tablet = config.smallestScreenWidthDp >= 600
    val portraitVideo by rememberUpdatedState(state.aspectRatio < 0.95f)
    var fs by remember { mutableStateOf(sheet.fullscreen) }
    LaunchedEffect(sheet.fullscreen) {
        val on = sheet.fullscreen
        if (fs == on) return@LaunchedEffect
        kotlinx.coroutines.withTimeoutOrNull(900) {
            androidx.compose.runtime.snapshotFlow { if (on) portraitVideo || landscape else tablet || !landscape }.first { it }
        }
        fs = on
    }
    LaunchedEffect(fs) {
        if (sheet.fsPull != 0f) androidx.compose.animation.core.animate(sheet.fsPull, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { v, _ -> sheet.fsPull = v }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val p = sheet.progress.value
        val fullW = maxWidth
        val fullH = maxHeight
        val wide = !fs && fullW > 700.dp
        val videoWExpanded = if (fs) fullW else if (wide) fullW * 0.62f else fullW
        val aspect = state.aspectRatio.coerceIn(0.5f, 2.5f)
        val videoHExpanded = when {
            fs -> fullH
            wide -> (videoWExpanded / 16f * 9f).coerceAtMost(fullH * 0.62f)
            else -> (videoWExpanded / aspect).coerceIn(videoWExpanded * 9f / 16f, fullH * 0.6f)
        }
        // "youtube": the floating window of YouTube's app; else the classic bar docked above the tabs.
        val floating = settings.miniPlayerStyle == "youtube"
        val miniH = 64.dp
        val miniW = miniH * 16f / 9f
        // Floating window: a 16:9 video the user can move, pinch to resize and tuck into an edge.
        val floatMargin = 10.dp
        val floatW = (fullW * sheet.floatScale).coerceIn(150.dp, (fullW - floatMargin * 2).coerceAtLeast(150.dp))
        val floatH = floatW * 9f / 16f
        val floatMinY = statusTop + floatMargin
        val floatMaxY = (fullH - bottomBarHeight - floatH - floatMargin).coerceAtLeast(floatMinY)
        val floatXDp = if (sheet.floatX.isNaN()) fullW - floatW - floatMargin else with(density) { sheet.floatX.toDp() }
        val floatYDp = if (sheet.floatY.isNaN()) floatMaxY else with(density) { sheet.floatY.toDp() }.coerceIn(floatMinY, if (sheet.dismiss > 0f) fullH else floatMaxY)
        val collapsedTop = if (floating) floatYDp else fullH - bottomBarHeight - miniH
        val topPad = if (fs) 0.dp else statusTop * p
        val sheetTop = if (floating) 0.dp else lerp(collapsedTop, 0.dp, p)
        val sheetH = if (floating) fullH else lerp(miniH, fullH, p)
        val videoX = if (floating && !fs) lerp(floatXDp, 0.dp, p) else 0.dp
        val videoY = if (floating) lerp(floatYDp, topPad, p) else topPad
        val videoW = lerp(if (floating) floatW else miniW, videoWExpanded, p)
        val videoH = lerp(if (floating) floatH else miniH, videoHExpanded, p)
        val rangePx = with(density) { (collapsedTop - (if (floating) statusTop else 0.dp)).toPx() }.coerceAtLeast(1f)
        val miniAlpha = if (floating) 0f else (1f - p * 4f).coerceIn(0f, 1f)
        val detailAlpha = ((p - 0.4f) / 0.6f).coerceIn(0f, 1f)
        val floatingRest = floating && p <= 0.001f && !fs
        LaunchedEffect(floating) { if (!floating) sheet.tucked = 0 }
        // Opening the player (a new video, the expand button) brings a tucked window back for next time.
        LaunchedEffect(p > 0.5f) { if (p > 0.5f && sheet.tucked != 0) { sheet.tucked = 0; sheet.floatX = Float.NaN } }

        var isDragging by remember { mutableStateOf(false) }
        val pullRangePx = with(density) { 160.dp.toPx() }
        val dismissRangePx = with(density) { 64.dp.toPx() }
        val drag = rememberDraggableState { delta ->
            // Dragging up past the top keeps pulling: that pull turns into fullscreen, like YouTube.
            val left = when {
                sheet.pullUp > 0f && delta > 0f -> { sheet.pullUp = (sheet.pullUp - delta / pullRangePx).coerceAtLeast(0f); 0f }
                sheet.dismiss > 0f && delta < 0f -> { sheet.dismiss = (sheet.dismiss + delta / dismissRangePx).coerceAtLeast(0f); 0f }
                else -> sheet.progress.dragBy(-delta / rangePx)
            }
            if (left > 0f && sheet.progress.value >= 1f) sheet.pullUp = (sheet.pullUp + left * rangePx / pullRangePx).coerceAtMost(1f)
            // Swiping the mini player further down closes it.
            if (left < 0f && sheet.progress.value <= 0f && !floating) sheet.dismiss = (sheet.dismiss - left * rangePx / dismissRangePx).coerceAtMost(1f)
        }
        val dragModifier = if (fs) Modifier else Modifier.draggable(
            drag, Orientation.Vertical,
            onDragStarted = {
                isDragging = true
                scope.launch { sheet.progress.stop() }
            },
            onDragStopped = { velocity ->
                isDragging = false
                scope.launch {
                    val pulled = sheet.pullUp
                    if (pulled > 0f) {
                        if (pulled > 0.15f || velocity < -1000f) { sheet.panel = null; sheet.fullscreen = true }
                        androidx.compose.animation.core.animate(pulled, 0f, animationSpec = spring(stiffness = Spring.StiffnessMedium)) { v, _ -> sheet.pullUp = v }
                        return@launch
                    }
                    val dismissed = sheet.dismiss
                    if (dismissed > 0f) {
                        if (dismissed > 0.5f || velocity > 1500f) {
                            androidx.compose.animation.core.animate(dismissed, 1f) { x, _ -> sheet.dismiss = x }
                            manager.stop(); onClosed()
                            sheet.dismiss = 0f
                        } else androidx.compose.animation.core.animate(dismissed, 0f, animationSpec = spring(stiffness = Spring.StiffnessMedium)) { x, _ -> sheet.dismiss = x }
                        return@launch
                    }
                    val v = -velocity / rangePx
                    val target = when {
                        velocity > 1200f -> 0f
                        velocity < -1200f -> 1f
                        sheet.progress.value > 0.5f -> 1f
                        else -> 0f
                    }
                    if (target == 1f) sheet.expand(v) else sheet.collapse(v)
                }
            },
        )

        // Floating mini player: drag to move, pinch to resize, let go to snap to the nearer side;
        // pushed more than halfway off the screen it tucks into that edge and pauses.
        var floatControls by remember { mutableStateOf(false) }
        LaunchedEffect(floatControls, state.isPlaying) { if (floatControls && state.isPlaying) { delay(3000); floatControls = false } }
        val fullWPx = with(density) { fullW.toPx() }
        val marginPx = with(density) { floatMargin.toPx() }
        val minYPx = with(density) { floatMinY.toPx() }
        val maxYPx = with(density) { floatMaxY.toPx() }
        val floatWPx = with(density) { floatW.toPx() }
        fun settleFloat() {
            val x = if (sheet.floatX.isNaN()) fullWPx - floatWPx - marginPx else sheet.floatX
            val y = if (sheet.floatY.isNaN()) maxYPx else sheet.floatY.coerceIn(minYPx, maxYPx)
            val centre = x + floatWPx / 2f
            val tuck = when { centre < 0f -> -1; centre > fullWPx -> 1; else -> 0 }
            val targetX = when (tuck) {
                -1 -> -floatWPx
                1 -> fullWPx
                else -> if (centre < fullWPx / 2f) marginPx else fullWPx - floatWPx - marginPx
            }
            if (tuck != 0 && sheet.tucked == 0) manager.player.pause()
            sheet.tucked = tuck
            scope.launch {
                androidx.compose.animation.core.animate(x, targetX, animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { v, _ -> sheet.floatX = v }
            }
            sheet.floatY = y
        }
        val floatHPx = floatWPx * 9f / 16f
        /** Slides the floating player out through the bottom edge, then stops playback. */
        fun dismissFloat(velocityY: Float) {
            val from = if (sheet.floatY.isNaN()) maxYPx else sheet.floatY
            val to = with(density) { fullH.toPx() } + 24f
            scope.launch {
                androidx.compose.animation.core.animate(from, to, initialVelocity = velocityY.coerceAtLeast(0f), animationSpec = spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow)) { y, _ ->
                    sheet.floatY = y
                    sheet.dismiss = ((y - maxYPx) / floatHPx).coerceIn(0f, 1f)
                }
                manager.stop(); onClosed()
                sheet.floatY = Float.NaN
                sheet.dismiss = 0f
            }
        }
        fun untuck() {
            val side = sheet.tucked
            if (side == 0) return
            sheet.tucked = 0
            val from = if (sheet.floatX.isNaN()) fullWPx else sheet.floatX
            val to = if (side < 0) marginPx else fullWPx - floatWPx - marginPx
            scope.launch { androidx.compose.animation.core.animate(from, to, animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) { v, _ -> sheet.floatX = v } }
            manager.player.play()
        }
        val floatGestures = Modifier
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { if (floatControls) { floatControls = false; scope.launch { sheet.expand() } } else floatControls = true },
                    onDoubleTap = { floatControls = false; scope.launch { sheet.expand() } },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var moved = false
                    var pinched = false
                    var travel = Offset.Zero
                    val velocity = androidx.compose.ui.input.pointer.util.VelocityTracker()
                    velocity.addPosition(down.uptimeMillis, down.position)
                    do {
                        val event = awaitPointerEvent()
                        val pan = event.calculatePan()
                        val zoom = event.calculateZoom()
                        if (zoom != 1f) pinched = true
                        event.changes.firstOrNull()?.let { velocity.addPosition(it.uptimeMillis, it.position) }
                        if (!moved) {
                            travel += pan
                            if (travel.getDistance() > viewConfiguration.touchSlop || zoom != 1f) moved = true
                        }
                        if (moved) {
                            val oldW = with(density) { (fullW * sheet.floatScale).coerceIn(150.dp, fullW - floatMargin * 2).toPx() }
                            if (zoom != 1f) sheet.floatScale = (sheet.floatScale * zoom).coerceIn(0.38f, 0.9f)
                            val newW = with(density) { (fullW * sheet.floatScale).coerceIn(150.dp, fullW - floatMargin * 2).toPx() }
                            val x0 = if (sheet.floatX.isNaN()) fullWPx - oldW - marginPx else sheet.floatX
                            val y0 = if (sheet.floatY.isNaN()) maxYPx else sheet.floatY
                            sheet.floatX = x0 + pan.x - (newW - oldW) / 2f
                            // Below the bottom edge it follows the finger out (to close it), fading as it goes.
                            sheet.floatY = (y0 + pan.y - (newW - oldW) * 9f / 32f).coerceIn(minYPx - 40f, maxYPx + floatHPx)
                            sheet.dismiss = ((sheet.floatY - maxYPx) / floatHPx).coerceIn(0f, 1f)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                    if (moved) {
                        val v = velocity.calculateVelocity()
                        // As in YouTube's app: pulled out past the bottom, or flung down, it closes.
                        val flungDown = !pinched && v.y > 1800f && v.y > kotlin.math.abs(v.x) * 1.4f
                        if (sheet.dismiss > 0.5f || flungDown) dismissFloat(v.y) else {
                            if (sheet.dismiss > 0f) scope.launch {
                                androidx.compose.animation.core.animate(sheet.dismiss, 0f, animationSpec = spring(stiffness = Spring.StiffnessMedium)) { d, _ -> sheet.dismiss = d }
                            }
                            settleFloat()
                        }
                    }
                }
            }

        Box(
            Modifier.offset(y = sheetTop).fillMaxWidth().height(sheetH)
                .graphicsLayer { translationY = if (floating) 0f else sheet.dismiss * size.height; alpha = 1f - sheet.dismiss * 0.8f }
                .background(
                    when {
                        floating -> MaterialTheme.colorScheme.background.copy(alpha = p)
                        p >= 0.98f -> MaterialTheme.colorScheme.background
                        else -> MaterialTheme.colorScheme.surfaceContainer
                    }
                )
        ) {
            if (topPad > 0.dp) Box(Modifier.fillMaxWidth().height(topPad).graphicsLayer { alpha = if (floating) p else 1f }.background(Color.Black))

            // Details below the video (or beside it on wide screens).
            if (p > 0.01f && !fs) {
                if (wide) {
                    Box(Modifier.offset(x = videoWExpanded).width(fullW - videoWExpanded).fillMaxHeight().padding(top = topPad).graphicsLayer { alpha = detailAlpha }) {
                        WatchDetails(manager, state, vm, onPanel = { sheet.panel = it }, onDownload = onDownload, onSave = onSave)
                    }
                    Box(Modifier.offset(y = topPad + videoH).width(videoWExpanded).height(fullH - topPad - videoH).graphicsLayer { alpha = detailAlpha }) {
                        val panel = sheet.panel ?: when {
                            settings.hideComments -> null
                            state.details?.isLive == true -> WatchPanel.LiveChat
                            else -> WatchPanel.Comments
                        }
                        if (panel != null) PanelContent(panel, manager, state, vm, onLink, closable = sheet.panel != null) { sheet.panel = null }
                    }
                } else {
                    Box(Modifier.offset(y = videoY + videoH).fillMaxWidth().height(fullH - videoY - videoH).graphicsLayer { alpha = detailAlpha }) {
                        WatchDetails(manager, state, vm, onPanel = { sheet.panel = it }, onDownload = onDownload, onSave = onSave)
                        AnimatedVisibility(
                            sheet.panel != null, enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut(),
                        ) {
                            val panel = sheet.panel
                            if (panel != null) PanelContent(panel, manager, state, vm, onLink, closable = true) { sheet.panel = null }
                        }
                    }
                }
            }

            // Video.
            // In fullscreen a side panel (comments, chapters, chat) takes the right of the screen and the
            // picture moves into the space left of it, whole, like YouTube's.
            val panelW = (fullW * 0.42f).coerceIn(300.dp, 440.dp)
            val sideW by androidx.compose.animation.core.animateDpAsState(if (fs && sheet.panel != null) panelW else 0.dp, label = "sidePanel")
            var moreVideos by remember { mutableStateOf(false) }
            LaunchedEffect(sheet.fullscreen, current.id) { moreVideos = false }
            Box(
                (if (fs) Modifier.fillMaxSize() else Modifier.offset(x = videoX, y = videoY).size(videoW, videoH)
                    .then(if (floating && p < 1f) Modifier.shadow(10.dp * (1f - p), RoundedCornerShape(12.dp * (1f - p))).clip(RoundedCornerShape(12.dp * (1f - p))) else Modifier))
                    .graphicsLayer {
                        val down = sheet.fsPull.coerceIn(0f, 1f)
                        val up = sheet.fsPull.coerceIn(-1f, 0f)
                        val k = (1f + 0.06f * sheet.pullUp) * (1f - 0.12f * down)
                        scaleX = k; scaleY = k
                        translationY = size.height * (0.35f * down + 0.06f * up)
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
                    }
                    .background(Color.Black).then(if (floatingRest) floatGestures else dragModifier)
            ) {
                Box(Modifier.fillMaxSize().padding(end = sideW)) {
                    if (state.audioOnly || state.details == null && state.loading) {
                        coil3.compose.AsyncImage(
                            model = current.thumbnail, contentDescription = null,
                            contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                        )
                    }
                    if (!state.audioOnly) {
                        androidx.compose.runtime.key(manager.player) {
                            VideoSurface(
                                manager.player,
                                Modifier.fillMaxSize().onGloballyPositioned { coords ->
                                    val b = coords.boundsInWindow()
                                    onPipRectChanged(android.graphics.Rect(b.left.toInt(), b.top.toInt(), b.right.toInt(), b.bottom.toInt()))
                                },
                                zoom = zoom,
                                captionScale = settings.captionScale, captionBackground = settings.captionBackground,
                                showCaptions = p > 0.5f,
                            )
                        }
                    }
                    if (p < 0.05f && !floating) {
                        Box(Modifier.fillMaxSize().clickable { scope.launch { sheet.expand() } })
                    }
                    if (floating && p < 0.05f) FloatingOverlay(manager, state.isPlaying, floatControls, onExpand = { floatControls = false; scope.launch { sheet.expand() } }) {
                        manager.stop(); onClosed()
                    }
                    if (p > 0.6f) {
                        PlayerControls(
                            manager, state, fs,
                            onToggleFullscreen = { sheet.fullscreen = !sheet.fullscreen },
                            onCollapse = { scope.launch { sheet.collapse() } },
                            onOpenSettings = { showSettings = true },
                            onOpenChapters = { sheet.panel = WatchPanel.Chapters },
                            onTitleClick = { if (state.details != null) sheet.panel = if (sheet.panel == WatchPanel.Description) null else WatchPanel.Description },
                            onSwipeDrag = { v ->
                                val canExit = moreVideos || settings.swipeToDismissFullscreen
                                val canMore = !moreVideos && state.details?.related?.any { it is com.streamtube.app.data.model.VideoItem } == true
                                sheet.fsPull = when {
                                    v > 0f && canExit && !moreVideos -> v
                                    v < 0f && canMore -> v
                                    else -> 0f
                                }
                            },
                            onSwipeRelease = {
                                scope.launch { androidx.compose.animation.core.animate(sheet.fsPull, 0f, animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) { v, _ -> sheet.fsPull = v } }
                            },
                            onSwipeUp = { if (state.details?.related?.any { it is com.streamtube.app.data.model.VideoItem } == true) moreVideos = true },
                            onSwipeDown = { if (moreVideos) moreVideos = false else if (settings.swipeToDismissFullscreen) sheet.fullscreen = false },
                            fullscreenActions = {
                                FullscreenActions(
                                    vm, state,
                                    onComments = {
                                        val target = if (state.details?.isLive == true) WatchPanel.LiveChat else WatchPanel.Comments
                                        sheet.panel = if (sheet.panel == target) null else target
                                    },
                                    commentsOpen = sheet.panel == WatchPanel.Comments || sheet.panel == WatchPanel.LiveChat,
                                    onSave = onSave,
                                    onMore = { moreVideos = true },
                                )
                            },
                            modifier = Modifier.alpha(((p - 0.6f) / 0.4f).coerceIn(0f, 1f)),
                        )
                    }
                    val appActions = com.streamtube.app.ui.LocalActions.current
                    val cards by vm.endScreen.collectAsState()
                    val pos by manager.progress.collectAsState()
                    if (p > 0.6f && cards.isNotEmpty() && !moreVideos) EndScreenOverlay(
                        cards, pos.positionMs, state.aspectRatio,
                        onOpen = { card -> card.open(manager, appActions) { sheet.fullscreen = false } },
                    )
                    if (p > 0.6f) UpNextOverlay(state, manager, fs)
                    androidx.compose.animation.AnimatedVisibility(
                        fs && moreVideos, Modifier.align(Alignment.BottomCenter),
                        enter = androidx.compose.animation.slideInVertically { it } + fadeIn(),
                        exit = androidx.compose.animation.slideOutVertically { it } + fadeOut(),
                    ) {
                        val related = state.details?.related.orEmpty().filterIsInstance<com.streamtube.app.data.model.VideoItem>().filter { !it.isShort }
                        MoreVideosShelf(related, onPlay = { v -> moreVideos = false; manager.play(v) }, onClose = { moreVideos = false })
                    }
                }
                // Fullscreen: chapters, comments and the rest open beside the video, as on YouTube.
                androidx.compose.animation.AnimatedVisibility(
                    fs && sheet.panel != null, Modifier.align(Alignment.CenterEnd),
                    enter = androidx.compose.animation.slideInHorizontally { it } + fadeIn(),
                    exit = androidx.compose.animation.slideOutHorizontally { it } + fadeOut(),
                ) {
                    var lastPanel by remember { mutableStateOf(sheet.panel) }
                    sheet.panel?.let { lastPanel = it }
                    Box(
                        Modifier.fillMaxHeight().width(panelW)
                            .background(MaterialTheme.colorScheme.background)
                            .windowInsetsPadding(WindowInsets.navigationBars.only(androidx.compose.foundation.layout.WindowInsetsSides.End))
                    ) {
                        lastPanel?.let { PanelContent(it, manager, state, vm, onLink, closable = true) { sheet.panel = null } }
                    }
                }
                if (stats && p > 0.6f) StatsOverlay(manager, Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 48.dp))
            }

            // The pull tab left at the edge while the floating player is tucked away.
            if (floating && sheet.tucked != 0 && p <= 0.001f) {
                val tabW = 22.dp
                val right = sheet.tucked > 0
                Box(
                    Modifier.offset(x = if (right) fullW - tabW else 0.dp, y = floatYDp + floatH / 2 - 36.dp)
                        .size(tabW, 72.dp)
                        .shadow(6.dp, RoundedCornerShape(topStart = if (right) 12.dp else 0.dp, bottomStart = if (right) 12.dp else 0.dp, topEnd = if (right) 0.dp else 12.dp, bottomEnd = if (right) 0.dp else 12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .clickable { untuck() }
                        .pointerInput(Unit) { detectHorizontalDragGestures { _, dx -> if ((right && dx < -6f) || (!right && dx > 6f)) untuck() } },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (right) Icons.AutoMirrored.Filled.KeyboardArrowLeft else Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        "Show the mini player", tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }

            // Mini player row.
            if (!floating && (miniAlpha > 0f || isDragging)) {
                val branding = rememberBranding(current)
                val progress by manager.progress.collectAsState()
                Box(Modifier.fillMaxWidth().height(miniH).alpha(miniAlpha)) {
                    Row(
                        Modifier.fillMaxSize().padding(start = miniW).then(dragModifier).clickable(enabled = p < 0.1f) { scope.launch { sheet.expand() } },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(branding.title ?: current.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(current.channelName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        IconButton(onClick = { manager.togglePlay() }) {
                            Icon(if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (state.isPlaying) "Pause" else "Play")
                        }
                        IconButton(onClick = { manager.stop(); onClosed() }) { Icon(Icons.Filled.Close, "Close") }
                    }
                    val frac = if (progress.durationMs > 0) progress.positionMs.toFloat() / progress.durationMs else 0f
                    Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(frac.coerceIn(0f, 1f)).height(2.dp).background(MaterialTheme.colorScheme.primary))
                }
            }
        }
    }

    if (showSettings) {
        PlayerSettingsSheet(manager, state, zoom, { zoom = it }, stats, { stats = it }) { showSettings = false }
    }
}

@Composable
private fun PanelContent(
    panel: WatchPanel,
    manager: PlayerManager,
    state: com.streamtube.app.player.PlayerState,
    vm: WatchViewModel,
    onLink: (String) -> Unit,
    closable: Boolean,
    onClose: () -> Unit,
) {
    val votes by vm.votes.collectAsState()
    val close = if (closable) onClose else ({})
    val d = state.details
    when (panel) {
        WatchPanel.Description -> if (d != null) DescriptionPanel(d, votes?.likes ?: -1, onLink, close)
        WatchPanel.Comments -> CommentsPanel(vm, manager, onLink, close)
        WatchPanel.Chapters -> if (d != null) ChaptersPanel(manager, d, close)
        WatchPanel.Queue -> QueuePanel(manager, state, close)
        WatchPanel.LiveChat -> LiveChatPanel(vm, close)
    }
}

/** Live playback statistics, like the desktop app's Stats for nerds. */
@Composable
private fun StatsOverlay(manager: PlayerManager, modifier: Modifier) {
    val text by produceState("") {
        while (true) {
            val p = manager.player
            val v = p.videoFormat
            val a = p.audioFormat
            val dropped = p.videoDecoderCounters?.droppedBufferCount ?: 0
            val shown = p.videoDecoderCounters?.renderedOutputBufferCount ?: 0
            value = buildString {
                appendLine("Video: ${v?.let { "${it.width}x${it.height}@${it.frameRate.takeIf { f -> f > 0 }?.toInt() ?: "?"} ${it.codecs ?: it.sampleMimeType}" } ?: "none"}")
                appendLine("Audio: ${a?.let { "${it.codecs ?: it.sampleMimeType} ${it.sampleRate} Hz ${it.channelCount}ch" } ?: "none"}")
                appendLine("Bitrate: ${((v?.bitrate ?: 0) + (a?.bitrate ?: 0)).takeIf { it > 0 }?.let { "${it / 1000} kbps" } ?: "?"}")
                appendLine("Buffer health: ${"%.1f".format(p.totalBufferedDuration / 1000f)} s")
                appendLine("Frames: $dropped dropped of $shown")
                append("Speed: ${p.playbackParameters.speed}x  Volume: ${(p.volume * 100).toInt()}%")
                if (p.duration != C.TIME_UNSET) append("\nDuration: ${p.duration / 1000}s")
            }
            delay(500)
        }
    }
    Text(
        text, color = Color.White, fontSize = 11.sp, lineHeight = 14.sp, fontFamily = FontFamily.Monospace,
        modifier = modifier.clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.7f)).padding(8.dp),
    )
}

/** Over the floating mini player: expand, play / pause and close, then a thin progress line. */
@Composable
private fun FloatingOverlay(manager: PlayerManager, playing: Boolean, controls: Boolean, onExpand: () -> Unit, onClose: () -> Unit) {
    val progress by manager.progress.collectAsState()
    Box(Modifier.fillMaxSize()) {
        androidx.compose.animation.AnimatedVisibility(controls, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.4f))) {
                IconButton(onClick = onExpand, modifier = Modifier.align(Alignment.TopStart).size(36.dp)) {
                    Icon(Icons.Filled.OpenInFull, "Expand", tint = Color.White, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).size(36.dp)) {
                    Icon(Icons.Filled.Close, "Close", tint = Color.White, modifier = Modifier.size(20.dp))
                }
                IconButton(onClick = { manager.togglePlay() }, modifier = Modifier.align(Alignment.Center).size(44.dp)) {
                    Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, if (playing) "Pause" else "Play", tint = Color.White, modifier = Modifier.size(32.dp))
                }
            }
        }
        val frac = if (progress.durationMs > 0) progress.positionMs.toFloat() / progress.durationMs else 0f
        Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(frac.coerceIn(0f, 1f)).height(2.5.dp).background(Color(0xFFFF0033)))
    }
}

