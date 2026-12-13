package com.metrolist.shared.listentogether

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.WebPlaybackController
import com.metrolist.shared.ui.playback.PlaybackUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

internal class WebListenTogetherPlayback(
    private val controller: WebPlaybackController,
    private val scope: CoroutineScope,
) : ListenTogetherPlayback {
    private fun <T> derive(select: (PlaybackUiState) -> T): StateFlow<T> =
        controller.state.map(select).distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, select(controller.state.value))

    override val connected = MutableStateFlow(true)
    override val currentSong = derive { state -> state.currentPlaybackResource?.let { state.currentSong } }
    override val playing = derive { it.isPlaying }
    override val positionMs = controller.positionFlow
    override val durationMs = derive { it.durationMs }
    override val volume = controller.playbackVolume
    override val queue = derive { it.queue }
    override val readiness =
        derive { state ->
            when {
                state.error != null -> PlaybackReadiness.FAILED
                state.isLoading -> PlaybackReadiness.BUFFERING
                state.currentPlaybackResource != null -> PlaybackReadiness.READY
                else -> PlaybackReadiness.IDLE
            }
        }

    override fun currentPositionMs(): Long = controller.currentPositionMs()

    override fun currentQueueTitle(): String? = controller.state.value.queueTitle

    override fun currentQueueIndex(): Int = controller.state.value.currentQueueIndex

    override fun playbackSpeed(): Float = controller.state.value.playbackSpeed

    override suspend fun playQueueFromRemote(
        songs: List<SongItem>,
        startIndex: Int,
        title: String?,
    ): String? = controller.fromRemote { controller.playQueueFromRemote(songs, startIndex, title) }

    override fun setQueueTitleFromRemote(title: String?) = controller.setQueueTitle(title)

    override suspend fun replaceUpcomingQueueFromRemote(songs: List<SongItem>) = controller.fromRemote { controller.replaceUpcoming(songs) }

    override suspend fun addToQueueFromRemote(song: SongItem) = controller.fromRemote { controller.addToQueue(listOf(song)) }

    override suspend fun skipToNextFromRemote() = controller.fromRemote { controller.skipToNext() }

    override suspend fun skipToPreviousFromRemote() = controller.fromRemote { controller.skipToPrevious() }

    override suspend fun setPlayingFromRemote(playing: Boolean) = controller.fromRemote { controller.setPlaying(playing) }

    override suspend fun seekToFromRemote(positionMs: Long) = controller.fromRemote { controller.seekTo(positionMs) }

    override suspend fun setPlaybackSpeedFromRemote(speed: Float) = controller.fromRemote { controller.setPlaybackSpeed(speed) }

    override suspend fun setVolumeFromRemote(volume: Float) = controller.setPlaybackVolume(volume.coerceIn(0f, 1f))
}
