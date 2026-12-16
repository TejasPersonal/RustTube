package com.streamtube.app.data.account

import com.streamtube.app.data.innertube.InnerTube
import com.streamtube.app.data.innertube.InnerTubeAuth
import com.streamtube.app.data.innertube.ItemPage
import com.streamtube.app.data.innertube.Items
import com.streamtube.app.data.innertube.J
import com.streamtube.app.data.innertube.J.get
import com.streamtube.app.data.model.ChannelItem
import com.streamtube.app.data.model.VideoItem
import com.streamtube.app.data.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.SecureRandom

@Serializable
data class AccountInfo(val name: String, val handle: String? = null, val avatar: String? = null)

/** A code for the user to approve at youtube.com/activate. */
class DeviceCode(val deviceCode: String, val userCode: String, val intervalSec: Int, val expiresInSec: Int) {
    /** The activation page with the code already filled in. */
    val activateUrl: String get() = "https://www.youtube.com/activate?user_code=" + java.net.URLEncoder.encode(userCode, "UTF-8")
}

sealed interface PollResult {
    data object Pending : PollResult
    data object SlowDown : PollResult
    data class Approved(val account: AccountInfo) : PollResult
}

@Serializable
private data class TvSession(val accessToken: String, val refreshToken: String, val expiresAt: Long, val account: AccountInfo)

@Serializable
private data class WebSession(val cookies: Map<String, String>, val pageId: String? = null, val account: AccountInfo)

@Serializable
private data class Stored(val tv: TvSession? = null, val web: WebSession? = null)

/**
 * The two ways of signing in that the desktop app offers:
 *  - the TV sign-in (YouTube's device flow): personal feeds, subscriptions, likes and dislikes;
 *  - the browser session (youtube.com's own cookies): posting comments and replies, liking comments.
 *
 * Secrets stay in [SecureStore]; nothing here logs or exports them.
 */
class AccountRepository(private val store: SecureStore) {
    private val lock = Mutex()
    private var stored: Stored = load()

    private val _tv = MutableStateFlow(stored.tv?.account)
    /** The TV sign-in's account, or null when signed out. */
    val tv: StateFlow<AccountInfo?> = _tv.asStateFlow()

    private val _web = MutableStateFlow(stored.web?.account)
    /** The browser session's account, or null when not connected. */
    val web: StateFlow<AccountInfo?> = _web.asStateFlow()

    val signedIn: Boolean get() = _tv.value != null || _web.value != null

    /** The account to show: the browser session's, else the TV sign-in's. */
    val account: kotlinx.coroutines.flow.Flow<AccountInfo?> = kotlinx.coroutines.flow.combine(_web, _tv) { w, t -> w ?: t }

    /** For comments: the browser session (what youtube.com itself uses), else the TV sign-in. */
    suspend fun commentAuth(): InnerTubeAuth? = webAuth() ?: tvAuth()

    private fun load(): Stored = runCatching { store.read()?.let { InnerTube.json.decodeFromString(Stored.serializer(), it) } }.getOrNull() ?: Stored()

    private fun save(s: Stored) {
        stored = s
        // If the Keystore refuses (rare, e.g. during a lock-screen change) the sign-in lasts until the app closes.
        runCatching { store.write(if (s.tv == null && s.web == null) null else InnerTube.json.encodeToString(Stored.serializer(), s)) }
        _tv.value = s.tv?.account
        _web.value = s.web?.account
    }

    // ─────────────── TV sign-in (device flow) ───────────────

    suspend fun startTvSignIn(): DeviceCode {
        val deviceId = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val v = oauthPost(
            "https://www.youtube.com/o/oauth2/device/code",
            buildJsonObject {
                put("client_id", CLIENT_ID); put("scope", SCOPE); put("device_id", deviceId); put("device_model", "ytlr::")
            },
        )
        return DeviceCode(
            deviceCode = J.str(v["device_code"]) ?: throw IOException("YouTube sent no sign-in code"),
            userCode = J.str(v["user_code"]) ?: throw IOException("YouTube sent no sign-in code"),
            intervalSec = (J.long(v["interval"]) ?: 5).toInt().coerceIn(1, 60),
            expiresInSec = (J.long(v["expires_in"]) ?: 1800).toInt(),
        )
    }

