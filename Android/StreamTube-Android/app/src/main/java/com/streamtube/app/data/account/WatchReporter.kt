package com.streamtube.app.data.account

import android.util.Log
import com.streamtube.app.data.innertube.InnerTube
import com.streamtube.app.data.innertube.J
import com.streamtube.app.data.net.Http
import com.streamtube.app.data.prefs.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.SecureRandom
import java.util.Locale

/**
 * Reports what the TV sign-in's account watches to its YouTube watch history, as the desktop
 * app does: the TV client's player response, asked for as the account, carries the
 * `playbackTracking` URLs; a playback ping at the start, then watchtime pings at 10, 20 and
 * 30 seconds and every 40 seconds after, and on pause and when the video is left.
 *
 * Only while signed in with the TV sign-in and Settings › History & privacy › Save watch
 * history is on. The pings go out one after another, in order.
 */
class WatchReporter(
    private val account: AccountRepository,
    private val settings: SettingsRepository,
    scope: CoroutineScope,
) {
    private val queue = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    private var videoId: String? = null
    private var tracker: Tracking.Tracker? = null
    private var startedAt = 0.0
    private var lastPing = 0.0
    /** Where the stretch since the last report began. */
    private var from = 0.0
    private var pings = 0
    private var playing = true

    init {
        scope.launch {
            for (work in queue) {
                try {
                    work()
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    // Never the exception itself: it can carry details of a signed-in request.
                    Log.w(TAG, "watch history report failed (${e::class.java.simpleName})")
                }
            }
        }
    }

    private val enabled: Boolean get() = settings.current.saveWatchHistory && account.tv.value != null

    /** A video started playing at [position] seconds. */
    fun begin(id: String, position: Double, length: Double) {
        if (videoId == id) return
        finish(null)
        videoId = id
        if (!enabled) return
        startedAt = now()
        lastPing = startedAt
        from = position
        pings = 0
        playing = true
        enqueue {
            val auth = account.tvAuth() ?: return@enqueue
            val t = Tracking.start(auth.token, id, position, length)
            if (videoId == id) tracker = t
        }
    }

    /** Where playback is: reports when one is due, or when it paused or went on again. */
    fun progress(position: Double, playing: Boolean) {
        val t = tracker ?: return
        if (!position.isFinite() || position < 0 || !enabled) return
        val every = if (pings < 3) 10 else 40
        if (playing != this.playing || (playing && now() - lastPing >= every)) report(t, position, playing, last = false)
    }

    /** A seek: the next stretch starts at the new spot. */
    fun seeked(position: Double) {
        if (position.isFinite() && position >= 0) from = position
    }

    /** The video is left (another one, the end, or the player closed): the last report. */
    fun finish(position: Double?) {
        val t = tracker
        if (position != null && t != null && position.isFinite() && position >= 0 && enabled) report(t, position, playing = false, last = true)
        tracker = null
        videoId = null
    }

    private fun report(t: Tracking.Tracker, cmt: Double, playing: Boolean, last: Boolean) {
        val r = Tracking.Report(cmt = cmt, st = from, playing = playing, rt = now() - startedAt, last = last)
        from = cmt
        lastPing = now()
        pings++
        this.playing = playing
        enqueue {
            val auth = account.tvAuth() ?: return@enqueue
            Tracking.report(auth.token, t, r)
        }
    }

    /** No more reports: the ones already queued still go out. */
    fun close() {
        queue.close()
    }

    private fun enqueue(work: suspend () -> Unit) {
        queue.trySend(work)
    }

    private fun now() = System.nanoTime() / 1e9

    private companion object {
        const val TAG = "WatchReporter"
    }
}

/** The requests behind [WatchReporter] (port of the iOS core's `tracking.rs`). */
internal object Tracking {
    // The desktop app's TV5 client: the one the pings claim to be.
    const val TV5_VERSION = "5.20251120"
    const val TV5_UA = "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1"

    /** One playback being reported. [cpn] is the same for every ping of it. */
    data class Tracker(val videoId: String, val playback: String, val watchtime: String, val cpn: String, val len: Double)

    /** The stretch watched since the last report: from [st] to [cmt], [rt] seconds after the start. */
    data class Report(val cmt: Double, val st: Double, val playing: Boolean, val rt: Double, val last: Boolean = false)

    private val random = SecureRandom()
    private const val CPN_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    /** A fresh client playback nonce: 16 of YouTube's URL-safe base64 characters. */
    fun cpn(): String = buildString { repeat(16) { append(CPN_CHARS[random.nextInt(64)]) } }

    /** Tracking URLs come back on `s.youtube.com`; the pings go to `www`, which answers the same. */
    fun www(url: String): String = if (url.startsWith("https://s.youtube.com/")) "https://www.youtube.com/" + url.removePrefix("https://s.youtube.com/") else url

