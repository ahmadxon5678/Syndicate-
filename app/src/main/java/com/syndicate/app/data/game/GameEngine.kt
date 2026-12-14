package com.syndicate.app.data.game

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.syndicate.app.data.repository.SyndicateRepository
import com.syndicate.app.widget.EmberWidget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.random.Random

private val Context.gameDataStore by preferencesDataStore(name = "game_store")

/**
 * The retention layer: XP, levels, forgiving streaks, daily quests, supply drops and badges.
 * Rewards are tied to real actions only (proof, focus, reviews, walking away from a distraction).
 */
object GameEngine {

    const val MAX_FREEZES = 3
    const val FREEZE_COST_MINUTES = 30
    const val REPAIR_COST_MINUTES = 30
    const val FREE_PASS_MINUTES = 5
    private const val HISTORY_DAYS = 120L

    private val STATE_KEY = stringPreferencesKey("game_json")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var appContext: Context? = null
    private var loaded = false

    private val _state = MutableStateFlow(GameState())
    val state: StateFlow<GameState> = _state.asStateFlow()

    private val _events = MutableStateFlow<List<GameEvent>>(emptyList())

    /** Big moments waiting to be celebrated; the UI shows them and calls [consumeEvents]. */
    val events: StateFlow<List<GameEvent>> = _events.asStateFlow()

    private val _toast = MutableStateFlow<XpToast?>(null)

    /** The latest small "+XP" reward, shown as a brief pill. */
    val toast: StateFlow<XpToast?> = _toast.asStateFlow()

    private val _ready = MutableStateFlow(false)
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    suspend fun load(context: Context) {
        if (loaded) return
        loaded = true
        appContext = context.applicationContext
        val raw = runCatching { context.gameDataStore.data.first()[STATE_KEY] }.getOrNull()
        if (!raw.isNullOrEmpty()) {
            runCatching { _state.value = GameState.fromJson(JSONObject(raw)) }
        }
        rollover()
        _ready.value = true
    }

    private fun today(): String = LocalDate.now().toString()

    private fun currentWeek(): String =
        LocalDate.now().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()

    private fun mutate(transform: (GameState) -> GameState) {
        _state.update(transform)
        save()
    }

    private fun save() {
        val ctx = appContext ?: return
        scope.launch {
            // Encoded inside the edit: DataStore runs edits in order, so the newest state always lands last.
            runCatching { ctx.gameDataStore.edit { it[STATE_KEY] = _state.value.toJson().toString() } }
            EmberWidget.refresh(ctx)
        }
    }

    private fun emit(event: GameEvent) {
        _events.update { it + event }
    }

    fun consumeEvents(count: Int) {
        _events.update { it.drop(count) }
    }

    fun clearToast(id: Long) {
        _toast.update { if (it?.id == id) null else it }
    }

    // ------------------------------------------------------------------ day and week rollover

    /** Resets daily quests and weekly XP, then settles the streak. Safe to call on every app open. */
    fun rollover() {
        val day = today()
        val week = currentWeek()
        var freezeDays = 0
        var lost = 0
        _state.update { s ->
            var next = s
            if (next.questDay != day) next = next.copy(questDay = day, questProgress = emptyMap(), paidQuests = emptySet())
            if (next.weekKey != week) next = next.copy(weekKey = week, weeklyXp = 0)
            if (next.streak > 0 && next.lastStreakDay.isNotEmpty()) {
                val missed = ChronoUnit.DAYS.between(LocalDate.parse(next.lastStreakDay), LocalDate.now()).toInt() - 1
                if (missed > 0) {
                    if (next.freezes >= missed) {
                        val bridged = (1..missed).map { LocalDate.now().minusDays(it.toLong()).toString() }
                        freezeDays = missed
                        next = next.copy(
                            freezes = next.freezes - missed,
                            frozenDays = next.frozenDays + bridged,
                            lastStreakDay = LocalDate.now().minusDays(1).toString()
                        )
                    } else {
                        lost = next.streak
                        next = next.copy(streak = 0, lostStreak = next.streak, lostStreakDay = day)
                    }
                }
            }
            next
        }
        if (freezeDays > 0) emit(GameEvent.FreezeUsed(freezeDays))
        if (lost > 1) emit(GameEvent.StreakLost(lost))
        save()
    }

