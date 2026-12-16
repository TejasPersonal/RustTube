package com.streamtube.app.ui.screens.watch

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.streamtube.app.data.model.Chapter
import com.streamtube.app.data.model.StoryboardSet
import com.streamtube.app.data.services.Segment
import com.streamtube.app.util.Format

internal val SeekbarHeight = 24.dp

/**
 * The seek bar: played and buffered ranges, chapter gaps, SponsorBlock segments in their
 * category colors, and a thumb that grows while dragging.
 */
@Composable
fun Seekbar(
    positionMs: Long,
    bufferedMs: Long,
    durationMs: Long,
    segments: List<Segment>,
    chapters: List<Chapter>,
    showThumb: Boolean,
    onScrub: (Long?) -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    scrubMs: Long? = null,
) {
    val accent = MaterialTheme.colorScheme.primary
    val dur = durationMs.coerceAtLeast(1)
    val scrub by rememberUpdatedState(scrubMs)
    val latestDur by rememberUpdatedState(dur)
    val thumbRadius by animateDpAsState(if (scrubMs != null) 8.dp else if (showThumb) 6.dp else 0.dp, label = "thumb")
    val trackHeight by animateDpAsState(if (scrubMs != null) 5.dp else 3.dp, label = "track")

    Canvas(
        modifier
            .fillMaxWidth()
            .height(SeekbarHeight)
            .pointerInput(Unit) {
                detectTapGestures { o -> onSeek((o.x / size.width * latestDur).toLong().coerceIn(0, latestDur)) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> onScrub((o.x / size.width * latestDur).toLong().coerceIn(0, latestDur)) },
                    onDragEnd = { scrub?.let(onSeek); onScrub(null) },
                    onDragCancel = { onScrub(null) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        onScrub((change.position.x / size.width * latestDur).toLong().coerceIn(0, latestDur))
                    },
                )
            }
    ) {
        val h = trackHeight.toPx()
        val y = size.height / 2 - h / 2
        val w = size.width
        val shown = (scrubMs ?: positionMs).toFloat() / dur
        val gap = 2.dp.toPx()
        val chapterStarts = chapters.map { it.startSec * 1000f / dur }.filter { it > 0.002f && it < 0.998f }

        fun bar(from: Float, to: Float, color: Color) {
            var start = from * w
            val end = to * w
            if (end <= start) return
            // Leave a small gap where a chapter starts, like YouTube.
            val cuts = chapterStarts.map { it * w }.filter { it > start && it < end }
            for (c in cuts) {
                if (c - gap / 2 > start) drawRect(color, Offset(start, y), Size(c - gap / 2 - start, h))
                start = c + gap / 2
            }
            if (end > start) drawRect(color, Offset(start, y), Size(end - start, h))
        }

        bar(0f, 1f, Color.White.copy(alpha = 0.28f))
        bar(0f, (bufferedMs.toFloat() / dur).coerceIn(0f, 1f), Color.White.copy(alpha = 0.5f))
        bar(0f, shown.coerceIn(0f, 1f), accent)
        for (seg in segments) {
            val c = Color(seg.category.color)
            if (seg.isHighlight) {
                val x = seg.startMs.toFloat() / dur * w
                drawRoundRect(c, Offset(x - 2.dp.toPx(), y - 1.dp.toPx()), Size(4.dp.toPx(), h + 2.dp.toPx()), CornerRadius(2.dp.toPx()))
            } else {
                val x0 = seg.startMs.toFloat() / dur * w
                val x1 = seg.endMs.toFloat() / dur * w
                drawRect(c.copy(alpha = 0.9f), Offset(x0, y), Size((x1 - x0).coerceAtLeast(2f), h))
            }
        }
        if (thumbRadius > 0.dp) drawCircle(accent, thumbRadius.toPx(), Offset(shown.coerceIn(0f, 1f) * w, size.height / 2))
    }
}

/** The preview bubble above the seek bar while scrubbing: storyboard frame, time, chapter. */
@Composable
fun ScrubPreview(
    scrubMs: Long,
    durationMs: Long,
    storyboards: List<StoryboardSet>,
    chapters: List<Chapter>,
    showThumbnail: Boolean,
    modifier: Modifier = Modifier,
) {
    val board = remember(storyboards) { storyboards.filter { it.frameWidth > 0 }.minByOrNull { kotlin.math.abs(it.frameWidth - 200) } }
    val chapter = chapters.lastOrNull { it.startSec * 1000 <= scrubMs }
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (showThumbnail && board != null) {
            StoryboardFrame(board, scrubMs, Modifier.clip(RoundedCornerShape(8.dp)).border(1.5.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(8.dp)))
            Box(Modifier.height(6.dp))
        }
        if (chapter != null) {
            Text(
                chapter.title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp),
            )
        }
        Text(Format.position(scrubMs), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

private val sheetCache = mutableStateMapOf<String, ImageBitmap>()

@Composable
private fun StoryboardFrame(board: StoryboardSet, positionMs: Long, modifier: Modifier) {
    val perPage = (board.framesPerPageX * board.framesPerPageY).coerceAtLeast(1)
    val index = if (board.durationPerFrameMs > 0) (positionMs / board.durationPerFrameMs).toInt().coerceIn(0, (board.totalCount - 1).coerceAtLeast(0)) else 0
    val page = (index / perPage).coerceIn(0, board.urls.lastIndex.coerceAtLeast(0))
    val inPage = index % perPage
    val url = board.urls.getOrNull(page)
    val context = LocalContext.current
    val image by produceState(url?.let { sheetCache[it] }, url) {
        if (url == null || sheetCache[url] != null) { value = url?.let { sheetCache[it] }; return@produceState }
        val req = ImageRequest.Builder(context).data(url).allowHardware(false).build()
        val r = SingletonImageLoader.get(context).execute(req)
        if (r is SuccessResult) {
            val bmp = r.image.toBitmap().asImageBitmap()
            sheetCache[url] = bmp
            value = bmp
        }
    }
    val w = 160.dp
    val h = w * board.frameHeight / board.frameWidth.coerceAtLeast(1)
    Canvas(modifier.size(w, h).background(Color.Black)) {
        val img = image ?: return@Canvas
        val col = inPage % board.framesPerPageX
        val row = inPage / board.framesPerPageX
        val fw = img.width / board.framesPerPageX
        val fh = img.height / board.framesPerPageY
        drawImage(img, IntOffset(col * fw, row * fh), IntSize(fw, fh), dstSize = IntSize(size.width.toInt(), size.height.toInt()))
    }
}

