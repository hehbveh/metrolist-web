package com.metrolist.shared

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.ComposeViewport
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.ExperimentalCoilApi
import coil3.network.DeDupeConcurrentRequestStrategy
import coil3.network.ktor3.KtorNetworkFetcherFactory
import com.metrolist.shared.api.artwork.AnimatedArtworkService
import com.metrolist.shared.api.lastfm.LastFM
import com.metrolist.shared.auth.AuthManager
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.daos.DatabaseDao
import com.metrolist.shared.db.getDatabaseBuilder
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.allPluralStringResources
import com.metrolist.shared.generated.resources.allStringArrayResources
import com.metrolist.shared.generated.resources.allStringResources
import com.metrolist.shared.listentogether.ListenTogetherLogLevel
import com.metrolist.shared.listentogether.ListenTogetherLogger
import com.metrolist.shared.listentogether.ListenTogetherManager
import com.metrolist.shared.listentogether.ListenTogetherPresentationText
import com.metrolist.shared.listentogether.ListenTogetherTrackResolver
import com.metrolist.shared.listentogether.WebListenTogetherPlayback
import com.metrolist.shared.listentogether.toSongItem
import com.metrolist.shared.network.createHttpClient
import com.metrolist.shared.playback.WebPlaybackController
import com.metrolist.shared.playback.WebPlayerPlatformServices
import com.metrolist.shared.playlist.PendingPlaylistAdds
import com.metrolist.shared.scrobble.ScrobbleSessions
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.LibraryFilterType
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.defaultOpenTabRoot
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.state.contentCountryCodes
import com.metrolist.shared.state.coreModule
import com.metrolist.shared.ui.listentogether.listenTogetherPresentationMessages
import com.metrolist.shared.ui.menu.LocalDownloadsSupported
import com.metrolist.shared.ui.mobile.MobileApp
import com.metrolist.shared.ui.player.LocalAlwaysShowPlayerCollapseButton
import com.metrolist.shared.ui.settings.SettingsChoice
import com.metrolist.shared.ui.settings.startupResourceEnvironment
import com.metrolist.shared.utils.ArtworkSizingInterceptor
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.web.WebBackInput
import com.metrolist.shared.web.browserLanguageTag
import com.metrolist.shared.web.formatMonthYear
import com.metrolist.shared.web.formatTimeOfDay
import com.metrolist.shared.web.hideLoadingScreen
import com.metrolist.shared.web.languageDisplayName
import com.metrolist.shared.web.likelyRegion
import com.metrolist.shared.web.regionDisplayName
import com.metrolist.shared.youtube.di.sharedModule
import com.metrolist.shared.youtube.playback.StreamResolver
import kotlinx.browser.document
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.getStringArray
import org.koin.core.context.startKoin
import org.koin.dsl.module
import org.koin.mp.KoinPlatform
import kotlin.time.Clock
import kotlin.time.TimeSource

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    initializeWebPlatform()
    configureWebImageLoader()
    MainScope().launch {
        preloadStringResources(startupResourceEnvironment())
        ComposeViewport(requireNotNull(document.body)) {
            LaunchedEffect(Unit) { hideLoadingScreen() }
            MetrolistWebApp()
        }
    }
}

// Browser resource reads are asynchronous, so an uncached stringResource is empty for its first frame.
// Lists keyed by titles then crash on duplicate empty keys; a warm cache makes every lookup synchronous.
private suspend fun preloadStringResources(environment: ResourceEnvironment) =
    coroutineScope {
        Res.allStringResources.values.forEach { launch { runCatching { getString(environment, it) } } }
        Res.allPluralStringResources.values.forEach { launch { runCatching { getPluralString(environment, it, 1) } } }
        Res.allStringArrayResources.values.forEach { launch { runCatching { getStringArray(environment, it) } } }
    }

private fun initializeWebPlatform() {
    startKoin {
        modules(
            coreModule,
            sharedModule,
            module {
                single<MusicDatabase> { getDatabaseBuilder(null).build() }
                single<DatabaseDao> { get<MusicDatabase>().dao() }
                single { AnimatedArtworkService(GlobalYouTube.client) }
            },
        )
    }
    LastFM.initialize(apiKey = BuildConfig.LASTFM_API_KEY, secret = BuildConfig.LASTFM_SECRET)
    LastFM.sessionKey = Settings.shared.lastFmSession.ifBlank { null }
    ScrobbleSessions.restorePersistedAccounts()
    AuthManager().restorePersistedSession()
    // The Listen Together server refuses browser WebSocket handshakes with 403, so the web build keeps it off.
    Settings.shared.listenTogetherEnabled = false
    if (defaultOpenTabRoot(Settings.shared.defaultOpenTab) == "LIBRARY") {
        Settings.shared.libraryFilter = LibraryFilterType.DEFAULT
    }

    val startupScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    startupScope.launch { BlockedContent.refreshAiSlopBlocklist() }
    startupScope.launch {
        val _ = runCatching { KoinPlatform.getKoin().get<StreamResolver>().prewarm() }
    }
}

@OptIn(ExperimentalCoilApi::class)
private fun configureWebImageLoader() {
    SingletonImageLoader.setSafe { context ->
        lateinit var imageLoader: ImageLoader
        imageLoader =
            ImageLoader
                .Builder(context)
                .components {
                    add(ArtworkSizingInterceptor { imageLoader })
                    add(KtorNetworkFetcherFactory(concurrentRequestStrategy = { DeDupeConcurrentRequestStrategy() }))
                }.build()
        imageLoader
    }
}

