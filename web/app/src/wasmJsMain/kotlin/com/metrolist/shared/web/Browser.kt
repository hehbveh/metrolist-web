package com.metrolist.shared.web

import org.khronos.webgl.Uint8Array
import org.khronos.webgl.get

// Thin wrappers over browser APIs used by the web actuals. Kotlin/Wasm requires js() to be a whole function body.

internal fun browserLanguageTag(): String = js("(navigator.languages && navigator.languages[0]) || navigator.language || ''")

internal fun browserLanguageTagList(): String = js("Array.from(navigator.languages || [navigator.language]).filter(Boolean).join(',')")

// Intl.Locale.maximize() derives the likely region of a bare language tag (for example "he" -> "IL").
internal fun likelyRegion(tag: String): String =
    js("(function(t){ try { return new Intl.Locale(t).maximize().region || ''; } catch (e) { return ''; } })(tag)")

internal fun canonicalLocale(tag: String): String =
    js("(function(t){ try { return Intl.getCanonicalLocales(t)[0] || t; } catch (e) { return t; } })(tag)")

internal fun isRightToLeft(tag: String): Boolean =
    js(
        """(function(t){ try { const l = new Intl.Locale(t); const info = l.getTextInfo ? l.getTextInfo() : l.textInfo;
        return !!info && info.direction === 'rtl'; } catch (e) { return false; } })(tag)""",
    )

// Intl.DisplayNames with fallback "none" returns undefined for codes the browser does not know.
internal fun knownRegionCodes(displayLocale: String): String =
    js(
        """(function(loc){ try { const names = new Intl.DisplayNames([loc], { type: 'region', fallback: 'none' }); const out = [];
        for (let a = 65; a <= 90; a++) for (let b = 65; b <= 90; b++) { const c = String.fromCharCode(a, b); if (names.of(c)) out.push(c); }
        return out.join(','); } catch (e) { return ''; } })(displayLocale)""",
    )

internal fun knownLanguageCodes(displayLocale: String): String =
    js(
        """(function(loc){ try { const names = new Intl.DisplayNames([loc], { type: 'language', fallback: 'none' }); const out = [];
        for (let a = 97; a <= 122; a++) for (let b = 97; b <= 122; b++) { const c = String.fromCharCode(a, b);
        try { if (names.of(c)) out.push(c); } catch (e) {} } return out.join(','); } catch (e) { return ''; } })(displayLocale)""",
    )

internal fun weekFirstDay(tag: String): Int =
    js(
        """(function(t){ try { const l = new Intl.Locale(t); const w = l.getWeekInfo ? l.getWeekInfo() : l.weekInfo;
        return w && w.firstDay ? w.firstDay : 0; } catch (e) { return 0; } })(tag)""",
    )

internal fun decimalSeparator(tag: String): String =
    js(
        """(function(t){ try { const p = new Intl.NumberFormat(t || undefined).formatToParts(1.5).find(x => x.type === 'decimal');
        return p ? p.value : ''; } catch (e) { return ''; } })(tag)""",
    )

internal fun formatNumber(
    tag: String,
    value: Double,
): String = js("new Intl.NumberFormat(tag || undefined, { maximumFractionDigits: 0 }).format(value)")

internal fun formatDateParts(
    tag: String,
    year: Int,
    monthIndex: Int,
    day: Int,
    hour: Int,
    style: String,
): String =
    js(
        """(function(){ const date = new Date(year, monthIndex, day, hour, 0, 0);
        const options = { date: { year: 'numeric', month: 'long', day: 'numeric', weekday: 'long' }, weekday: { weekday: 'short' },
        month: { month: 'short' }, hour: { hour: 'numeric', minute: '2-digit' } }[style];
        return new Intl.DateTimeFormat(tag || undefined, options).format(date); })()""",
    )

internal fun normalizeText(
    text: String,
    form: String,
): String = js("text.normalize(form)")

internal fun userAgent(): String = js("navigator.userAgent || ''")

internal fun userAgentPlatform(): String = js("(navigator.userAgentData && navigator.userAgentData.platform) || navigator.platform || ''")

