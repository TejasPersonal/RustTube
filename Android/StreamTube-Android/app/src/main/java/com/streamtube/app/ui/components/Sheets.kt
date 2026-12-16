package com.streamtube.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.NotInterested
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.WatchLater
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.streamtube.app.data.db.AppDatabase
import com.streamtube.app.data.model.VideoItem
import com.streamtube.app.ui.LocalActions
import com.streamtube.app.ui.LocalContainer
import com.streamtube.app.ui.LocalSettings
import kotlinx.coroutines.launch

/** Long-press / three-dot menu of a video. */
@Composable
fun VideoMenuSheet(
    video: VideoItem,
    playlistId: Long?,
    fromHistory: Boolean = false,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onDownload: () -> Unit,
) {
    val c = LocalContainer.current
    val actions = LocalActions.current
    // Actions run on the app scope (c.scope): each item closes the menu, which would cancel a scope of its own first.
    val playing = c.player.state.collectAsState().value.current != null
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            VideoThumbnail(video, Modifier.width(112.dp), shape = RoundedCornerShape(8.dp), showBadges = false)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(video.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(video.channelName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
        }
        Hairline(Modifier.padding(vertical = 6.dp))
        Column(Modifier.navigationBarsPadding().padding(bottom = 8.dp)) {
            if (playlistId != null) {
                val liked = playlistId == com.streamtube.app.data.db.AppDatabase.LIKED
                val watchLater = playlistId == com.streamtube.app.data.db.AppDatabase.WATCH_LATER
                val label = when { liked -> "Remove from Liked videos"; watchLater -> "Remove from Watch later"; else -> "Remove from playlist" }
                MenuItem(Icons.Outlined.Delete, label) {
                    c.scope.launch {
                        val msg = if (liked) c.engagement.rate(video, com.streamtube.app.data.Rating.None)
                        else { c.library.removeFromPlaylist(playlistId, video.id); null }
                        actions.toast(msg ?: "Removed", if (msg == null) "Undo" else null) {
                            c.scope.launch {
                                if (liked) c.engagement.rate(video, com.streamtube.app.data.Rating.Liked)
                                else c.library.addToPlaylist(playlistId, video)
                            }
                        }
                    }
                    onDismiss()
                }
            }
            if (playing) {
                MenuItem(Icons.AutoMirrored.Outlined.QueueMusic, "Play next in queue") { c.player.addToQueue(video, next = true); actions.toast("Playing next"); onDismiss() }
                MenuItem(Icons.AutoMirrored.Outlined.PlaylistPlay, "Add to queue") { c.player.addToQueue(video, next = false); actions.toast("Added to queue"); onDismiss() }
            }
            MenuItem(Icons.Outlined.Headphones, "Play as audio") {
                actions.playVideo(video)
                c.player.setAudioOnly(true)
                onDismiss()
            }
            MenuItem(Icons.Outlined.WatchLater, "Save to Watch later") {
                c.scope.launch {
                    val added = c.library.toggleWatchLater(video)
                    actions.toast(if (added) "Saved to Watch later" else "Removed from Watch later")
                }
                onDismiss()
            }
            MenuItem(Icons.AutoMirrored.Outlined.PlaylistAdd, "Save to playlist") { onDismiss(); onSave() }
            if (!video.isLive) MenuItem(Icons.Outlined.Download, "Download") { onDismiss(); onDownload() }
            MenuItem(Icons.Outlined.Share, "Share") { actions.share(video.title, video.url); onDismiss() }
            if (!fromHistory) MenuItem(Icons.Outlined.NotInterested, "Not interested") {
                val id = video.id
                c.scope.launch {
                    c.settings.edit { it[com.streamtube.app.data.prefs.K.notInterested] = (it[com.streamtube.app.data.prefs.K.notInterested] ?: emptySet()) + id }
                    actions.toast("Video removed. You won't see it in your feeds again.", "Undo") {
                        c.scope.launch { c.settings.edit { it[com.streamtube.app.data.prefs.K.notInterested] = (it[com.streamtube.app.data.prefs.K.notInterested] ?: emptySet()) - id } }
                    }
                }
                onDismiss()
            }
            if (video.channelUrl.isNotBlank()) {
                MenuItem(Icons.Outlined.Person, "Go to channel") { actions.openChannel(video.channelUrl, video.channelName); onDismiss() }
                MenuItem(Icons.Outlined.Block, "Don't recommend channel") {
                    c.scope.launch { c.library.block(video.channelUrl, video.channelName) }
                    actions.toast("${video.channelName} is blocked. Unblock it in Settings › Feed & content.")
                    onDismiss()
                }
            }
            if (fromHistory) MenuItem(Icons.Outlined.Delete, "Remove from watch history") {
                c.scope.launch {
                    val entry = c.db.history().get(video.id)
                    c.library.removeFromHistory(video.id)
                    if (entry != null) actions.toast("Removed from watch history", "Undo") { c.scope.launch { c.db.history().upsert(entry) } }
                }
                onDismiss()
            }
        }
    }
}

