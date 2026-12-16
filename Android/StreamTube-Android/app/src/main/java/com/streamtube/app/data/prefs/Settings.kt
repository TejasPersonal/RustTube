package com.streamtube.app.data.prefs

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** What SponsorBlock does with one category of segment. */
enum class SegmentAction(val label: String) {
    Skip("Skip automatically"),
    Ask("Show a skip button"),
    Show("Show in seek bar"),
    Off("Disable"),
}

enum class SbCategory(val key: String, val label: String, val description: String, val color: Long, val default: SegmentAction) {
    Sponsor("sponsor", "Sponsor", "Paid promotion, paid referrals and direct advertisements", 0xFF00D400, SegmentAction.Skip),
    SelfPromo("selfpromo", "Unpaid / self promotion", "Merchandise, donations, or information about who they collaborated with", 0xFFFFFF00, SegmentAction.Skip),
    Interaction("interaction", "Interaction reminder", "Reminders to like, subscribe or follow them in the middle of content", 0xFFCC00FF, SegmentAction.Skip),
    Intro("intro", "Intermission / intro animation", "An interval without actual content: a pause, a static frame, a repeating animation", 0xFF00FFFF, SegmentAction.Ask),
    Outro("outro", "Endcards / credits", "Credits or when the YouTube endcards appear", 0xFF0202ED, SegmentAction.Ask),
    Preview("preview", "Preview / recap", "A quick recap of previous episodes, or a preview of what's coming up", 0xFF008FD6, SegmentAction.Show),
    Filler("filler", "Filler tangent / jokes", "Tangential scenes added only for filler or humor", 0xFF7300FF, SegmentAction.Show),
    MusicOfftopic("music_offtopic", "Music: non-music section", "Only for use in music videos: parts not covered by another category", 0xFFFF9900, SegmentAction.Skip),
    Highlight("poi_highlight", "Highlight", "The part of the video most people are looking for", 0xFFFF1684, SegmentAction.Ask);

    companion object {
        fun of(key: String) = entries.firstOrNull { it.key == key }
    }
}

val ACCENTS = listOf(
    0xFFFF0033 to "Red",
    0xFF3EA6FF to "Blue",
    0xFF2BA640 to "Green",
    0xFFFFA000 to "Amber",
    0xFFAB47BC to "Purple",
    0xFF00BFA5 to "Teal",
    0xFFF0307E to "Pink",
)

