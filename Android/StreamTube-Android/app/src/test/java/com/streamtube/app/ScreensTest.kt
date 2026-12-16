package com.streamtube.app

import androidx.compose.ui.test.hasClickAction
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import coil3.request.allowHardware
import coil3.request.crossfade
import com.streamtube.app.data.db.AppDatabase
import com.streamtube.app.data.db.DownloadEntity
import com.streamtube.app.data.model.VideoItem
import com.streamtube.app.data.prefs.K
import com.streamtube.app.ui.ActivityHooks
import com.streamtube.app.ui.AppActions
import com.streamtube.app.ui.LocalActions
import com.streamtube.app.ui.LocalContainer
import com.streamtube.app.ui.LocalSettings
import com.streamtube.app.ui.StreamTubeRoot
import com.streamtube.app.ui.screens.channel.ChannelScreen
import com.streamtube.app.ui.screens.downloads.DownloadsScreen
import com.streamtube.app.ui.screens.library.ChannelsScreen
import com.streamtube.app.ui.screens.library.HistoryScreen
import com.streamtube.app.ui.screens.library.LibraryScreen
import com.streamtube.app.ui.screens.library.LocalPlaylistScreen
import com.streamtube.app.ui.screens.playlist.PlaylistScreen
import com.streamtube.app.ui.screens.search.SearchScreen
import com.streamtube.app.data.update.UpdateState
import com.streamtube.app.ui.screens.settings.UpdateStatusRow
import com.streamtube.app.ui.screens.settings.SettingsScreen
import com.streamtube.app.ui.theme.StreamTubeTheme
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Robolectric's native graphics caches its JNI class table on first use; if that first use is
 * an image decode on a background thread (Coil), the lookup fails and the JVM aborts. Decoding
 * one image on the test's main thread first sets the table up correctly.
 */
internal fun warmUpNativeGraphics() {
    val bmp = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
    val out = java.io.ByteArrayOutputStream()
    bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
    android.graphics.BitmapFactory.decodeByteArray(out.toByteArray(), 0, out.size())
    android.graphics.BitmapFactory.decodeStream(java.io.ByteArrayInputStream(out.toByteArray()))
    java.nio.ByteBuffer.allocateDirect(64).asFloatBuffer()
    // Hardware bitmaps don't exist under Robolectric: decode thumbnails into normal bitmaps.
    val app = ApplicationProvider.getApplicationContext<StreamTubeApp>()
    coil3.SingletonImageLoader.setUnsafe(
        app.newImageLoader(app).newBuilder().allowHardware(false).crossfade(false)
            .decoderCoroutineContext(kotlinx.coroutines.Dispatchers.Main).build()
    )
}

private const val PHONE_DARK = "w411dp-h891dp-normal-long-notround-port-night-420dpi-keyshidden-nonav"
private const val PHONE_LIGHT = "w411dp-h891dp-normal-long-notround-port-notnight-420dpi-keyshidden-nonav"

