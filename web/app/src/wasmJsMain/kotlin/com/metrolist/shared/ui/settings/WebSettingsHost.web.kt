@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package com.metrolist.shared.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.intl.Locale
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.LayoutDirection
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.localeRegionQualifier
import com.metrolist.shared.settings.resolveAppLanguageTag
import com.metrolist.shared.utils.WebApplicationLog
import com.metrolist.shared.web.downloadTextFile
import com.metrolist.shared.web.isRightToLeft
import com.metrolist.shared.web.reloadPage
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import org.jetbrains.compose.resources.ComposeEnvironment
import org.jetbrains.compose.resources.DefaultComposeEnvironment
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.InternalResourceApi
import org.jetbrains.compose.resources.LanguageQualifier
import org.jetbrains.compose.resources.LocalComposeEnvironment
import org.jetbrains.compose.resources.RegionQualifier
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.ScriptQualifier
import org.jetbrains.compose.resources.getSystemResourceEnvironment

// The mobile UI calls these hooks "Ios" because iOS was its only host before the browser build.

@OptIn(ExperimentalResourceApi::class, InternalResourceApi::class)
@Composable
actual fun IosAppearanceProvider(content: @Composable () -> Unit) {
    val baseEnvironment = DefaultComposeEnvironment.rememberEnvironment()
    val languageTag = resolveAppLanguageTag(Settings.shared.appLanguage, LocaleList.current.map(Locale::toLanguageTag))
    val layoutDirection =
        when {
            languageTag.isBlank() -> LocalLayoutDirection.current
            isRightToLeft(languageTag) -> LayoutDirection.Rtl
            else -> LayoutDirection.Ltr
        }
    val composeEnvironment =
        remember(languageTag, baseEnvironment) {
            appLanguageResourceEnvironment(languageTag, baseEnvironment)?.let(::FixedComposeEnvironment) ?: DefaultComposeEnvironment
        }
    // Compose Resources has no public locale provider; this environment controls generated resources.
    CompositionLocalProvider(
        LocalComposeEnvironment provides composeEnvironment,
        LocalLayoutDirection provides layoutDirection,
        content = content,
    )
}

@Composable
actual fun IosPlayerVisibilityEffect(
    expandedPlayerVisible: Boolean,
    lyricsVisible: Boolean,
    lyricsFullscreenVisible: Boolean,
    isPlaying: Boolean,
) {}

@Composable
actual fun rememberIosFontActions(
    chooseTitle: String,
    chooseDescription: String,
    resetTitle: String,
    resetDescription: String,
    onImportResult: (String?) -> Unit,
): List<SettingsHostAction> = emptyList()

@Composable
actual fun rememberIosLogExportAction(
    title: String,
    description: String,
): SettingsHostAction =
    SettingsHostAction(
        id = "webExportLogs",
        title = title,
        description = description,
        onClick = {
            val applicationLog = WebApplicationLog.exportText()
            val playbackLog = PlaybackEventLog.exportText()
            val content = if (applicationLog.isBlank()) playbackLog else "$playbackLog\n\n$applicationLog"
            downloadTextFile("metrolist-diagnostics.txt", content)
        },
    )

actual fun applyIosAppLanguage(language: String) {
    Settings.shared.appLanguage = language
    // Strings are preloaded for one language before the first frame (see Main.kt), so a switch starts over.
    reloadPage()
}

/** The environment [IosAppearanceProvider] resolves resources with, so they can be loaded before the first frame. */
@OptIn(ExperimentalResourceApi::class, InternalResourceApi::class)
internal fun startupResourceEnvironment(): ResourceEnvironment {
    val base = getSystemResourceEnvironment()
    val languageTag = resolveAppLanguageTag(Settings.shared.appLanguage, LocaleList.current.map(Locale::toLanguageTag))
    return appLanguageResourceEnvironment(languageTag, base) ?: base
}

@Composable
actual fun rememberIosAppIconActions(onError: () -> Unit): IosAppIconActions = remember { IosAppIconActions(emptyList()) {} }

@OptIn(ExperimentalResourceApi::class, InternalResourceApi::class)
private fun appLanguageResourceEnvironment(
    languageTag: String,
    base: ResourceEnvironment,
): ResourceEnvironment? {
    if (languageTag.isBlank()) return null
    val locale = Locale(languageTag)
    return ResourceEnvironment(
        LanguageQualifier(locale.language),
        ScriptQualifier(locale.script),
        RegionQualifier(localeRegionQualifier(languageTag)),
        base.theme,
        base.density,
    )
}

private class FixedComposeEnvironment(
    private val environment: ResourceEnvironment,
) : ComposeEnvironment {
    @Composable
    override fun rememberEnvironment(): ResourceEnvironment = environment
}
