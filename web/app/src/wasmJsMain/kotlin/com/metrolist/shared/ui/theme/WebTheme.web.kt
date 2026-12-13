package com.metrolist.shared.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.intl.LocaleList
import com.metrolist.shared.web.prefersReducedMotion
import org.jetbrains.skia.Bitmap

@Composable
internal actual fun systemLocaleList(): LocaleList = LocaleList.current

@Composable
actual fun localeAwareSystemFontFamily(languageTag: String): FontFamily = FontFamily.Default

actual class ThemeColorExtractor {
    actual fun extractSeedColor(image: Any): Color = (image as? Bitmap)?.artworkSeedColor() ?: DefaultThemeColor

    actual fun isArtworkBright(image: Any): Boolean = (image as? Bitmap)?.argbPixels()?.let(::isArtworkBright) ?: false
}

private fun Bitmap.artworkSeedColor(): Color = selectArtworkSeedColor(width, height, ::getColor)

private fun Bitmap.argbPixels(): List<Int> =
    List(width * height) { index ->
        getColor(index % width, index / width)
    }

@Composable
internal actual fun rememberReducedMotion(): Boolean = prefersReducedMotion()
