package com.metrolist.shared.backup

import com.metrolist.shared.web.prismFavoritesText

internal actual fun extractPrismFavoritesXmlText(xml: String): String? = prismFavoritesText(xml)
