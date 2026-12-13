package com.metrolist.shared.state

import com.metrolist.shared.web.browserLanguageTag
import com.metrolist.shared.web.canonicalLocale
import com.metrolist.shared.web.knownLanguageCodes
import com.metrolist.shared.web.knownRegionCodes
import com.metrolist.shared.web.splitList

internal actual val platformCountryCodes: Set<String> by lazy { knownRegionCodes(browserLanguageTag()).splitList().toSet() }

internal actual val platformContentLanguageCodes: Set<String> by lazy { knownLanguageCodes(browserLanguageTag()).splitList().toSet() }

internal actual fun canonicalLanguageTag(tag: String): String = canonicalLocale(tag)
