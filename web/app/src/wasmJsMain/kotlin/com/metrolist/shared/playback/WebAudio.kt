package com.metrolist.shared.playback

// One deck is one HTMLAudioElement. Crossfades overlap two decks. Events reach Kotlin as (name, positionSeconds, durationSeconds).
internal class WebAudio(
    onEvent: (event: String, position: Double, duration: Double) -> Unit,
) {
    private val element: JsAny = createAudioElement(onEvent)
    private var volume = 1.0
    private var transitionGain = 1.0

    val positionSeconds: Double get() = audioCurrentTime(element)

    val errorCode: Int get() = audioErrorCode(element)

    fun load(
        url: String,
        startSeconds: Double,
    ) = audioLoad(element, url, startSeconds)

    fun play() = audioPlay(element)

    fun pause() = audioPause(element)

    fun stop() = audioStop(element)

    fun seek(seconds: Double) = audioSeek(element, seconds)

    fun setRate(rate: Double) = audioSetRate(element, rate)

    fun setVolume(volume: Double) {
        this.volume = volume
        audioSetGain(element, playbackOutputGain(volume.toFloat(), 1f, transitionGain.toFloat()).toDouble())
    }

    /** The crossfade share of this deck's output, multiplied with the user's volume. */
    fun setTransitionGain(gain: Double) {
        transitionGain = gain
        setVolume(volume)
    }
}

// iOS ignores HTMLMediaElement.volume, so there each deck plays through a Web Audio gain node; the proxy's CORS
// headers let the element feed Web Audio. iOS also refuses play() from a timer for an element the user never started,
// so the first tap plays a moment of silence on every idle deck before a crossfade needs it.
private fun createAudioElement(onEvent: (String, Double, Double) -> Unit): JsAny =
    js(
        """(function(cb){
        const output = window.__metrolistAudioOutput || (window.__metrolistAudioOutput = (() => {
            const Context = window.AudioContext || window.webkitAudioContext;
            const probe = new Audio();
            probe.volume = 0.5;
            const context = probe.volume === 0.5 || !Context ? null : new Context();
            if (context && navigator.audioSession) { try { navigator.audioSession.type = 'playback'; } catch (e) {} }
            const state = { context, decks: [], silence: 'data:audio/wav;base64,UklGRuwAAABXQVZFZm10IBAAAAABAAEAQB8AAEAfAAABAAgAZGF0YcgAAACAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgA==' };
            const unlock = () => {
                if (context && context.state !== 'running') context.resume().catch(() => {});
                state.decks.forEach((deck) => {
                    if (deck.__metrolistUnlocked || deck.getAttribute('src')) return;
                    deck.__metrolistUnlocked = true;
                    deck.src = state.silence;
                    const done = () => { if (deck.src === state.silence) { deck.removeAttribute('src'); deck.load(); } };
                    const p = deck.play();
                    if (p && p.then) p.then(() => { deck.pause(); done(); }, done); else done();
                });
            };
            ['pointerdown', 'touchend', 'keydown'].forEach((name) => document.addEventListener(name, unlock, true));
            return state;
        })());
        const a = new Audio();
        a.preload = 'auto';
        if (output.context) {
            const context = output.context;
            a.crossOrigin = 'anonymous';
            const gain = context.createGain();
            context.createMediaElementSource(a).connect(gain).connect(context.destination);
            a.__metrolistGain = (value) => gain.gain.setTargetAtTime(value, context.currentTime, 0.015);
            a.__metrolistResume = () => { if (context.state !== 'running') context.resume().catch(() => {}); };
        } else {
            a.__metrolistGain = (value) => { a.volume = value; };
            a.__metrolistResume = () => {};
        }
        output.decks.push(a);
        const duration = () => isFinite(a.duration) ? a.duration : 0;
        const report = (name) => { if (a.src !== output.silence) cb(name, a.currentTime || 0, duration()); };
        ['playing', 'pause', 'ended', 'waiting', 'canplay', 'durationchange', 'timeupdate', 'error', 'seeked']
            .forEach((name) => a.addEventListener(name, () => report(name)));
        a.addEventListener('progress', () => {
            if (a.src === output.silence) return;
            const ranges = a.buffered;
            let end = 0;
            for (let i = 0; i < ranges.length; i++) if (ranges.start(i) <= a.currentTime + 1) end = Math.max(end, ranges.end(i));
            cb('buffered', end, duration());
        });
        a.__metrolistReport = report;
        return a;
    })(onEvent)""",
    )