    /** `https://youtube.com/…` or `https://<anything>.youtube.com/…` only: a ping carries the account's token. */
    fun isYouTube(url: String): Boolean {
        if (!url.startsWith("https://")) return false
        val host = url.removePrefix("https://").split('/', '?').first()
        return host == "youtube.com" || host.endsWith(".youtube.com")
    }

    /** [base] with [fields] added; a field already in it is replaced, never repeated. */
    fun statsUrl(base: String, fields: List<Pair<String, String>>): String {
        val path = base.substringBefore('?')
        val pairs = base.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
            .map { it.substringBefore('=') to it.substringAfter('=', "") }.toMutableList()
        for ((k, v) in fields) {
            val i = pairs.indexOfFirst { it.first == k }
            if (i >= 0) pairs[i] = k to v else pairs += k to v
        }
        return path + "?" + pairs.joinToString("&") { "${it.first}=${it.second}" }
    }

    /** Gets the tracking URLs as the account and sends the playback ping. [len]: the length the app knows. */
    suspend fun start(token: String, videoId: String, position: Double, len: Double): Tracker {
        val r = tvPlayer(token, videoId)
        fun url(k: String) = J.s(r, "/playbackTracking/$k/baseUrl")?.let(::www)
        val status = J.s(r, "/playabilityStatus/status").orEmpty()
        val t = Tracker(
            videoId = videoId,
            playback = url("videostatsPlaybackUrl") ?: throw IOException("no playback tracking ($status)"),
            watchtime = url("videostatsWatchtimeUrl") ?: throw IOException("no watchtime tracking ($status)"),
            cpn = cpn(),
            len = J.s(r, "/videoDetails/lengthSeconds")?.toDoubleOrNull()?.takeIf { it > 0 } ?: len,
        )
        ping(token, t, t.playback, 0.0, listOf("cmt" to f3(position), "rtn" to "0", "state" to "playing"))
        return t
    }

    /** Reports the stretch watched since the last report. */
    suspend fun report(token: String, t: Tracker, r: Report) {
        ping(token, t, t.watchtime, r.rt, watchtimeFields(r))
    }

    fun watchtimeFields(r: Report): List<Pair<String, String>> {
        // A jump (seek) starts a new stretch at the new spot.
        val st = if (r.cmt >= r.st && r.cmt - r.st < 120) r.st else r.cmt
        val rtn = String.format(Locale.US, "%.0f", maxOf(r.rt, 1.0))
        return buildList {
            add("cmt" to f3(r.cmt)); add("st" to f3(st)); add("et" to f3(r.cmt))
            add("state" to if (r.playing) "playing" else "paused")
            add("rtn" to rtn); add("rti" to rtn); add("idpj" to "-1"); add("ldpj" to "-1")
            if (r.last) add("final" to "1")
        }
    }

    private fun f3(x: Double) = String.format(Locale.US, "%.3f", x)

    /** The TV client's player response, as the account. */
    private suspend fun tvPlayer(token: String, videoId: String) = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("videoId", videoId); put("contentCheckOk", true); put("racyCheckOk", true)
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "TVHTML5"); put("clientVersion", TV5_VERSION)
                    put("deviceMake", "Samsung"); put("deviceModel", "UKS9800"); put("osName", "Tizen"); put("osVersion", "2.4.0")
                    put("userAgent", TV5_UA); put("hl", InnerTube.language); put("gl", InnerTube.region)
                }
            }
        }
        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .header("User-Agent", TV5_UA)
            .header("Authorization", "Bearer $token")
            .header("X-YouTube-Client-Name", "7")
            .header("X-YouTube-Client-Version", TV5_VERSION)
            .header("Origin", "https://www.youtube.com")
            .build()
        Http.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("player answered HTTP ${r.code}")
            InnerTube.parse(r.body.string())
        }
    }

    private suspend fun ping(token: String, t: Tracker, base: String, rt: Double, fields: List<Pair<String, String>>) = withContext(Dispatchers.IO) {
        if (!isYouTube(base)) throw IOException("unexpected stats host")
        val all = listOf(
            "ver" to "2", "cpn" to t.cpn, "c" to "TVHTML5", "cver" to TV5_VERSION, "cplayer" to "UNIPLAYER",
            "cplatform" to "TV", "cos" to "Tizen", "cosver" to "2.4.0", "fs" to "0", "volume" to "100", "muted" to "0",
            "lact" to "1200", "len" to f3(t.len), "rt" to f3(rt),
        ) + fields
        val req = Request.Builder().url(statsUrl(base, all))
            .header("User-Agent", TV5_UA)
            .header("Authorization", "Bearer $token")
            .header("Referer", "https://www.youtube.com/watch?v=${t.videoId}")
            .header("Origin", "https://www.youtube.com")
            .build()
        fun send(): Int = Http.client.newCall(req).execute().use { it.code }
        // One retry on a server error, as the desktop app.
        val status = runCatching { send() }.getOrNull()?.takeIf { it < 500 } ?: send()
        if (status !in 200..299) throw IOException("stats answered HTTP $status")
    }
}