internal fun prefersReducedMotion(): Boolean = js("!!(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches)")

internal fun hasCoarsePointer(): Boolean = js("!!(window.matchMedia && window.matchMedia('(pointer: coarse)').matches)")

internal fun maxScreenDimension(): Int =
    js("Math.round(Math.max(screen.width, screen.height) * (window.devicePixelRatio || 1))")

internal fun openInNewTab(url: String): Boolean =
    js("(function(u){ try { return !!window.open(u, '_blank', 'noopener'); } catch (e) { return false; } })(url)")

internal fun reloadPage(): Unit = js("window.location.reload()")

internal fun urlHost(url: String): String = js("(function(u){ try { return new URL(u).hostname; } catch (e) { return ''; } })(url)")

internal fun vibrate(milliseconds: Int): Unit = js("(function(ms){ try { if (navigator.vibrate) navigator.vibrate(ms); } catch (e) {} })(milliseconds)")

internal fun consoleWarn(message: String): Unit = js("console.warn(message)")

internal fun consoleError(message: String): Unit = js("console.error(message)")

internal fun downloadTextFile(
    name: String,
    content: String,
): Unit =
    js(
        """(function(){ const url = URL.createObjectURL(new Blob([content], { type: 'text/plain' })); const a = document.createElement('a');
        a.href = url; a.download = name; document.body.appendChild(a); a.click(); a.remove(); setTimeout(() => URL.revokeObjectURL(url), 1000); })()""",
    )

internal fun prismFavoritesText(xml: String): String? =
    js(
        """(function(x){ try { const doc = new DOMParser().parseFromString(x, 'application/xml');
        if (doc.getElementsByTagName('parsererror').length) return null;
        const items = doc.getElementsByTagName('string'); for (let i = 0; i < items.length; i++) {
        if (items[i].getAttribute('name') === 'favorites') return items[i].textContent; } return null; } catch (e) { return null; } })(xml)""",
    )

private fun randomUint8Array(size: Int): Uint8Array = js("crypto.getRandomValues(new Uint8Array(size))")

internal fun secureRandom(size: Int): ByteArray {
    val values = randomUint8Array(size)
    return ByteArray(size) { values[it] }
}

internal fun String.splitList(): List<String> = split(',').filter(String::isNotBlank)

/** Opens the system share sheet when the browser has one, otherwise copies the text. */
internal fun shareOrCopyText(text: String): Unit =
    js(
        "(function(t){ if (navigator.share) { navigator.share({ text: t }).catch(function(){}); } " +
            "else if (navigator.clipboard) { navigator.clipboard.writeText(t).catch(function(){}); } })(text)",
    )

internal fun copyTextToClipboard(text: String): Boolean =
    js("(function(t){ if (!navigator.clipboard || !window.isSecureContext) return false; navigator.clipboard.writeText(t).catch(function(){}); return true; })(text)")

internal fun formatMonthYear(
    tag: String,
    epochMillis: Double,
): String = js("new Intl.DateTimeFormat(tag || undefined, { year: 'numeric', month: 'long' }).format(new Date(epochMillis))")

internal fun formatTimeOfDay(
    tag: String,
    epochMillis: Double,
): String = js("new Intl.DateTimeFormat(tag || undefined, { timeStyle: 'medium' }).format(new Date(epochMillis))")

internal fun languageDisplayName(
    displayTag: String,
    code: String,
): String = js("(function(){ try { return new Intl.DisplayNames([displayTag || undefined], { type: 'language' }).of(code) || code; } catch (e) { return code; } })()")

internal fun regionDisplayName(
    displayTag: String,
    code: String,
): String = js("(function(){ try { return new Intl.DisplayNames([displayTag || undefined], { type: 'region' }).of(code) || code; } catch (e) { return code; } })()")

/** Removes the static loading screen that index.html shows while the module downloads. */
internal fun hideLoadingScreen(): Unit = js("(function(){ const el = document.getElementById('loading'); if (el) el.remove(); })()")
