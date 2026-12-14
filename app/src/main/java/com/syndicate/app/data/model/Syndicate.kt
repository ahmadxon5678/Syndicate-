package com.syndicate.app.data.model

data class Syndicate(
    val id: String,
    val name: String,
    val inviteCode: String,
    val memberUids: List<String>,
    val sharedStreakDays: Int,
    val lastStreakUpdateDate: String,
    val longestStreakDays: Int = 0,
    /** Group HP, 0-100. Resets to 100 each day (see [integrityDay]). */
    val integrityHp: Int = 100,
    /** Breaches (B.S. flags, failed tasks, missed check-ins, disabled locks) recorded on [integrityDay]. */
    val breachCount: Int = 0,
    /** ISO date the HP and breach count belong to; a different day means they are stale and reset. */
    val integrityDay: String = ""
)
