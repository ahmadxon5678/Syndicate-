package com.syndicate.app.data.game

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import java.time.LocalDate
import java.time.ZoneId

/** Time spent in blocked apps, read from Android's usage events. Stays on the device. */
object ScreenTime {

    /** Minutes in [packages] during the day [daysAgo] before today. Returns 0 without usage access. */
    fun minutesInApps(context: Context, packages: Set<String>, daysAgo: Long = 0): Int {
        if (packages.isEmpty()) return 0
        val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val zone = ZoneId.systemDefault()
        val day = LocalDate.now().minusDays(daysAgo)
        val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = minOf(day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), System.currentTimeMillis())
        return runCatching {
            val events = manager.queryEvents(start, end)
            val event = UsageEvents.Event()
            var total = 0L
            var openPackage: String? = null
            var openedAt = 0L
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> {
                        if (openPackage != null) total += event.timeStamp - openedAt
                        openPackage = event.packageName.takeIf { it in packages }
                        openedAt = event.timeStamp
                    }

                    UsageEvents.Event.ACTIVITY_PAUSED -> {
                        if (openPackage == event.packageName) {
                            total += event.timeStamp - openedAt
                            openPackage = null
                        }
                    }
                }
            }
            if (openPackage != null) total += end - openedAt
            (total / 60_000L).toInt()
        }.getOrDefault(0)
    }
}