@Immutable
data class AppSettings(
    // Appearance
    val theme: String = "system",
    val amoled: Boolean = false,
    val dynamicColor: Boolean = false,
    val accent: Long = 0xFFFF0033,
    val roundedThumbnails: Boolean = true,
    val startPage: String = "home",
    val gridColumns: Int = 0,
    val showNavLabels: Boolean = true,
    val region: String = "",
    val contentLanguage: String = "",
    // Feed & layout
    val homeFeed: String = "foryou",
    val hideShorts: Boolean = false,
    val hideLive: Boolean = false,
    val hideUpcoming: Boolean = false,
    val hideWatched: Boolean = false,
    val hideChannelAvatars: Boolean = false,
    val hideViewCounts: Boolean = false,
    val hideSubscriberCounts: Boolean = false,
    val hideExplore: Boolean = false,
    val hideShortsNavButton: Boolean = false,
    val hideComments: Boolean = false,
    val hideRelated: Boolean = false,
    val hideDescription: Boolean = false,
    val hideChapters: Boolean = false,
    val blockedKeywords: Set<String> = emptySet(),
    /** Videos the user disliked (kept on the device; sent to YouTube too when signed in). */
    val dislikedVideos: Set<String> = emptySet(),
    /** Videos marked "Not interested": kept out of every feed. */
    val notInterested: Set<String> = emptySet(),
    // Player
    val qualityWifi: Int = 0,
    val qualityMobile: Int = 480,
    val rememberQuality: Boolean = false,
    val lastQuality: Int = 0,
    val preferredCodec: String = "auto",
    val audioOnly: Boolean = false,
    val defaultSpeed: Float = 1f,
    val rememberSpeedPerChannel: Boolean = false,
    val autoplayNext: Boolean = true,
    val showEndScreens: Boolean = true,
    val loop: Boolean = false,
    val resumePlayback: Boolean = true,
    val backgroundPlay: Boolean = true,
    val autoPip: Boolean = true,
    val doubleTapSeekSec: Int = 10,
    val holdForSpeed: Boolean = true,
    val holdSpeed: Float = 2f,
    val forceOriginalAudio: Boolean = true,
    val captionsByDefault: Boolean = false,
    val captionLanguage: String = "",
    val captionScale: Float = 1f,
    val captionBackground: Boolean = true,
    val seekbarThumbnails: Boolean = true,
    val seekbarChapters: Boolean = true,
    val rotateToFullscreen: Boolean = true,
    val controlsTimeoutSec: Int = 3,
    val showTitleInPlayer: Boolean = true,
    val miniPlayerStyle: String = "classic",
    // Swipe controls
    val swipeBrightness: Boolean = true,
    val swipeVolume: Boolean = true,
    val swipeToDismissFullscreen: Boolean = true,
    // Shorts
    val shortsAutoAdvance: Boolean = false,
    val shortsFullscreen: Boolean = false,
    val shortsInRegularPlayer: Boolean = false,
    // SponsorBlock
    val sbEnabled: Boolean = true,
    val sbActions: Map<String, SegmentAction> = SbCategory.entries.associate { it.key to it.default },
    val sbShowToast: Boolean = true,
    val sbMinDuration: Float = 0f,
    val sbServer: String = "https://sponsor.ajay.app",
    val sbUserId: String = "",
    // Return YouTube Dislike
    val rydEnabled: Boolean = true,
    val rydPercentage: Boolean = false,
    val rydShorts: Boolean = true,
    // DeArrow
    val daTitles: Boolean = false,
    val daThumbnails: Boolean = false,
    val daServer: String = "https://sponsor.ajay.app",
    val daThumbServer: String = "https://dearrow-thumb.ajay.app",
    // Downloads
    val dlQuality: Int = 720,
    val dlAudioOnly: Boolean = false,
    val dlWifiOnly: Boolean = false,
    val dlPublicFolder: Boolean = true,
    // History & privacy
    val saveWatchHistory: Boolean = true,
    val saveSearchHistory: Boolean = true,
    // Network
    val ipv4Only: Boolean = false,
    val proxyType: String = "none",
    val proxyHost: String = "",
    val proxyPort: Int = 0,
    // Updates
    val checkUpdates: Boolean = true,
    val deleteApkAfterInstall: Boolean = true,
) {
    fun sbAction(c: SbCategory): SegmentAction = sbActions[c.key] ?: c.default
}

