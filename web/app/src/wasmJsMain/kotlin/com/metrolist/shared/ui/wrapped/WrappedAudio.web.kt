package com.metrolist.shared.ui.wrapped

import com.metrolist.shared.model.SongItem

// Wrapped soundtracks download songs to files first; the browser build has no file storage for them.
internal actual fun createWrappedAudioLibrary(onInterrupted: () -> Unit): WrappedAudioLibrary =
    object : WrappedAudioLibrary {
        override suspend fun prepare(song: SongItem): String =
            throw UnsupportedOperationException("Wrapped soundtracks are unavailable in the browser")

        override fun close() {}
    }

internal actual fun createWrappedAudioPlayer(
    onEnded: () -> Unit,
    onFailure: () -> Unit,
    onInterrupted: () -> Unit,
    volume: Float,
): WrappedAudioPlayer =
    object : WrappedAudioPlayer {
        override suspend fun prepare(path: String) = throw UnsupportedOperationException("Wrapped soundtracks are unavailable in the browser")

        override fun play() {}

        override fun setVolume(volume: Float) {}

        override fun close() {}
    }
