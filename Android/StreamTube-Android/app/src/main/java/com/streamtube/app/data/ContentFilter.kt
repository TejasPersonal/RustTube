package com.streamtube.app.data

import com.streamtube.app.data.model.ContentItem
import com.streamtube.app.data.model.VideoItem
import com.streamtube.app.data.prefs.AppSettings

/**
 * Applies the content filters from Settings (hidden Shorts/live/upcoming/watched videos,
 * blocked channels, blocked keywords and videos marked Not interested) to any list shown in a feed.
 */
class ContentFilter(
    private val settings: AppSettings,
    private val blockedChannels: Set<String>,
    private val watched: Set<String>,
) {
    private val keywords = settings.blockedKeywords.map { it.trim().lowercase() }.filter { it.isNotEmpty() }

    fun allows(item: ContentItem, allowShorts: Boolean = false): Boolean = when (item) {
        is VideoItem -> allowsVideo(item, allowShorts)
        is com.streamtube.app.data.model.ChannelItem -> item.url !in blockedChannels
        is com.streamtube.app.data.model.PlaylistItem -> keywords.none { item.name.lowercase().contains(it) }
    }

    fun allowsVideo(v: VideoItem, allowShorts: Boolean = false): Boolean {
        if (v.channelUrl.isNotEmpty() && v.channelUrl in blockedChannels) return false
        if (v.id in settings.notInterested) return false
        if (!allowShorts && settings.hideShorts && v.isShort) return false
        if (settings.hideLive && v.isLive) return false
        if (settings.hideUpcoming && v.isUpcoming) return false
        if (settings.hideWatched && v.id in watched) return false
        if (keywords.isNotEmpty()) {
            val t = v.title.lowercase()
            val c = v.channelName.lowercase()
            if (keywords.any { t.contains(it) || c.contains(it) }) return false
        }
        return true
    }

    fun <T : ContentItem> apply(items: List<T>, allowShorts: Boolean = false): List<T> = items.filter { allows(it, allowShorts) }
}
