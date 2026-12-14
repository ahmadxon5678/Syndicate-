package com.syndicate.app.data.model

data class User(
    val uid: String,
    val displayName: String,
    val syndicateId: String,
    val earnedMinutes: Int,
    val peakEnergyWindow: String,
    /** Times the friction overlay stopped this user from opening a blocked app. */
    val totalDistractionsBlocked: Int = 0,
    /** Lifetime unlock minutes earned through peer-verified work. */
    val totalMinutesEarned: Int = 0,
    /** Epoch millis of the last task created, submitted or reviewed; 0 when unknown. */
    val lastActiveAt: Long = 0L,
    /** Whether this user's Friction Lock is currently armed; shown to teammates. */
    val isFrictionLockEnabled: Boolean = false,
    /** Epoch millis of the last time this user turned the lock off, or null if never. */
    val lastLockDisabledAt: Long? = null,
    /** Lifetime XP, shown as level and rank. */
    val xp: Int = 0,
    /** XP earned in the week named by [weekKey]; drives the weekly Syndicate leaderboard. */
    val weeklyXp: Int = 0,
    val weekKey: String = "",
    /** Personal daily streak. */
    val streak: Int = 0,
    val level: Int = 1,
    val emberSkin: String = "ember",
    /** Set by a teammate's nudge. */
    val lastNudgeAt: Long = 0L,
    val lastNudgeFrom: String = ""
)
