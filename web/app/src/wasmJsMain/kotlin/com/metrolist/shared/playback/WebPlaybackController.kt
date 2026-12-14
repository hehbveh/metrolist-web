package com.metrolist.shared.playback

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.Event
import com.metrolist.shared.db.localUtcOffsetMinutes
import com.metrolist.shared.db.upsertHistorySong
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.listentogether.ListenTogetherManager
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.buildRadioQueueRecommendations
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.playback.PlaybackError
import com.metrolist.shared.ui.playback.PlaybackUiState
import com.metrolist.shared.ui.playback.isQualifiedLocalPlay
import com.metrolist.shared.ui.playback.preferredPlaybackDurationMs
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.extraction.models.toContentHints
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.metrolist.shared.youtube.playback.StreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.TimeSource

/**
 * Plays the queue through two HTMLAudioElement decks: the active one plays the current song while the other prepares
 * the next, so tracks can crossfade or follow without a resolve gap. Streams are resolved by the shared resolver as
 * plain files (no SABR or HLS, which the element cannot play) and fetched through the CORS proxy set up in index.html.
 */
class WebPlaybackController(
    private val streamResolver: StreamResolver,
    private val database: MusicDatabase,
    private val scope: CoroutineScope,
) : PlaybackController {
    private val mutableState = MutableStateFlow(PlaybackUiState(isPitchProcessingAvailable = false, isAudioProcessingAvailable = false))
    override val state: StateFlow<PlaybackUiState> = mutableState.asStateFlow()

    private val position = MutableStateFlow(0L)
    override val positionFlow: StateFlow<Long> = position.asStateFlow()

    private val buffered = MutableStateFlow(0L)
    override val bufferedPositionFlow: StateFlow<Long> = buffered.asStateFlow()

    private val volume = MutableStateFlow(1f)
    override val playbackVolume: StateFlow<Float> = volume.asStateFlow()

    override val supportsVideoPlayback: Boolean get() = false
    override val supportsCasting: Boolean get() = false

    private val decks = List(2) { deck -> WebAudio { event, position, duration -> onAudioEvent(deck, event, position, duration) } }
    private var activeDeck = 0
    private val audio: WebAudio get() = decks[activeDeck]

    private class PreparedTrack(
        val song: SongItem,
        val resource: PlaybackResource,
        val deck: Int,
    ) {
        var ready = false
    }

    private var prepared: PreparedTrack? = null
    private var preparingSong: SongItem? = null
    private var prepareJob: Job? = null

    private inner class Crossfade(
        val outgoingDeck: Int,
        val startMs: Long,
        val endMs: Long,
        val outgoingListening: ListeningRecord?,
    ) {
        var skip: PlaybackCrossfadeSkip? = null
        var progress = 0f
    }

    private var crossfade: Crossfade? = null
    private var crossfadeJob: Job? = null
    private val clockOrigin = TimeSource.Monotonic.markNow()
    private val json = Json

    private var queue: List<SongItem> = emptyList()
    private var unshuffledQueue: List<SongItem>? = null
    private var index = -1
    private var loadJob: Job? = null
    private var loadGeneration = 0L
    private var retriedCurrent = false
    private var currentResource: PlaybackResource? = null

    private var radioJob: Job? = null
    private var radioSeedId: String? = null
    private var radioContinuation: String? = null
    private var radioSongsOnly = false
    private var finiteQueue = false

    private var listening: ListeningRecord? = null

    private var listenTogether: ListenTogetherManager? = null
    private var remoteDriven = false
    private val guestLocked: Boolean get() = !remoteDriven && listenTogether?.isGuestPlaybackLocked == true
    private var lastStatePositionUpdate = 0L

    init {
        MediaSession.bind { action, seconds ->
            when (action) {
                "play" -> if (!mutableState.value.isPlaying) togglePlayPause()
                "pause" -> if (mutableState.value.isPlaying) togglePlayPause()
                "next" -> skipToNext()
                "previous" -> skipToPrevious()
                "seek" -> seekTo((seconds * 1000).toLong())
                "forward" -> seekTo(currentPositionMs() + (seconds * 1000).toLong())
                "backward" -> seekTo((currentPositionMs() - (seconds * 1000).toLong()).coerceAtLeast(0))
            }
        }
    }

    internal fun bindListenTogether(manager: ListenTogetherManager) {
        listenTogether = manager
    }

    /** Runs a Listen Together command, which a locked guest must still apply. */
    internal fun <T> fromRemote(block: () -> T): T {
        remoteDriven = true
        try {
            return block()
        } finally {
            remoteDriven = false
        }
    }

    override fun currentPositionMs(): Long = (audio.positionSeconds * 1000).toLong()

    // region Queue

    override fun play(
        song: SongItem,
        queue: List<SongItem>,
        songsOnly: Boolean,
    ) {
        if (guestLocked) return
        val songs = queue.ifEmpty { listOf(song) }.filterNot { it.isUnavailable && it.id != song.id }
        val start = songs.indexOfFirst { it === song }.takeIf { it >= 0 } ?: songs.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
        replaceQueue(songs, start, title = null, finite = queue.isNotEmpty(), songsOnly = songsOnly)
        if (queue.size <= 1 && song.startsRadio) startRecommendations(song.id)
    }

    override fun playQueue(
        songs: List<SongItem>,
        startIndex: Int,
        queueTitle: String?,
    ) {
        if (guestLocked) return
        if (songs.none { !it.isUnavailable }) return
        val start = startIndex.coerceIn(0, songs.lastIndex)
        replaceQueue(songs, start, queueTitle, finite = true, songsOnly = false)
        startRecommendations(songs[start].id)
    }

    override fun shuffleQueue(
        songs: List<SongItem>,
        queueTitle: String?,
        songsOnly: Boolean,
    ) {
        if (guestLocked) return
        val playable = songs.filterNot { it.isUnavailable }
        if (playable.isEmpty()) return
        replaceQueue(playable.shuffled(), 0, queueTitle, finite = true, songsOnly = songsOnly)
        unshuffledQueue = playable
        mutableState.update { it.copy(isShuffled = true) }
        startRecommendations(queue.first().id)
    }

    override fun startRadio(song: SongItem) {
        if (guestLocked) return
        replaceQueue(listOf(song), 0, title = null, finite = false, songsOnly = false)
        startRecommendations(song.id)
    }

    override fun playNext(songs: List<SongItem>) {
        if (guestLocked) return
        if (songs.isEmpty()) return
        if (index !in queue.indices) {
            play(songs.first(), songs)
            return
        }
        setQueue(queue.take(index + 1) + songs + queue.drop(index + 1), index)
    }

    override fun addToQueue(songs: List<SongItem>) {
        if (guestLocked) return
        if (songs.isEmpty()) return
        if (index !in queue.indices) {
            play(songs.first(), songs)
            return
        }
        setQueue(queue + songs, index)
    }

    override fun playQueueIndex(index: Int) {
        if (guestLocked) return
        if (index in queue.indices) load(index)
    }

    override fun playSuggestedTrack(song: SongItem) {
        if (guestLocked) return
        val suggestions = mutableState.value.suggestedTracks
        setQueue(queue + song, index, suggestions.filterNot { it.id == song.id })
        load(queue.lastIndex)
    }

    override fun removeQueueItem(index: Int) {
        if (guestLocked) return
        if (index !in queue.indices || index == this.index) return
        val newIndex = if (index < this.index) this.index - 1 else this.index
        setQueue(queue.filterIndexed { i, _ -> i != index }, newIndex)
    }

    override fun moveQueueItem(
        from: Int,
        to: Int,
    ) {
        if (guestLocked) return
        if (from !in queue.indices || to !in queue.indices || from == to) return
        val items = queue.toMutableList()
        val moved = items.removeAt(from)
        items.add(to, moved)
        val current = queue.getOrNull(index)
        setQueue(items, items.indexOfFirst { it === current }.coerceAtLeast(0))
    }

    override fun reorderQueue(order: List<Int>): Boolean {
        if (guestLocked) return false
        if (order.sorted() != queue.indices.toList()) return false
        val current = queue.getOrNull(index)
        val items = order.map { queue[it] }
        setQueue(items, items.indexOfFirst { it === current }.coerceAtLeast(0))
        return true
    }

    override fun toggleShuffle() {
        if (guestLocked) return
        val current = queue.getOrNull(index) ?: return
        val original = unshuffledQueue
        if (original == null) {
            val rest = queue.filterIndexed { i, _ -> i != index }.shuffled()
            unshuffledQueue = queue
            setQueue(listOf(current) + rest, 0)
            mutableState.update { it.copy(isShuffled = true) }
        } else {
            unshuffledQueue = null
            setQueue(original, original.indexOfFirst { it === current }.takeIf { it >= 0 } ?: original.indexOfFirst { it.id == current.id })
            mutableState.update { it.copy(isShuffled = false) }
        }
    }

    override fun toggleRepeat() {
        if (guestLocked) return
        mutableState.update {
            it.copy(
                repeatMode =
                    when (it.repeatMode) {
                        RepeatMode.OFF -> RepeatMode.ALL
                        RepeatMode.ALL -> RepeatMode.ONE
                        RepeatMode.ONE -> RepeatMode.OFF
                    },
            )
        }
    }

    internal fun playQueueFromRemote(
        songs: List<SongItem>,
        startIndex: Int,
        title: String?,
    ): String? {
        val playable = songs.filterNot { it.isUnavailable }
        if (playable.isEmpty()) return null
        val requested = songs.getOrNull(startIndex)
        val start = playable.indexOfFirst { it === requested }.coerceAtLeast(0)
        replaceQueue(playable, start, title, finite = true, songsOnly = false)
        return playable[start].id
    }

    internal fun setQueueTitle(title: String?) {
        mutableState.update { it.copy(queueTitle = title) }
    }

    internal fun replaceUpcoming(songs: List<SongItem>) {
        if (index !in queue.indices) return
        setQueue(queue.subList(0, index + 1) + songs.filterNot { it.isUnavailable }, index)
    }

    internal fun setPlaying(playing: Boolean) {
        if (mutableState.value.isPlaying != playing) togglePlayPause()
    }

    private fun replaceQueue(
        songs: List<SongItem>,
        start: Int,
        title: String?,
        finite: Boolean,
        songsOnly: Boolean,
    ) {
        radioJob?.cancel()
        radioSeedId = null
        radioContinuation = null
        radioSongsOnly = songsOnly
        finiteQueue = finite
        unshuffledQueue = null
        mutableState.update { it.copy(queueTitle = title, isShuffled = false, suggestedTracks = emptyList(), queueChips = emptyList()) }
        setQueue(songs, start)
        load(start)
    }

    private fun setQueue(
        songs: List<SongItem>,
        currentIndex: Int,
        suggestions: List<SongItem> = mutableState.value.suggestedTracks,
    ) {
        queue = songs
        index = currentIndex
        mutableState.update {
            it.copy(
                queue = songs,
                queueEntries = null,
                currentQueueIndex = currentIndex,
                suggestedTracks = suggestions,
                canExtendQueue = radioContinuation != null,
            )
        }
    }

    // endregion

    // region Transport

    override fun togglePlayPause() {
        if (guestLocked) return
        val snapshot = mutableState.value
        when {
            snapshot.currentSong == null -> return
            snapshot.isPlaying -> {
                audio.pause()
                crossfade?.let { decks[it.outgoingDeck].pause() }
                mutableState.update { it.copy(isPlaying = false) }
            }
            currentResource == null && loadJob?.isActive != true -> load(index, startPositionMs = position.value)
            else -> {
                mutableState.update { it.copy(isPlaying = true) }
                audio.play()
                crossfade?.let { decks[it.outgoingDeck].play() }
            }
        }
    }

    override fun seekTo(positionMs: Long) {
        if (guestLocked) return
        val target = positionMs.coerceAtLeast(0)
        endCrossfade()
        audio.seek(target / 1000.0)
        position.value = target
        mutableState.update { it.copy(positionMs = target) }
        if (!remoteDriven) listenTogether?.sendSeek(target)
    }

    override fun skipToNext() {
        if (guestLocked) return
        // The incoming song is already current during a fade, so skipping finishes the fade instead of skipping it.
        val fade = crossfade
        if (fade != null) {
            if (fade.skip == null) fade.skip = PlaybackCrossfadeSkip(fade.progress, clockMs())
            return
        }
        advance(userInitiated = true)
    }

    override fun skipToPrevious() {
        if (guestLocked) return
        when {
            currentPositionMs() > 3_000L -> seekTo(0)
            index > 0 -> load(index - 1)
            mutableState.value.repeatMode == RepeatMode.ALL && queue.isNotEmpty() -> load(queue.lastIndex)
            else -> seekTo(0)
        }
    }

    override fun setPlaybackSpeed(speed: Float) {
        if (guestLocked) return
        decks.forEach { it.setRate(speed.toDouble()) }
        mutableState.update { it.copy(playbackSpeed = speed) }
    }

    override fun setPlaybackVolume(volume: Float) {
        this.volume.value = volume.coerceIn(0f, 1f)
        decks.forEach { it.setVolume(this.volume.value.toDouble()) }
    }

    private fun advance(userInitiated: Boolean) {
        val repeat = mutableState.value.repeatMode
        when {
            !userInitiated && repeat == RepeatMode.ONE -> {
                seekTo(0)
                audio.play()
            }
            index < queue.lastIndex -> load(index + 1)
            mutableState.value.suggestedTracks.isNotEmpty() -> playSuggestedTrack(mutableState.value.suggestedTracks.first())
            repeat == RepeatMode.ALL && queue.isNotEmpty() -> load(0)
            else -> {
                finishListening()
                audio.pause()
                mutableState.update { it.copy(isPlaying = false) }
            }
        }
    }

    // endregion

    // region Loading

    private fun load(
        queueIndex: Int,
        startPositionMs: Long = 0L,
        refresh: Boolean = false,
    ) {
        val song = queue.getOrNull(queueIndex) ?: return
        endCrossfade()
        val ready = prepared?.takeIf { !refresh && startPositionMs == 0L && it.song === song }
        if (ready != null) {
            prepared = null
            preparingSong = null
            finishListening()
            audio.stop()
            startPrepared(ready, queueIndex, fadeIn = false)
            return
        }
        discardPrepared()
        finishListening()
        index = queueIndex
        retriedCurrent = refresh
        currentResource = null
        loadJob?.cancel()
        val generation = ++loadGeneration
        if (!refresh) audio.stop()
        position.value = startPositionMs
        buffered.value = 0L
        mutableState.update {
            it.copy(
                currentSong = song,
                currentQueueIndex = queueIndex,
                positionMs = startPositionMs,
                durationMs = (song.duration ?: 0L) * 1000L,
                isLoading = true,
                isPlaying = true,
                error = null,
                playbackResource = null,
                bufferedPositionMs = 0L,
            )
        }
        publishMetadata(song)
        loadJob =
            scope.launch {
                val hints = song.toContentHints().withStreamCapabilities(allowHls = false, allowSabr = false, allowProgressive = true)
                val resource =
                    try {
                        if (refresh) streamResolver.refresh(song.id, hints, sourceSong = song) else streamResolver.resolve(song.id, hints, sourceSong = song)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Logger.w(TAG, "Stream resolution failed for ${song.id}", error)
                        if (generation == loadGeneration) failCurrent()
                        return@launch
                    }
                if (generation != loadGeneration) return@launch
                if (!resource.isDirectFile) {
                    Logger.w(TAG, "Resolver returned a stream the browser cannot play for ${song.id}")
                    failCurrent()
                    return@launch
                }
                currentResource = resource
                mutableState.update {
                    it.copy(
                        playbackResource = resource,
                        durationMs = preferredPlaybackDurationMs(resource.durationSeconds ?: song.duration, 0L),
                    )
                }
                audio.setRate(mutableState.value.playbackSpeed.toDouble())
                audio.setVolume(volume.value.toDouble())
                audio.setTransitionGain(1.0)
                audio.load(proxiedMediaUrl(resource.url, json.encodeToString(resource.headers)), startPositionMs / 1000.0)
                if (mutableState.value.isPlaying) audio.play()
                listening = ListeningRecord(song)
                if (queueIndex >= queue.lastIndex - 1) continueRecommendations()
            }
    }

    private fun publishMetadata(song: SongItem) =
        MediaSession.metadata(
            title = song.title,
            artist = song.artists.joinToString { it.name },
            album = song.album?.name.orEmpty(),
            artworkUrl = song.thumbnail.orEmpty(),
        )

    private fun failCurrent() {
        mutableState.update { it.copy(isLoading = false, isPlaying = false, error = PlaybackError.STREAM_UNAVAILABLE) }
        val song = queue.getOrNull(index) ?: return
        scope.launch {
            val _ = runCatching { streamResolver.reportPlaybackFailure(song.id, currentResource?.clientName, null) }
        }
        if (index < queue.lastIndex) advance(userInitiated = false)
    }

    private fun onAudioEvent(
        deck: Int,
        event: String,
        positionSeconds: Double,
        durationSeconds: Double,
    ) {
        if (deck != activeDeck) {
            onInactiveDeckEvent(deck, event)
            return
        }
        val positionMs = (positionSeconds * 1000).toLong()
        when (event) {
            "timeupdate" -> {
                position.value = positionMs
                listening?.tick(playing = mutableState.value.isPlaying)
                prepareUpcoming(positionMs)
                maybeStartCrossfade(positionMs)
                if (positionMs - lastStatePositionUpdate !in 0..999) {
                    lastStatePositionUpdate = positionMs
                    mutableState.update { it.copy(positionMs = positionMs) }
                    MediaSession.position(durationSeconds, positionSeconds, mutableState.value.playbackSpeed.toDouble())
                }
            }
            "buffered" -> {
                buffered.value = positionMs
                mutableState.update { it.copy(bufferedPositionMs = positionMs) }
            }
            "playing" -> {
                listening?.tick(playing = true)
                mutableState.update { it.copy(isPlaying = true, isLoading = false, isReconnecting = false) }
                MediaSession.playing(true)
            }
            "pause" -> {
                listening?.tick(playing = false)
                if (mutableState.value.currentSong != null && currentResource != null) {
                    mutableState.update { it.copy(isPlaying = false) }
                }
                MediaSession.playing(false)
            }
            "blocked" -> mutableState.update { it.copy(isPlaying = false, isLoading = false) }
            "waiting" -> mutableState.update { it.copy(isLoading = true) }
            "canplay" -> mutableState.update { it.copy(isLoading = false) }
            "durationchange" ->
                if (durationSeconds > 0) {
                    mutableState.update {
                        it.copy(durationMs = preferredPlaybackDurationMs(currentResource?.durationSeconds, (durationSeconds * 1000).toLong()))
                    }
                }
            "seeked" -> position.value = positionMs
            "ended" -> advance(userInitiated = false)
            "error" -> onStreamError(positionMs)
        }
    }

    // Stream URLs expire and some clients get rejected mid-song: resolve once more from the same position, then give up.
    private fun onStreamError(positionMs: Long) {
        if (currentResource == null) return
        Logger.w(TAG, "Audio element error code=${audio.errorCode} client=${currentResource?.clientName}")
        if (!retriedCurrent) {
            mutableState.update { it.copy(isReconnecting = true) }
            load(index, startPositionMs = positionMs, refresh = true)
        } else {
            failCurrent()
        }
    }

    // endregion

    // region Crossfade

    private fun onInactiveDeckEvent(
        deck: Int,
        event: String,
    ) {
        val fade = crossfade
        val next = prepared
        when {
            fade != null && fade.outgoingDeck == deck ->
                when (event) {
                    "ended", "error" -> endCrossfade()
                    "playing" -> fade.outgoingListening?.tick(playing = true)
                    "pause" -> fade.outgoingListening?.tick(playing = false)
                }
            next != null && next.deck == deck ->
                when (event) {
                    "canplay" -> next.ready = true
                    // preparingSong stays set, so a failed song is not retried; the normal load path takes over.
                    "error" -> {
                        prepared = null
                        decks[deck].stop()
                    }
                }
        }
    }

    // Matches advance(): the next queue item, then the first suggestion, then the queue start under repeat-all.
    private fun upcomingSong(): SongItem? {
        val state = mutableState.value
        return when {
            state.repeatMode == RepeatMode.ONE -> null
            index < queue.lastIndex -> queue[index + 1]
            state.suggestedTracks.isNotEmpty() -> state.suggestedTracks.first()
            state.repeatMode == RepeatMode.ALL && queue.isNotEmpty() -> queue[0]
            else -> null
        }
    }

    private fun prepareUpcoming(positionMs: Long) {
        if (crossfade != null || currentResource == null) return
        val durationMs = mutableState.value.durationMs
        val leadMs = (Settings.shared.crossfadeDuration * 1000f).toLong() + PREPARE_LEAD_MS
        if (durationMs <= 0L || durationMs - positionMs > leadMs) return
        val next = upcomingSong() ?: return
        if (preparingSong === next) return
        discardPrepared()
        preparingSong = next
        val deck = 1 - activeDeck
        prepareJob =
            scope.launch {
                val hints = next.toContentHints().withStreamCapabilities(allowHls = false, allowSabr = false, allowProgressive = true)
                val resource =
                    try {
                        streamResolver.resolve(next.id, hints, sourceSong = next)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Logger.w(TAG, "Could not prepare the next stream for ${next.id}", error)
                        return@launch
                    }
                if (preparingSong !== next || !resource.isDirectFile) return@launch
                prepared = PreparedTrack(next, resource, deck)
                decks[deck].setRate(mutableState.value.playbackSpeed.toDouble())
                decks[deck].setVolume(volume.value.toDouble())
                decks[deck].setTransitionGain(0.0)
                decks[deck].load(proxiedMediaUrl(resource.url, json.encodeToString(resource.headers)), 0.0)
            }
    }

    private fun discardPrepared() {
        prepareJob?.cancel()
        prepareJob = null
        preparingSong = null
        prepared?.let { decks[it.deck].stop() }
        prepared = null
    }

    private fun maybeStartCrossfade(positionMs: Long) {
        val next = prepared?.takeIf { it.ready } ?: return
        val current = queue.getOrNull(index) ?: return
        if (crossfade != null || !mutableState.value.isPlaying) return
        if (next.song !== upcomingSong()) {
            discardPrepared()
            return
        }
        val durationMs = mutableState.value.durationMs
        val fadeMs =
            playbackCrossfadeDurationMs(
                enabled = Settings.shared.crossfadeEnabled,
                preserveSameAlbumGapless = Settings.shared.crossfadeGapless,
                sameAlbum = songsShareAlbum(current, next.song),
                configuredDurationMs = (Settings.shared.crossfadeDuration * 1000f).toLong(),
                outgoingDurationMs = durationMs,
                incomingDurationMs = preferredPlaybackDurationMs(next.resource.durationSeconds ?: next.song.duration, 0L),
            )
        if (fadeMs <= 0L || !shouldStartPlaybackCrossfade(positionMs, durationMs, fadeMs, incomingIsRendering = true)) return
        val fade = Crossfade(activeDeck, startMs = positionMs, endMs = durationMs, outgoingListening = listening)
        listening = null
        prepared = null
        preparingSong = null
        crossfade = fade
        // Like the other platforms, the incoming song becomes current when the fade starts.
        startPrepared(next, queueIndexFor(next.song), fadeIn = true)
        crossfadeJob =
            scope.launch {
                while (crossfade === fade) {
                    updateCrossfade(fade)
                    delay(CROSSFADE_TICK_MS)
                }
            }
    }

    private fun queueIndexFor(song: SongItem): Int =
        when {
            index < queue.lastIndex && queue[index + 1] === song -> index + 1
            queue.firstOrNull() === song && mutableState.value.repeatMode == RepeatMode.ALL && index == queue.lastIndex -> 0
            else -> {
                setQueue(queue + song, index, mutableState.value.suggestedTracks.filterNot { it.id == song.id })
                queue.lastIndex
            }
        }

    private fun updateCrossfade(fade: Crossfade) {
        val outgoingMs = (decks[fade.outgoingDeck].positionSeconds * 1000).toLong()
        val positional = playbackCrossfadeProgress(fade.startMs, fade.endMs, outgoingMs)
        val progress = fade.skip?.progress(clockMs(), mutableState.value.isPlaying)?.coerceAtLeast(positional) ?: positional
        fade.progress = maxOf(fade.progress, progress)
        if (fade.progress >= 1f) {
            endCrossfade()
            return
        }
        val (outgoingGain, incomingGain) = playbackCrossfadeGains(fade.progress)
        decks[fade.outgoingDeck].setTransitionGain(outgoingGain.toDouble())
        audio.setTransitionGain(incomingGain.toDouble())
    }

    /** Stops the outgoing deck of a running fade, if any, and leaves the current song at full volume. */
    private fun endCrossfade() {
        val fade = crossfade ?: return
        crossfade = null
        crossfadeJob?.cancel()
        crossfadeJob = null
        decks[fade.outgoingDeck].stop()
        decks[fade.outgoingDeck].setTransitionGain(1.0)
        audio.setTransitionGain(1.0)
        fade.outgoingListening?.let(::recordListening)
    }

    private fun startPrepared(
        next: PreparedTrack,
        queueIndex: Int,
        fadeIn: Boolean,
    ) {
        loadJob?.cancel()
        ++loadGeneration
        index = queueIndex
        retriedCurrent = false
        activeDeck = next.deck
        currentResource = next.resource
        position.value = 0L
        buffered.value = 0L
        lastStatePositionUpdate = 0L
        mutableState.update {
            it.copy(
                currentSong = next.song,
                currentQueueIndex = queueIndex,
                positionMs = 0L,
                durationMs = preferredPlaybackDurationMs(next.resource.durationSeconds ?: next.song.duration, 0L),
                isLoading = !next.ready,
                isPlaying = true,
                error = null,
                playbackResource = next.resource,
                bufferedPositionMs = 0L,
            )
        }
        publishMetadata(next.song)
        audio.setTransitionGain(if (fadeIn) 0.0 else 1.0)
        audio.play()
        listening = ListeningRecord(next.song)
        if (queueIndex >= queue.lastIndex - 1) continueRecommendations()
    }

    private fun clockMs(): Long = clockOrigin.elapsedNow().inWholeMilliseconds

    // endregion

    // region Radio

    private val SongItem.startsRadio: Boolean get() = !isPodcast && !isLocal && !id.startsWith("local_")

    private fun startRecommendations(seedSongId: String) {
        radioJob?.cancel()
        radioSeedId = seedSongId
        radioContinuation = null
        if (finiteQueue && !Settings.shared.autoLoadMore) return
        radioJob =
            scope.launch {
                mutableState.update { it.copy(isQueueLoading = true) }
                try {
                    val page = GlobalYouTubeRepository.instance.startRadioQueue(seedSongId)
                    radioContinuation = page.continuation
                    mutableState.update { it.copy(suggestedTracks = recommendations(page.songs), queueChips = page.chips) }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Logger.w(TAG, "Failed to load radio recommendations", error)
                } finally {
                    mutableState.update { it.copy(isQueueLoading = false, canExtendQueue = radioContinuation != null) }
                }
            }
    }

    private fun continueRecommendations() {
        if (mutableState.value.suggestedTracks.size > 3 || radioJob?.isActive == true) return
        val continuation = radioContinuation ?: return
        radioJob =
            scope.launch {
                try {
                    val page = GlobalYouTubeRepository.instance.continueRadioQueue(continuation)
                    radioContinuation = page.continuation
                    mutableState.update { it.copy(suggestedTracks = it.suggestedTracks + recommendations(page.songs)) }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Logger.w(TAG, "Failed to continue radio queue", error)
                } finally {
                    mutableState.update { it.copy(canExtendQueue = radioContinuation != null) }
                }
            }
    }

    private fun recommendations(songs: List<SongItem>): List<SongItem> {
        val excluded = (queue + mutableState.value.suggestedTracks).mapTo(mutableSetOf()) { it.id } + setOfNotNull(radioSeedId)
        return buildRadioQueueRecommendations(songs, excluded, QUEUE_SOURCE_AUTO_MIX, { false }, songsOnly = radioSongsOnly)
    }

    // endregion

    // region History

    private inner class ListeningRecord(
        val song: SongItem,
    ) {
        private var playedMs = 0L
        private var playingSince: TimeSource.Monotonic.ValueTimeMark? = null

        fun tick(playing: Boolean) {
            playingSince?.let { playedMs += it.elapsedNow().inWholeMilliseconds }
            playingSince = if (playing) TimeSource.Monotonic.markNow() else null
        }

        fun finish(): Long {
            tick(playing = false)
            return playedMs
        }
    }

    private fun finishListening() {
        val record = listening ?: return
        listening = null
        recordListening(record)
    }

    private fun recordListening(record: ListeningRecord) {
        val playTimeMs = record.finish()
        val song = record.song
        if (!isQualifiedLocalPlay(playTimeMs, Settings.shared.historyDuration, Settings.shared.pauseListenHistory)) return
        scope.launch {
            try {
                val playedAt = Clock.System.now()
                database.withDatabaseTransaction {
                    val dao = database.dao()
                    dao.upsertHistorySong(song)
                    dao.incrementTotalPlayTime(song.id, playTimeMs)
                    dao.insert(
                        Event(
                            songId = song.id,
                            timestamp = playedAt.toLocalDateTime(TimeZone.UTC),
                            playTime = playTimeMs,
                            source = "LOCAL",
                            utcOffsetMinutes = localUtcOffsetMinutes(playedAt.toEpochMilliseconds()),
                        ),
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Logger.w(TAG, "Failed to record local play id=${song.id}", error)
            }
        }
    }

    // endregion

    private companion object {
        const val TAG = "WebPlayback"
        const val PREPARE_LEAD_MS = 20_000L
        const val CROSSFADE_TICK_MS = 40L
    }
}