object K {
    val theme = stringPreferencesKey("theme")
    val amoled = booleanPreferencesKey("amoled")
    val dynamicColor = booleanPreferencesKey("dynamic_color")
    val accent = longPreferencesKey("accent")
    val roundedThumbnails = booleanPreferencesKey("rounded_thumbnails")
    val startPage = stringPreferencesKey("start_page")
    val gridColumns = intPreferencesKey("grid_columns")
    val showNavLabels = booleanPreferencesKey("show_nav_labels")
    val region = stringPreferencesKey("region")
    val contentLanguage = stringPreferencesKey("content_language")
    val homeFeed = stringPreferencesKey("home_feed")
    val hideShorts = booleanPreferencesKey("hide_shorts")
    val hideLive = booleanPreferencesKey("hide_live")
    val hideUpcoming = booleanPreferencesKey("hide_upcoming")
    val hideWatched = booleanPreferencesKey("hide_watched")
    val hideChannelAvatars = booleanPreferencesKey("hide_channel_avatars")
    val hideViewCounts = booleanPreferencesKey("hide_view_counts")
    val hideSubscriberCounts = booleanPreferencesKey("hide_subscriber_counts")
    val hideExplore = booleanPreferencesKey("hide_explore")
    val hideShortsNavButton = booleanPreferencesKey("hide_shorts_nav")
    val hideComments = booleanPreferencesKey("hide_comments")
    val hideRelated = booleanPreferencesKey("hide_related")
    val hideDescription = booleanPreferencesKey("hide_description")
    val hideChapters = booleanPreferencesKey("hide_chapters")
    val blockedKeywords = stringSetPreferencesKey("blocked_keywords")
    val dislikedVideos = stringSetPreferencesKey("disliked_videos")
    val notInterested = stringSetPreferencesKey("not_interested")
    val qualityWifi = intPreferencesKey("quality_wifi")
    val qualityMobile = intPreferencesKey("quality_mobile")
    val rememberQuality = booleanPreferencesKey("remember_quality")
    val lastQuality = intPreferencesKey("last_quality")
    val preferredCodec = stringPreferencesKey("preferred_codec")
    val audioOnly = booleanPreferencesKey("audio_only")
    val defaultSpeed = floatPreferencesKey("default_speed")
    val rememberSpeedPerChannel = booleanPreferencesKey("remember_speed_channel")
    val autoplayNext = booleanPreferencesKey("autoplay_next")
    val showEndScreens = booleanPreferencesKey("show_end_screens")
    val loop = booleanPreferencesKey("loop")
    val resumePlayback = booleanPreferencesKey("resume_playback")
    val backgroundPlay = booleanPreferencesKey("background_play")
    val autoPip = booleanPreferencesKey("auto_pip")
    val doubleTapSeekSec = intPreferencesKey("double_tap_seek")
    val holdForSpeed = booleanPreferencesKey("hold_for_speed")
    val holdSpeed = floatPreferencesKey("hold_speed")
    val forceOriginalAudio = booleanPreferencesKey("force_original_audio")
    val captionsByDefault = booleanPreferencesKey("captions_default")
    val captionLanguage = stringPreferencesKey("caption_language")
    val captionScale = floatPreferencesKey("caption_scale")
    val captionBackground = booleanPreferencesKey("caption_background")
    val seekbarThumbnails = booleanPreferencesKey("seekbar_thumbnails")
    val seekbarChapters = booleanPreferencesKey("seekbar_chapters")
    val rotateToFullscreen = booleanPreferencesKey("rotate_fullscreen")
    val controlsTimeoutSec = intPreferencesKey("controls_timeout")
    val showTitleInPlayer = booleanPreferencesKey("show_title_player")
    val miniPlayerStyle = stringPreferencesKey("mini_player_style")
    val swipeBrightness = booleanPreferencesKey("swipe_brightness")
    val swipeVolume = booleanPreferencesKey("swipe_volume")
    val swipeToDismissFullscreen = booleanPreferencesKey("swipe_dismiss_fullscreen")
    val shortsAutoAdvance = booleanPreferencesKey("shorts_auto_advance")
    val shortsFullscreen = booleanPreferencesKey("shorts_fullscreen")
    val shortsInRegularPlayer = booleanPreferencesKey("shorts_regular_player")
    val sbEnabled = booleanPreferencesKey("sb_enabled")
    val sbActions = stringPreferencesKey("sb_actions")
    val sbShowToast = booleanPreferencesKey("sb_toast")
    val sbMinDuration = floatPreferencesKey("sb_min_duration")
    val sbServer = stringPreferencesKey("sb_server")
    val sbUserId = stringPreferencesKey("sb_user_id")
    val rydEnabled = booleanPreferencesKey("ryd_enabled")
    val rydPercentage = booleanPreferencesKey("ryd_percentage")
    val rydShorts = booleanPreferencesKey("ryd_shorts")
    val daTitles = booleanPreferencesKey("da_titles")
    val daThumbnails = booleanPreferencesKey("da_thumbnails")
    val daServer = stringPreferencesKey("da_server")
    val daThumbServer = stringPreferencesKey("da_thumb_server")
    val dlQuality = intPreferencesKey("dl_quality")
    val dlAudioOnly = booleanPreferencesKey("dl_audio_only")
    val dlWifiOnly = booleanPreferencesKey("dl_wifi_only")
    val dlPublicFolder = booleanPreferencesKey("dl_public_folder")
    val saveWatchHistory = booleanPreferencesKey("save_watch_history")
    val saveSearchHistory = booleanPreferencesKey("save_search_history")
    val ipv4Only = booleanPreferencesKey("ipv4_only")
    val proxyType = stringPreferencesKey("proxy_type")
    val proxyHost = stringPreferencesKey("proxy_host")
    val proxyPort = intPreferencesKey("proxy_port")
    val checkUpdates = booleanPreferencesKey("check_updates")
    val deleteApkAfterInstall = booleanPreferencesKey("delete_apk_after_install")
    fun speedFor(channelUrl: String) = floatPreferencesKey("speed:" + channelUrl.substringAfterLast('/'))
}

fun encodeSbActions(m: Map<String, SegmentAction>) = m.entries.joinToString(",") { "${it.key}:${it.value.name}" }

fun decodeSbActions(s: String?): Map<String, SegmentAction> {
    val base = SbCategory.entries.associate { it.key to it.default }.toMutableMap()
    s?.split(',')?.forEach { pair ->
        val k = pair.substringBefore(':')
        val v = runCatching { SegmentAction.valueOf(pair.substringAfter(':')) }.getOrNull()
        if (v != null && k.isNotBlank()) base[k] = v
    }
    return base
}

