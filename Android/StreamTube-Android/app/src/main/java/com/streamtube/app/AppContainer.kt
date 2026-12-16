package com.streamtube.app

import android.content.Context
import com.streamtube.app.data.FeedRepository
import com.streamtube.app.data.LibraryRepository
import com.streamtube.app.data.YouTubeRepository
import com.streamtube.app.data.db.AppDatabase
import com.streamtube.app.data.net.NetworkOptions
import com.streamtube.app.data.prefs.K
import com.streamtube.app.data.prefs.SettingsRepository
import com.streamtube.app.data.services.DeArrow
import com.streamtube.app.data.services.ReturnYouTubeDislike
import com.streamtube.app.data.services.SponsorBlock
import com.streamtube.app.download.DownloadRepository
import com.streamtube.app.player.PlayerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Hand-wired dependencies shared by the whole app. */
class AppContainer(val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val settings = SettingsRepository(context, scope)
    val db = AppDatabase.build(context)
    val youtube = YouTubeRepository()
    val account = com.streamtube.app.data.account.AccountRepository(secureStore(context))
    val library = LibraryRepository(db, settings)
    val feed = FeedRepository(db, youtube)
    val sponsorBlock = SponsorBlock()
    val dislikes = ReturnYouTubeDislike()
    val deArrow = DeArrow()
    val watchReporter = com.streamtube.app.data.account.WatchReporter(account, settings, scope)
    val player by lazy { PlayerManager(context, scope, youtube, library, settings, sponsorBlock, watchReporter) }
    val downloads = DownloadRepository(context, db, settings)
    val engagement = com.streamtube.app.data.Engagement(this)
    val accountSync = com.streamtube.app.data.account.AccountSync(account, library)
    val updater = com.streamtube.app.data.update.AppUpdater(context, scope, settings)

    init {
        scope.launch {
            settings.settings.collect { s ->
                NetworkOptions.ipv4Only = s.ipv4Only
                NetworkOptions.proxyType = s.proxyType
                NetworkOptions.proxyHost = s.proxyHost
                NetworkOptions.proxyPort = s.proxyPort
            }
        }
        scope.launch {
            settings.settings.map { it.contentLanguage to it.region }.distinctUntilChanged().collect { (lang, region) ->
                youtube.setLocale(lang, region)
                com.streamtube.app.data.innertube.InnerTube.language = lang.ifBlank { java.util.Locale.getDefault().language }
                com.streamtube.app.data.innertube.InnerTube.region = region.ifBlank { java.util.Locale.getDefault().country.ifBlank { "US" } }
            }
        }
        scope.launch {
            settings.settings.map { listOf(it.preferredCodec, it.forceOriginalAudio, it.captionsByDefault, it.captionLanguage) }
                .distinctUntilChanged().collect { player.applyTrackPreferences() }
        }
        // Signing in (either way) brings the account's subscriptions and history in; so does each start.
        scope.launch {
            var wasSignedIn: Boolean? = null
            account.account.map { it != null }.distinctUntilChanged().collect { signedIn ->
                if (signedIn && wasSignedIn != null && wasSignedIn == false) accountSync.sync()
                else if (signedIn && wasSignedIn == null) accountSync.syncIfStale()
                wasSignedIn = signedIn
            }
        }
        scope.launch {
            if (settings.current.sbUserId.isBlank()) settings.set(K.sbUserId, SponsorBlock.newUserId())
        }
    }
}

/** The Keystore-backed store, or memory where there is no Keystore (unit tests). */
private fun secureStore(context: Context): com.streamtube.app.data.account.SecureStore =
    runCatching { java.security.KeyStore.getInstance("AndroidKeyStore").also { it.load(null) }; com.streamtube.app.data.account.KeystoreSecureStore(context) }
        .getOrElse { com.streamtube.app.data.account.MemorySecureStore() }