    // ------------------------------------------------------------------ onboarding and settings

    fun completeOnboarding(goalCategory: String, reminderHour: Int) {
        mutate { it.copy(onboarded = true, goalCategory = goalCategory, reminderHour = reminderHour) }
    }

    fun setNotificationsOn(on: Boolean) = mutate { it.copy(notificationsOn = on) }

    fun setReminderHours(morning: Int, evening: Int) =
        mutate { it.copy(reminderHour = morning, eveningHour = evening) }

    fun setSchedule(always: Boolean, start: Int, end: Int) =
        mutate { it.copy(scheduleAlways = always, scheduleStart = start, scheduleEnd = end) }

    fun selectSkin(skin: EmberSkin) {
        if (_state.value.level >= skin.requiredLevel) {
            mutate { it.copy(skin = skin.id) }
            pushStats()
        }
    }

    fun markRecapSeen() = mutate { it.copy(recapSeenWeek = currentWeek()) }

    fun markMorningSent() = mutate { it.copy(morningSentDay = today()) }

    fun markEveningSent() = mutate { it.copy(eveningSentDay = today()) }

    /** Remembers which squad events already produced a notification. Returns only the new ones. */
    fun filterUnnotified(keys: Set<String>): Set<String> {
        val fresh = keys - _state.value.notifiedKeys
        if (fresh.isNotEmpty()) {
            mutate { it.copy(notifiedKeys = (it.notifiedKeys + fresh).toList().takeLast(200).toSet()) }
        }
        return fresh
    }

    /** True when the lock schedule says blocked apps should be gated right now. */
    fun isWithinLockHours(): Boolean {
        val s = _state.value
        if (s.scheduleAlways) return true
        val now = LocalTime.now().let { it.hour * 60 + it.minute }
        return if (s.scheduleStart <= s.scheduleEnd) {
            now in s.scheduleStart until s.scheduleEnd
        } else {
            now >= s.scheduleStart || now < s.scheduleEnd
        }
    }

    // ------------------------------------------------------------------ rewards for real actions

    private fun addToDay(map: Map<String, Int>, amount: Int): Map<String, Int> {
        val day = today()
        val cutoff = LocalDate.now().minusDays(HISTORY_DAYS).toString()
        return (map + (day to (map[day] ?: 0) + amount)).filterKeys { it >= cutoff }
    }

    private fun awardXp(amount: Int, label: String) {
        if (amount <= 0) return
        val before = _state.value.level
        val beforeRank = _state.value.rank
        mutate { it.copy(xp = it.xp + amount, weeklyXp = it.weeklyXp + amount, dayXp = addToDay(it.dayXp, amount)) }
        _toast.value = XpToast(System.nanoTime(), amount, label)
        val after = _state.value.level
        if (after > before) {
            emit(GameEvent.LevelUp(after, _state.value.rank, _state.value.rank != beforeRank))
            EmberSkin.entries.filter { it.requiredLevel in (before + 1)..after }.forEach { emit(GameEvent.SkinUnlocked(it)) }
        }
        evaluateBadges()
        pushStats()
    }

    private fun pushStats() {
        val s = _state.value
        SyndicateRepository.mirrorGameStats(s.xp, s.weeklyXp, s.weekKey, s.streak, s.level, s.skin)
    }

    private fun advanceQuest(id: QuestType, amount: Int = 1) {
        mutate { it.copy(questProgress = it.questProgress + (id.id to (it.questProgress[id.id] ?: 0) + amount)) }
    }

    private fun payCompletedQuests() {
        val quests = todaysQuests()
        quests.filter { it.done && it.type.id !in _state.value.paidQuests }.forEach { quest ->
            mutate { it.copy(paidQuests = it.paidQuests + quest.type.id) }
            awardXp(Xp.QUEST_DONE, "Quest complete")
        }
    }

    /** Credits today to the streak the first time real work happens. */
    private fun creditStreak() {
        val day = today()
        val s = _state.value
        if (s.lastStreakDay == day) return
        val continued = s.lastStreakDay == LocalDate.now().minusDays(1).toString()
        val next = if (continued) s.streak + 1 else 1
        val earnedFreeze = next % 7 == 0 && s.freezes < MAX_FREEZES
        val comeback = !continued && s.lostStreak > 1
        mutate {
            it.copy(
                streak = next,
                longestStreak = maxOf(it.longestStreak, next),
                lastStreakDay = day,
                freezes = if (earnedFreeze) it.freezes + 1 else it.freezes
            )
        }
        if (comeback) earnBadge(Badge.COMEBACK)
        emit(GameEvent.StreakUp(next, earnedFreeze))
        awardXp(Xp.STREAK_DAY, "Streak day $next")
    }

