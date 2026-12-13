package com.metrolist.shared.ui.statistics

import com.metrolist.shared.web.browserLanguageTag
import com.metrolist.shared.web.formatDateParts
import com.metrolist.shared.web.formatNumber
import com.metrolist.shared.web.weekFirstDay
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number

internal actual class StatisticsFormatter actual constructor(
    languageTag: String?,
) {
    private val locale = languageTag?.takeIf(String::isNotBlank) ?: browserLanguageTag()

    actual fun number(value: Long): String = formatNumber(locale, value.toDouble())

    actual fun date(value: LocalDate): String = value.format("date")

    actual fun weekday(value: LocalDate): String = value.format("weekday")

    actual fun month(value: LocalDate): String = value.format("month")

    actual fun hour(value: Int): String = formatDateParts(locale, 2000, 0, 1, value, "hour")

    private fun LocalDate.format(style: String): String = formatDateParts(locale, year, month.number - 1, day, 12, style)
}

// Intl reports 1 (Monday) through 7 (Sunday); browsers without week info get ISO weeks.
internal actual fun statisticsFirstDayOfWeek(): DayOfWeek =
    weekFirstDay(browserLanguageTag()).takeIf { it in 1..7 }?.let { DayOfWeek.entries[it - 1] } ?: DayOfWeek.MONDAY
