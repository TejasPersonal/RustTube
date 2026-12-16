package com.streamtube.app.ui.screens.comments

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.ThumbDown
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.streamtube.app.data.innertube.WebComment
import com.streamtube.app.data.innertube.Items
import com.streamtube.app.player.Progress
import com.streamtube.app.ui.LocalActions
import com.streamtube.app.ui.LocalContainer
import com.streamtube.app.ui.components.Avatar
import com.streamtube.app.ui.components.ErrorState
import com.streamtube.app.ui.components.OnNearEnd
import com.streamtube.app.ui.components.VerifiedBadge
import com.streamtube.app.ui.components.rememberRichText
import com.streamtube.app.ui.components.shimmer
import com.streamtube.app.ui.describe
import com.streamtube.app.ui.theme.StreamTubeTheme
import com.streamtube.app.util.Format
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What the composer is doing: a new comment, a reply, or an edit. */
private sealed interface Draft {
    data object New : Draft
    data class Reply(val to: WebComment) : Draft
    data class Edit(val comment: WebComment) : Draft
}

/**
 * The comment section: sort chips (Top, Newest and, with a player, Timed), the list with replies,
 * GIFs and pictures, and a composer for comments, replies and edits.
 */
@Composable
fun CommentsSection(
    ctrl: CommentsController,
    onLink: (String) -> Unit,
    modifier: Modifier = Modifier,
    progress: StateFlow<Progress>? = null,
    onSeek: ((Long) -> Unit)? = null,
    onSignIn: (() -> Unit)? = null,
    creatorAvatar: String? = null,
) {
    val state by ctrl.state.collectAsState()
    val replies by ctrl.replies.collectAsState()
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    var draft by remember(ctrl) { mutableStateOf<Draft>(Draft.New) }
    var text by rememberSaveable(ctrl.videoId) { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<WebComment?>(null) }
    val focus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    LaunchedEffect(ctrl) { ctrl.load() }
    listState.OnNearEnd { if (state.sort != CommentSort.Timed) ctrl.loadMore() }

    val openSignIn = onSignIn ?: { actions.openAccount() }
    fun startReply(c: WebComment) {
        if (!state.signedIn) { openSignIn(); return }
        if (c.replyParams == null) { actions.toast("YouTube doesn't allow replies to this comment"); return }
        draft = Draft.Reply(c); text = if (c.author.startsWith("@")) c.author + " " else ""
    }
    fun startEdit(c: WebComment) { draft = Draft.Edit(c); text = c.text }
    val row = CommentRowActions(
        onLike = { c -> if (!state.signedIn) openSignIn() else ctrl.toggleLike(c) { actions.toast(it) } },
        onReply = ::startReply,
        onEdit = ::startEdit,
        onDelete = { deleting = it },
        onLink = onLink,
        onSeek = onSeek,
        isMine = { c -> c.id in state.mine || c.edit != null || c.deleteActions.isNotEmpty() },
        creatorAvatar = creatorAvatar,
    )

    Column(modifier.fillMaxSize()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(CommentSort.entries.filter { it != CommentSort.Timed || progress != null }) { s ->
                SortChip(s.label, state.sort == s) { ctrl.setSort(s) }
            }
        }
        Box(Modifier.weight(1f)) {
            when {
                state.disabled -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Comments are turned off.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                state.loading && state.items.isEmpty() -> Column { repeat(6) { CommentSkeleton() } }
                state.error != null && state.items.isEmpty() -> ErrorState(state.error!!, onRetry = { ctrl.load(refresh = true) })
                state.sort == CommentSort.Timed && progress != null -> TimedList(state, progress, row, listState)
                state.items.isEmpty() && state.loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No comments yet. Start the conversation.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
                    items(state.items, key = { it.id }) { c ->
                        Column(Modifier.animateItem()) {
                            CommentRow(c, row)
                            val rs = replies[c.id]
                            if (c.repliesToken != null || rs != null) RepliesBlock(c, rs, ctrl, row)
                        }
                    }
                    if (state.loadingMore) item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) } }
                    if (state.moreError != null) item { ErrorState(state.moreError!!, onRetry = { ctrl.retryMore() }) }
                }
            }
        }
        if (!state.disabled) Composer(
            draft = draft, text = text, onText = { text = it }, sending = sending,
            signedIn = state.signedIn, canComment = state.canComment || draft !is Draft.New, focus = focus,
            onCancel = { draft = Draft.New; text = "" },
            onSignIn = openSignIn,
            onSend = {
                val body = text.trim()
                if (body.isEmpty() || sending) return@Composer
                sending = true
                scope.launch {
                    try {
                        when (val d = draft) {
                            Draft.New -> { ctrl.post(body); listState.animateScrollToItem(0); actions.toast("Comment added") }
                            is Draft.Reply -> { ctrl.reply(d.to, body); actions.toast("Reply added") }
                            is Draft.Edit -> { ctrl.edit(d.comment, body); actions.toast("Comment edited") }
                        }
                        text = ""; draft = Draft.New
                    } catch (e: Exception) {
                        actions.toast(describe(e))
                    }
                    sending = false
                }
            },
        )
    }

    LaunchedEffect(draft) { if (draft !is Draft.New) runCatching { focus.requestFocus() } }

    deleting?.let { c ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete comment?") },
            text = { Text("Delete your comment permanently?") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        try { ctrl.delete(c); actions.toast("Comment deleted") } catch (e: Exception) { actions.toast(describe(e)) }
                    }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

private class CommentRowActions(
    val onLike: (WebComment) -> Unit,
    val onReply: (WebComment) -> Unit,
    val onEdit: (WebComment) -> Unit,
    val onDelete: (WebComment) -> Unit,
    val onLink: (String) -> Unit,
    val onSeek: ((Long) -> Unit)?,
    val isMine: (WebComment) -> Boolean,
    val creatorAvatar: String? = null,
)

@Composable
private fun SortChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val extra = StreamTubeTheme.extra
    Box(
        Modifier.height(32.dp).clip(RoundedCornerShape(8.dp))
            .background(if (selected) MaterialTheme.colorScheme.onSurface else extra.chip)
            .clickable(onClick = onClick).padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label, style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** Comments that mention a time appear as the video reaches it, the latest on top. */
@Composable
private fun TimedList(state: CommentsUi, progress: StateFlow<Progress>, row: CommentRowActions, listState: LazyListState) {
    val p by progress.collectAsState()
    val sec = p.positionMs / 1000
    val shown = remember(state.timed, sec) { state.timed.filter { it.first <= sec }.asReversed() }
    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
        item(key = "timed-head") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Schedule, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (state.timedLoading) "Finding comments with timestamps…" else "${state.timed.size} comments mention a moment. They appear as the video reaches it.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                )
                if (state.timedLoading) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            }
        }
        if (shown.isEmpty() && !state.timedLoading) item(key = "timed-empty") {
            Text(
                if (state.timed.isEmpty()) "No comments mention a time in this video." else "Keep watching: the first one comes at ${Format.position(state.timed.first().first * 1000)}.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(24.dp),
            )
        }
        items(shown, key = { "t" + it.second.id }) { (t, c) ->
            Column(Modifier.animateItem()) {
                Box(
                    Modifier.padding(start = 56.dp, top = 6.dp).clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.secondary.copy(alpha = 0.15f))
                        .clickable(enabled = row.onSeek != null) { row.onSeek?.invoke(t * 1000) }.padding(horizontal = 6.dp, vertical = 2.dp),
                ) { Text(Format.position(t * 1000), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary) }
                CommentRow(c, row)
            }
        }
    }
}

