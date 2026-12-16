package com.streamtube.app.data.innertube

import com.streamtube.app.data.innertube.J.get
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.put

enum class ChatRole { Viewer, Member, Moderator, Owner }

class ChatMessage(
    val id: String,
    val author: String,
    val authorPhoto: String?,
    val text: String,
    val role: ChatRole,
    val verified: Boolean,
    /** Super Chat amount ("₹100.00"). */
    val paid: String?,
    /** The channel's custom emoji in [text]: shortcut (":face-blue-smiling:") to its picture. */
    val emojis: Map<String, String> = emptyMap(),
)

class ChatBatch(val messages: List<ChatMessage>, val next: String?, val timeoutMs: Long, val sendParams: String? = null)

/**
 * The two views of a stream's chat: YouTube's "Top chat" and every message ("Live chat"),
 * the send params youtube.com got for the account, and the stream's channel ("UC…").
 */
class ChatTokens(val top: String, val all: String, val sendParams: String? = null, val channelId: String? = null)

/** A live stream's chat, as youtube.com reads it (port of the desktop app's live chat). */
object LiveChat {
    /** The chat of a live (not replayed) stream, or null when it has none. */
    suspend fun tokens(videoId: String, auth: InnerTubeAuth? = null, client: InnerTube.Client = InnerTube.Client.WEB): ChatTokens? {
        val r = InnerTube.call("next", client, auth) { put("videoId", videoId) }
        return tokensFrom(r)
    }

    internal fun tokensFrom(r: JsonElement): ChatTokens? {
        val lc = J.find(r, "liveChatRenderer") ?: return null
        if (J.bool(lc["isReplay"]) == true) return null
        // Only the main token works on its own; "Top chat" and "Live chat" differ by one flag inside it.
        val first = J.s(lc, "/continuations/0/reloadContinuationData/continuation") ?: return null
        val send = J.find(lc, "sendLiveChatMessageEndpoint")?.let { J.str(it["params"]) }
        return ChatTokens(first, first.replaceFirst("ggEMCAQY", "ggEMCAEY"), send, channelIdFrom(r))
    }

    /** The watch page's channel: the owner row's browse id ("UC…"). */
    internal fun channelIdFrom(r: JsonElement): String? {
        val owner = J.find(r, "videoOwnerRenderer") ?: return null
        return J.s(owner, "/navigationEndpoint/browseEndpoint/browseId")?.takeIf { it.startsWith("UC") }
    }

    suspend fun poll(token: String, auth: InnerTubeAuth? = null, client: InnerTube.Client = InnerTube.Client.WEB): ChatBatch =
        parse(InnerTube.call("live_chat/get_live_chat", client, auth) { put("continuation", token) })

    internal fun parse(r: JsonElement): ChatBatch {
        val c = J.at(r, "/continuationContents/liveChatContinuation") ?: throw java.io.IOException("The chat has ended")
        val messages = J.arr(c["actions"]).mapNotNull { a -> J.at(a, "/addChatItemAction/item")?.let(::message) }
        val next = (J.at(c, "/continuations/0") as? JsonObject)?.values?.firstOrNull()
        val send = J.find(c, "sendLiveChatMessageEndpoint")?.let { J.str(it["params"]) }
        return ChatBatch(
            messages,
            next = J.str(next["continuation"]),
            timeoutMs = (J.long(next["timeoutMs"]) ?: 5000L).coerceIn(1000L, 15_000L),
            sendParams = send,
        )
    }

    private fun message(item: JsonElement): ChatMessage? {
        val text = item["liveChatTextMessageRenderer"]
        val paid = item["liveChatPaidMessageRenderer"]
        val r = text ?: paid ?: return null
        var role = ChatRole.Viewer
        var verified = false
        for (b in J.arr(r["authorBadges"])) {
            val badge = b["liveChatAuthorBadgeRenderer"] ?: b
            when (J.s(badge, "/icon/iconType")) {
                "OWNER" -> role = ChatRole.Owner
                "MODERATOR" -> if (role != ChatRole.Owner) role = ChatRole.Moderator
                "VERIFIED" -> verified = true
                null -> if (badge["customThumbnail"] != null && role == ChatRole.Viewer) role = ChatRole.Member
            }
        }
        val emojis = HashMap<String, String>()
        return ChatMessage(
            id = J.str(r["id"]).orEmpty(),
            author = J.optText(r["authorName"]).orEmpty(),
            authorPhoto = J.smallThumb(r["authorPhoto"]),
            text = text(r["message"], emojis),
            role = role, verified = verified,
            paid = if (paid != null) J.optText(paid["purchaseAmountText"]) else null,
            emojis = emojis,
        )
    }

    private fun text(msg: JsonElement?, emojis: MutableMap<String, String>): String {
        val runs = J.arr(msg["runs"])
        if (runs.isEmpty()) return J.optText(msg).orEmpty()
        return buildString {
            for (run in runs) {
                val t = J.str(run["text"])
                if (t != null) { append(t); continue }
                val e = run["emoji"] ?: continue
                if (J.bool(e["isCustomEmoji"]) == true) {
                    val shortcut = J.s(e, "/shortcuts/0").orEmpty()
                    J.smallThumb(e["image"])?.let { if (shortcut.isNotEmpty()) emojis[shortcut] = it }
                    append(shortcut)
                } else append(J.str(e["emojiId"]).orEmpty())
            }
        }
    }

    /** The send_message params: protobuf { 1: { 5: { 1: channel, 2: video } }, 2: 1, 3: 4 }, base64 twice. */
    internal fun sendParams(channelId: String, videoId: String): String {
        fun field(out: java.io.ByteArrayOutputStream, tag: Int, bytes: ByteArray) {
            out.write(tag)
            var n = bytes.size
            while (n >= 0x80) { out.write((n and 0x7f) or 0x80); n = n ushr 7 }
            out.write(n)
            out.write(bytes)
        }
        val ids = java.io.ByteArrayOutputStream().also { field(it, 0x0a, channelId.toByteArray()); field(it, 0x12, videoId.toByteArray()) }
        val inner = java.io.ByteArrayOutputStream().also { field(it, 0x2a, ids.toByteArray()) }
        val buf = java.io.ByteArrayOutputStream().also { field(it, 0x0a, inner.toByteArray()); it.write(byteArrayOf(0x10, 0x01, 0x18, 0x04)) }
        val enc = java.util.Base64.getEncoder()
        val once = enc.encodeToString(buf.toByteArray())
        return enc.encodeToString(java.net.URLEncoder.encode(once, "UTF-8").toByteArray())
    }
}
