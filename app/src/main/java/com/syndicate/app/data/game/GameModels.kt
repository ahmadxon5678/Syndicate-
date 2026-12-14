package com.syndicate.app.data.game

import org.json.JSONArray
import org.json.JSONObject

/** XP, levels and ranks. XP is only ever earned, never spent, so progress can not go backwards. */
object Progression {
    /** Total XP needed to reach [level]. Each level costs 40 XP more than the one before. */
    fun xpForLevel(level: Int): Int {
        val n = level.coerceAtLeast(1) - 1
        return 100 * n + 20 * n * (n - 1)
    }

    fun levelFor(xp: Int): Int {
        var level = 1
        while (xpForLevel(level + 1) <= xp) level++
        return level
    }

    fun rankFor(level: Int): String = when {
        level >= 50 -> "Legend"
        level >= 40 -> "Director"
        level >= 30 -> "Commander"
        level >= 20 -> "Captain"
        level >= 15 -> "Specialist"
        level >= 10 -> "Agent"
        level >= 5 -> "Operative"
        else -> "Recruit"
    }

    /** Progress through the current level, 0 to 1. */
    fun levelProgress(xp: Int): Float {
        val level = levelFor(xp)
        val start = xpForLevel(level)
        val next = xpForLevel(level + 1)
        return (xp - start).toFloat() / (next - start)
    }

    fun xpToNextLevel(xp: Int): Int = xpForLevel(levelFor(xp) + 1) - xp
}

/** XP paid for each action. Reviewing friends pays well on purpose: it keeps the Syndicate alive. */
object Xp {
    const val TASK_CREATED = 5
    const val PROOF_SUBMITTED = 30
    const val PEER_VERIFIED = 20
    const val REVIEW_GIVEN = 15
    const val FOCUS_PER_MINUTE = 2
    const val CHECK_IN_PASSED = 15
    const val RESISTED = 5
    const val QUEST_DONE = 20
    const val STREAK_DAY = 10
}

enum class EmberSkin(val id: String, val title: String, val unlockText: String, val requiredLevel: Int) {
    EMBER("ember", "Ember", "Your first flame", 1),
    AZURE("azure", "Azure", "Reach level 5", 5),
    VERDANT("verdant", "Verdant", "Reach level 10", 10),
    AMETHYST("amethyst", "Amethyst", "Reach level 15", 15),
    SOLAR("solar", "Solar", "Reach level 20", 20),
    PHANTOM("phantom", "Phantom", "Reach level 30", 30);

    companion object {
        fun from(id: String): EmberSkin = entries.firstOrNull { it.id == id } ?: EMBER
    }
}

enum class Badge(val id: String, val icon: String, val title: String, val detail: String) {
    FIRST_PROOF("first_proof", "📸", "First Proof", "Submit your first live proof"),
    FIRST_FOCUS("first_focus", "🎯", "Locked In", "Finish a focus session"),
    STREAK_3("streak_3", "🔥", "Spark", "Reach a 3-day streak"),
    STREAK_7("streak_7", "🔥", "On Fire", "Reach a 7-day streak"),
    STREAK_14("streak_14", "🌋", "Unstoppable", "Reach a 14-day streak"),
    STREAK_30("streak_30", "☄️", "Inferno", "Reach a 30-day streak"),
    STREAK_100("streak_100", "👑", "Eternal Flame", "Reach a 100-day streak"),
    DEEP_DIVER("deep_diver", "🤿", "Deep Diver", "Log 10 hours of focus"),
    MONK("monk", "🧘", "Monk Mode", "Log 50 hours of focus"),
    IRON_WILL("iron_will", "🛡️", "Iron Will", "Walk away from 25 distractions"),
    REVIEWER("reviewer", "🤝", "Loyal Teammate", "Review 10 teammate proofs"),
    SQUAD_UP("squad_up", "🫂", "Squad Up", "Join a Syndicate with a friend"),
    CHECK_IN_CHAMP("check_in_champ", "⚡", "Always Here", "Pass 5 random check-ins"),
    PERFECT_DAY("perfect_day", "💎", "Perfect Day", "Submit 3 proofs in one day"),
    EARLY_BIRD("early_bird", "🌅", "Early Bird", "Submit a proof before 9 AM"),
    NIGHT_OWL("night_owl", "🦉", "Night Shift", "Submit a proof after 10 PM"),
    LEVEL_10("level_10", "🎖️", "Agent", "Reach level 10"),
    COMEBACK("comeback", "🔁", "The Comeback", "Start again after losing a streak");