@Composable
private fun MetrolistWebApp() {
    val scope = rememberCoroutineScope()
    val koin = remember { KoinPlatform.getKoin() }
    val database = remember(koin) { koin.get<MusicDatabase>() }
    val appScope = remember(scope) { CoroutineScope(scope.coroutineContext + SupervisorJob()) }
    LaunchedEffect(database, appScope) {
        SongLikeState.recoverDatabaseLikes(database)
        SongMetadataState.bind(database, appScope)
        PendingPlaylistAdds.bind(database, appScope)
    }
    val playbackController = remember(database, appScope) { WebPlaybackController(koin.get<StreamResolver>(), database, appScope) }
    val listenTogetherClient = remember(appScope) { createHttpClient() }
    val listenTogetherMessages by rememberUpdatedState(listenTogetherPresentationMessages())
    val listenTogetherManager =
        remember(playbackController, appScope, listenTogetherClient) {
            val monotonicOrigin = TimeSource.Monotonic.markNow()
            ListenTogetherManager(
                callerScope = appScope,
                httpClient = listenTogetherClient,
                playback = WebListenTogetherPlayback(playbackController, appScope),
                resolver =
                    ListenTogetherTrackResolver { track ->
                        try {
                            GlobalYouTubeRepository.instance.getSongMetadata(track.id) ?: track.toSongItem()
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            track.toSongItem()
                        }
                    },
                monotonicClockMs = { monotonicOrigin.elapsedNow().inWholeMilliseconds },
                wallClockMs = { Clock.System.now().toEpochMilliseconds() },
                timestampFormatter = { formatTimeOfDay(browserLanguageTag(), it.toDouble()) },
                presentationText = ListenTogetherPresentationText { listenTogetherMessages.getValue(it) },
                logger =
                    ListenTogetherLogger { level, message ->
                        when (level) {
                            ListenTogetherLogLevel.DEBUG -> Logger.d("ListenTogether", message)
                            ListenTogetherLogLevel.INFO -> Logger.i("ListenTogether", message)
                            ListenTogetherLogLevel.WARNING -> Logger.w("ListenTogether", message)
                            ListenTogetherLogLevel.ERROR -> Logger.e("ListenTogether", message)
                        }
                    },
            ).also(playbackController::bindListenTogether)
        }
    DisposableEffect(listenTogetherManager) {
        onDispose {
            listenTogetherManager.close()
            listenTogetherClient.close()
        }
    }
    val systemLanguage = remember { browserLanguageTag() }
    val systemCountry = remember(systemLanguage) { closestContentCountry(systemLanguage) }
    val localeChoices = remember(systemLanguage) { webContentLocaleChoices(systemLanguage) }
    val playerServices = remember { WebPlayerPlatformServices() }
    val backDispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
    DisposableEffect(backDispatcher) {
        val input = WebBackInput()
        backDispatcher?.addInput(input)
        onDispose { backDispatcher?.removeInput(input) }
    }

    Box(Modifier.fillMaxSize()) {
        CompositionLocalProvider(
            LocalAlwaysShowPlayerCollapseButton provides true,
            LocalDownloadsSupported provides false,
        ) {
            MobileApp(
                database = database,
                playbackController = playbackController,
                listenTogetherManager = listenTogetherManager,
                playerServices = playerServices,
                lyricsShareAction = { null },
                onExportStatistics = { false },
                onPickPlaylistCover = { null },
                onSavePlaylistCover = { _, _, _ -> Result.failure(UnsupportedOperationException()) },
                touchExplorationEnabled = false,
                resolveAndPlayVideo = { false },
                systemCountry = systemCountry,
                systemLanguage = systemLanguage,
                contentLanguageChoices = localeChoices.first,
                contentCountryChoices = localeChoices.second,
                appLanguageChoices = localeChoices.first,
                storageTotalBytes = null,
                storageFreeBytes = null,
                onRemoveDownloads = { 0 },
                onDownloadSongs = { 0 },
                onDownloadPlaylist = { 0 },
                onRemovePlaylistDownloads = { _, _ -> 0 },
                iosSettingsPageContent = { _, _ -> },
                supportsListenTogether = false,
                formatHistoryMonth = { formatMonthYear(browserLanguageTag(), it.toDouble()) },
                loginContent = { _, _, _, onTokenLogin ->
                    // Google sign-in needs an embedded browser; the web build signs in by pasting cookies instead.
                    LaunchedEffect(Unit) { onTokenLogin() }
                },
            )
        }
    }
}

private fun closestContentCountry(languageTag: String): String =
    likelyRegion(languageTag).takeIf { it in contentCountryCodes }
        // Maintainer decision (#5150): with no served region for the language, send US instead of an unserved gl.
        ?: "US"

private fun webContentLocaleChoices(displayTag: String): Pair<List<SettingsChoice>, List<SettingsChoice>> {
    val languages =
        BuildConfig.BUNDLED_LANGUAGE_TAGS
            .split(',')
            .filter(String::isNotBlank)
            .map { code -> SettingsChoice(code, languageDisplayName(code, code)) }
            .sortedBy(SettingsChoice::label)
    val countries =
        contentCountryCodes
            .map { code -> SettingsChoice(code, regionDisplayName(displayTag, code)) }
            .sortedBy(SettingsChoice::label)
    return languages to countries
}