@Composable
private fun RepliesBlock(c: WebComment, rs: RepliesUi?, ctrl: CommentsController, row: CommentRowActions) {
    Column(Modifier.padding(start = 48.dp, bottom = 4.dp).animateContentSize()) {
        rs?.items?.forEach { r -> CommentRow(r, row, small = true) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            when {
                rs?.loading == true -> CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp), strokeWidth = 2.dp)
                rs == null || (rs.items.isEmpty() && rs.error == null) -> if (c.repliesToken != null) {
                    val n = c.replyCount.trim()
                    Row(
                        Modifier.clip(RoundedCornerShape(18.dp)).clickable { ctrl.loadReplies(c) }.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(6.dp))
                        Text(if (n.isNotEmpty()) "$n ${if (n == "1") "reply" else "replies"}" else "Replies", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                    }
                }
                else -> {
                    if (rs.error != null) TextButton(onClick = { ctrl.loadReplies(c) }) { Text("Couldn't load replies. Retry") }
                    if (rs.next != null) TextButton(onClick = { ctrl.loadReplies(c) }) { Text("Show more replies", fontWeight = FontWeight.SemiBold) }
                    if (rs.items.isNotEmpty() && c.repliesToken != null) TextButton(onClick = { ctrl.collapseReplies(c) }) { Icon(Icons.Rounded.KeyboardArrowUp, null); Text("Hide replies") }
                }
            }
        }
    }
}