    companion object {
        fun from(id: String): Badge? = entries.firstOrNull { it.id == id }
    }
}

enum class QuestType(val id: String, val title: String, val goal: Int, val unit: String) {
    PROOF_1("proof_1", "Submit 1 live proof", 1, "proof"),
    PROOF_2("proof_2", "Submit 2 live proofs", 2, "proofs"),
    FOCUS_15("focus_15", "Focus for 15 minutes", 15, "min"),
    FOCUS_25("focus_25", "Focus for 25 minutes", 25, "min"),
    PLAN_3("plan_3", "Plan 3 missions", 3, "planned"),
    RESIST_1("resist_1", "Walk away from a distraction", 1, "resisted"),
    REVIEW_1("review_1", "Review a teammate's proof", 1, "review"),
    CHECK_IN_1("check_in_1", "Pass a random check-in", 1, "check-in")
}

data class QuestProgress(val type: QuestType, val progress: Int) {
    val done: Boolean get() = progress >= type.goal
}

sealed class LootReward(val title: String, val detail: String) {
    class XpBoost(val amount: Int) : LootReward("+$amount XP", "Straight to your level bar")
    class Minutes(val amount: Int) : LootReward("+$amount unlock minutes", "Spend them on a guilt-free break")
    data object StreakFreeze : LootReward("Streak Freeze", "Protects your streak for one missed day")
    class Jackpot(val amount: Int) : LootReward("JACKPOT +$amount XP", "Rare drop. Screenshot this one.")
}

/** Moments worth stopping the user for. They queue up and are shown one at a time. */
sealed class GameEvent {
    data class LevelUp(val level: Int, val rank: String, val rankChanged: Boolean) : GameEvent()
    data class StreakUp(val days: Int, val earnedFreeze: Boolean) : GameEvent()
    data class BadgeEarned(val badge: Badge) : GameEvent()
    data class FreezeUsed(val days: Int) : GameEvent()
    data class StreakLost(val days: Int) : GameEvent()
    data class SkinUnlocked(val skin: EmberSkin) : GameEvent()
}

data class XpToast(val id: Long, val amount: Int, val label: String)

