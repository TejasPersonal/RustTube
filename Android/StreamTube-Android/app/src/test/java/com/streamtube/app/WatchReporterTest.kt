package com.streamtube.app

import com.streamtube.app.data.account.Tracking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The watch history pings: URLs only to YouTube, fields replaced not repeated, stretches after a seek. */
class WatchReporterTest {
    @Test fun statsUrls() {
        assertEquals(
            "https://www.youtube.com/api/stats/watchtime?docid=a&cmt=1.5&ver=2",
            Tracking.statsUrl("https://www.youtube.com/api/stats/watchtime?docid=a&cmt=0", listOf("cmt" to "1.5", "ver" to "2")),
        )
        assertEquals("https://www.youtube.com/api/stats/playback?x=1", Tracking.www("https://s.youtube.com/api/stats/playback?x=1"))
        assertTrue(Tracking.isYouTube("https://www.youtube.com/api/stats/x") && Tracking.isYouTube("https://youtube.com/x"))
        assertFalse(Tracking.isYouTube("https://evil.com/?youtube.com"))
        assertFalse(Tracking.isYouTube("http://www.youtube.com/"))
        assertFalse(Tracking.isYouTube("https://youtube.com.evil.com/"))
    }

    @Test fun nonce() {
        val a = Tracking.cpn()
        assertTrue(a, a.length == 16 && a.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        assertNotEquals(a, Tracking.cpn())
    }

    @Test fun watchtimeStretches() {
        val f = Tracking.watchtimeFields(Tracking.Report(cmt = 30.0, st = 20.0, playing = true, rt = 12.4)).toMap()
        assertEquals("20.000", f["st"]); assertEquals("30.000", f["et"]); assertEquals("playing", f["state"]); assertEquals("12", f["rtn"])
        assertFalse(f.containsKey("final"))
        // A jump back, or far ahead, starts a new stretch where playback is now.
        assertEquals("5.000", Tracking.watchtimeFields(Tracking.Report(cmt = 5.0, st = 20.0, playing = false, rt = 0.2)).toMap()["st"])
        assertEquals("500.000", Tracking.watchtimeFields(Tracking.Report(cmt = 500.0, st = 20.0, playing = true, rt = 30.0)).toMap()["st"])
        val last = Tracking.watchtimeFields(Tracking.Report(cmt = 40.0, st = 30.0, playing = false, rt = 50.0, last = true)).toMap()
        assertEquals("1", last["final"]); assertEquals("paused", last["state"])
    }
}
