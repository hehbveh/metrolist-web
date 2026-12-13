package com.metrolist.shared.utils

import androidx.compose.runtime.Composable
import com.metrolist.shared.BuildConfig
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.web.browserLanguageTag
import com.metrolist.shared.web.consoleError
import com.metrolist.shared.web.consoleWarn
import com.metrolist.shared.web.decimalSeparator
import com.metrolist.shared.web.hasCoarsePointer
import com.metrolist.shared.web.likelyRegion
import com.metrolist.shared.web.maxScreenDimension
import com.metrolist.shared.web.md5
import com.metrolist.shared.web.normalizeText
import com.metrolist.shared.web.openInNewTab
import com.metrolist.shared.web.reloadPage
import com.metrolist.shared.web.toHex
import com.metrolist.shared.web.urlHost
import com.metrolist.shared.youtube.playback.PlaybackEventLevel
import com.metrolist.shared.youtube.playback.PlaybackEventLog

actual fun restartApp() {
    reloadPage()
}

actual fun getUrlHost(url: String): String? = urlHost(url).takeIf(String::isNotBlank)

actual fun getDeviceDisplayMaxVideoHeight(): Int {
    val maxDimension = maxScreenDimension()
    return when {
        maxDimension >= 3840 -> 2160
        maxDimension >= 2560 -> 1440
        maxDimension >= 1920 -> 1080
        maxDimension >= 1280 -> 720
        else -> 480
    }
}

actual val isPullToRefreshSupported: Boolean get() = hasCoarsePointer()

actual val isDesktop: Boolean = false

actual val pacesLyricsFrames: Boolean = false

actual fun openUrl(url: String) {
    openInNewTab(url)
}

actual fun tryOpenUrl(
    url: String,
    onResult: (Boolean) -> Unit,
) {
    onResult(openInNewTab(url))
}

actual fun getSystemLanguage(): String = browserLanguageTag().substringBefore('-')

actual fun getAppArchitecture(): String = "wasm"

internal actual fun decomposeCanonical(text: String): String = normalizeText(text, "NFD")

internal actual fun composeCanonical(text: String): String = normalizeText(text, "NFC")

internal actual fun systemCountryCode(): String = likelyRegion(browserLanguageTag())

internal actual fun localeDecimalSeparator(): Char = decimalSeparator(browserLanguageTag()).firstOrNull() ?: '.'

actual fun md5Hex(input: String): String = md5(input.encodeToByteArray()).toHex()

// The only cookies are the YouTube session the user pasted, which lives in settings and is cleared there.
actual suspend fun clearWebCookies() {}

@Composable
actual fun BlockScreenshots() {}

actual object Logger {
    private val enabled = BuildConfig.DEBUG

    actual fun d(
        tag: String,
        message: String,
    ) {
        if (enabled) println("D/$tag: $message")
        record("DEBUG", tag, message, null)
    }

    actual fun i(
        tag: String,
        message: String,
    ) {
        if (enabled) println("I/$tag: $message")
        record("INFO", tag, message, null)
    }

    actual fun w(
        tag: String,
        message: String,
        throwable: Throwable?,
    ) {
        PlaybackEventLog.captureApplicationFailure(PlaybackEventLevel.WARN, tag, message, throwable)
        consoleWarn("W/$tag: $message${throwable?.let { " ($it)" }.orEmpty()}")
        record("WARN", tag, message, throwable)
    }

    actual fun e(
        tag: String,
        message: String,
        throwable: Throwable?,
    ) {
        PlaybackEventLog.captureApplicationFailure(PlaybackEventLevel.ERROR, tag, message, throwable)
        consoleError("E/$tag: $message${throwable?.let { " ($it)" }.orEmpty()}")
        record("ERROR", tag, message, throwable)
    }

    private fun record(
        level: String,
        tag: String,
        message: String,
        throwable: Throwable?,
    ) {
        if (enabled || Settings.shared.enableLogging) WebApplicationLog.append(level, tag, message, throwable)
    }
}

internal object WebApplicationLog {
    private const val MAX_LINES = 500
    private val lines = ArrayDeque<String>()

    fun append(
        level: String,
        tag: String,
        message: String,
        throwable: Throwable?,
    ) {
        val detail = throwable?.let { " (${it::class.simpleName ?: "error"})" }.orEmpty()
        lines.addLast("$level/${tag.take(80)}: ${message.take(2_000)}$detail")
        if (lines.size > MAX_LINES) lines.removeFirst()
    }

    fun exportText(): String = lines.joinToString("\n")
}