fun Preferences.toSettings(): AppSettings {
    val d = AppSettings()
    return AppSettings(
        theme = this[K.theme] ?: d.theme,
        amoled = this[K.amoled] ?: d.amoled,
        dynamicColor = this[K.dynamicColor] ?: d.dynamicColor,
        accent = this[K.accent] ?: d.accent,
        roundedThumbnails = this[K.roundedThumbnails] ?: d.roundedThumbnails,
        startPage = this[K.startPage] ?: d.startPage,
        gridColumns = this[K.gridColumns] ?: d.gridColumns,
        showNavLabels = this[K.showNavLabels] ?: d.showNavLabels,
        region = this[K.region] ?: d.region,
        contentLanguage = this[K.contentLanguage] ?: d.contentLanguage,
        homeFeed = this[K.homeFeed] ?: d.homeFeed,
        hideShorts = this[K.hideShorts] ?: d.hideShorts,
        hideLive = this[K.hideLive] ?: d.hideLive,
        hideUpcoming = this[K.hideUpcoming] ?: d.hideUpcoming,
        hideWatched = this[K.hideWatched] ?: d.hideWatched,
        hideChannelAvatars = this[K.hideChannelAvatars] ?: d.hideChannelAvatars,
        hideViewCounts = this[K.hideViewCounts] ?: d.hideViewCounts,
        hideSubscriberCounts = this[K.hideSubscriberCounts] ?: d.hideSubscriberCounts,
        hideExplore = this[K.hideExplore] ?: d.hideExplore,
        hideShortsNavButton = this[K.hideShortsNavButton] ?: d.hideShortsNavButton,
        hideComments = this[K.hideComments] ?: d.hideComments,
        hideRelated = this[K.hideRelated] ?: d.hideRelated,
        hideDescription = this[K.hideDescription] ?: d.hideDescription,
        hideChapters = this[K.hideChapters] ?: d.hideChapters,
        blockedKeywords = this[K.blockedKeywords] ?: d.blockedKeywords,
        dislikedVideos = this[K.dislikedVideos] ?: d.dislikedVideos,
        notInterested = this[K.notInterested] ?: d.notInterested,
        qualityWifi = this[K.qualityWifi] ?: d.qualityWifi,
        qualityMobile = this[K.qualityMobile] ?: d.qualityMobile,
        rememberQuality = this[K.rememberQuality] ?: d.rememberQuality,
        lastQuality = this[K.lastQuality] ?: d.lastQuality,
        preferredCodec = this[K.preferredCodec] ?: d.preferredCodec,
        audioOnly = this[K.audioOnly] ?: d.audioOnly,
        defaultSpeed = this[K.defaultSpeed] ?: d.defaultSpeed,
        rememberSpeedPerChannel = this[K.rememberSpeedPerChannel] ?: d.rememberSpeedPerChannel,
        autoplayNext = this[K.autoplayNext] ?: d.autoplayNext,
        showEndScreens = this[K.showEndScreens] ?: d.showEndScreens,
        loop = this[K.loop] ?: d.loop,
        resumePlayback = this[K.resumePlayback] ?: d.resumePlayback,
        backgroundPlay = this[K.backgroundPlay] ?: d.backgroundPlay,
        autoPip = this[K.autoPip] ?: d.autoPip,
        doubleTapSeekSec = this[K.doubleTapSeekSec] ?: d.doubleTapSeekSec,
        holdForSpeed = this[K.holdForSpeed] ?: d.holdForSpeed,
        holdSpeed = this[K.holdSpeed] ?: d.holdSpeed,
        forceOriginalAudio = this[K.forceOriginalAudio] ?: d.forceOriginalAudio,
        captionsByDefault = this[K.captionsByDefault] ?: d.captionsByDefault,
        captionLanguage = this[K.captionLanguage] ?: d.captionLanguage,
        captionScale = this[K.captionScale] ?: d.captionScale,
        captionBackground = this[K.captionBackground] ?: d.captionBackground,
        seekbarThumbnails = this[K.seekbarThumbnails] ?: d.seekbarThumbnails,
        seekbarChapters = this[K.seekbarChapters] ?: d.seekbarChapters,
        rotateToFullscreen = this[K.rotateToFullscreen] ?: d.rotateToFullscreen,
        controlsTimeoutSec = this[K.controlsTimeoutSec] ?: d.controlsTimeoutSec,
        showTitleInPlayer = this[K.showTitleInPlayer] ?: d.showTitleInPlayer,
        miniPlayerStyle = this[K.miniPlayerStyle] ?: d.miniPlayerStyle,
        swipeBrightness = this[K.swipeBrightness] ?: d.swipeBrightness,
        swipeVolume = this[K.swipeVolume] ?: d.swipeVolume,
        swipeToDismissFullscreen = this[K.swipeToDismissFullscreen] ?: d.swipeToDismissFullscreen,
        shortsAutoAdvance = this[K.shortsAutoAdvance] ?: d.shortsAutoAdvance,
        shortsFullscreen = this[K.shortsFullscreen] ?: d.shortsFullscreen,
        shortsInRegularPlayer = this[K.shortsInRegularPlayer] ?: d.shortsInRegularPlayer,
        sbEnabled = this[K.sbEnabled] ?: d.sbEnabled,
        sbActions = decodeSbActions(this[K.sbActions]),
        sbShowToast = this[K.sbShowToast] ?: d.sbShowToast,
        sbMinDuration = this[K.sbMinDuration] ?: d.sbMinDuration,
        sbServer = this[K.sbServer] ?: d.sbServer,
        sbUserId = this[K.sbUserId] ?: d.sbUserId,
        rydEnabled = this[K.rydEnabled] ?: d.rydEnabled,
        rydPercentage = this[K.rydPercentage] ?: d.rydPercentage,
        rydShorts = this[K.rydShorts] ?: d.rydShorts,
        daTitles = this[K.daTitles] ?: d.daTitles,
        daThumbnails = this[K.daThumbnails] ?: d.daThumbnails,
        daServer = this[K.daServer] ?: d.daServer,
        daThumbServer = this[K.daThumbServer] ?: d.daThumbServer,
        dlQuality = this[K.dlQuality] ?: d.dlQuality,
        dlAudioOnly = this[K.dlAudioOnly] ?: d.dlAudioOnly,
        dlWifiOnly = this[K.dlWifiOnly] ?: d.dlWifiOnly,
        dlPublicFolder = this[K.dlPublicFolder] ?: d.dlPublicFolder,
        saveWatchHistory = this[K.saveWatchHistory] ?: d.saveWatchHistory,
        saveSearchHistory = this[K.saveSearchHistory] ?: d.saveSearchHistory,
        ipv4Only = this[K.ipv4Only] ?: d.ipv4Only,
        proxyType = this[K.proxyType] ?: d.proxyType,
        proxyHost = this[K.proxyHost] ?: d.proxyHost,
        proxyPort = this[K.proxyPort] ?: d.proxyPort,
        checkUpdates = this[K.checkUpdates] ?: d.checkUpdates,
        deleteApkAfterInstall = this[K.deleteApkAfterInstall] ?: d.deleteApkAfterInstall,
    )
}