/**
 * Renders real screens with Robolectric's native graphics and saves screenshots to
 * app/screenshots/ for review. Screens that show YouTube content load it live.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE_DARK)
class ScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val c get() = ApplicationProvider.getApplicationContext<StreamTubeApp>().container
    private val opened = mutableListOf<String>()

    @org.junit.Before fun warmUp() = warmUpNativeGraphics()

    private val actions = object : AppActions {
        override fun playVideo(video: VideoItem, queue: List<VideoItem>?, queueTitle: String?, startMs: Long?) { opened += "play:${video.id}" }
        override fun playOffline(video: VideoItem, uri: Uri) { opened += "offline:${video.id}" }
        override fun openShort(video: VideoItem, list: List<VideoItem>) { opened += "short:${video.id}" }
        override fun openChannel(url: String, name: String?) { opened += "channel:$url" }
        override fun openPlaylist(url: String) { opened += "playlist:$url" }
        override fun openLocalPlaylist(id: Long) { opened += "local:$id" }
        override fun openSearch(query: String?) { opened += "search:$query" }
        override fun openSettings(category: String?) { opened += "settings:$category" }
        override fun openHistory() { opened += "history" }
        override fun openAccount() { opened += "account" }
        override fun openDownloads() { opened += "downloads" }
        override fun openSubscriptionsManager() { opened += "subs" }
        override fun showVideoMenu(video: VideoItem, playlistId: Long?, fromHistory: Boolean) { opened += "menu:${video.id}" }
        override fun share(title: String, url: String) {}
        override fun openUrl(url: String) {}
        override fun toast(message: String, actionLabel: String?, action: (() -> Unit)?) { opened += "toast:$message" }
        override fun back() { opened += "back" }
        override fun handleLink(url: String) = false
    }

    private val hooks = object : ActivityHooks {
        override val isInPictureInPicture = false
        override fun setFullscreen(on: Boolean, portraitVideo: Boolean) {}
        override fun ensureMediaSession() {}
    }

    private fun host(content: @Composable () -> Unit) = compose.setContent {
        val s by c.settings.settings.collectAsState()
        StreamTubeTheme(s) {
            CompositionLocalProvider(LocalContainer provides c, LocalSettings provides s, LocalActions provides actions) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
            }
        }
    }

    @Test fun checkingForUpdatesDoesNotMoveTheNextSetting() {
        val status = mutableStateOf<UpdateState>(UpdateState.UpToDate)
        compose.setContent {
            MaterialTheme {
                Column(Modifier.width(320.dp)) {
                    UpdateStatusRow(status.value, onCheck = { status.value = UpdateState.Checking }, onUpdate = {})
                    androidx.compose.material3.Text("Next setting")
                }
            }
        }
        fun nextTop() = compose.onNode(hasText("Next setting")).fetchSemanticsNode().boundsInRoot.top
        val before = nextTop()
        compose.onNode(hasText("Check")).performClick()
        compose.onNode(hasText("Checking…")).assertExists()
        org.junit.Assert.assertEquals(before, nextTop(), 0.5f)
        compose.runOnIdle { status.value = UpdateState.UpToDate }
        org.junit.Assert.assertEquals(before, nextTop(), 0.5f)
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("screenshots/$name.png")
    }

    /** Waits for live content, polling the semantics tree. */
    private fun waitFor(timeoutMs: Long = 90_000, what: SemanticsNodeInteractionsProvider.() -> Boolean) {
        compose.waitUntil(timeoutMs) {
            // Coroutines on the main dispatcher run when the paused main looper is idled.
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            runCatching { compose.what() }.getOrDefault(false)
        }
    }

    private fun exists(text: String, substring: Boolean = true) =
        compose.onAllNodes(hasText(text, substring = substring, ignoreCase = true)).fetchSemanticsNodes().isNotEmpty()

    /** Lets network images arrive before a screenshot. */
    private fun settle(ms: Long = 4_000) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeBy(100)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
            Thread.sleep(100)
        }
        compose.waitForIdle()
    }

    private fun seedLibrary() = runBlocking {
        c.settings.set(K.saveWatchHistory, true)
        val ids = listOf("dQw4w9WgXcQ" to "Rick Astley - Never Gonna Give You Up (Official Video)", "jNQXAC9IVRw" to "Me at the zoo",
            "9bZkp7q19f0" to "PSY - GANGNAM STYLE(강남스타일) M/V", "kJQP7kiw5Fk" to "Luis Fonsi - Despacito ft. Daddy Yankee")
        ids.forEachIndexed { i, (id, title) ->
            val v = VideoItem(id, title, channelName = listOf("Rick Astley", "jawed", "officialpsy", "Luis Fonsi")[i], durationSec = 200L + i * 37)
            c.db.history().upsert(com.streamtube.app.data.db.HistoryEntry(v.id, v.title, v.channelName, v.channelUrl, v.thumbnail, v.durationSec,
                watchedAt = System.currentTimeMillis() - i * 30L * 3_600_000, positionMs = (v.durationSec * 1000 * (i + 1)) / 6))
            c.library.addToPlaylist(AppDatabase.WATCH_LATER, v)
            if (i % 2 == 0) c.library.setLiked(v, true)
        }
        val mix = c.library.createPlaylist("Road trip")
        ids.reversed().forEach { (id, title) -> c.library.addToPlaylist(mix, VideoItem(id, title, "Various", durationSec = 240)) }
        listOf("UCBJycsmduvYEL83R_U4JriQ" to "Marques Brownlee", "UCXuqSBlHAE6Xw-yeJA0Tunw" to "Linus Tech Tips", "UCsBjURrPoezykLs9EqgamOA" to "Fireship")
            .forEach { (id, name) -> c.library.subscribe("https://www.youtube.com/channel/$id", name, null) }
    }

    @Test
    @Config(qualifiers = "ru-rRU-w411dp-h891dp-port")
    fun russianNavigation() {
        compose.setContent { StreamTubeRoot(c, hooks, emptyFlow(), emptyFlow(), emptyFlow()) }
        compose.onAllNodes(hasContentDescription("Подписки")).onFirst().assertExists()
        compose.onNode(hasText("Все")).assertExists()
        compose.onNode(hasText("Недавние загрузки")).assertExists()
        compose.onNode(hasContentDescription("Настройки")).performClick()
        compose.onNode(hasText("Общие")).assertExists()
        compose.onNode(hasSetTextAction()).performTextInput("устройства")
        compose.onNode(hasText("Язык контента YouTube")).assertExists()
    }

    @Test
    @Config(qualifiers = "en-rUS-w411dp-h891dp-port")
    fun englishNavigation() {
        compose.setContent { StreamTubeRoot(c, hooks, emptyFlow(), emptyFlow(), emptyFlow()) }
        compose.onAllNodes(hasContentDescription("Subscriptions")).onFirst().assertExists()
    }

    @Test fun settingsPages() {
        host { SettingsScreen(null) }
        shot("settings_root")
        compose.onNode(hasSetTextAction()).performTextInput("skip")
        shot("settings_search")
    }

    @Test fun settingsSponsorBlock() { host { SettingsScreen("sponsorblock") }; settle(3000); shot("settings_sponsorblock") }
    @Test fun settingsPlayer() { host { SettingsScreen("player") }; shot("settings_player") }
    @Test fun settingsGeneral() { host { SettingsScreen("general") }; shot("settings_general") }
    @Test fun settingsBackup() { host { SettingsScreen("backup") }; shot("settings_backup") }

    @Test fun settingsChoiceDialog() {
        host { SettingsScreen("player") }
        compose.onNode(hasText("Preferred codec")).performClick()
        settle(600)
        shot("settings_codec_dialog")
        // Picking from the dropdown stores the setting and the row shows the new value.
        compose.onNode(hasText("VP9") and hasClickAction()).performClick()
        settle(600)
        compose.waitUntil(10_000) { c.settings.settings.value.preferredCodec == "vp9" }
        compose.onNode(hasText("VP9")).assertExists()

        compose.onNode(hasText("Default speed")).performClick()
        settle(600)
        shot("settings_speed_dropdown")
        compose.onNode(hasText("1.5x") and hasClickAction()).performClick()
        settle(600)
        compose.waitUntil(10_000) { c.settings.settings.value.defaultSpeed == 1.5f }
        compose.onNode(hasText("1.5x")).assertExists()
    }

    @Test fun library() {
        seedLibrary()
        host { LibraryScreen() }
        settle()
        shot("library")
    }

    @Test fun history() {
        seedLibrary()
        host { HistoryScreen() }
        settle()
        shot("history")
    }

    @Test fun localPlaylist() {
        seedLibrary()
        host { LocalPlaylistScreen(AppDatabase.WATCH_LATER) }
        settle()
        shot("watch_later")
    }

    @Test fun subscriptionsManager() {
        seedLibrary()
        host { ChannelsScreen() }
        settle(1000)
        shot("channels")
    }

    @Test fun downloads() {
        runBlocking {
            val base = DownloadEntity(videoId = "dQw4w9WgXcQ", title = "Rick Astley - Never Gonna Give You Up", channelName = "Rick Astley",
                thumbnail = VideoItem.thumbnailFor("dQw4w9WgXcQ"), durationSec = 213, audioOnly = false, qualityLabel = "1080p", status = DownloadEntity.DONE, progress = 1f, totalBytes = 52_000_000)
            c.db.downloads().insert(base)
            c.db.downloads().insert(base.copy(videoId = "jNQXAC9IVRw", title = "Me at the zoo", channelName = "jawed", thumbnail = VideoItem.thumbnailFor("jNQXAC9IVRw"), status = DownloadEntity.RUNNING, progress = 0.42f, totalBytes = 4_100_000))
            c.db.downloads().insert(base.copy(videoId = "kJQP7kiw5Fk", title = "Luis Fonsi - Despacito", channelName = "Luis Fonsi", thumbnail = VideoItem.thumbnailFor("kJQP7kiw5Fk"), audioOnly = true, qualityLabel = "Audio", status = DownloadEntity.FAILED, error = "Network lost. Tap to retry."))
        }
        host { DownloadsScreen() }
        settle()
        shot("downloads")
    }

    @Test fun searchFromKeyboardShowsResults() {
        host { SearchScreen(null) }
        val input = compose.onNode(hasSetTextAction())
        input.performTextInput("jojolion")
        input.performImeAction()
        compose.onNode(hasContentDescription("Search filters")).assertExists()
    }

    @Test fun searchFromSuggestionKeepsSelectedQuery() {
        runBlocking { c.library.addSearch("jojolion ending") }
        host { SearchScreen(null) }
        val input = compose.onNode(hasSetTextAction())
        input.performTextInput("jojo")
        compose.onNode(hasText("jojolion ending")).performClick()
        compose.onNode(hasContentDescription("Search filters")).assertExists()
        compose.onNode(hasSetTextAction() and hasText("jojolion ending")).assertExists()
    }

    @Test fun searchLive() {
        host { SearchScreen("lofi hip hop") }
        waitFor { exists(" views") || exists("subscribers") }
        settle(6000)
        shot("search_results")
    }

    @Test fun channelLive() {
        host { ChannelScreen("https://www.youtube.com/channel/UCBJycsmduvYEL83R_U4JriQ", "Marques Brownlee") }
        waitFor { exists("sections") }
        settle(6000)
        shot("channel")
    }

    @Test fun playlistLive() {
        host { PlaylistScreen("https://www.youtube.com/playlist?list=PLFgquLnL59alCl_2TQvOiD5Vgm1hCaGSI") }
        waitFor { exists("Play all") }
        settle(6000)
        shot("playlist")
    }

    @Test fun accountSignedOut() {
        host { com.streamtube.app.ui.screens.account.AccountScreen(onWebSignIn = { opened += "web-sign-in" }) }
        settle(800)
        shot("account_signed_out")
        compose.onNode(hasText("Sign in with Google")).performClick()
        assert("web-sign-in" in opened)
    }

    /** The TV sign-in asks Google for a real code (nothing is approved, so nothing is stored). */
    @Test fun accountCodeLive() {
        host { com.streamtube.app.ui.screens.account.AccountScreen(onWebSignIn = {}) }
        compose.onNode(hasText("Sign in with a code")).performClick()
        waitFor(60_000) { exists("youtube.com/activate") && exists("Waiting for you to approve") }
        settle(1000)
        shot("account_code")
        assert(c.account.tv.value == null)
    }

    @Test fun commentsLive() {
        val ctrl = com.streamtube.app.ui.screens.comments.CommentsController(kotlinx.coroutines.MainScope(), c, "dQw4w9WgXcQ")
        host {
            com.streamtube.app.ui.screens.comments.CommentsSection(
                ctrl, onLink = {}, progress = kotlinx.coroutines.flow.MutableStateFlow(com.streamtube.app.player.Progress(positionMs = 120_000)), onSeek = {},
            )
        }
        waitFor { ctrl.state.value.items.isNotEmpty() }
        settle(4000)
        shot("comments_top")
        assert(exists("Sign in to add a comment"))
        compose.onNode(hasText("Newest")).performClick()
        waitFor { ctrl.state.value.sort == com.streamtube.app.ui.screens.comments.CommentSort.Newest && ctrl.state.value.items.isNotEmpty() && !ctrl.state.value.loading }
        settle(3000)
        shot("comments_newest")
        compose.onNode(hasText("Timed")).performClick()
        waitFor { !ctrl.state.value.timedLoading }
        settle(2000)
        shot("comments_timed")
        val firstReplies = ctrl.state.value.items.firstOrNull { it.repliesToken != null }
        if (firstReplies != null) {
            ctrl.loadReplies(firstReplies)
            waitFor { ctrl.replies.value[firstReplies.id]?.items?.isNotEmpty() == true }
        }
    }

    @Test fun searchFiltersSheet() {
        host { SearchScreen("lofi hip hop") }
        waitFor { exists(" views") }
        compose.onNode(hasContentDescription("Search filters")).performClick()
        settle(1000)
        shot("search_filters")
        compose.onNode(hasText("This week")).performClick()
        compose.onNode(hasText("Apply")).performClick()
        waitFor { exists(" views") && !exists("This week") }
        settle(4000)
        shot("search_filtered")
    }

    @Test fun shortsLive() {
        host { com.streamtube.app.ui.screens.shorts.ShortsScreen(session = null) }
        waitFor(90_000) { exists("Comments") || exists("Couldn't") }
        settle(5000)
        shot("shorts")
        assert(!exists("Couldn't")) { "Shorts failed to load" }
        assert(!exists("Something went wrong")) { "A Short failed to open" }
    }

    /** The whole app: Home feed, tabs and navigation, and the watch page with a real video. */
    @Test fun appTour() {
        compose.setContent { StreamTubeRoot(c, hooks, emptyFlow(), emptyFlow(), emptyFlow()) }
        waitFor(120_000) { exists(" views") }
        settle(8000)
        shot("app_home")

        compose.onNode(hasText("Subscriptions") and !hasSetTextAction()).performClick()
        settle(1500)
        shot("app_subscriptions_empty")

        compose.onAllNodes(hasText("You")).onFirst().performClick()
        settle(1500)
        shot("app_you")

        compose.onAllNodes(hasText("Home")).onFirst().performClick()
        settle(1500)
        compose.onAllNodes(hasContentDescription("Search")).onFirst().performClick()
        settle(800)
        compose.onNode(hasSetTextAction()).performTextInput("never gonna give you up")
        settle(2500)
        shot("app_search_suggestions")
        compose.onNode(hasSetTextAction()).performImeAction()
        waitFor { exists("Rick Astley") }
        settle(5000)
        shot("app_search_results")

        compose.onAllNodes(hasText("Never Gonna Give You Up", substring = true, ignoreCase = true) and !hasSetTextAction()).onFirst().performClick()
        waitFor { exists("Subscribe") || exists("Subscribed") }
        settle(8000)
        shot("app_watch")

        compose.onAllNodes(hasContentDescription("Dislike")).onFirst().performClick()
        settle(1500)
        assert(exists("Remove dislike") || compose.onAllNodes(hasContentDescription("Remove dislike")).fetchSemanticsNodes().isNotEmpty())
        compose.onAllNodes(hasText("Comments")).onFirst().performClick()
        waitFor { exists("Newest") }
        settle(5000)
        shot("app_watch_comments")
    }
}

/** A light-theme pass over a couple of pages. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = PHONE_LIGHT)
class LightScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val c get() = ApplicationProvider.getApplicationContext<StreamTubeApp>().container
    private val hooks = object : ActivityHooks {
        override val isInPictureInPicture = false
        override fun setFullscreen(on: Boolean, portraitVideo: Boolean) {}
        override fun ensureMediaSession() {}
    }

    @org.junit.Before fun warmUp() = warmUpNativeGraphics()

    @Test fun homeLight() {
        compose.setContent { StreamTubeRoot(c, hooks, emptyFlow(), emptyFlow(), emptyFlow()) }
        compose.waitUntil(120_000) { compose.onAllNodes(hasText(" views", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        val end = System.currentTimeMillis() + 8000
        while (System.currentTimeMillis() < end) { compose.mainClock.advanceTimeBy(100); Thread.sleep(100) }
        compose.onRoot().captureRoboImage("screenshots/app_home_light.png")
    }
}
