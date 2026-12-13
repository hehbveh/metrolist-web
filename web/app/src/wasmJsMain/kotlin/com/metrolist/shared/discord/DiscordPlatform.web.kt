package com.metrolist.shared.discord

import com.metrolist.shared.utils.openUrl
import com.metrolist.shared.web.browserLanguageTag
import com.metrolist.shared.web.userAgent
import com.metrolist.shared.web.userAgentPlatform

actual fun getSystemLocale(): String = browserLanguageTag()

actual val platformOs: String = userAgentPlatform()
actual val platformBrowser: String = "Discord Web"
actual val platformDevice: String = ""
actual val platformOsVersion: String = ""
actual val platformOsSdkVersion: String = ""
actual val platformUserAgent: String = userAgent()

actual fun openDiscordUrl(
    url: String,
    context: Any?,
) {
    openUrl(url)
}