    /** Asks once whether the code was approved; on approval the sign-in is stored. */
    suspend fun pollTvSignIn(code: DeviceCode): PollResult {
        val v = oauthPost(
            "https://www.youtube.com/o/oauth2/token",
            buildJsonObject {
                put("client_id", CLIENT_ID); put("client_secret", CLIENT_SECRET); put("code", code.deviceCode)
                put("grant_type", "http://oauth.net/grant_type/device/1.0")
            },
        )
        J.str(v["error"])?.let { err ->
            return when (err) {
                "authorization_pending" -> PollResult.Pending
                "slow_down" -> PollResult.SlowDown
                "expired_token" -> throw IOException("The code expired. Try again.")
                "access_denied" -> throw IOException("Sign-in was cancelled.")
                else -> throw IOException("Sign-in failed ($err)")
            }
        }
        val access = J.str(v["access_token"]) ?: throw IOException("Sign-in failed: no access token")
        val refresh = J.str(v["refresh_token"])?.takeIf { it.isNotEmpty() } ?: throw IOException("Sign-in failed: no refresh token")
        val expiresAt = now() + ((J.long(v["expires_in"]) ?: 3600) - 60) * 1000
        val account = runCatching { fetchTvAccount(access) }.getOrDefault(AccountInfo("YouTube account"))
        lock.withLock { save(stored.copy(tv = TvSession(access, refresh, expiresAt, account))) }
        return PollResult.Approved(account)
    }

    /** A valid access token, refreshed when needed; null when signed out or revoked. */
    suspend fun tvAuth(): InnerTubeAuth.Bearer? = lock.withLock {
        val s = stored.tv ?: return@withLock null
        if (s.expiresAt > now() && s.accessToken.isNotEmpty()) return@withLock InnerTubeAuth.Bearer(s.accessToken)
        val (status, v) = runCatching {
            oauthPostStatus(
                "https://www.youtube.com/o/oauth2/token",
                buildJsonObject {
                    put("client_id", CLIENT_ID); put("client_secret", CLIENT_SECRET)
                    put("refresh_token", s.refreshToken); put("grant_type", "refresh_token")
                },
            )
        }.getOrElse { return@withLock null }
        val token = J.str(v["access_token"])
        if (token != null) {
            val exp = now() + ((J.long(v["expires_in"]) ?: 3600) - 60) * 1000
            save(stored.copy(tv = s.copy(accessToken = token, expiresAt = exp)))
            return@withLock InnerTubeAuth.Bearer(token)
        }
        // The grant was revoked from the Google account page.
        if (status == 400 || status == 401) save(stored.copy(tv = null))
        null
    }

    suspend fun signOutTv() {
        val refresh = lock.withLock { stored.tv?.refreshToken.also { save(stored.copy(tv = null)) } }
        refresh?.let { revoke(it) }
    }

    private suspend fun fetchTvAccount(token: String): AccountInfo {
        val r = InnerTube.call("account/accounts_list", InnerTube.Client.TV, InnerTubeAuth.Bearer(token)) {
            putJsonObject("accountReadMask") { put("returnOwner", true) }
        }
        val item = J.find(r, "accountItem") ?: J.find(r, "accountItemRenderer") ?: r
        return AccountInfo(
            name = J.optText(item["accountName"]) ?: "YouTube account",
            handle = J.optText(item["channelHandle"]),
            avatar = J.bestThumb(item["accountPhoto"]),
        )
    }

    // ─────────────── browser session (youtube.com cookies) ───────────────

    fun webAuth(): InnerTubeAuth.Cookies? = stored.web?.let { InnerTubeAuth.Cookies(it.cookies, it.pageId) }

