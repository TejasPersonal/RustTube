package com.streamtube.app.ui.screens.watch

import com.streamtube.app.AppContainer
import com.streamtube.app.data.innertube.ChatMessage
import com.streamtube.app.data.innertube.ChatTokens
import com.streamtube.app.data.innertube.LiveChat
import com.streamtube.app.ui.describe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LiveChatState(
    val messages: List<ChatMessage> = emptyList(),
    val top: Boolean = true,
    val loading: Boolean = true,
    val unavailable: Boolean = false,
    val error: String? = null,
    val sending: Boolean = false,
)

/** Reads a live stream's chat while it is open on the watch page, and sends to it. */
class LiveChatController(
    private val scope: CoroutineScope,
    private val c: AppContainer,
    val videoId: String,
    private val channelUrl: String,
) {
    private val _state = MutableStateFlow(LiveChatState())
    val state: StateFlow<LiveChatState> = _state.asStateFlow()
    private var tokens: ChatTokens? = null
    private var sendParams: String? = null
    private var ownerId: String? = null
    private var job: Job? = null

    fun start() {
        job?.cancel()
        job = scope.launch {
            try {
                var auth = c.account.webAuth()
                val t = tokens ?: run {
                    val fetched = try {
                        LiveChat.tokens(videoId, auth)
                    } catch (e: com.streamtube.app.data.innertube.InnerTube.ApiException) {
                        if (auth != null && (e.status == 400 || e.status == 401 || e.status == 403)) {
                            auth = null
                            LiveChat.tokens(videoId)
                        } else throw e
                    }
                    fetched.also { tokens = it }
                }
                if (t == null) { _state.update { it.copy(loading = false, unavailable = true) }; return@launch }
                t.sendParams?.let { sendParams = it }
                var token: String? = if (_state.value.top) t.top else t.all
                var failures = 0
                while (token != null) {
                    val batch = try {
                        LiveChat.poll(token, auth).also { failures = 0 }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: com.streamtube.app.data.innertube.InnerTube.ApiException) {
                        if (auth != null && (e.status == 400 || e.status == 401 || e.status == 403)) {
                            auth = null
                            continue
                        }
                        if (++failures >= 4) throw e
                        delay(3000L * failures); continue
                    } catch (e: Exception) {
                        if (++failures >= 4) throw e
                        delay(3000L * failures); continue
                    }
                    batch.sendParams?.let { sendParams = it }
                    if (batch.messages.isNotEmpty()) _state.update { s ->
                        val seen = s.messages.mapTo(HashSet()) { it.id }
                        s.copy(messages = (s.messages + batch.messages.filter { it.id.isEmpty() || seen.add(it.id) }).takeLast(MAX), loading = false, error = null)
                    } else _state.update { it.copy(loading = false) }
                    token = batch.next
                    delay(batch.timeoutMs)
                }
                _state.update { it.copy(loading = false, error = "The chat has ended") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = describe(e)) }
            }
        }
    }

    fun setTop(top: Boolean) {
        if (_state.value.top == top) return
        _state.update { it.copy(top = top, messages = emptyList(), loading = true, error = null) }
        start()
    }

    fun stop() { job?.cancel() }

    /** Sends [text]; returns an error message, or null when YouTube took it. */
    suspend fun send(text: String): String? {
        _state.update { it.copy(sending = true) }
        return try {
            val web = c.account.webAuth()
            // youtube.com's own params for this account: YouTube rejects the hand-built ones
            // ("Precondition check failed") on most streams. Read them again when the chat
            // was opened signed out, or its first reads didn't carry them.
            if (web != null && sendParams == null) {
                val fresh = runCatching { LiveChat.tokens(videoId, web) }.getOrNull()
                fresh?.channelId?.let { ownerId = it }
                sendParams = fresh?.sendParams
                    ?: fresh?.let { f -> runCatching { LiveChat.poll(f.top, web).sendParams }.getOrNull() }
            }
            val channelId = channelId() ?: return "Couldn't find the stream's channel"
            c.account.sendLiveChat(channelId, videoId, text.trim(), sendParams); null
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            e.message?.takeIf { it.length < 200 } ?: describe(e)
        } finally {
            _state.update { it.copy(sending = false) }
        }
    }

    /** The stream's channel ("UC…"): from its link, else from the watch page (a handle link has none). */
    private suspend fun channelId(): String? {
        channelUrl.substringAfter("/channel/", "").substringBefore('/').substringBefore('?')
            .takeIf { it.startsWith("UC") }?.let { return it }
        (ownerId ?: tokens?.channelId)?.let { return it }
        return runCatching { LiveChat.tokens(videoId) }.getOrNull()?.channelId?.also { ownerId = it }
    }

    companion object { const val MAX = 250 }
}
