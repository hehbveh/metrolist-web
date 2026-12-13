package com.metrolist.shared.youtube.playback

import com.metrolist.innertubex.extraction.PoTokenResult
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.shared.web.userAgent
import com.metrolist.shared.web.userAgentPlatform

// Proof-of-origin tokens come from YouTube's attestation script running on a YouTube page, which another
// origin cannot host. Extraction falls back to clients that work without them.
private object BrowserTokenProvider : TokenProvider {
    override suspend fun getPoToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
    ): PoTokenResult? = null
}

@Suppress("FunctionName")
actual fun PlatformTokenProvider(): TokenProvider = BrowserTokenProvider

internal actual fun playbackLogPlatformDetails(): Map<String, String> =
    buildMap {
        put("platform", "web")
        put("os", userAgentPlatform())
        put("userAgent", userAgent())
    }