@Composable
private fun CommentRow(c: WebComment, row: CommentRowActions, small: Boolean = false) {
    var expanded by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var disliked by remember(c.id) { mutableStateOf(false) }
    val actions = LocalActions.current
    val context = LocalContext.current
    val mine = row.isMine(c)
    val channelUrl = c.authorChannelId?.let(Items::channelUrl)
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, top = 10.dp, bottom = 2.dp)) {
        Avatar(c.authorAvatar, if (small) 24.dp else 32.dp, onClick = { channelUrl?.let { actions.openChannel(it, c.author) } })
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            if (c.pinned) Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.PushPin, null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(" Pinned", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val authorMod = if (c.isCreator) Modifier.clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f)).padding(horizontal = 6.dp) else Modifier
                Text(
                    c.author, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = if (c.isCreator) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = authorMod.weight(1f, fill = false),
                )
                if (c.verified) VerifiedBadge()
                if (c.published.isNotEmpty()) Text(" • " + c.published, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Spacer(Modifier.height(2.dp))
            if (c.text.isNotEmpty()) {
                Text(
                    rememberRichText(c.text, false, row.onLink), style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (expanded) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.animateContentSize().clickable { expanded = !expanded },
                )
            }
            c.image?.let { (url, ratio) ->
                Spacer(Modifier.height(6.dp))
                // GIFs arrive as animated WebP; the app's image loader animates them.
                AsyncImage(
                    url, "Image in comment", contentScale = ContentScale.Crop,
                    modifier = Modifier.widthIn(max = 220.dp).heightIn(max = 260.dp).aspectRatio(ratio).clip(RoundedCornerShape(10.dp)).background(StreamTubeTheme.extra.skeleton),
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                ReactButton(if (c.liked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp, "Like", c.liked) { row.onLike(c) }
                if (c.likes.isNotBlank()) Text(c.likes, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(4.dp))
                ReactButton(if (disliked) Icons.Filled.ThumbDown else Icons.Outlined.ThumbDown, "Dislike", disliked) {
                    // YouTube keeps comment dislikes private; like the official app, it only shows on your side.
                    if (c.liked && !disliked) row.onLike(c)
                    disliked = !disliked
                }
                if (c.hearted) {
                    Spacer(Modifier.width(6.dp))
                    CreatorHeartBadge(row.creatorAvatar)
                }
                Spacer(Modifier.width(4.dp))
                ReactButton(Icons.Outlined.ChatBubbleOutline, "Reply", false) { row.onReply(c) }
            }
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "Comment actions", Modifier.size(18.dp)) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Reply") }, leadingIcon = { Icon(Icons.Outlined.ChatBubbleOutline, null) }, onClick = { menu = false; row.onReply(c) })
                if (mine && c.edit != null) DropdownMenuItem({ Text("Edit") }, leadingIcon = { Icon(Icons.Outlined.Edit, null) }, onClick = { menu = false; row.onEdit(c) })
                if (mine && c.deleteActions.isNotEmpty()) DropdownMenuItem({ Text("Delete") }, leadingIcon = { Icon(Icons.Outlined.Delete, null) }, onClick = { menu = false; row.onDelete(c) })
                DropdownMenuItem({ Text("Copy text") }, leadingIcon = { Icon(Icons.Outlined.ContentCopy, null) }, onClick = {
                    menu = false
                    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Comment", c.text))
                    actions.toast("Copied")
                })
                if (channelUrl != null) DropdownMenuItem({ Text("Go to channel") }, leadingIcon = { Icon(Icons.Outlined.Person, null) }, onClick = { menu = false; actions.openChannel(channelUrl, c.author) })
                if (mine && c.edit == null && c.deleteActions.isEmpty()) {
                    DropdownMenuItem({ Text("Edit or delete after refreshing", color = MaterialTheme.colorScheme.onSurfaceVariant) }, enabled = false, onClick = {})
                }
            }
        }
    }
}