    /** Checks a set of youtube.com cookies belongs to a signed-in account, then keeps them. */
    suspend fun connectWeb(cookies: Map<String, String>, pageId: String?): AccountInfo {
        require(hasLogin(cookies)) { "These cookies aren't from a signed-in YouTube session." }
        val auth = InnerTubeAuth.Cookies(cookies, pageId)
        val r = InnerTube.call("account/account_menu", InnerTube.Client.WEB, auth) {}
        val header = J.find(r, "activeAccountHeaderRenderer") ?: throw IOException("YouTube didn't accept the session")
        val account = AccountInfo(
            name = J.optText(header["accountName"]) ?: J.optText(header["channelHandle"]) ?: throw IOException("Not signed in"),
            handle = J.optText(header["channelHandle"]),
            avatar = J.bestThumb(header["accountPhoto"]),
        )
        lock.withLock { save(stored.copy(web = WebSession(cookies, pageId, account))) }
        return account
    }

    suspend fun disconnectWeb() = lock.withLock { save(stored.copy(web = null)) }

    // ─────────────── account actions ───────────────

    /** The best sign-in for reading the account: the TV sign-in, else the browser session. */
    private suspend fun reader(): Pair<InnerTube.Client, InnerTubeAuth>? =
        tvAuth()?.let { InnerTube.Client.TV to it } ?: webAuth()?.let { InnerTube.Client.WEB to it }

    /** kind: "like", "dislike" or "removelike". */
    suspend fun rate(videoId: String, kind: String) {
        val (client, auth) = reader() ?: throw IOException("Not signed in")
        InnerTube.call("like/$kind", client, auth) { putJsonObject("target") { put("videoId", videoId) } }
    }

    suspend fun setSubscribed(channelId: String, on: Boolean) {
        val (client, auth) = reader() ?: throw IOException("Not signed in")
        InnerTube.call(if (on) "subscription/subscribe" else "subscription/unsubscribe", client, auth) {
            putJsonArray("channelIds") { add(channelId) }
        }
    }

    /**
     * Posts [text] to a live stream's chat as the signed-in account.
     *
     * [params] is the send token YouTube itself hands a signed-in viewer with the chat (the only
     * one it always accepts); without it the token is built by hand. The browser session is tried
     * first, as youtube.com does, then the TV sign-in, because YouTube answers a sign-in it won't
     * take for chat with "Precondition check failed".
     */
    suspend fun sendLiveChat(channelId: String, videoId: String, text: String, params: String? = null) {
        val built = com.streamtube.app.data.innertube.LiveChat.sendParams(channelId, videoId)
        val attempts = buildList<Triple<InnerTube.Client, InnerTubeAuth, String>> {
            webAuth()?.let { w ->
                if (params != null) add(Triple(InnerTube.Client.WEB, w, params))
                add(Triple(InnerTube.Client.WEB, w, built))
            }
            tvAuth()?.let { t -> add(Triple(InnerTube.Client.TV, t, built)) }
        }.distinct()
        if (attempts.isEmpty()) throw IOException("Sign in to chat")
        var last: Exception? = null
        for ((client, auth, p) in attempts) {
            val r = try {
                InnerTube.call("live_chat/send_message", client, auth) {
                    put("params", p)
                    put("clientMessageId", "st" + System.nanoTime().toString(16))
                    putJsonObject("richMessage") { putJsonArray("textSegments") { add(buildJsonObject { put("text", text) }) } }
                }
            } catch (e: InnerTube.ApiException) {
                if (e.status in 400..403) { last = e; continue }
                throw e
            }
            val err = J.find(r, "liveChatRestrictedParticipationRenderer") ?: J.find(r, "errorMessage")
            if (err != null) throw IOException(J.optText(err["message"] ?: err) ?: "YouTube didn't accept the message")
            return
        }
        val msg = last?.message.orEmpty()
        throw IOException(
            when {
                webAuth() == null && (msg.contains("precondition", ignoreCase = true) || (last as? InnerTube.ApiException)?.status == 400) ->
                    "YouTube only takes chat messages from a Google sign-in on this stream. Sign in with Google to chat."
                msg.contains("precondition", ignoreCase = true) || (last as? InnerTube.ApiException)?.status == 400 ->
                    "YouTube didn't let this account chat here. The chat may be for members or subscribers only, or in slow mode."
                (last as? InnerTube.ApiException)?.status in 401..403 -> "Your Google sign-in expired. Sign in again to chat."
                else -> msg.ifEmpty { "YouTube didn't accept the message" }
            }
        )
    }