    fun onTaskCreated() {
        advanceQuest(QuestType.PLAN_3)
        awardXp(Xp.TASK_CREATED, "Mission planned")
        payCompletedQuests()
    }

    fun onProofSubmitted() {
        mutate { it.copy(totalProofs = it.totalProofs + 1, dayProofs = addToDay(it.dayProofs, 1)) }
        advanceQuest(QuestType.PROOF_1)
        advanceQuest(QuestType.PROOF_2)
        val hour = LocalTime.now().hour
        if (hour < 9) earnBadge(Badge.EARLY_BIRD)
        if (hour >= 22) earnBadge(Badge.NIGHT_OWL)
        creditStreak()
        awardXp(Xp.PROOF_SUBMITTED, "Proof submitted")
        payCompletedQuests()
    }

    fun onVerified() = awardXp(Xp.PEER_VERIFIED, "Proof verified")

    fun onReviewGiven() {
        mutate { it.copy(totalReviews = it.totalReviews + 1) }
        advanceQuest(QuestType.REVIEW_1)
        awardXp(Xp.REVIEW_GIVEN, "Teammate reviewed")
        payCompletedQuests()
    }

    /** Pays for [minutes] of finished focus. Ten minutes or more also keeps the streak alive. */
    fun onFocusFinished(minutes: Int) {
        if (minutes <= 0) return
        mutate {
            it.copy(totalFocusMinutes = it.totalFocusMinutes + minutes, dayFocus = addToDay(it.dayFocus, minutes))
        }
        advanceQuest(QuestType.FOCUS_15, minutes)
        advanceQuest(QuestType.FOCUS_25, minutes)
        earnBadge(Badge.FIRST_FOCUS)
        if (minutes >= 10) creditStreak()
        awardXp(minutes * Xp.FOCUS_PER_MINUTE, "$minutes focus minutes")
        payCompletedQuests()
    }

    fun onCheckInPassed() {
        mutate { it.copy(totalCheckIns = it.totalCheckIns + 1) }
        advanceQuest(QuestType.CHECK_IN_1)
        awardXp(Xp.CHECK_IN_PASSED, "Check-in passed")
        payCompletedQuests()
    }

    /** The user chose "Back to work" on the lock screen. Walking away is the win we want to reward. */
    fun onResisted() {
        mutate { it.copy(totalResists = it.totalResists + 1, dayResists = addToDay(it.dayResists, 1)) }
        advanceQuest(QuestType.RESIST_1)
        awardXp(Xp.RESISTED, "Walked away")
        payCompletedQuests()
    }

    fun onJoinedSquad() = earnBadge(Badge.SQUAD_UP)

    // ------------------------------------------------------------------ quests and supply drops

    /** Three quests for today. The set rotates by date and always includes one proof quest. */
    fun todaysQuests(hasTeammates: Boolean = SyndicateRepository.hasRealTeammates()): List<QuestProgress> {
        val epochDay = LocalDate.now().toEpochDay()
        val proof = if (epochDay % 3 == 0L) QuestType.PROOF_2 else QuestType.PROOF_1
        val focus = if (epochDay % 2 == 0L) QuestType.FOCUS_25 else QuestType.FOCUS_15
        val thirdPool = buildList {
            add(QuestType.PLAN_3)
            add(QuestType.RESIST_1)
            add(QuestType.CHECK_IN_1)
            if (hasTeammates) {
                add(QuestType.REVIEW_1)
                add(QuestType.REVIEW_1)
            }
        }
        val third = thirdPool[(epochDay % thirdPool.size).toInt()]
        val progress = _state.value.questProgress
        return listOf(proof, focus, third).map { QuestProgress(it, progress[it.id] ?: 0) }
    }

    fun chestAvailable(): Boolean =
        _state.value.chestDay != today() && todaysQuests().all { it.done }