@Composable
fun MenuItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null)
        Spacer(Modifier.width(20.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Pick local playlists for a video, or create a new one. */
@Composable
fun SaveToPlaylistSheet(video: VideoItem, onDismiss: () -> Unit) {
    val c = LocalContainer.current
    val actions = LocalActions.current
    val scope = rememberCoroutineScope()
    val playlists by c.library.playlists.collectAsState(emptyList())
    var member by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var creating by remember { mutableStateOf(false) }
    LaunchedEffect(video.id) { member = c.library.playlistsContaining(video.id) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text("Save video to...", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        LazyColumn(Modifier.navigationBarsPadding()) {
            items(playlists.filter { it.id != AppDatabase.LIKED }, key = { it.id }) { p ->
                val on = p.id in member
                Row(
                    Modifier.fillMaxWidth().clickable {
                        scope.launch {
                            if (on) c.library.removeFromPlaylist(p.id, video.id) else c.library.addToPlaylist(p.id, video)
                            member = c.library.playlistsContaining(video.id)
                            actions.toast(if (on) "Removed from ${p.name}" else "Saved to ${p.name}")
                        }
                    }.padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (on) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, null, tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(20.dp))
                    Text(p.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text("${p.count}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item { MenuItem(Icons.Outlined.Add, "New playlist") { creating = true } }
        }
    }
    if (creating) NameDialog("New playlist", "", "Create", onDismiss = { creating = false }) { name ->
        scope.launch {
            val id = c.library.createPlaylist(name)
            c.library.addToPlaylist(id, video)
            member = c.library.playlistsContaining(video.id)
            actions.toast("Saved to $name")
        }
        creating = false
    }
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { onConfirm(text.trim()) }, enabled = text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Quality picker before a download starts. */
@Composable
fun DownloadDialog(video: VideoItem, onDismiss: () -> Unit) {
    val c = LocalContainer.current
    val s = LocalSettings.current
    val actions = LocalActions.current
    val qualities = listOf(2160, 1440, 1080, 720, 480, 360, 240, 144)
    var quality by remember { mutableIntStateOf(s.dlQuality) }
    var audio by remember { mutableStateOf(s.dlAudioOnly) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Download") },
        text = {
            Column {
                Text(video.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().clickable { audio = !audio }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Audio only (M4A)", modifier = Modifier.weight(1f))
                    Switch(audio, { audio = it })
                }
                if (!audio) qualities.forEach { q ->
                    Row(Modifier.fillMaxWidth().clickable { quality = q }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(quality == q, { quality = q })
                        Text(if (q >= 2160) "${q}p (4K)" else "${q}p")
                    }
                }
                Text(
                    "If a quality isn't available, the closest lower one is used.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                // The app scope: closing the dialog would cancel a scope of its own before the download is queued.
                c.scope.launch { c.downloads.enqueue(video, audio, quality) }
                actions.toast("Download started", "View") { actions.openDownloads() }
                onDismiss()
            }) { Text("Download") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
