package com.streamtube.app

import com.streamtube.app.data.ContentFilter
import com.streamtube.app.data.backup.SubscriptionFormats
import com.streamtube.app.data.db.Subscription
import com.streamtube.app.data.model.VideoItem
import com.streamtube.app.data.prefs.AppSettings
import com.streamtube.app.data.prefs.SbCategory
import com.streamtube.app.data.prefs.SegmentAction
import com.streamtube.app.data.prefs.decodeSbActions
import com.streamtube.app.data.prefs.encodeSbActions
import com.streamtube.app.ui.components.parseTimestamp
import com.streamtube.app.ui.screens.library.dayLabel
import com.streamtube.app.util.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate
import java.time.ZoneId

/** Pure logic: formats, filters, settings encoding and subscription file formats. */
@RunWith(RobolectricTestRunner::class)
class LogicTest {
    private val id1 = "UCXuqSBlHAE6Xw-yeJA0Tunw"
    private val id2 = "UC-lHJZR3Gqxm24_Vd_AJ5Yw"

    @Test fun formatting() {
        assertEquals("1.2M", Format.compact(1_234_567))
        assertEquals("999", Format.compact(999))
        assertEquals("3:05", Format.duration(185))
        assertEquals("1:01:01", Format.duration(3661))
        assertEquals("0:00", Format.position(0))
        assertEquals("a • b", Format.meta("a", null, "", "b"))
    }

    @Test fun timestamps() {
        assertEquals(65L, parseTimestamp("1:05"))
        assertEquals(3723L, parseTimestamp("1:02:03"))
    }

    @Test fun sponsorBlockActionsRoundTrip() {
        val m = SbCategory.entries.associate { it.key to SegmentAction.Ask }.toMutableMap()
        m["sponsor"] = SegmentAction.Off
        val back = decodeSbActions(encodeSbActions(m))
        assertEquals(SegmentAction.Off, back["sponsor"])
        assertEquals(SegmentAction.Ask, back["intro"])
        // Missing or broken entries fall back to the defaults.
        assertEquals(SbCategory.Sponsor.default, decodeSbActions("garbage")["sponsor"])
    }

    @Test fun contentFilter() {
        val s = AppSettings(hideShorts = true, hideWatched = true, blockedKeywords = setOf("Reaction"))
        val f = ContentFilter(s, setOf("https://www.youtube.com/channel/blocked"), setOf("watched"))
        val ok = VideoItem("a", "Normal video", channelUrl = "x")
        assertTrue(f.allowsVideo(ok))
        assertFalse(f.allowsVideo(ok.copy(isShort = true)))
        assertTrue(f.allowsVideo(ok.copy(isShort = true), allowShorts = true))
        assertFalse(f.allowsVideo(ok.copy(id = "watched")))
        assertFalse(f.allowsVideo(ok.copy(title = "My reaction to this")))
        assertFalse(f.allowsVideo(ok.copy(channelUrl = "https://www.youtube.com/channel/blocked")))
    }

    @Test fun notInterestedVideosStayOutOfFeeds() {
        val f = ContentFilter(AppSettings(notInterested = setOf("gone")), emptySet(), emptySet())
        assertFalse(f.allowsVideo(VideoItem("gone", "Marked")))
        assertTrue(f.allowsVideo(VideoItem("kept", "Not marked")))
    }

    @Test fun historyDayLabels() {
        val today = LocalDate.of(2026, 3, 18)
        fun ms(d: LocalDate) = d.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals("Today", dayLabel(ms(today), today))
        assertEquals("Yesterday", dayLabel(ms(today.minusDays(1)), today))
        assertEquals("Monday", dayLabel(ms(LocalDate.of(2026, 3, 16)), today))
        assertEquals("Jan 2", dayLabel(ms(LocalDate.of(2026, 1, 2)), today))
        assertEquals("Dec 31, 2025", dayLabel(ms(LocalDate.of(2025, 12, 31)), today))
    }

    private val subs = listOf(
        Subscription(SubscriptionFormats.channelUrl(id1), id1, "Marques Brownlee", null),
        Subscription(SubscriptionFormats.channelUrl(id2), id2, "Tom, \"Scott\" & Co", null),
    )

    @Test fun newPipeRoundTrip() {
        val text = SubscriptionFormats.toNewPipe(subs)
        assertEquals(SubscriptionFormats.Format.NewPipe, SubscriptionFormats.detect(text))
        assertEquals(subs.map { it.channelId to it.name }, SubscriptionFormats.parse(text, SubscriptionFormats.Format.NewPipe).map { it.channelId to it.name })
    }

    @Test fun opmlRoundTrip() {
        val text = SubscriptionFormats.toOpml(subs)
        assertEquals(SubscriptionFormats.Format.Opml, SubscriptionFormats.detect(text))
        assertEquals(subs.map { it.channelId to it.name }, SubscriptionFormats.parse(text, SubscriptionFormats.Format.Opml).map { it.channelId to it.name })
    }

    @Test fun takeoutRoundTrip() {
        val text = SubscriptionFormats.toTakeoutCsv(subs)
        assertEquals(SubscriptionFormats.Format.Takeout, SubscriptionFormats.detect(text))
        assertEquals(subs.map { it.channelId to it.name }, SubscriptionFormats.parse(text, SubscriptionFormats.Format.Takeout).map { it.channelId to it.name })
    }

    @Test fun realTakeoutFile() {
        // Exactly what Google Takeout writes, including the BOM and Windows line endings.
        val text = "﻿Channel Id,Channel Url,Channel Title\r\n$id1,http://www.youtube.com/channel/$id1,Marques Brownlee\r\n\r\n"
        val parsed = SubscriptionFormats.parse(text, SubscriptionFormats.detect(text)!!)
        assertEquals(listOf(id1 to "Marques Brownlee"), parsed.map { it.channelId to it.name.trim() })
    }

    @Test fun freeTubeProfiles() {
        val text = """{"name":"All Channels","bgColor":"#000","textColor":"#fff","subscriptions":[{"id":"$id1","name":"MKBHD","thumbnail":"https://yt3.ggpht.com/a.jpg"},{"id":"$id2","name":"Tom"}],"_id":"allChannels"}
{"name":"Tech","subscriptions":[{"id":"$id1","name":"MKBHD"}],"_id":"x1"}
"""
        assertEquals(SubscriptionFormats.Format.FreeTube, SubscriptionFormats.detect(text))
        val parsed = SubscriptionFormats.parse(text, SubscriptionFormats.Format.FreeTube)
        assertEquals(listOf(id1, id2), parsed.map { it.channelId })
        assertEquals("https://yt3.ggpht.com/a.jpg", parsed.first().avatar)
    }

    @Test fun newPipeIgnoresOtherServices() {
        val text = """{"app_version":"0.27.0","app_version_int":1001,"subscriptions":[
            {"service_id":0,"url":"https://www.youtube.com/channel/$id1","name":"A"},
            {"service_id":1,"url":"https://soundcloud.com/someone","name":"B"}]}"""
        assertEquals(listOf(id1), SubscriptionFormats.parse(text, SubscriptionFormats.detect(text)!!).map { it.channelId })
    }
}