    /**
     * The account's own home feed (YouTube's recommendations for it): the browser session's,
     * which carries channel avatars, else the TV sign-in's.
     */
    suspend fun homeFeed(continuation: String? = null): ItemPage? {
        val (client, auth) = historyReader() ?: return null
        val r = InnerTube.call("browse", client, auth) { if (continuation != null) put("continuation", continuation) else put("browseId", "FEwhat_to_watch") }
        val page = Items.collect(r)
        return ItemPage(page.items.filter { it is VideoItem && !it.isShort && it.channelName.isNotEmpty() }, page.continuation)
    }

    /** History is read from the browser session when there is one (what youtube.com shows), else the TV sign-in. */
    private suspend fun historyReader(): Pair<InnerTube.Client, InnerTubeAuth>? =
        webAuth()?.let { InnerTube.Client.WEB to it } ?: tvAuth()?.let { InnerTube.Client.TV to it }

    /** The channels the account follows (the per-channel tabs of the TV subscriptions page). */
    suspend fun subscribedChannels(): List<ChannelItem> {
        val auth = tvAuth()
        if (auth != null) {
            val r = InnerTube.call("browse", InnerTube.Client.TV, auth) { put("browseId", "FEsubscriptions") }
            val out = LinkedHashMap<String, ChannelItem>()
            for (t in J.findAll(r, "tabRenderer")) {
                val ep = J.at(t, "/endpoint/browseEndpoint") ?: J.find(t, "browseEndpoint") ?: continue
                val id = J.str(ep["browseId"])?.takeIf { it.startsWith("UC") } ?: J.str(ep["params"])?.let(::channelIdFromParams) ?: continue
                out.getOrPut(id) { ChannelItem(Items.channelUrl(id), id, J.text(t["title"]), J.bestThumb(t["thumbnail"])) }
            }
            return out.values.toList()
        }
        val web = webAuth() ?: return emptyList()
        val r = InnerTube.call("browse", InnerTube.Client.WEB, web) { put("browseId", "FEchannels") }
        return Items.collect(r).items.filterIsInstance<ChannelItem>()
    }

    /** The account's YouTube watch history, most recent first. */
    suspend fun watchHistory(limit: Int = 200): List<VideoItem> {
        val (client, auth) = historyReader() ?: return emptyList()
        val out = LinkedHashMap<String, VideoItem>()
        var cont: String? = null
        for (pageIdx in 0 until 6) {
            val token = cont
            val r = InnerTube.call("browse", client, auth) {
                if (token != null) put("continuation", token) else put("browseId", "FEhistory")
            }
            if (pageIdx == 0 && client == InnerTube.Client.WEB && J.bool(J.at(r, "/responseContext/mainAppWebResponseContext/loggedOut")) == true) {
                throw IOException("YouTube refused the Google session. Sign in again.")
            }
            val page = Items.collect(r)
            for (item in page.items) if (item is VideoItem && item.id.isNotBlank()) out.putIfAbsent(item.id, item)
            cont = page.continuation?.takeIf { it != token }
            if (cont == null || out.size >= limit) break
        }
        return out.values.take(limit)
    }

