package app.sandesh.core

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Reads the dates that Indian bank, travel and delivery SMS use: "15-12-26", "15/12/2026",
 * "15 Dec 2026", "15-Dec-26", "15th December, 2026", "15Dec26" and, without a year, "15 Dec".
 * A date without a year is taken as the next one on or after [near] (less a few weeks' grace,
 * since a message can mention a date that has just passed).
 */
object SmsDates {
    private val months = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")
    private val dmy = Regex(
        """(?<![\d])(\d{1,2})(?:st|nd|rd|th)?[-/ .]?\s*(\d{1,2}|[A-Za-z]{3,9})\.?(?:[-/ ,.']*\s*(\d{4}|\d{2}))?(?![\d])""",
    )
    // "Dec 08", "Dec 08 26", "December 8, 2026" (Flipkart and some airlines put the month first).
    private val mdy = Regex("""(?<![A-Za-z])([A-Za-z]{3,9})\.?\s+(\d{1,2})(?:st|nd|rd|th)?(?:,?\s+(\d{4}|\d{2}))?(?![\d])""")
    private val ymd = Regex("""(?<![\d])(\d{4})-(\d{2})-(\d{2})(?![\d])""")

    /** The first date found in [text], or null. */
    fun parse(text: String, near: LocalDate): LocalDate? {
        ymd.find(text)?.let { m ->
            return runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
        }
        for (m in dmy.findAll(text)) {
            val day = m.groupValues[1].toInt()
            val monthText = m.groupValues[2]
            val month = monthText.toIntOrNull()
                ?: months.indexOf(monthText.take(3).lowercase()).takeIf { it >= 0 && isMonthWord(monthText) }?.plus(1)
                ?: continue
            // "12 34" or "5/12" with no year is too likely to be something else.
            if (monthText.toIntOrNull() != null && m.groupValues[3].isEmpty()) continue
            if (month !in 1..12 || day !in 1..31) continue
            val yearText = m.groupValues[3]
            val date = if (yearText.isNotEmpty()) {
                val y = yearText.toInt().let { if (it < 100) 2000 + it else it }
                runCatching { LocalDate.of(y, month, day) }.getOrNull()
            } else {
                yearless(month, day, near)
            }
            if (date != null) return date
        }
        for (m in mdy.findAll(text)) {
            val month = months.indexOf(m.groupValues[1].take(3).lowercase()).takeIf { it >= 0 }?.plus(1) ?: continue
            if (!isMonthWord(m.groupValues[1])) continue
            val day = m.groupValues[2].toInt()
            val date = m.groupValues[3].takeIf { it.isNotEmpty() }?.let {
                val y = it.toInt().let { n -> if (n < 100) 2000 + n else n }
                runCatching { LocalDate.of(y, month, day) }.getOrNull()
            } ?: yearless(month, day, near)
            if (date != null) return date
        }
        return null
    }

    private val monthNames = listOf("january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december")
    /** "Dec", "Sept" or "December", but not "marks" or "junction". */
    private fun isMonthWord(word: String): Boolean {
        val w = word.lowercase()
        return w.length >= 3 && (monthNames.any { it.startsWith(w) } || w == "sept")
    }

    private fun yearless(month: Int, day: Int, near: LocalDate): LocalDate? {
        val thisYear = runCatching { LocalDate.of(near.year, month, day) }.getOrNull()
        // Handle Feb 29 when near is in a non-leap year (e.g. Dec 2027 looking ahead to 29 Feb 2028).
        if (thisYear == null) {
            return runCatching { LocalDate.of(near.year + 1, month, day) }.getOrNull()
                ?.takeIf { !it.isBefore(near.minusDays(45)) }
        }
        return if (thisYear.isBefore(near.minusDays(45))) runCatching { LocalDate.of(near.year + 1, month, day) }.getOrNull() else thisYear
    }

    /** "today", "tomorrow" or a weekday ("Friday") relative to [near]; null for anything else. */
    fun relative(word: String, near: LocalDate): LocalDate? {
        val w = word.trim().lowercase()
        if (w == "today" || w == "tonight") return near
        if (w == "tomorrow") return near.plusDays(1)
        val dow = DayOfWeek.entries.firstOrNull { w.length >= 3 && it.name.lowercase().startsWith(w) } ?: return null
        var d = near
        while (d.dayOfWeek != dow) d = d.plusDays(1)
        return d
    }
}