private fun audioCurrentTime(element: JsAny): Double = js("element.currentTime || 0")

private fun audioErrorCode(element: JsAny): Int = js("element.error ? element.error.code : 0")

private fun audioLoad(
    element: JsAny,
    url: String,
    startSeconds: Double,
): Unit =
    js(
        """(function(){
        element.src = url;
        if (startSeconds > 0) element.addEventListener('loadedmetadata', () => { element.currentTime = startSeconds; }, { once: true });
        element.load();
    })()""",
    )

// Autoplay policies reject play() until the page has seen a user gesture; report that as a pause.
private fun audioPlay(element: JsAny): Unit =
    js(
        """(function(){
        element.__metrolistResume();
        const p = element.play();
        if (p && p.catch) p.catch(() => element.__metrolistReport('blocked'));
    })()""",
    )

private fun audioPause(element: JsAny): Unit = js("element.pause()")

private fun audioStop(element: JsAny): Unit = js("(function(){ element.pause(); element.removeAttribute('src'); element.load(); })()")

private fun audioSeek(
    element: JsAny,
    seconds: Double,
): Unit = js("(function(){ try { element.currentTime = seconds; } catch (e) {} })()")

private fun audioSetRate(
    element: JsAny,
    rate: Double,
): Unit = js("(function(){ element.playbackRate = rate; element.preservesPitch = true; })()")

private fun audioSetGain(
    element: JsAny,
    gain: Double,
): Unit = js("element.__metrolistGain(Math.max(0, Math.min(1, gain)))")

// Builds the proxied stream URL; index.html owns the proxy configuration.
internal fun proxiedMediaUrl(
    url: String,
    headersJson: String,
): String = js("window.metrolistProxyMediaUrl ? window.metrolistProxyMediaUrl(url, headersJson) : url")

internal object MediaSession {
    fun bind(onAction: (action: String, seconds: Double) -> Unit) = mediaSessionBind(onAction)

    fun metadata(
        title: String,
        artist: String,
        album: String,
        artworkUrl: String,
    ) = mediaSessionMetadata(title, artist, album, artworkUrl)

    fun playing(isPlaying: Boolean) = mediaSessionState(if (isPlaying) "playing" else "paused")

    fun clear() = mediaSessionState("none")

    fun position(
        durationSeconds: Double,
        positionSeconds: Double,
        rate: Double,
    ) = mediaSessionPosition(durationSeconds, positionSeconds, rate)
}

private fun mediaSessionBind(onAction: (String, Double) -> Unit): Unit =
    js(
        """(function(cb){
        if (!('mediaSession' in navigator)) return;
        const set = (action, handler) => { try { navigator.mediaSession.setActionHandler(action, handler); } catch (e) {} };
        set('play', () => cb('play', 0));
        set('pause', () => cb('pause', 0));
        set('nexttrack', () => cb('next', 0));
        set('previoustrack', () => cb('previous', 0));
        set('seekto', (details) => cb('seek', details.seekTime || 0));
        set('seekforward', (details) => cb('forward', details.seekOffset || 10));
        set('seekbackward', (details) => cb('backward', details.seekOffset || 10));
    })(onAction)""",
    )

private fun mediaSessionMetadata(
    title: String,
    artist: String,
    album: String,
    artworkUrl: String,
): Unit =
    js(
        """(function(){
        if (!('mediaSession' in navigator) || typeof MediaMetadata === 'undefined') return;
        navigator.mediaSession.metadata = new MediaMetadata({ title, artist, album, artwork: artworkUrl ? [{ src: artworkUrl, sizes: '544x544' }] : [] });
    })()""",
    )

private fun mediaSessionState(state: String): Unit =
    js("(function(){ if ('mediaSession' in navigator) navigator.mediaSession.playbackState = state; })()")

private fun mediaSessionPosition(
    durationSeconds: Double,
    positionSeconds: Double,
    rate: Double,
): Unit =
    js(
        """(function(){
        if (!('mediaSession' in navigator) || !navigator.mediaSession.setPositionState || !(durationSeconds > 0)) return;
        try { navigator.mediaSession.setPositionState({ duration: durationSeconds, position: Math.min(positionSeconds, durationSeconds), playbackRate: rate }); } catch (e) {}
    })()""",
    )