    /** Opens today's supply drop: an unpredictable reward for finishing all three quests. */
    fun openChest(): LootReward? {
        if (!chestAvailable()) return null
        mutate { it.copy(chestDay = today()) }
        val roll = Random.nextInt(100)
        val reward = when {
            roll < 8 -> LootReward.Jackpot(Random.nextInt(150, 251))
            roll < 25 && _state.value.freezes < MAX_FREEZES -> LootReward.StreakFreeze
            roll < 55 -> LootReward.Minutes(listOf(5, 5, 10, 15).random())
            else -> LootReward.XpBoost(Random.nextInt(30, 71))
        }
        when (reward) {
            is LootReward.XpBoost -> awardXp(reward.amount, "Supply drop")
            is LootReward.Jackpot -> awardXp(reward.amount, "Jackpot")
            is LootReward.Minutes -> SyndicateRepository.grantMinutes(reward.amount)
            LootReward.StreakFreeze -> mutate { it.copy(freezes = (it.freezes + 1).coerceAtMost(MAX_FREEZES)) }
        }
        return reward
    }

    // ------------------------------------------------------------------ spending and safety nets

    fun freePassAvailable(): Boolean = _state.value.freePassDay != today()

    fun useFreePass(): Boolean {
        if (!freePassAvailable()) return false
        if (!SyndicateRepository.startUnlock(FREE_PASS_MINUTES)) return false
        mutate { it.copy(freePassDay = today()) }
        return true
    }

    fun buyFreeze(): Boolean {
        if (_state.value.freezes >= MAX_FREEZES) return false
        if (!SyndicateRepository.spendMinutes(FREEZE_COST_MINUTES)) return false
        mutate { it.copy(freezes = it.freezes + 1) }
        return true
    }

    /** True for two days after a lost streak, while it can still be bought back. */
    fun repairAvailable(): Boolean {
        val s = _state.value
        if (s.lostStreak <= 1 || s.lostStreakDay.isEmpty()) return false
        val age = ChronoUnit.DAYS.between(LocalDate.parse(s.lostStreakDay), LocalDate.now())
        return age in 0..1 && s.streak <= 1
    }

    fun repairStreak(): Boolean {
        if (!repairAvailable()) return false
        if (!SyndicateRepository.spendMinutes(REPAIR_COST_MINUTES)) return false
        val day = today()
        mutate {
            val creditedToday = it.lastStreakDay == day
            it.copy(
                streak = it.lostStreak + if (creditedToday) 1 else 0,
                lastStreakDay = if (creditedToday) day else LocalDate.now().minusDays(1).toString(),
                lostStreak = 0,
                lostStreakDay = ""
            )
        }
        pushStats()
        return true
    }

    // ------------------------------------------------------------------ badges

    private fun earnBadge(badge: Badge) {
        if (badge.id in _state.value.badges) return
        mutate { it.copy(badges = it.badges + badge.id) }
        emit(GameEvent.BadgeEarned(badge))
    }

    private fun evaluateBadges() {
        val s = _state.value
        val best = s.longestStreak
        if (s.totalProofs >= 1) earnBadge(Badge.FIRST_PROOF)
        if (best >= 3) earnBadge(Badge.STREAK_3)
        if (best >= 7) earnBadge(Badge.STREAK_7)
        if (best >= 14) earnBadge(Badge.STREAK_14)
        if (best >= 30) earnBadge(Badge.STREAK_30)
        if (best >= 100) earnBadge(Badge.STREAK_100)
        if (s.totalFocusMinutes >= 600) earnBadge(Badge.DEEP_DIVER)
        if (s.totalFocusMinutes >= 3000) earnBadge(Badge.MONK)
        if (s.totalResists >= 25) earnBadge(Badge.IRON_WILL)
        if (s.totalReviews >= 10) earnBadge(Badge.REVIEWER)
        if (s.totalCheckIns >= 5) earnBadge(Badge.CHECK_IN_CHAMP)
        if ((s.dayProofs[today()] ?: 0) >= 3) earnBadge(Badge.PERFECT_DAY)
        if (s.level >= 10) earnBadge(Badge.LEVEL_10)
    }

    /** Wipes all progress, used by account deletion. */
    suspend fun wipe(context: Context) {
        _state.value = GameState()
        _events.value = emptyList()
        _toast.value = null
        runCatching { context.gameDataStore.edit { it.clear() } }
    }
}
