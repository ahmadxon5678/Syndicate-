package com.syndicate.app.data.model

import java.util.Locale

/** Reads the ways people actually type a time range and stores them as "HH:MM - HH:MM". */
object TimeWindow {

    private const val CLOCK = """(\d{1,2})(?:[:.](\d{2}))?\s*(?:([ap])\.?m\.?)?"""
    private val WINDOW = Regex("""^$CLOCK\s*(?:-|–|—|to|until|till)\s*$CLOCK$""")

    /**
     * Returns the canonical form of [input], or null when it can't be read as a range.
     * "5-6pm" takes the half of the day from the side that states it, and "11-1pm" flips to 11am
     * so the range runs forward. Bare hours with no am/pm ("5 - 6") are ambiguous and rejected.
     * A range may cross midnight, but it can't be empty.
     */
    fun normalize(input: String): String? {
        val groups = WINDOW.matchEntire(input.trim().lowercase())?.groups ?: return null
        val startHour = groups[1]!!.value.toInt()
        val startMinute = groups[2]?.value?.toInt() ?: 0
        val startHalf = groups[3]?.value?.first()
        val endHour = groups[4]!!.value.toInt()
        val endMinute = groups[5]?.value?.toInt() ?: 0
        val endHalf = groups[6]?.value?.first()
        if (startMinute > 59 || endMinute > 59) return null

        val start: Int
        val end: Int
        when {
            startHalf == null && endHalf == null -> {
                if (groups[2] == null || groups[5] == null) return null
                start = clock(startHour, startMinute, null) ?: return null
                end = clock(endHour, endMinute, null) ?: return null
            }

            startHalf == null -> {
                end = clock(endHour, endMinute, endHalf) ?: return null
                val options = candidates(startHour, startMinute, endHalf!!)
                start = options.firstOrNull { it < end } ?: options.lastOrNull() ?: return null
            }

            endHalf == null -> {
                start = clock(startHour, startMinute, startHalf) ?: return null
                val options = candidates(endHour, endMinute, startHalf)
                end = options.firstOrNull { it > start } ?: options.lastOrNull() ?: return null
            }

            else -> {
                start = clock(startHour, startMinute, startHalf) ?: return null
                end = clock(endHour, endMinute, endHalf) ?: return null
            }
        }
        if (start == end) return null
        return String.format(Locale.ROOT, "%02d:%02d - %02d:%02d", start / 60, start % 60, end / 60, end % 60)
    }

    /** Minutes past midnight, or null for an impossible time such as 13pm or 24:00. */
    private fun clock(hour: Int, minute: Int, half: Char?): Int? = when {
        half == null -> if (hour <= 23) hour * 60 + minute else null
        hour !in 1..12 -> null
        else -> (hour % 12 + if (half == 'p') 12 else 0) * 60 + minute
    }

    /** Readings of a side with no am/pm, the one matching [preferred] first. */
    private fun candidates(hour: Int, minute: Int, preferred: Char): List<Int> =
        if (hour in 1..12) {
            listOfNotNull(clock(hour, minute, preferred), clock(hour, minute, if (preferred == 'a') 'p' else 'a'))
        } else {
            listOfNotNull(clock(hour, minute, null))
        }
}