/** Everything the retention layer remembers. Stored as one JSON document on the device. */
data class GameState(
    val onboarded: Boolean = false,
    val goalCategory: String = "",
    val reminderHour: Int = 9,
    val eveningHour: Int = 20,
    val notificationsOn: Boolean = true,
    val xp: Int = 0,
    val weekKey: String = "",
    val weeklyXp: Int = 0,
    val streak: Int = 0,
    val longestStreak: Int = 0,
    val lastStreakDay: String = "",
    val freezes: Int = 1,
    val frozenDays: Set<String> = emptySet(),
    val lostStreak: Int = 0,
    val lostStreakDay: String = "",
    val dayXp: Map<String, Int> = emptyMap(),
    val dayProofs: Map<String, Int> = emptyMap(),
    val dayFocus: Map<String, Int> = emptyMap(),
    val dayResists: Map<String, Int> = emptyMap(),
    val totalFocusMinutes: Int = 0,
    val totalProofs: Int = 0,
    val totalReviews: Int = 0,
    val totalResists: Int = 0,
    val totalCheckIns: Int = 0,
    val questDay: String = "",
    val questProgress: Map<String, Int> = emptyMap(),
    val paidQuests: Set<String> = emptySet(),
    val chestDay: String = "",
    val badges: Set<String> = emptySet(),
    val skin: String = EmberSkin.EMBER.id,
    val freePassDay: String = "",
    val scheduleAlways: Boolean = true,
    val scheduleStart: Int = 9 * 60,
    val scheduleEnd: Int = 22 * 60,
    val recapSeenWeek: String = "",
    val morningSentDay: String = "",
    val eveningSentDay: String = "",
    val notifiedKeys: Set<String> = emptySet(),
    val lastSquadCheck: Long = 0L
) {
    val level: Int get() = Progression.levelFor(xp)
    val rank: String get() = Progression.rankFor(level)
    val emberSkin: EmberSkin get() = EmberSkin.from(skin)
    val unlockedBadges: List<Badge> get() = badges.mapNotNull { Badge.from(it) }

    fun toJson(): JSONObject = JSONObject()
        .put("onboarded", onboarded)
        .put("goalCategory", goalCategory)
        .put("reminderHour", reminderHour)
        .put("eveningHour", eveningHour)
        .put("notificationsOn", notificationsOn)
        .put("xp", xp)
        .put("weekKey", weekKey)
        .put("weeklyXp", weeklyXp)
        .put("streak", streak)
        .put("longestStreak", longestStreak)
        .put("lastStreakDay", lastStreakDay)
        .put("freezes", freezes)
        .put("frozenDays", JSONArray(frozenDays.toList()))
        .put("lostStreak", lostStreak)
        .put("lostStreakDay", lostStreakDay)
        .put("dayXp", JSONObject(dayXp as Map<*, *>))
        .put("dayProofs", JSONObject(dayProofs as Map<*, *>))
        .put("dayFocus", JSONObject(dayFocus as Map<*, *>))
        .put("dayResists", JSONObject(dayResists as Map<*, *>))
        .put("totalFocusMinutes", totalFocusMinutes)
        .put("totalProofs", totalProofs)
        .put("totalReviews", totalReviews)
        .put("totalResists", totalResists)
        .put("totalCheckIns", totalCheckIns)
        .put("questDay", questDay)
        .put("questProgress", JSONObject(questProgress as Map<*, *>))
        .put("paidQuests", JSONArray(paidQuests.toList()))
        .put("chestDay", chestDay)
        .put("badges", JSONArray(badges.toList()))
        .put("skin", skin)
        .put("freePassDay", freePassDay)
        .put("scheduleAlways", scheduleAlways)
        .put("scheduleStart", scheduleStart)
        .put("scheduleEnd", scheduleEnd)
        .put("recapSeenWeek", recapSeenWeek)
        .put("morningSentDay", morningSentDay)
        .put("eveningSentDay", eveningSentDay)
        .put("notifiedKeys", JSONArray(notifiedKeys.toList()))
        .put("lastSquadCheck", lastSquadCheck)

    companion object {
        private fun JSONObject.stringSet(key: String): Set<String> {
            val array = optJSONArray(key) ?: return emptySet()
            return (0 until array.length()).map { array.getString(it) }.toSet()
        }

        private fun JSONObject.intMap(key: String): Map<String, Int> {
            val obj = optJSONObject(key) ?: return emptyMap()
            return obj.keys().asSequence().associateWith { obj.optInt(it) }
        }

        fun fromJson(o: JSONObject) = GameState(
            onboarded = o.optBoolean("onboarded"),
            goalCategory = o.optString("goalCategory"),
            reminderHour = o.optInt("reminderHour", 9),
            eveningHour = o.optInt("eveningHour", 20),
            notificationsOn = o.optBoolean("notificationsOn", true),
            xp = o.optInt("xp"),
            weekKey = o.optString("weekKey"),
            weeklyXp = o.optInt("weeklyXp"),
            streak = o.optInt("streak"),
            longestStreak = o.optInt("longestStreak"),
            lastStreakDay = o.optString("lastStreakDay"),
            freezes = o.optInt("freezes", 1),
            frozenDays = o.stringSet("frozenDays"),
            lostStreak = o.optInt("lostStreak"),
            lostStreakDay = o.optString("lostStreakDay"),
            dayXp = o.intMap("dayXp"),
            dayProofs = o.intMap("dayProofs"),
            dayFocus = o.intMap("dayFocus"),
            dayResists = o.intMap("dayResists"),
            totalFocusMinutes = o.optInt("totalFocusMinutes"),
            totalProofs = o.optInt("totalProofs"),
            totalReviews = o.optInt("totalReviews"),
            totalResists = o.optInt("totalResists"),
            totalCheckIns = o.optInt("totalCheckIns"),
            questDay = o.optString("questDay"),
            questProgress = o.intMap("questProgress"),
            paidQuests = o.stringSet("paidQuests"),
            chestDay = o.optString("chestDay"),
            badges = o.stringSet("badges"),
            skin = o.optString("skin", EmberSkin.EMBER.id),
            freePassDay = o.optString("freePassDay"),
            scheduleAlways = o.optBoolean("scheduleAlways", true),
            scheduleStart = o.optInt("scheduleStart", 9 * 60),
            scheduleEnd = o.optInt("scheduleEnd", 22 * 60),
            recapSeenWeek = o.optString("recapSeenWeek"),
            morningSentDay = o.optString("morningSentDay"),
            eveningSentDay = o.optString("eveningSentDay"),
            notifiedKeys = o.stringSet("notifiedKeys"),
            lastSquadCheck = o.optLong("lastSquadCheck")
        )
    }
}