    /**
     * The account's recent searches (made on the phone, TV or web), most recent first. YouTube
     * offers them as the suggestions for an empty query when the request is signed in.
     */
    suspend fun searchHistory(): List<String> = withContext(Dispatchers.IO) {
        val tv = tvAuth()
        val web = if (tv == null) webAuth() else null
        if (tv == null && web == null) return@withContext emptyList()
        val hl = java.net.URLEncoder.encode(InnerTube.language, "UTF-8")
        val gl = java.net.URLEncoder.encode(InnerTube.region, "UTF-8")
        val req = Request.Builder()
            .url("https://suggestqueries-clients6.youtube.com/complete/search?client=${if (tv != null) "youtube-lr" else "youtube"}&ds=yt&xhr=t&q=&hl=$hl&gl=$gl")
            .apply {
                if (tv != null) header("Authorization", "Bearer ${tv.token}").header("User-Agent", InnerTube.TV_UA)
                else if (web != null) {
                    header("Cookie", web.cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
                    header("User-Agent", Http.BROWSER_UA)
                }
            }
            .build()
        val text = Http.client.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("YouTube answered HTTP ${r.code}")
            r.body.string()
        }
        parseSuggestions(text)
    }

    // ─────────────── plumbing ───────────────

    private suspend fun oauthPost(url: String, body: JsonObject): JsonObject = oauthPostStatus(url, body).second

    private suspend fun oauthPostStatus(url: String, body: JsonObject): Pair<Int, JsonObject> = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .header("User-Agent", InnerTube.TV_UA)
            .build()
        Http.client.newCall(req).execute().use { r ->
            r.code to (InnerTube.parse(r.body.string()) as? JsonObject ?: throw IOException("Unexpected answer from Google"))
        }
    }

    /** Ends the grant at Google too, so the token is useless even if it was copied. */
    private suspend fun revoke(token: String) = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("https://oauth2.googleapis.com/revoke")
                .post(FormBody.Builder().add("token", token).build()).build()
            Http.client.newCall(req).execute().close()
        }
    }

    private fun now() = System.currentTimeMillis()

    companion object {
        // The public OAuth client of YouTube's TV app (the one SmartTube and the desktop app use).
        private const val CLIENT_ID = "861556708454-d6dlm3lh05idd8npek18k6be8ba3oc68.apps.googleusercontent.com"
        private const val CLIENT_SECRET = "SboVhoG9s0rNafixCSGGKXAT"
        private const val SCOPE = "http://gdata.youtube.com https://www.googleapis.com/auth/youtube-paid-content"

        fun hasLogin(c: Map<String, String>) =
            (c.containsKey("SAPISID") || c.containsKey("__Secure-3PAPISID")) && (c.containsKey("SID") || c.containsKey("__Secure-3PSID"))

        /** The queries of a suggestqueries answer: `["", [["query", 0, …], …], …]`, possibly behind a JSONP wrapper. */
        internal fun parseSuggestions(text: String): List<String> {
            val start = text.indexOf('[')
            val end = text.lastIndexOf(']')
            if (start < 0 || end <= start) return emptyList()
            val root = runCatching { InnerTube.parse(text.substring(start, end + 1)) }.getOrNull() as? kotlinx.serialization.json.JsonArray ?: return emptyList()
            val list = root.getOrNull(1) as? kotlinx.serialization.json.JsonArray ?: return emptyList()
            val out = LinkedHashSet<String>()
            for (e in list) {
                val q = when (e) {
                    is kotlinx.serialization.json.JsonArray -> (e.getOrNull(0) as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content
                    is kotlinx.serialization.json.JsonPrimitive -> e.takeIf { it.isString }?.content
                    else -> null
                }?.trim()
                if (!q.isNullOrEmpty()) out += q
            }
            return out.toList()
        }

        /** Pulls a "UC…" channel id out of base64 protobuf browse params. */
        internal fun channelIdFromParams(params: String): String? {
            val p = params.replace("%3D", "=").replace("%3d", "=").trimEnd('=')
            val bytes = runCatching { android.util.Base64.decode(p, android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING) }
                .recoverCatching { android.util.Base64.decode(p, android.util.Base64.NO_PADDING) }.getOrNull() ?: return null
            val s = String(bytes, Charsets.ISO_8859_1)
            val i = s.indexOf("UC").takeIf { it >= 0 } ?: return null
            val id = s.substring(i).take(24)
            return id.takeIf { it.length == 24 && it.all { c -> c.isLetterOrDigit() || c == '_' || c == '-' } }
        }
    }
}