@Composable
private fun ReactButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    val scale by animateFloatAsState(if (active) 1.15f else 1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium), label = "react")
    Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(16.dp).scale(scale), tint = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Composer(
    draft: Draft, text: String, onText: (String) -> Unit, sending: Boolean, signedIn: Boolean, canComment: Boolean,
    focus: FocusRequester, onCancel: () -> Unit, onSignIn: () -> Unit, onSend: () -> Unit,
) {
    val c = LocalContainer.current
    val me by c.account.account.collectAsState(null)
    val keyboard = LocalSoftwareKeyboardController.current
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).navigationBarsPadding().imePadding()) {
        AnimatedVisibility(draft !is Draft.New, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (draft) {
                        is Draft.Reply -> "Replying to ${draft.to.author}"
                        is Draft.Edit -> "Editing your comment"
                        Draft.New -> ""
                    },
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) { Icon(Icons.Outlined.Close, "Cancel", Modifier.size(18.dp)) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(me?.avatar, 28.dp)
            Spacer(Modifier.width(10.dp))
            if (!signedIn || !canComment) {
                Text(
                    if (!signedIn) "Sign in to add a comment" else "Connect your Google session in Account to comment",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).clickable(onClick = onSignIn).padding(vertical = 10.dp, horizontal = 4.dp),
                )
            } else {
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(StreamTubeTheme.extra.chip).padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    if (text.isEmpty()) Text(if (draft is Draft.Reply) "Add a reply…" else "Add a comment…", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    BasicTextField(
                        text, { if (it.length <= 10_000) onText(it) },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), maxLines = 6,
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
                Spacer(Modifier.width(4.dp))
                IconButton(onClick = { keyboard?.hide(); onSend() }, enabled = text.isNotBlank() && !sending) {
                    if (sending) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    else Icon(Icons.AutoMirrored.Filled.Send, "Send", tint = if (text.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun CreatorHeartBadge(avatarUrl: String?) {
    if (avatarUrl.isNullOrBlank()) {
        Icon(Icons.Filled.Favorite, "Hearted by creator", Modifier.size(16.dp), tint = Color(0xFFFF3B5C))
        return
    }
    Box(Modifier.size(width = 22.dp, height = 20.dp)) {
        Avatar(avatarUrl, 16.dp, modifier = Modifier.align(Alignment.CenterStart))
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(11.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.background)
                .padding(1.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Favorite, "Hearted by creator", Modifier.size(9.dp), tint = Color(0xFFFF0033))
        }
    }
}

@Composable
fun CommentSkeleton() {
    Row(Modifier.fillMaxWidth().padding(12.dp)) {
        Box(Modifier.size(32.dp).shimmer(CircleShape))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth(0.4f).height(11.dp).shimmer())
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(12.dp).shimmer())
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth(0.7f).height(12.dp).shimmer())
        }
    }
}