class SettingsRepository(private val context: Context, scope: CoroutineScope) {
    private val store get() = context.dataStore

    /** Read once at start so the first frame already has the right theme. */
    private val initial: AppSettings = runBlocking { store.data.first().toSettings() }

    val settings: StateFlow<AppSettings> =
        store.data.map { it.toSettings() }.stateIn(scope, SharingStarted.Eagerly, initial)

    val current: AppSettings get() = settings.value

    suspend fun <T> set(key: Preferences.Key<T>, value: T) {
        store.edit { it[key] = value }
    }

    suspend fun edit(block: (MutablePreferences) -> Unit) {
        store.edit { block(it) }
    }

    suspend fun setSbAction(category: SbCategory, action: SegmentAction) {
        val m = current.sbActions.toMutableMap().apply { put(category.key, action) }
        set(K.sbActions, encodeSbActions(m))
    }

    suspend fun channelSpeed(channelUrl: String): Float? = store.data.first()[K.speedFor(channelUrl)]

    suspend fun setChannelSpeed(channelUrl: String, speed: Float) = set(K.speedFor(channelUrl), speed)

    suspend fun resetAll() {
        store.edit { it.clear() }
    }

    /** All stored preferences, for a full backup. */
    suspend fun snapshot(): Map<String, Any> = store.data.first().asMap().mapKeys { it.key.name }

    suspend fun restore(values: Map<String, Any?>) {
        store.edit { prefs ->
            for ((name, v) in values) {
                when (v) {
                    is Boolean -> prefs[booleanPreferencesKey(name)] = v
                    is Int -> prefs[intPreferencesKey(name)] = v
                    is Long -> prefs[longPreferencesKey(name)] = v
                    is Float -> prefs[floatPreferencesKey(name)] = v
                    is String -> prefs[stringPreferencesKey(name)] = v
                    is Set<*> -> prefs[stringSetPreferencesKey(name)] = v.filterIsInstance<String>().toSet()
                }
            }
        }
    }
}
