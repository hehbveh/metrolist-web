package com.metrolist.innertubex.models

private fun browserLanguageTag(): String = js("(navigator.languages && navigator.languages[0]) || navigator.language || ''")

// Intl.Locale.maximize() derives the likely region of a bare language tag (for example "he" -> "IL").
private fun likelyRegion(tag: String): String =
    js("(function(t){ try { return new Intl.Locale(t).maximize().region || ''; } catch (e) { return ''; } })(tag)")

internal actual fun defaultYouTubeLocale(): YouTubeLocale {
    val language = browserLanguageTag()
    return YouTubeLocale(
        gl = likelyRegion(language).uppercase(),
        hl = language,
    )
}
