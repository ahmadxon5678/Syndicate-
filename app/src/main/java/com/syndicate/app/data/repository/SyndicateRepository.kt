package com.syndicate.app.data.repository

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.Transaction
import android.os.Build
import com.google.firebase.firestore.Query
import com.syndicate.app.data.model.CheckInState
import com.syndicate.app.data.model.FeedbackReport
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withTimeoutOrNull
import com.syndicate.app.data.model.FocusSession
import com.syndicate.app.data.model.Syndicate
import com.syndicate.app.data.model.Task
import com.syndicate.app.data.model.TaskStatus
import com.syndicate.app.data.model.User
import com.syndicate.app.BuildConfig
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.notify.Notifier
import com.syndicate.app.service.FocusNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.random.Random
import kotlin.coroutines.resumeWithException

private val Context.syndicateDataStore by preferencesDataStore(name = "syndicate_store")

/**
 * Single source of truth for tasks, earned minutes, Syndicate group state and the blocklist.
 *
 * State is always held in memory (StateFlows) and cached in DataStore, so the app works offline.
 * When Firebase is available it signs in anonymously and keeps the user, the Syndicate, its
 * members and its tasks in sync with Firestore through snapshot listeners. Demo teammates
 * (Aiden and Mira) are local-only and can be switched off.
 */
object SyndicateRepository {

    /** Most unsubmitted (PENDING) tasks a user can hold at once; submitting proof frees a slot. */
    const val MAX_ACTIVE_TASKS = 3
    const val CHECK_IN_WINDOW_MILLIS = 90_000L
    const val CHECK_IN_BONUS_MINUTES = 5
    const val VERIFY_REWARD_MINUTES = 15
    /** Reward when the AI auditor, not a teammate, verifies a proof. */
    const val AI_VERIFY_REWARD_MINUTES = 10
    /** AI confidence needed for automatic verification. */
    const val AUTO_VERIFY_SCORE = 50
    /** A proof nobody reviewed after this long falls back to the AI verdict. */
    private const val REVIEW_TIMEOUT_MILLIS = 12L * 60 * 60 * 1000
    const val AI_AUDITOR_UID = "ai-auditor"
    /** One focus minute in five becomes an unlock minute. */
    private const val FOCUS_MINUTES_PER_UNLOCK = 5
    const val BS_PENALTY_MINUTES = 10
    const val UNLOCK_COST_MINUTES = 5
    const val INTEGRITY_BREACH_DROP = 25
    const val INTEGRITY_VERIFY_RECHARGE = 15
    const val DEMO_GRANT_MINUTES = 15
    private const val DEMO_FOCUS_MILLIS = 25L * 60 * 1000
    const val GHOST_THRESHOLD_MILLIS = 48L * 60 * 60 * 1000

    val BLOCKLISTED_PACKAGES: Set<String> = setOf(
        "com.instagram.android",
        "com.zhiliaoapp.musically",
        "com.google.android.youtube",
        "org.telegram.messenger",
        "com.twitter.android"
    )

    private const val TAG = "SyndicateRepository"
    private const val DEMO_UID_PREFIX = "demo-"
    private const val SIMULATED_TEAMMATE_UID = "demo-aiden"
    private const val DEFAULT_SYNDICATE_ID = "local-syndicate"
    private val PACKAGE_NAME_REGEX = Regex("""^[a-zA-Z][a-zA-Z0-9_]*(\.[a-zA-Z][a-zA-Z0-9_]*)+$""")
    private val STATE_KEY = stringPreferencesKey("state_json")
    private val GEMINI_KEY_PREF = stringPreferencesKey("gemini_api_key")
    private val FOUNDER_PREF = booleanPreferencesKey("founder_unlocked")
    private val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var appContext: Context? = null
    private var initialized = false

    private val _currentUser = MutableStateFlow(
        User(
            uid = "local-" + UUID.randomUUID().toString(),
            displayName = "You",
            syndicateId = DEFAULT_SYNDICATE_ID,
            earnedMinutes = 0,
            peakEnergyWindow = "09:00 - 12:00"
        )
    )
    private val _syndicate = MutableStateFlow(
        Syndicate(
            id = DEFAULT_SYNDICATE_ID,
            name = "My Syndicate",
            inviteCode = generateInviteCode(),
            memberUids = listOf(_currentUser.value.uid),
            sharedStreakDays = 0,
            lastStreakUpdateDate = ""
        )
    )

    // Real data (Firestore-backed when connected) and local-only demo data are kept apart and merged.
    private val _remoteMembers = MutableStateFlow<List<User>>(emptyList())
    private val _demoMembers = MutableStateFlow<List<User>>(emptyList())
    private val _realTasks = MutableStateFlow<List<Task>>(emptyList())
    private val _demoTasks = MutableStateFlow<List<Task>>(emptyList())
    private val _demoEnabled = MutableStateFlow(false)
    private val _hiddenUsers = MutableStateFlow<Set<String>>(emptySet())

    private val _members = MutableStateFlow<List<User>>(emptyList())
    private val _tasks = MutableStateFlow<List<Task>>(emptyList())
    private val _lockEnabled = MutableStateFlow(false)
    private val _unlockEndsAt = MutableStateFlow(0L)
    private val _ready = MutableStateFlow(false)
    private val _firebaseConnected = MutableStateFlow(false)
    private val _blocklist = MutableStateFlow(BLOCKLISTED_PACKAGES)
    private val _geminiApiKey = MutableStateFlow("")
    private val _isFounder = MutableStateFlow(false)

    /** True once this phone has been unlocked as the founder's; gates the feedback inbox. */
    val isFounderUnlocked: StateFlow<Boolean> = _isFounder.asStateFlow()

    private val _pendingFeedback = MutableStateFlow<List<FeedbackReport>>(emptyList())
    private val _focus = MutableStateFlow<FocusSession?>(null)
    private val focusLock = Any()
    private var focusJob: Job? = null

    /** The running deep-work session, or null. Survives navigation and is cached across restarts. */
    val focusSession: StateFlow<FocusSession?> = _focus.asStateFlow()

    /** Gemini API key the user entered in the app (stored in DataStore); empty when none. */
    val geminiApiKey: StateFlow<String> = _geminiApiKey.asStateFlow()

    private var userRegistration: ListenerRegistration? = null
    private var syndicateRegistration: ListenerRegistration? = null
    private var tasksRegistration: ListenerRegistration? = null
    private var membersRegistration: ListenerRegistration? = null

    /** Packages that trigger the friction overlay. Starts as [BLOCKLISTED_PACKAGES] and is user-editable. */
    val blocklist: StateFlow<Set<String>> = _blocklist.asStateFlow()

    val currentUser: StateFlow<User> = _currentUser.asStateFlow()
    val syndicate: StateFlow<Syndicate> = _syndicate.asStateFlow()

    /** Every member of the Syndicate, including the current user (and demo teammates when enabled). */
    val members: StateFlow<List<User>> = _members.asStateFlow()

    /** All tasks visible to the Syndicate (own, teammates' and demo when enabled). */
    val tasks: StateFlow<List<Task>> = _tasks.asStateFlow()

    /** Whether the local demo teammates (Aiden and Mira) are shown. */
    val demoEnabled: StateFlow<Boolean> = _demoEnabled.asStateFlow()

    /** Whether the user has switched the friction lock service on. */
    val lockEnabled: StateFlow<Boolean> = _lockEnabled.asStateFlow()

    /** Epoch millis until which a spent unlock is active; 0 when none. */
    val unlockEndsAt: StateFlow<Long> = _unlockEndsAt.asStateFlow()

    /** True once persisted state has been loaded from DataStore. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    /** True when Firebase initialised and anonymous sign-in succeeded. */
    val firebaseConnected: StateFlow<Boolean> = _firebaseConnected.asStateFlow()

    fun init(context: Context) {
        if (initialized) return
        initialized = true
        val ctx = context.applicationContext
        appContext = ctx
        scope.launch {
            GameEngine.load(ctx)
            loadState(ctx)
            refreshDemoTasks()
            refreshDemoLockStates()
            publishMembers()
            publishTasks()
            refreshStreak()
            rolloverIntegrity()
            _ready.value = true
            persist()
            if (_focus.value != null) startFocusTicker()
            connectFirebase(ctx)
        }
    }

    fun isBlocklisted(packageName: String): Boolean = packageName in _blocklist.value

    fun isUnlockActive(now: Long = System.currentTimeMillis()): Boolean = _unlockEndsAt.value > now

    /** Arms or disarms the lock and broadcasts the new state (and disarm time) to the Syndicate. */
    fun setLockEnabled(enabled: Boolean) {
        val wasEnabled = _lockEnabled.value
        _lockEnabled.value = enabled
        _currentUser.update {
            it.copy(
                isFrictionLockEnabled = enabled,
                lastLockDisabledAt = if (!enabled && wasEnabled) System.currentTimeMillis() else it.lastLockDisabledAt
            )
        }
        publishMembers()
        persist()
        mirrorLockState()
        if (!enabled && wasEnabled) recordIntegrityBreach()
    }

    fun setGeminiApiKey(key: String) {
        val trimmed = key.trim()
        _geminiApiKey.value = trimmed
        val ctx = appContext ?: return
        scope.launch {
            runCatching {
                ctx.syndicateDataStore.edit { prefs ->
                    if (trimmed.isEmpty()) prefs.remove(GEMINI_KEY_PREF) else prefs[GEMINI_KEY_PREF] = trimmed
                }
            }
        }
    }

    fun setDemoEnabled(enabled: Boolean) {
        _demoEnabled.value = enabled
        publishMembers()
        publishTasks()
        persist()
    }

    /** Renames the current user and propagates the name to Firestore and to their own tasks. */
    fun setDisplayName(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        _currentUser.update { it.copy(displayName = trimmed) }
        val uid = _currentUser.value.uid
        _realTasks.update { list ->
            list.map { if (it.userId == uid) it.copy(userDisplayName = trimmed) else it }
        }
        publishMembers()
        publishTasks()
        persist()
        mirrorUserProfile(_currentUser.value)
        _realTasks.value.filter { it.userId == uid }.forEach { mirrorTaskFields(it) }
    }

    fun setPeakEnergyWindow(window: String) {
        _currentUser.update { it.copy(peakEnergyWindow = window.trim()) }
        publishMembers()
        persist()
        mirrorUserProfile(_currentUser.value)
    }

    fun tasksForToday(userId: String): List<Task> =
        _tasks.value.filter { it.userId == userId && isToday(it.createdAt) }

    /** Today's tasks of [userId] that still await proof. */
    fun activeTaskCount(userId: String): Int =
        tasksForToday(userId).count { it.status == TaskStatus.PENDING }

    /** Progressive cap: up to [MAX_ACTIVE_TASKS] unsubmitted tasks at a time, with no daily total limit. */
    fun canAddTaskToday(): Boolean =
        activeTaskCount(_currentUser.value.uid) < MAX_ACTIVE_TASKS

    /** Creates a task for the current user. Returns null when today's cap of 3 is reached. */
    fun addTask(action: String, timeWindow: String, proofDescription: String): Task? {
        if (!canAddTaskToday()) return null
        val user = _currentUser.value
        val task = Task(
            id = UUID.randomUUID().toString(),
            userId = user.uid,
            userDisplayName = user.displayName,
            syndicateId = _syndicate.value.id,
            action = action.trim(),
            timeWindow = timeWindow.trim(),
            proofDescription = proofDescription.trim(),
            status = TaskStatus.PENDING,
            proofPhotoUrl = null,
            createdAt = System.currentTimeMillis(),
            verifiedByUid = null
        )
        _realTasks.update { it + task }
        publishTasks()
        persist()
        mirrorTask(task)
        touchActivity()
        GameEngine.onTaskCreated()
        return task
    }

    /** Adds as many of [drafts] as today's cap of 3 allows. Returns the number actually added. */
    fun addTasks(drafts: List<Triple<String, String, String>>): Int {
        var added = 0
        for ((action, window, proof) in drafts) {
            if (addTask(action, window, proof) == null) break
            added++
        }
        return added
    }

    fun deleteTask(taskId: String) {
        val task = _realTasks.value.firstOrNull { it.id == taskId } ?: return
        if (task.userId != _currentUser.value.uid || task.status != TaskStatus.PENDING) return
        if (_focus.value?.taskId == taskId) endFocusSession()
        _realTasks.update { list -> list.filterNot { it.id == taskId } }
        publishTasks()
        persist()
        mirrorDeleteTask(taskId)
    }

    /**
     * Attaches a live proof photo and moves the task to peer review. [proofPhotoUrl] is the local
     * full-resolution file; [proofPhotoBase64] is the compressed copy teammates see through Firestore.
     */
    fun submitProof(taskId: String, proofPhotoUrl: String, proofPhotoBase64: String?) {
        if (_focus.value?.taskId == taskId) endFocusSession()
        updateTask(taskId) {
            it.copy(
                status = TaskStatus.AWAITING_PEER_REVIEW,
                proofPhotoUrl = proofPhotoUrl,
                proofPhotoBase64 = proofPhotoBase64
            )
        }
        touchActivity()
        GameEngine.onProofSubmitted()
        refreshStreak()
        persist()
    }

    /** Sends a rejected or doubtful proof back to pending so the user can take a better photo. */
    fun retakeProof(taskId: String) {
        updateTask(taskId) {
            it.copy(
                status = TaskStatus.PENDING,
                proofPhotoUrl = null,
                proofPhotoBase64 = null,
                aiConfidenceScore = null,
                aiAuditVerdict = null,
                aiAuditReason = null
            )
        }
    }

    fun markTaskFailed(taskId: String) {
        if (_focus.value?.taskId == taskId) endFocusSession()
        updateTask(taskId) { it.copy(status = TaskStatus.FAILED) }
        recordIntegrityBreach()
    }

    /** A teammate verifies a pending proof; the task owner earns [VERIFY_REWARD_MINUTES]. */
    fun verifyTask(taskId: String): Boolean {
        val verifier = _currentUser.value
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return false
        if (task.userId == verifier.uid || task.status != TaskStatus.AWAITING_PEER_REVIEW) return false
        updateTask(taskId) { it.copy(status = TaskStatus.VERIFIED, verifiedByUid = verifier.uid) }
        touchActivity()
        GameEngine.onReviewGiven()
        adjustMinutes(task.userId, rewardFor(task))
        refreshStreak()
        rechargeIntegrity()
        persist()
        return true
    }

    /** Verification reward, plus a bonus when the owner passed the random mid-task check-in. */
    private fun rewardFor(task: Task): Int =
        VERIFY_REWARD_MINUTES + if (task.passedMidTaskCheckIn) CHECK_IN_BONUS_MINUTES else 0

    /** A teammate calls B.S. on a pending proof; the owner loses [BS_PENALTY_MINUTES]. */
    fun callBullshit(taskId: String): Boolean {
        val reviewer = _currentUser.value
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return false
        if (task.userId == reviewer.uid || task.status != TaskStatus.AWAITING_PEER_REVIEW) return false
        updateTask(taskId) { it.copy(status = TaskStatus.BS_FLAGGED, verifiedByUid = reviewer.uid) }
        touchActivity()
        GameEngine.onReviewGiven()
        adjustMinutes(task.userId, -BS_PENALTY_MINUTES)
        recordIntegrityBreach()
        persist()
        return true
    }

    /** Solo-testing aid: a simulated teammate verifies one of the current user's own proofs. */
    fun simulateTeammateVerify(taskId: String): Boolean {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return false
        if (task.userId != _currentUser.value.uid || task.status != TaskStatus.AWAITING_PEER_REVIEW) return false
        updateTask(taskId) { it.copy(status = TaskStatus.VERIFIED, verifiedByUid = SIMULATED_TEAMMATE_UID) }
        creditVerified(task.id)
        adjustMinutes(task.userId, rewardFor(task))
        refreshStreak()
        rechargeIntegrity()
        persist()
        return true
    }

    /** Solo-testing aid: a simulated teammate calls B.S. on one of the current user's own proofs. */
    fun simulateTeammateBsFlag(taskId: String): Boolean {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return false
        if (task.userId != _currentUser.value.uid || task.status != TaskStatus.AWAITING_PEER_REVIEW) return false
        updateTask(taskId) { it.copy(status = TaskStatus.BS_FLAGGED, verifiedByUid = SIMULATED_TEAMMATE_UID) }
        adjustMinutes(task.userId, -BS_PENALTY_MINUTES)
        recordIntegrityBreach()
        persist()
        return true
    }

    /** Pays the owner's XP for a verified proof exactly once, however the verification arrived. */
    private fun creditVerified(taskId: String) {
        if (GameEngine.filterUnnotified(setOf("xpv-$taskId")).isNotEmpty()) GameEngine.onVerified()
    }

    // ---------------------------------------------------------------- founder mode

    private fun setFounder(unlocked: Boolean) {
        _isFounder.value = unlocked
        val ctx = appContext ?: return
        scope.launch {
            runCatching { ctx.syndicateDataStore.edit { it[FOUNDER_PREF] = unlocked } }
        }
    }

    /**
     * Founders are the uids listed in Firestore `config/admin.founderUids`. The security rules only let
     * those uids read that document, so a failed read simply means "not a founder".
     */
    private suspend fun checkFounderByUid(db: FirebaseFirestore, uid: String) {
        try {
            val snap = db.collection("config").document("admin").get().await()
            @Suppress("UNCHECKED_CAST")
            val founders = (snap.get("founderUids") as? List<String>).orEmpty()
            setFounder(uid in founders)
        } catch (e: Exception) {
            setFounder(false)
        }
    }

    // ---------------------------------------------------------------- tester feedback and beta config

    /**
     * Builds a report with device and app-state metadata and sends it to Firestore `feedback/{id}`.
     * When Firebase is not connected (or the write is rejected) the report is queued locally and
     * pushed on the next connection.
     */
    fun submitFeedback(category: String, message: String, screenshotBase64: String?): FeedbackReport {
        val user = _currentUser.value
        val report = FeedbackReport(
            id = UUID.randomUUID().toString(),
            userId = user.uid,
            userDisplayName = user.displayName,
            syndicateId = _syndicate.value.id,
            category = category,
            message = message.trim(),
            screenshotBase64 = screenshotBase64,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidVersion = Build.VERSION.RELEASE,
            earnedMinutesAtTime = user.earnedMinutes,
            isLockEnabledAtTime = _lockEnabled.value,
            createdAt = System.currentTimeMillis()
        )
        if (!writeFeedback(report)) {
            _pendingFeedback.update { it + report }
            persist()
        }
        return report
    }

    /** Returns true if the write was handed to Firestore (which also queues it while offline). */
    private fun writeFeedback(report: FeedbackReport): Boolean {
        val db = firestore() ?: return false
        return runCatching {
            db.collection("feedback").document(report.id).set(feedbackMap(report))
                .addOnFailureListener { error ->
                    Log.e(TAG, "Feedback write rejected", error)
                    _pendingFeedback.update { it + report }
                    persist()
                }
        }.isSuccess
    }

    private fun flushPendingFeedback() {
        val queued = _pendingFeedback.value
        if (queued.isEmpty() || !_firebaseConnected.value) return
        _pendingFeedback.value = emptyList()
        queued.forEach { writeFeedback(it) }
        persist()
    }

    /** Live feed of all tester feedback, newest first. Fails with a message when Firebase is unreachable. */
    fun observeFeedback(): Flow<List<FeedbackReport>> = callbackFlow {
        val connected = withTimeoutOrNull(8_000L) { _firebaseConnected.first { it } }
        val db = if (connected == true) firestore() else null
        if (db == null) {
            close(IllegalStateException("Not connected to Firebase yet."))
            return@callbackFlow
        }
        val registration = db.collection("feedback")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }
                if (snap != null) trySend(snap.documents.mapNotNull { feedbackFromSnapshot(it) })
            }
        awaitClose { registration.remove() }
    }

    /**
     * Optional beta key the founder can paste into Firestore `config/beta` (field `sharedApiKey`), so
     * testers do not need their own AI key. Returns null when unset or unreachable.
     */
    suspend fun sharedBetaKey(): String? {
        val connected = withTimeoutOrNull(6_000L) { _firebaseConnected.first { it } } ?: return null
        if (!connected) return null
        return try {
            withTimeoutOrNull(8_000L) {
                FirebaseFirestore.getInstance().collection("config").document("beta").get().await()
                    .getString("sharedApiKey")
            }?.trim()?.takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            Log.e(TAG, "Could not read shared beta key", e)
            null
        }
    }

    private fun feedbackMap(r: FeedbackReport) = mapOf(
        "id" to r.id,
        "userId" to r.userId,
        "userDisplayName" to r.userDisplayName,
        "syndicateId" to r.syndicateId,
        "category" to r.category,
        "message" to r.message,
        "screenshotBase64" to r.screenshotBase64,
        "deviceModel" to r.deviceModel,
        "androidVersion" to r.androidVersion,
        "earnedMinutesAtTime" to r.earnedMinutesAtTime,
        "isLockEnabledAtTime" to r.isLockEnabledAtTime,
        "createdAt" to r.createdAt
    )

    private fun feedbackFromSnapshot(d: DocumentSnapshot): FeedbackReport? {
        val message = d.getString("message") ?: return null
        return FeedbackReport(
            id = d.getString("id") ?: d.id,
            userId = d.getString("userId") ?: "",
            userDisplayName = d.getString("userDisplayName") ?: "Tester",
            syndicateId = d.getString("syndicateId") ?: "",
            category = d.getString("category") ?: "Bug",
            message = message,
            screenshotBase64 = d.getString("screenshotBase64"),
            deviceModel = d.getString("deviceModel") ?: "Unknown device",
            androidVersion = d.getString("androidVersion") ?: "?",
            earnedMinutesAtTime = (d.getLong("earnedMinutesAtTime") ?: 0L).toInt(),
            isLockEnabledAtTime = d.getBoolean("isLockEnabledAtTime") ?: false,
            createdAt = d.getLong("createdAt") ?: 0L
        )
    }

    private fun feedbackToJson(r: FeedbackReport) = JSONObject()
        .put("id", r.id)
        .put("userId", r.userId)
        .put("userDisplayName", r.userDisplayName)
        .put("syndicateId", r.syndicateId)
        .put("category", r.category)
        .put("message", r.message)
        .put("screenshotBase64", r.screenshotBase64 ?: JSONObject.NULL)
        .put("deviceModel", r.deviceModel)
        .put("androidVersion", r.androidVersion)
        .put("earnedMinutesAtTime", r.earnedMinutesAtTime)
        .put("isLockEnabledAtTime", r.isLockEnabledAtTime)
        .put("createdAt", r.createdAt)

    private fun feedbackFromJson(o: JSONObject) = FeedbackReport(
        id = o.getString("id"),
        userId = o.optString("userId"),
        userDisplayName = o.optString("userDisplayName", "Tester"),
        syndicateId = o.optString("syndicateId"),
        category = o.optString("category", "Bug"),
        message = o.getString("message"),
        screenshotBase64 = if (o.isNull("screenshotBase64")) null else o.optString("screenshotBase64"),
        deviceModel = o.optString("deviceModel"),
        androidVersion = o.optString("androidVersion"),
        earnedMinutesAtTime = o.optInt("earnedMinutesAtTime", 0),
        isLockEnabledAtTime = o.optBoolean("isLockEnabledAtTime", false),
        createdAt = o.optLong("createdAt", 0L)
    )

    // ---------------------------------------------------------------- deep work focus sessions

    /** True while a focus session is still running; unlocking with earned minutes is suspended meanwhile. */
    fun isFocusActive(now: Long = System.currentTimeMillis()): Boolean =
        _focus.value?.let { now < it.endsAt } == true

    /**
     * Starts a focus session on a pending task of the current user. Any running unlock is cancelled and a
     * hidden check-in moment is drawn at random between 25% and 75% of the duration.
     */
    fun startFocusSession(taskId: String, durationMillis: Long): Boolean {
        val task = _realTasks.value.firstOrNull { it.id == taskId } ?: return false
        if (task.userId != _currentUser.value.uid || task.status != TaskStatus.PENDING) return false
        if (durationMillis < 60_000L) return false
        synchronized(focusLock) {
            if (_focus.value != null) return false
            val now = System.currentTimeMillis()
            _focus.value = FocusSession(
                taskId = taskId,
                taskTitle = task.action,
                startedAt = now,
                endsAt = now + durationMillis,
                checkInAt = now + (durationMillis * Random.nextDouble(0.25, 0.75)).toLong()
            )
        }
        clearUnlock()
        persist()
        startFocusTicker()
        return true
    }

    /** Answers the random check-in. Returns false if no check-in is open or its 90 seconds are over. */
    fun confirmCheckIn(): Boolean {
        val confirmed = synchronized(focusLock) {
            val session = _focus.value ?: return false
            if (session.checkInState != CheckInState.PROMPTED ||
                System.currentTimeMillis() > session.checkInDeadline
            ) {
                return false
            }
            _focus.value = session.copy(checkInState = CheckInState.PASSED)
            updateTask(session.taskId) { it.copy(passedMidTaskCheckIn = true, missedMidTaskCheckIn = false) }
            true
        }
        if (confirmed) GameEngine.onCheckInPassed()
        appContext?.let { FocusNotifier.cancel(it) }
        persist()
        return confirmed
    }

    /**
     * Ends the session (finished, or left early). An unanswered open check-in counts as missed.
     * Time actually focused pays XP and unlock minutes; giving up ([rewarded] false) pays nothing.
     */
    fun endFocusSession(rewarded: Boolean = true) {
        var focusedMinutes = 0
        synchronized(focusLock) {
            val session = _focus.value ?: return
            if (session.checkInState == CheckInState.PROMPTED) {
                updateTask(session.taskId) { it.copy(missedMidTaskCheckIn = true) }
                recordIntegrityBreach()
            }
            val end = minOf(System.currentTimeMillis(), session.endsAt)
            focusedMinutes = ((end - session.startedAt) / 60_000L).toInt()
            _focus.value = null
        }
        appContext?.let { FocusNotifier.cancel(it) }
        if (rewarded && focusedMinutes > 0) {
            GameEngine.onFocusFinished(focusedMinutes)
            val earned = focusedMinutes / FOCUS_MINUTES_PER_UNLOCK
            if (earned > 0) grantMinutes(earned)
        }
        persist()
    }

    private fun startFocusTicker() {
        if (focusJob?.isActive == true) return
        focusJob = scope.launch {
            while (isActive && _focus.value != null) {
                tickFocus(System.currentTimeMillis())
                delay(1_000)
            }
        }
    }

    private fun tickFocus(now: Long) {
        var promptTitle: String? = null
        synchronized(focusLock) {
            val session = _focus.value ?: return
            when {
                session.checkInState == CheckInState.WAITING && now >= session.checkInAt -> {
                    _focus.value = session.copy(
                        checkInState = CheckInState.PROMPTED,
                        checkInDeadline = now + CHECK_IN_WINDOW_MILLIS
                    )
                    promptTitle = session.taskTitle
                }

                session.checkInState == CheckInState.PROMPTED && now > session.checkInDeadline -> {
                    _focus.value = session.copy(checkInState = CheckInState.MISSED)
                    updateTask(session.taskId) { it.copy(missedMidTaskCheckIn = true) }
                    recordIntegrityBreach()
                }

                else -> return
            }
        }
        val ctx = appContext
        val title = promptTitle
        if (title != null && ctx != null) FocusNotifier.postCheckIn(ctx, title)
        persist()
    }

    /** Counts one intercepted launch of a blocked app (called when the friction overlay is shown). */
    fun recordDistractionBlocked() {
        _currentUser.update { it.copy(totalDistractionsBlocked = it.totalDistractionsBlocked + 1) }
        publishMembers()
        persist()
        val db = firestore() ?: return
        runCatching {
            db.collection("users").document(_currentUser.value.uid).set(
                mapOf("totalDistractionsBlocked" to FieldValue.increment(1L)),
                SetOptions.merge()
            )
        }
    }

    /** Marks the current user as active now (task created, proof submitted, or a review given). */
    private fun touchActivity() {
        val now = System.currentTimeMillis()
        _currentUser.update { it.copy(lastActiveAt = now) }
        publishMembers()
        persist()
        val db = firestore() ?: return
        runCatching {
            db.collection("users").document(_currentUser.value.uid)
                .set(mapOf("lastActiveAt" to now), SetOptions.merge())
        }
    }

    /**
     * 48-Hour Ghost Clause: a teammate (never the current user or a demo teammate) with known
     * activity older than 48 hours is benched and no longer counts toward the shared streak.
     */
    fun isBenched(user: User, now: Long = System.currentTimeMillis()): Boolean =
        user.uid != _currentUser.value.uid &&
            !isDemoUid(user.uid) &&
            user.lastActiveAt > 0L &&
            now - user.lastActiveAt > GHOST_THRESHOLD_MILLIS

    /** Spends [minutes] of earned time to start an unlock window. Returns false if not enough. */
    fun spendEarnedMinutes(minutes: Int = UNLOCK_COST_MINUTES): Boolean {
        val user = _currentUser.value
        if (isFocusActive()) return false
        if (minutes <= 0 || user.earnedMinutes < minutes) return false
        adjustMinutes(user.uid, -minutes)
        return startUnlock(minutes)
    }

    /** Opens an unlock window without charging for it (daily free pass). Refused during a focus session. */
    fun startUnlock(minutes: Int): Boolean {
        if (isFocusActive()) return false
        val now = System.currentTimeMillis()
        val base = if (_unlockEndsAt.value > now) _unlockEndsAt.value else now
        _unlockEndsAt.value = base + minutes * 60_000L
        persist()
        return true
    }

    /** Spends earned minutes on something other than an unlock (freezes, streak repair). */
    fun spendMinutes(minutes: Int): Boolean {
        val user = _currentUser.value
        if (minutes <= 0 || user.earnedMinutes < minutes) return false
        adjustMinutes(user.uid, -minutes)
        persist()
        return true
    }

    /** Gives the current user minutes earned from focus time or a supply drop. */
    fun grantMinutes(minutes: Int) {
        if (minutes <= 0) return
        adjustMinutes(_currentUser.value.uid, minutes)
        persist()
    }

    /** True when at least one real person shares this Syndicate. */
    fun hasRealTeammates(): Boolean =
        _remoteMembers.value.any { it.uid != _currentUser.value.uid && !isBenched(it) }

    /** Stores level, streak and XP on the user document so teammates see them on the leaderboard. */
    fun mirrorGameStats(xp: Int, weeklyXp: Int, weekKey: String, streak: Int, level: Int, skin: String) {
        _currentUser.update {
            it.copy(xp = xp, weeklyXp = weeklyXp, weekKey = weekKey, streak = streak, level = level, emberSkin = skin)
        }
        publishMembers()
        val db = firestore() ?: return
        runCatching {
            db.collection("users").document(_currentUser.value.uid).set(
                mapOf(
                    "xp" to xp,
                    "weeklyXp" to weeklyXp,
                    "weekKey" to weekKey,
                    "streak" to streak,
                    "level" to level,
                    "emberSkin" to skin
                ),
                SetOptions.merge()
            )
        }
    }

    /** Sends a teammate a friendly nudge, at most once per teammate per day. Returns false if already sent. */
    fun nudge(uid: String): Boolean {
        val key = "nudge-$uid-${LocalDate.now()}"
        if (GameEngine.filterUnnotified(setOf(key)).isEmpty()) return false
        if (isDemoUid(uid)) return true
        val db = firestore() ?: return false
        runCatching {
            db.collection("users").document(uid).set(
                mapOf(
                    "lastNudgeAt" to System.currentTimeMillis(),
                    "lastNudgeFrom" to _currentUser.value.displayName
                ),
                SetOptions.merge()
            )
        }
        return true
    }

    /** Adds, changes or (when the same emoji is tapped again) removes the user's reaction to a proof. */
    fun react(taskId: String, emoji: String) {
        val uid = _currentUser.value.uid
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        val removing = task.reactions[uid] == emoji
        val next = if (removing) task.reactions - uid else task.reactions + (uid to emoji)
        if (_demoTasks.value.any { it.id == taskId }) {
            _demoTasks.update { list -> list.map { if (it.id == taskId) it.copy(reactions = next) else it } }
        } else {
            _realTasks.update { list -> list.map { if (it.id == taskId) it.copy(reactions = next) else it } }
            firestore()?.let { db ->
                runCatching {
                    val value: Any = if (removing) FieldValue.delete() else emoji
                    db.collection("tasks").document(taskId).update("reactions.$uid", value)
                }
            }
        }
        publishTasks()
        persist()
    }

    /** Hides everything from [task]'s author on this phone and files a report for the founder to review. */
    fun reportAndHide(task: Task, reason: String) {
        submitFeedback("Report", "Reported ${task.userDisplayName} (${task.userId}) on task ${task.id}: $reason", null)
        _hiddenUsers.update { it + task.userId }
        publishTasks()
        publishMembers()
        persist()
    }

    /** Leaves the current Syndicate by starting a fresh solo one. */
    suspend fun leaveSyndicate(): Result<Syndicate> = createSyndicate("My Syndicate")

    /**
     * Deletes this account: tasks, user document, Syndicate membership, sign-in, and every local file.
     * The caller restarts the app afterwards.
     */
    suspend fun deleteAccount(context: Context) {
        val uid = _currentUser.value.uid
        firestore()?.let { db ->
            runCatching {
                _realTasks.value.filter { it.userId == uid }.forEach {
                    db.collection("tasks").document(it.id).delete().await()
                }
                if (isRemoteSyndicate()) {
                    db.collection("syndicates").document(_syndicate.value.id)
                        .update("memberUids", FieldValue.arrayRemove(uid)).await()
                }
                db.collection("users").document(uid).delete().await()
            }.onFailure { Log.e(TAG, "Could not delete remote data", it) }
        }
        runCatching { FirebaseAuth.getInstance().currentUser?.delete()?.await() }
        runCatching { context.syndicateDataStore.edit { it.clear() } }
        GameEngine.wipe(context)
        runCatching { java.io.File(context.filesDir, "proofs").deleteRecursively() }
    }

    fun clearUnlock() {
        _unlockEndsAt.value = 0L
        persist()
    }

    /** Members who have at least one task today and none still pending, failed or flagged. */
    fun membersFinishedToday(): List<User> =
        _members.value.filter { member ->
            val today = tasksForToday(member.uid)
            today.isNotEmpty() && today.all {
                it.status == TaskStatus.AWAITING_PEER_REVIEW || it.status == TaskStatus.VERIFIED
            }
        }

    /**
     * Creates a new Syndicate with a random unique 6-character invite code and moves the user into it.
     * Works offline too (the Syndicate is then created locally and pushed once Firebase connects).
     */
    suspend fun createSyndicate(name: String): Result<Syndicate> = runCatching {
        val user = _currentUser.value
        val syndicateName = name.trim().ifEmpty { "My Syndicate" }
        if (!_firebaseConnected.value) {
            val created = Syndicate(
                id = UUID.randomUUID().toString(),
                name = syndicateName,
                inviteCode = generateInviteCode(),
                memberUids = listOf(user.uid),
                sharedStreakDays = 0,
                lastStreakUpdateDate = ""
            )
            switchToSyndicate(created, previous = _syndicate.value, remote = false)
            created
        } else {
            val db = FirebaseFirestore.getInstance()
            val created = Syndicate(
                id = UUID.randomUUID().toString(),
                name = syndicateName,
                inviteCode = uniqueInviteCode(db, preferred = null),
                memberUids = listOf(user.uid),
                sharedStreakDays = 0,
                lastStreakUpdateDate = ""
            )
            db.collection("syndicates").document(created.id).set(syndicateMap(created)).await()
            switchToSyndicate(created, previous = _syndicate.value, remote = true)
            created
        }
    }

    /** Joins the Syndicate that owns the 6-character [code]. Requires a Firebase connection. */
    suspend fun joinSyndicateByCode(code: String): Result<Syndicate> = runCatching {
        val normalized = code.uppercase().trim()
        require(normalized.length == 6) { "Invite codes are 6 characters." }
        if (normalized == _syndicate.value.inviteCode) return@runCatching _syndicate.value
        check(_firebaseConnected.value) { "Not connected to Firebase yet. Check your internet connection." }

        val db = FirebaseFirestore.getInstance()
        val found = db.collection("syndicates")
            .whereEqualTo("inviteCode", normalized)
            .limit(1)
            .get()
            .await()
            .documents
            .firstOrNull()
            ?: throw IllegalStateException("No Syndicate found with code $normalized.")

        val user = _currentUser.value
        val remote = syndicateFromSnapshot(found)
        found.reference.update("memberUids", FieldValue.arrayUnion(user.uid)).await()
        val joined = remote.copy(memberUids = (remote.memberUids + user.uid).distinct())
        switchToSyndicate(joined, previous = _syndicate.value, remote = true)
        joined
    }

    fun setBlocked(packageName: String, blocked: Boolean) {
        _blocklist.update { if (blocked) it + packageName else it - packageName }
        persist()
    }

    /** Adds a custom package to the blocklist. Returns false if [packageName] is not a valid id. */
    fun addBlockedPackage(packageName: String): Boolean {
        val trimmed = packageName.trim()
        if (!PACKAGE_NAME_REGEX.matches(trimmed)) return false
        setBlocked(trimmed, true)
        return true
    }

    // ---------------------------------------------------------------- AI proof audit

    /** Stores the AI Proof Auditor's verdict on a task and syncs it to Firestore. */
    fun applyAiAudit(taskId: String, score: Int, verdict: String, reason: String) {
        updateTask(taskId) {
            it.copy(
                aiConfidenceScore = score.coerceIn(0, 100),
                aiAuditVerdict = verdict,
                aiAuditReason = reason
            )
        }
        // With nobody to review it, the AI verdict decides so a solo user's loop still completes.
        if (!hasRealTeammates() && !_demoEnabled.value) autoVerify(taskId)
    }

    /** Verifies one of the user's own proofs on the AI's word if its confidence is high enough. */
    private fun autoVerify(taskId: String) {
        val task = _realTasks.value.firstOrNull { it.id == taskId } ?: return
        if (task.userId != _currentUser.value.uid || task.status != TaskStatus.AWAITING_PEER_REVIEW) return
        if ((task.aiConfidenceScore ?: 0) < AUTO_VERIFY_SCORE) return
        updateTask(taskId) { it.copy(status = TaskStatus.VERIFIED, verifiedByUid = AI_AUDITOR_UID) }
        creditVerified(taskId)
        val bonus = if (task.passedMidTaskCheckIn) CHECK_IN_BONUS_MINUTES else 0
        adjustMinutes(task.userId, AI_VERIFY_REWARD_MINUTES + bonus)
        rechargeIntegrity()
        refreshStreak()
        persist()
    }

    /** Proofs left unreviewed for too long stop waiting on teammates and take the AI verdict. */
    private fun verifyStaleProofs() {
        val now = System.currentTimeMillis()
        _realTasks.value
            .filter {
                it.userId == _currentUser.value.uid && it.status == TaskStatus.AWAITING_PEER_REVIEW &&
                    now - it.createdAt > REVIEW_TIMEOUT_MILLIS
            }
            .forEach { autoVerify(it.id) }
    }

    // ---------------------------------------------------------------- syndicate integrity (group HP)

    /** The Syndicate's HP for today, treating a stale [Syndicate.integrityDay] as a fresh 100%. */
    private fun rolledIntegrity(s: Syndicate): Syndicate {
        val today = LocalDate.now().toString()
        return if (s.integrityDay == today) s else s.copy(integrityHp = 100, breachCount = 0, integrityDay = today)
    }

    private fun rolloverIntegrity() {
        val current = _syndicate.value
        val rolled = rolledIntegrity(current)
        if (rolled != current) {
            _syndicate.value = rolled
            mirrorIntegrity(rolled)
        }
    }

    /** A B.S. flag, failed task, missed check-in or disabled Friction Lock: drops HP by 25% and counts a breach. */
    private fun recordIntegrityBreach() {
        val base = rolledIntegrity(_syndicate.value)
        val next = base.copy(
            integrityHp = (base.integrityHp - INTEGRITY_BREACH_DROP).coerceAtLeast(0),
            breachCount = base.breachCount + 1
        )
        _syndicate.value = next
        mirrorIntegrity(next)
        persist()
    }

    /** A peer-verified task recharges HP by 15%, capped at 100%. */
    private fun rechargeIntegrity() {
        val base = rolledIntegrity(_syndicate.value)
        val next = base.copy(integrityHp = (base.integrityHp + INTEGRITY_VERIFY_RECHARGE).coerceAtMost(100))
        _syndicate.value = next
        mirrorIntegrity(next)
        persist()
    }

    // ---------------------------------------------------------------- hackathon stage demo controls

    /**
     * Stage-demo aid: starts a focus session if none is running (on a pending task, creating a demo task when
     * there is none) and moves the hidden random check-in to fire in [delayMillis]. Returns a status message.
     */
    fun fireDemoCheckIn(delayMillis: Long = 5_000L): String {
        if (_focus.value == null) {
            val uid = _currentUser.value.uid
            val pending = tasksForToday(uid).firstOrNull { it.status == TaskStatus.PENDING }
                ?: addTask(
                    action = "Stage demo: 25 minutes of deep work",
                    timeWindow = "16:00 - 20:00",
                    proofDescription = "Live photo of your desk with a note showing today's date"
                )
                ?: return "Could not create a demo task."
            if (!startFocusSession(pending.id, DEMO_FOCUS_MILLIS)) return "Could not start a focus session."
        }
        synchronized(focusLock) {
            val session = _focus.value ?: return "No focus session is running."
            _focus.value = session.copy(
                checkInAt = System.currentTimeMillis() + delayMillis,
                checkInState = CheckInState.WAITING,
                checkInDeadline = 0L
            )
        }
        persist()
        return "Check-in ping fires in ${delayMillis / 1000}s. Watch for the vibration and notification."
    }

    /** Stage-demo aid: toggles the current user's earned minutes between 0 and [DEMO_GRANT_MINUTES]. */
    fun toggleDemoEarnedMinutes(): String {
        val user = _currentUser.value
        val target = if (user.earnedMinutes > 0) 0 else DEMO_GRANT_MINUTES
        _currentUser.update { it.copy(earnedMinutes = target) }
        if (target == 0) clearUnlock()
        publishMembers()
        persist()
        firestore()?.let { db ->
            runCatching {
                db.collection("users").document(user.uid).set(mapOf("earnedMinutes" to target), SetOptions.merge())
            }.onFailure { Log.e(TAG, "Could not mirror demo minutes", it) }
        }
        return if (target == 0) "Earned minutes reset to 0m. The lock screen will slam shut." else "Granted +${DEMO_GRANT_MINUTES}m."
    }

    /** Stage-demo aid: restores Aiden's and Mira's pending proof cards and resets Syndicate Integrity to 100%. */
    fun resetDemoTeammates(): String {
        _demoEnabled.value = true
        if (_demoMembers.value.isEmpty()) seedDemoTeammates()
        _demoTasks.value = emptyList()
        refreshDemoTasks()
        refreshDemoLockStates()
        val reset = _syndicate.value.copy(integrityHp = 100, breachCount = 0, integrityDay = LocalDate.now().toString())
        _syndicate.value = reset
        mirrorIntegrity(reset)
        publishMembers()
        publishTasks()
        persist()
        return "Demo teammates restored and Syndicate Integrity reset to 100%."
    }

    // ---------------------------------------------------------------- internals

    private fun isDemoUid(uid: String) = uid.startsWith(DEMO_UID_PREFIX)

    private fun publishMembers() {
        val self = _currentUser.value
        val others = _remoteMembers.value.filter { it.uid != self.uid && it.uid !in _hiddenUsers.value }
        val demo = if (_demoEnabled.value) _demoMembers.value else emptyList()
        _members.value = listOf(self) + others + demo
    }

    private fun publishTasks() {
        val demo = if (_demoEnabled.value) _demoTasks.value else emptyList()
        val hidden = _hiddenUsers.value
        _tasks.value = (_realTasks.value + demo).filter { it.userId !in hidden }
    }

    private fun updateTask(taskId: String, transform: (Task) -> Task) {
        if (_demoTasks.value.any { it.id == taskId }) {
            _demoTasks.update { list -> list.map { if (it.id == taskId) transform(it) else it } }
            publishTasks()
            persist()
            return
        }
        var updated: Task? = null
        _realTasks.update { list ->
            list.map { task ->
                if (task.id == taskId) transform(task).also { updated = it } else task
            }
        }
        publishTasks()
        persist()
        updated?.let { mirrorTaskFields(it) }
    }

    /** Changes a user's earned minutes: optimistic locally, authoritative in Firestore when connected. */
    private fun adjustMinutes(uid: String, delta: Int) {
        when {
            uid == _currentUser.value.uid -> {
                _currentUser.update {
                    it.copy(
                        earnedMinutes = (it.earnedMinutes + delta).coerceAtLeast(0),
                        totalMinutesEarned = it.totalMinutesEarned + delta.coerceAtLeast(0)
                    )
                }
                publishMembers()
                remoteAdjustMinutes(uid, delta)
            }

            isDemoUid(uid) -> {
                _demoMembers.update { list ->
                    list.map { m ->
                        if (m.uid == uid) m.copy(earnedMinutes = (m.earnedMinutes + delta).coerceAtLeast(0)) else m
                    }
                }
                publishMembers()
            }

            else -> remoteAdjustMinutes(uid, delta)
        }
    }

    private fun refreshStreak() {
        val today = LocalDate.now().toString()
        val current = _syndicate.value
        var streak = current.sharedStreakDays
        val last = current.lastStreakUpdateDate
        if (last.isNotEmpty() && last != today && last != LocalDate.now().minusDays(1).toString()) {
            streak = 0
        }
        var lastDate = last
        if (last != today) {
            // The squad streak grows on any day every active member submits at least one proof.
            val active = _members.value.filterNot { isBenched(it) }
            val allShowedUp = active.isNotEmpty() && active.all { member ->
                tasksForToday(member.uid).any {
                    it.status == TaskStatus.AWAITING_PEER_REVIEW || it.status == TaskStatus.VERIFIED
                }
            }
            if (allShowedUp) {
                streak += 1
                lastDate = today
            }
        }
        val longest = maxOf(current.longestStreakDays, streak)
        if (streak != current.sharedStreakDays ||
            lastDate != current.lastStreakUpdateDate ||
            longest != current.longestStreakDays
        ) {
            val next = current.copy(
                sharedStreakDays = streak,
                lastStreakUpdateDate = lastDate,
                longestStreakDays = longest
            )
            _syndicate.value = next
            mirrorStreak(next)
        }
    }

    private fun isToday(epochMillis: Long): Boolean {
        val zone = ZoneId.systemDefault()
        return Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate() == LocalDate.now(zone)
    }

    private fun generateInviteCode(): String =
        buildString {
            repeat(6) { append(CODE_ALPHABET.random()) }
        }

    // ---------------------------------------------------------------- demo teammates

    private class DemoTemplate(
        val action: String,
        val window: String,
        val proof: String,
        val aiScore: Int,
        val aiVerdict: String,
        val aiReason: String
    )

    /** First-launch offline fixtures so the whole Syndicate flow can be exercised immediately. */
    private fun seedDemoTeammates() {
        val syndicateId = _syndicate.value.id
        _demoMembers.value = listOf(
            User(
                uid = "demo-aiden",
                displayName = "Aiden",
                syndicateId = syndicateId,
                earnedMinutes = 10,
                peakEnergyWindow = "06:00 - 09:00"
            ),
            User(
                uid = "demo-mira",
                displayName = "Mira",
                syndicateId = syndicateId,
                earnedMinutes = 0,
                peakEnergyWindow = "20:00 - 23:00"
            )
        )
        _demoTasks.value = emptyList()
    }

    /**
     * Keeps the demo teammates' sample proofs alive: any demo task not created today is dropped,
     * and each demo teammate without a task today gets a fresh one awaiting peer review.
     */
    private fun refreshDemoTasks() {
        val demoTemplates = mapOf(
            "demo-aiden" to DemoTemplate(
                "Solve 15 Calculus problems",
                "16:00 - 17:30",
                "Live photo of notebook with today's date",
                92,
                "PASS",
                "Handwritten calculus worked solutions with today's date visible. Matches the proof."
            ),
            "demo-mira" to DemoTemplate(
                "Write 800 words of thesis chapter 2",
                "19:00 - 21:00",
                "Live photo of laptop screen showing word count",
                23,
                "BS_DETECTED",
                "Closed laptop on a couch. No document, no word count, no thesis."
            )
        )
        val presentDemoMembers = _demoMembers.value.filter { it.uid in demoTemplates }
        if (presentDemoMembers.isEmpty()) return

        val now = System.currentTimeMillis()
        _demoTasks.update { list ->
            // Tasks kept from an earlier launch get the seeded audit if they predate the AI auditor.
            val kept = list.filter { isToday(it.createdAt) }.map { task ->
                val template = demoTemplates[task.userId]
                if (template != null && task.aiConfidenceScore == null) {
                    task.copy(
                        aiConfidenceScore = template.aiScore,
                        aiAuditVerdict = template.aiVerdict,
                        aiAuditReason = template.aiReason
                    )
                } else {
                    task
                }
            }
            val fresh = presentDemoMembers.mapNotNull { member ->
                if (kept.any { it.userId == member.uid }) return@mapNotNull null
                val template = demoTemplates.getValue(member.uid)
                val (action, window, proof) = Triple(template.action, template.window, template.proof)
                Task(
                    id = UUID.randomUUID().toString(),
                    userId = member.uid,
                    userDisplayName = member.displayName,
                    syndicateId = _syndicate.value.id,
                    action = action,
                    timeWindow = window,
                    proofDescription = proof,
                    status = TaskStatus.AWAITING_PEER_REVIEW,
                    proofPhotoUrl = null,
                    createdAt = now,
                    verifiedByUid = null,
                    aiConfidenceScore = template.aiScore,
                    aiAuditVerdict = template.aiVerdict,
                    aiAuditReason = template.aiReason
                )
            }
            kept + fresh
        }
    }

    /** Gives the demo teammates a visible lock state: Aiden is armed, Mira turned hers off a few hours ago. */
    private fun refreshDemoLockStates() {
        val now = System.currentTimeMillis()
        val week = LocalDate.now().with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)).toString()
        _demoMembers.update { list ->
            list.map { member ->
                when (member.uid) {
                    "demo-aiden" -> member.copy(
                        isFrictionLockEnabled = true,
                        lastLockDisabledAt = null,
                        xp = 1240,
                        weeklyXp = 310,
                        weekKey = week,
                        streak = 12,
                        emberSkin = "azure"
                    )

                    "demo-mira" -> member.copy(
                        xp = 620,
                        weeklyXp = 145,
                        weekKey = week,
                        streak = 4,
                        emberSkin = "amethyst",
                        isFrictionLockEnabled = false,
                        lastLockDisabledAt = member.lastLockDisabledAt?.takeIf { now - it < 24L * 60 * 60 * 1000 }
                            ?: (now - 3L * 60 * 60 * 1000)
                    )

                    else -> member
                }
            }
        }
    }

    // ---------------------------------------------------------------- persistence

    private fun persist() {
        val ctx = appContext ?: return
        if (!_ready.value) return
        scope.launch {
            // Encoded inside the edit: DataStore runs edits in order, so the newest state always lands last.
            runCatching {
                ctx.syndicateDataStore.edit { it[STATE_KEY] = encodeState() }
            }
        }
    }

    private suspend fun loadState(ctx: Context) {
        val prefs = runCatching { ctx.syndicateDataStore.data.first() }.getOrNull()
        _geminiApiKey.value = prefs?.get(GEMINI_KEY_PREF).orEmpty()
        _isFounder.value = prefs?.get(FOUNDER_PREF) == true
        val raw = prefs?.get(STATE_KEY)
        if (raw.isNullOrEmpty()) {
            seedDemoTeammates()
            return
        }
        runCatching {
            val root = JSONObject(raw)
            _currentUser.value = userFromJson(root.getJSONObject("user"))
            _syndicate.value = syndicateFromJson(root.getJSONObject("syndicate"))
            val members = root.getJSONArray("members").toList { userFromJson(it) }
            _demoMembers.value = members.filter { isDemoUid(it.uid) }
            _remoteMembers.value = members.filter { !isDemoUid(it.uid) && it.uid != _currentUser.value.uid }
            val tasks = root.getJSONArray("tasks").toList { taskFromJson(it) }
            _demoTasks.value = tasks.filter { isDemoUid(it.userId) }
            _realTasks.value = tasks.filter { !isDemoUid(it.userId) }
            _lockEnabled.value = root.optBoolean("lockEnabled", false)
            _unlockEndsAt.value = root.optLong("unlockEndsAt", 0L)
            _demoEnabled.value = root.optBoolean("demoEnabled", false) && (_isFounder.value || BuildConfig.DEBUG)
            root.optJSONArray("hiddenUsers")?.let { arr ->
                _hiddenUsers.value = (0 until arr.length()).map { arr.getString(it) }.toSet()
            }
            root.optJSONArray("blocklist")?.let { arr ->
                _blocklist.value = (0 until arr.length()).map { arr.getString(it) }.toSet()
            }
            root.optJSONArray("pendingFeedback")?.let { arr ->
                _pendingFeedback.value = arr.toList { feedbackFromJson(it) }
            }
            root.optJSONObject("focus")?.let { f ->
                _focus.value = FocusSession(
                    taskId = f.getString("taskId"),
                    taskTitle = f.getString("taskTitle"),
                    startedAt = f.getLong("startedAt"),
                    endsAt = f.getLong("endsAt"),
                    checkInAt = f.getLong("checkInAt"),
                    checkInState = runCatching { CheckInState.valueOf(f.getString("checkInState")) }
                        .getOrDefault(CheckInState.WAITING),
                    checkInDeadline = f.optLong("checkInDeadline", 0L)
                )
            }
            if (_demoMembers.value.isEmpty()) seedDemoTeammates()
        }.onFailure { seedDemoTeammates() }
        _currentUser.update { it.copy(isFrictionLockEnabled = _lockEnabled.value) }
    }

    private fun encodeState(): String {
        val root = JSONObject()
        root.put("user", userToJson(_currentUser.value))
        root.put("syndicate", syndicateToJson(_syndicate.value))
        val allMembers = _remoteMembers.value + _demoMembers.value
        root.put("members", JSONArray().also { arr -> allMembers.forEach { arr.put(userToJson(it)) } })
        val allTasks = _realTasks.value + _demoTasks.value
        root.put("tasks", JSONArray().also { arr -> allTasks.forEach { arr.put(taskToJson(it)) } })
        root.put("lockEnabled", _lockEnabled.value)
        root.put("unlockEndsAt", _unlockEndsAt.value)
        root.put("demoEnabled", _demoEnabled.value)
        root.put("hiddenUsers", JSONArray(_hiddenUsers.value.toList()))
        root.put("blocklist", JSONArray(_blocklist.value.toList()))
        root.put("pendingFeedback", JSONArray().also { arr -> _pendingFeedback.value.forEach { arr.put(feedbackToJson(it)) } })
        _focus.value?.let { f ->
            root.put(
                "focus",
                JSONObject()
                    .put("taskId", f.taskId)
                    .put("taskTitle", f.taskTitle)
                    .put("startedAt", f.startedAt)
                    .put("endsAt", f.endsAt)
                    .put("checkInAt", f.checkInAt)
                    .put("checkInState", f.checkInState.name)
                    .put("checkInDeadline", f.checkInDeadline)
            )
        }
        return root.toString()
    }

    private fun <T> JSONArray.toList(parse: (JSONObject) -> T): List<T> =
        (0 until length()).map { parse(getJSONObject(it)) }

    private fun userToJson(u: User) = JSONObject()
        .put("uid", u.uid)
        .put("displayName", u.displayName)
        .put("syndicateId", u.syndicateId)
        .put("earnedMinutes", u.earnedMinutes)
        .put("peakEnergyWindow", u.peakEnergyWindow)
        .put("totalDistractionsBlocked", u.totalDistractionsBlocked)
        .put("totalMinutesEarned", u.totalMinutesEarned)
        .put("lastActiveAt", u.lastActiveAt)
        .put("isFrictionLockEnabled", u.isFrictionLockEnabled)
        .put("lastLockDisabledAt", u.lastLockDisabledAt ?: JSONObject.NULL)
        .put("xp", u.xp)
        .put("weeklyXp", u.weeklyXp)
        .put("weekKey", u.weekKey)
        .put("streak", u.streak)
        .put("level", u.level)
        .put("emberSkin", u.emberSkin)

    private fun userFromJson(o: JSONObject) = User(
        uid = o.getString("uid"),
        displayName = o.getString("displayName"),
        syndicateId = o.getString("syndicateId"),
        earnedMinutes = o.getInt("earnedMinutes"),
        peakEnergyWindow = o.optString("peakEnergyWindow", ""),
        totalDistractionsBlocked = o.optInt("totalDistractionsBlocked", 0),
        totalMinutesEarned = o.optInt("totalMinutesEarned", 0),
        lastActiveAt = o.optLong("lastActiveAt", 0L),
        isFrictionLockEnabled = o.optBoolean("isFrictionLockEnabled", false),
        lastLockDisabledAt = if (o.isNull("lastLockDisabledAt")) null else o.optLong("lastLockDisabledAt"),
        xp = o.optInt("xp", 0),
        weeklyXp = o.optInt("weeklyXp", 0),
        weekKey = o.optString("weekKey", ""),
        streak = o.optInt("streak", 0),
        level = o.optInt("level", 1),
        emberSkin = o.optString("emberSkin", "ember")
    )

    private fun syndicateToJson(s: Syndicate) = JSONObject()
        .put("id", s.id)
        .put("name", s.name)
        .put("inviteCode", s.inviteCode)
        .put("memberUids", JSONArray(s.memberUids))
        .put("sharedStreakDays", s.sharedStreakDays)
        .put("lastStreakUpdateDate", s.lastStreakUpdateDate)
        .put("longestStreakDays", s.longestStreakDays)
        .put("integrityHp", s.integrityHp)
        .put("breachCount", s.breachCount)
        .put("integrityDay", s.integrityDay)

    private fun syndicateFromJson(o: JSONObject): Syndicate {
        val uids = o.getJSONArray("memberUids")
        return Syndicate(
            id = o.getString("id"),
            name = o.getString("name"),
            inviteCode = o.getString("inviteCode"),
            memberUids = (0 until uids.length()).map { uids.getString(it) },
            sharedStreakDays = o.optInt("sharedStreakDays", 0),
            lastStreakUpdateDate = o.optString("lastStreakUpdateDate", ""),
            longestStreakDays = o.optInt("longestStreakDays", 0),
            integrityHp = o.optInt("integrityHp", 100).coerceIn(0, 100),
            breachCount = o.optInt("breachCount", 0),
            integrityDay = o.optString("integrityDay", "")
        )
    }

    private fun taskToJson(t: Task) = JSONObject()
        .put("id", t.id)
        .put("userId", t.userId)
        .put("userDisplayName", t.userDisplayName)
        .put("syndicateId", t.syndicateId)
        .put("action", t.action)
        .put("timeWindow", t.timeWindow)
        .put("proofDescription", t.proofDescription)
        .put("status", t.status.name)
        .put("proofPhotoUrl", t.proofPhotoUrl ?: JSONObject.NULL)
        .put("createdAt", t.createdAt)
        .put("verifiedByUid", t.verifiedByUid ?: JSONObject.NULL)
        .put("proofPhotoBase64", t.proofPhotoBase64 ?: JSONObject.NULL)
        .put("passedMidTaskCheckIn", t.passedMidTaskCheckIn)
        .put("missedMidTaskCheckIn", t.missedMidTaskCheckIn)
        .put("aiConfidenceScore", t.aiConfidenceScore ?: JSONObject.NULL)
        .put("aiAuditVerdict", t.aiAuditVerdict ?: JSONObject.NULL)
        .put("aiAuditReason", t.aiAuditReason ?: JSONObject.NULL)
        .put("reactions", JSONObject(t.reactions as Map<*, *>))

    private fun taskFromJson(o: JSONObject) = Task(
        id = o.getString("id"),
        userId = o.getString("userId"),
        userDisplayName = o.getString("userDisplayName"),
        syndicateId = o.getString("syndicateId"),
        action = o.getString("action"),
        timeWindow = o.getString("timeWindow"),
        proofDescription = o.getString("proofDescription"),
        status = runCatching { TaskStatus.valueOf(o.getString("status")) }.getOrDefault(TaskStatus.PENDING),
        proofPhotoUrl = if (o.isNull("proofPhotoUrl")) null else o.getString("proofPhotoUrl"),
        createdAt = o.getLong("createdAt"),
        verifiedByUid = if (o.isNull("verifiedByUid")) null else o.getString("verifiedByUid"),
        proofPhotoBase64 = if (o.isNull("proofPhotoBase64")) null else o.optString("proofPhotoBase64"),
        passedMidTaskCheckIn = o.optBoolean("passedMidTaskCheckIn", false),
        missedMidTaskCheckIn = o.optBoolean("missedMidTaskCheckIn", false),
        aiConfidenceScore = if (o.isNull("aiConfidenceScore")) null else o.optInt("aiConfidenceScore"),
        aiAuditVerdict = if (o.isNull("aiAuditVerdict")) null else o.optString("aiAuditVerdict"),
        aiAuditReason = if (o.isNull("aiAuditReason")) null else o.optString("aiAuditReason"),
        reactions = o.optJSONObject("reactions")?.let { r ->
            r.keys().asSequence().associateWith { r.optString(it) }
        }.orEmpty()
    )

    // ---------------------------------------------------------------- firebase sync

    private suspend fun <T> com.google.android.gms.tasks.Task<T>.await(): T =
        suspendCancellableCoroutine { cont ->
            addOnSuccessListener { if (cont.isActive) cont.resume(it) }
            addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
        }

    private fun firestore(): FirebaseFirestore? {
        if (!_firebaseConnected.value) return null
        return runCatching { FirebaseFirestore.getInstance() }.getOrNull()
    }

    private fun isRemoteSyndicate(): Boolean =
        _firebaseConnected.value && _syndicate.value.id != DEFAULT_SYNDICATE_ID

    private suspend fun connectFirebase(ctx: Context) {
        try {
            if (FirebaseApp.getApps(ctx).isEmpty() && FirebaseApp.initializeApp(ctx) == null) return
            val auth = FirebaseAuth.getInstance()
            val uid = auth.currentUser?.uid ?: auth.signInAnonymously().await().user?.uid
            if (uid == null) {
                Log.e(TAG, "Anonymous sign-in returned no uid")
                return
            }
            onSignedIn(uid)
        } catch (e: Exception) {
            Log.e(TAG, "Firebase connection failed; staying offline", e)
        }
    }

    private suspend fun onSignedIn(uid: String) {
        adoptUid(uid)
        _firebaseConnected.value = true

        val db = FirebaseFirestore.getInstance()
        val userRef = db.collection("users").document(uid)
        val snap = userRef.get().await()
        if (snap.exists()) {
            _currentUser.update { local ->
                local.copy(
                    displayName = snap.getString("displayName") ?: local.displayName,
                    syndicateId = snap.getString("syndicateId") ?: local.syndicateId,
                    earnedMinutes = (snap.getLong("earnedMinutes") ?: local.earnedMinutes.toLong())
                        .toInt().coerceAtLeast(0),
                    peakEnergyWindow = snap.getString("peakEnergyWindow") ?: local.peakEnergyWindow,
                    totalDistractionsBlocked = maxOf(
                        local.totalDistractionsBlocked,
                        (snap.getLong("totalDistractionsBlocked") ?: 0L).toInt()
                    ),
                    totalMinutesEarned = maxOf(
                        local.totalMinutesEarned,
                        (snap.getLong("totalMinutesEarned") ?: 0L).toInt()
                    ),
                    lastActiveAt = maxOf(local.lastActiveAt, snap.getLong("lastActiveAt") ?: 0L)
                )
            }
        } else {
            _currentUser.update { it.copy(lastActiveAt = System.currentTimeMillis()) }
            userRef.set(fullUserMap(_currentUser.value)).await()
        }
        publishMembers()
        attachUserListener(userRef)
        mirrorLockState()
        ensureSyndicate(db, uid)
        flushPendingFeedback()
        checkFounderByUid(db, uid)
        persist()
    }

    /** Rebinds locally created data from a temporary local uid to the real Firebase uid. */
    private fun adoptUid(uid: String) {
        val old = _currentUser.value.uid
        if (old == uid) return
        _currentUser.update { it.copy(uid = uid) }
        _syndicate.update { s -> s.copy(memberUids = s.memberUids.map { if (it == old) uid else it }) }
        _realTasks.update { list -> list.map { if (it.userId == old) it.copy(userId = uid) else it } }
        publishMembers()
        publishTasks()
        persist()
    }

    /** Makes sure the user belongs to a Syndicate document that exists in Firestore, then listens to it. */
    private suspend fun ensureSyndicate(db: FirebaseFirestore, uid: String) {
        val syndicateId = _currentUser.value.syndicateId
        val existing = if (syndicateId != DEFAULT_SYNDICATE_ID) {
            db.collection("syndicates").document(syndicateId).get().await()
        } else {
            null
        }

        if (existing != null && existing.exists()) {
            _syndicate.value = syndicateFromSnapshot(existing)
            if (uid !in _syndicate.value.memberUids) {
                existing.reference.update("memberUids", FieldValue.arrayUnion(uid)).await()
            }
            attachSyndicateListeners(db, syndicateId)
            return
        }

        val local = _syndicate.value
        val created = Syndicate(
            id = if (local.id == DEFAULT_SYNDICATE_ID || local.id.isEmpty()) UUID.randomUUID().toString() else local.id,
            name = local.name,
            inviteCode = uniqueInviteCode(db, preferred = local.inviteCode),
            memberUids = listOf(uid),
            sharedStreakDays = local.sharedStreakDays,
            lastStreakUpdateDate = local.lastStreakUpdateDate
        )
        db.collection("syndicates").document(created.id).set(syndicateMap(created)).await()
        switchToSyndicate(created, previous = null, remote = true)
    }

    /** Returns [preferred] if no Syndicate uses it yet, otherwise a fresh unused 6-character code. */
    private suspend fun uniqueInviteCode(db: FirebaseFirestore, preferred: String?): String {
        var candidate = preferred?.takeIf { it.length == 6 } ?: generateInviteCode()
        repeat(6) {
            val taken = db.collection("syndicates")
                .whereEqualTo("inviteCode", candidate)
                .limit(1)
                .get()
                .await()
                .documents
                .any { doc -> doc.id != _syndicate.value.id }
            if (!taken) return candidate
            candidate = generateInviteCode()
        }
        return candidate
    }

    /** Moves the user into [target]: local state, their user document, and live listeners. */
    private suspend fun switchToSyndicate(target: Syndicate, previous: Syndicate?, remote: Boolean) {
        val uid = _currentUser.value.uid
        _syndicate.value = target
        // Joining counts as activity so a new member is not benched before they have done anything.
        _currentUser.update { it.copy(syndicateId = target.id, lastActiveAt = System.currentTimeMillis()) }
        _remoteMembers.value = emptyList()
        _realTasks.update { list ->
            list.filter { it.userId == uid }.map { it.copy(syndicateId = target.id) }
        }
        _demoMembers.update { list -> list.map { it.copy(syndicateId = target.id) } }
        publishMembers()
        publishTasks()
        persist()

        if (!remote) return
        val db = firestore() ?: return
        // The security rules read this document, so it must land before the listeners attach.
        runCatching {
            db.collection("users").document(uid)
                .set(mapOf("syndicateId" to target.id, "uid" to uid), SetOptions.merge()).await()
        }
        mirrorUserProfile(_currentUser.value)
        _realTasks.value.forEach { mirrorTask(it) }
        if (previous != null && previous.id != target.id && previous.id != DEFAULT_SYNDICATE_ID) {
            runCatching {
                db.collection("syndicates").document(previous.id)
                    .update("memberUids", FieldValue.arrayRemove(uid))
            }
        }
        attachSyndicateListeners(db, target.id)
    }

    private fun attachUserListener(userRef: com.google.firebase.firestore.DocumentReference) {
        userRegistration?.remove()
        userRegistration = userRef.addSnapshotListener { snap, error ->
            if (error != null) {
                Log.e(TAG, "User listener failed", error)
                return@addSnapshotListener
            }
            if (snap == null || !snap.exists()) return@addSnapshotListener
            _currentUser.update { local ->
                local.copy(
                    displayName = snap.getString("displayName") ?: local.displayName,
                    earnedMinutes = (snap.getLong("earnedMinutes") ?: local.earnedMinutes.toLong())
                        .toInt().coerceAtLeast(0),
                    peakEnergyWindow = snap.getString("peakEnergyWindow") ?: local.peakEnergyWindow,
                    totalDistractionsBlocked = maxOf(
                        local.totalDistractionsBlocked,
                        (snap.getLong("totalDistractionsBlocked") ?: 0L).toInt()
                    ),
                    totalMinutesEarned = (snap.getLong("totalMinutesEarned") ?: local.totalMinutesEarned.toLong())
                        .toInt(),
                    lastActiveAt = maxOf(local.lastActiveAt, snap.getLong("lastActiveAt") ?: 0L),
                    lastNudgeAt = snap.getLong("lastNudgeAt") ?: local.lastNudgeAt,
                    lastNudgeFrom = snap.getString("lastNudgeFrom") ?: local.lastNudgeFrom
                )
            }
            publishMembers()
            persist()
            appContext?.let { Notifier.showNudgeIfNew(it, _currentUser.value) }
        }
    }

    private fun attachSyndicateListeners(db: FirebaseFirestore, syndicateId: String) {
        syndicateRegistration?.remove()
        tasksRegistration?.remove()
        membersRegistration?.remove()
        val selfUid = _currentUser.value.uid

        syndicateRegistration = db.collection("syndicates").document(syndicateId)
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    Log.e(TAG, "Syndicate listener failed", error)
                    return@addSnapshotListener
                }
                if (snap == null || !snap.exists()) return@addSnapshotListener
                _syndicate.value = syndicateFromSnapshot(snap)
                persist()
            }

        tasksRegistration = db.collection("tasks").whereEqualTo("syndicateId", syndicateId)
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    Log.e(TAG, "Tasks listener failed", error)
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener
                val remoteTasks = snap.documents.mapNotNull { taskFromSnapshot(it) }
                val remoteIds = remoteTasks.map { it.id }.toSet()
                // Own tasks made before Firebase connected aren't on the server yet: keep and upload them.
                val unsynced = _realTasks.value.filter { it.userId == selfUid && it.id !in remoteIds }
                _realTasks.value = remoteTasks + unsynced
                unsynced.forEach { mirrorTask(it) }
                publishTasks()
                if (!snap.metadata.isFromCache) {
                    refreshStreak()
                    verifyStaleProofs()
                    val recent = System.currentTimeMillis() - 3L * 24 * 60 * 60 * 1000
                    _realTasks.value
                        .filter {
                            it.userId == selfUid && it.status == TaskStatus.VERIFIED && it.createdAt > recent
                        }
                        .forEach { creditVerified(it.id) }
                }
                persist()
            }

        membersRegistration = db.collection("users").whereEqualTo("syndicateId", syndicateId)
            .addSnapshotListener { snap, error ->
                if (error != null) {
                    Log.e(TAG, "Members listener failed", error)
                    return@addSnapshotListener
                }
                if (snap == null) return@addSnapshotListener
                _remoteMembers.value = snap.documents
                    .mapNotNull { userFromSnapshot(it) }
                    .filter { it.uid != selfUid }
                publishMembers()
                persist()
            }
    }

    private fun userFromSnapshot(d: DocumentSnapshot): User? {
        val uid = d.getString("uid") ?: d.id
        return User(
            uid = uid,
            displayName = d.getString("displayName") ?: "Teammate",
            syndicateId = d.getString("syndicateId") ?: "",
            earnedMinutes = (d.getLong("earnedMinutes") ?: 0L).toInt().coerceAtLeast(0),
            peakEnergyWindow = d.getString("peakEnergyWindow") ?: "",
            totalDistractionsBlocked = (d.getLong("totalDistractionsBlocked") ?: 0L).toInt(),
            totalMinutesEarned = (d.getLong("totalMinutesEarned") ?: 0L).toInt(),
            lastActiveAt = d.getLong("lastActiveAt") ?: 0L,
            isFrictionLockEnabled = d.getBoolean("isFrictionLockEnabled") ?: false,
            lastLockDisabledAt = d.getLong("lastLockDisabledAt"),
            xp = (d.getLong("xp") ?: 0L).toInt(),
            weeklyXp = (d.getLong("weeklyXp") ?: 0L).toInt(),
            weekKey = d.getString("weekKey") ?: "",
            streak = (d.getLong("streak") ?: 0L).toInt(),
            level = (d.getLong("level") ?: 1L).toInt(),
            emberSkin = d.getString("emberSkin") ?: "ember"
        )
    }

    private fun syndicateFromSnapshot(d: DocumentSnapshot): Syndicate {
        @Suppress("UNCHECKED_CAST")
        val uids = (d.get("memberUids") as? List<String>) ?: emptyList()
        return Syndicate(
            id = d.getString("id") ?: d.id,
            name = d.getString("name") ?: "Syndicate",
            inviteCode = d.getString("inviteCode") ?: "",
            memberUids = uids,
            sharedStreakDays = (d.getLong("sharedStreakDays") ?: 0L).toInt(),
            lastStreakUpdateDate = d.getString("lastStreakUpdateDate") ?: "",
            longestStreakDays = (d.getLong("longestStreakDays") ?: 0L).toInt(),
            integrityHp = (d.getLong("integrityHp") ?: 100L).toInt().coerceIn(0, 100),
            breachCount = (d.getLong("breachCount") ?: 0L).toInt(),
            integrityDay = d.getString("integrityDay") ?: ""
        )
    }

    private fun taskFromSnapshot(d: DocumentSnapshot): Task? {
        val userId = d.getString("userId") ?: return null
        val action = d.getString("action") ?: return null
        return Task(
            id = d.getString("id") ?: d.id,
            userId = userId,
            userDisplayName = d.getString("userDisplayName") ?: "Teammate",
            syndicateId = d.getString("syndicateId") ?: "",
            action = action,
            timeWindow = d.getString("timeWindow") ?: "",
            proofDescription = d.getString("proofDescription") ?: "",
            status = runCatching { TaskStatus.valueOf(d.getString("status") ?: "") }
                .getOrDefault(TaskStatus.PENDING),
            proofPhotoUrl = d.getString("proofPhotoUrl"),
            createdAt = d.getLong("createdAt") ?: 0L,
            verifiedByUid = d.getString("verifiedByUid"),
            proofPhotoBase64 = d.getString("proofPhotoBase64"),
            passedMidTaskCheckIn = d.getBoolean("passedMidTaskCheckIn") ?: false,
            missedMidTaskCheckIn = d.getBoolean("missedMidTaskCheckIn") ?: false,
            aiConfidenceScore = d.getLong("aiConfidenceScore")?.toInt(),
            aiAuditVerdict = d.getString("aiAuditVerdict"),
            aiAuditReason = d.getString("aiAuditReason"),
            reactions = (d.get("reactions") as? Map<*, *>).orEmpty()
                .mapNotNull { (k, v) -> if (k is String && v is String) k to v else null }
                .toMap()
        )
    }

    private fun fullUserMap(user: User) = mapOf(
        "uid" to user.uid,
        "displayName" to user.displayName,
        "syndicateId" to user.syndicateId,
        "earnedMinutes" to user.earnedMinutes,
        "peakEnergyWindow" to user.peakEnergyWindow,
        "totalDistractionsBlocked" to user.totalDistractionsBlocked,
        "totalMinutesEarned" to user.totalMinutesEarned,
        "lastActiveAt" to user.lastActiveAt,
        "isFrictionLockEnabled" to user.isFrictionLockEnabled,
        "lastLockDisabledAt" to user.lastLockDisabledAt,
        "xp" to user.xp,
        "weeklyXp" to user.weeklyXp,
        "weekKey" to user.weekKey,
        "streak" to user.streak,
        "level" to user.level,
        "emberSkin" to user.emberSkin
    )

    /** Pushes the lock state and last-disabled time so teammates see the shield change live. */
    private fun mirrorLockState() {
        val db = firestore() ?: return
        val user = _currentUser.value
        runCatching {
            db.collection("users").document(user.uid).set(
                mapOf(
                    "isFrictionLockEnabled" to user.isFrictionLockEnabled,
                    "lastLockDisabledAt" to user.lastLockDisabledAt
                ),
                SetOptions.merge()
            )
        }.onFailure { Log.e(TAG, "Could not mirror lock state", it) }
    }

    /** Writes profile fields only; earnedMinutes is changed exclusively through increments/transactions. */
    private fun mirrorUserProfile(user: User) {
        val db = firestore() ?: return
        runCatching {
            db.collection("users").document(user.uid).set(
                mapOf(
                    "uid" to user.uid,
                    "displayName" to user.displayName,
                    "syndicateId" to user.syndicateId,
                    "peakEnergyWindow" to user.peakEnergyWindow,
                    "lastActiveAt" to user.lastActiveAt
                ),
                SetOptions.merge()
            )
        }
    }

    private fun remoteAdjustMinutes(uid: String, delta: Int) {
        val db = firestore() ?: return
        val ref = db.collection("users").document(uid)
        runCatching {
            if (delta >= 0) {
                ref.set(
                    mapOf(
                        "earnedMinutes" to FieldValue.increment(delta.toLong()),
                        "totalMinutesEarned" to FieldValue.increment(delta.toLong())
                    ),
                    SetOptions.merge()
                )
            } else {
                // Penalties and spends are clamped at zero, which an increment alone cannot do.
                db.runTransaction(Transaction.Function<Void?> { tx ->
                    val current = tx.get(ref).getLong("earnedMinutes") ?: 0L
                    tx.set(
                        ref,
                        mapOf("earnedMinutes" to maxOf(0L, current + delta)),
                        SetOptions.merge()
                    )
                    null
                })
            }
        }.onFailure { Log.e(TAG, "Could not adjust minutes for $uid", it) }
    }

    private fun syndicateMap(s: Syndicate) = mapOf(
        "id" to s.id,
        "name" to s.name,
        "inviteCode" to s.inviteCode,
        "memberUids" to s.memberUids,
        "sharedStreakDays" to s.sharedStreakDays,
        "lastStreakUpdateDate" to s.lastStreakUpdateDate,
        "longestStreakDays" to s.longestStreakDays,
        "integrityHp" to s.integrityHp,
        "breachCount" to s.breachCount,
        "integrityDay" to s.integrityDay
    )

    private fun mirrorIntegrity(s: Syndicate) {
        if (!isRemoteSyndicate()) return
        val db = firestore() ?: return
        runCatching {
            db.collection("syndicates").document(s.id).set(
                mapOf(
                    "integrityHp" to s.integrityHp,
                    "breachCount" to s.breachCount,
                    "integrityDay" to s.integrityDay
                ),
                SetOptions.merge()
            )
        }.onFailure { Log.e(TAG, "Could not mirror syndicate integrity", it) }
    }

    private fun mirrorStreak(s: Syndicate) {
        if (!isRemoteSyndicate()) return
        val db = firestore() ?: return
        runCatching {
            db.collection("syndicates").document(s.id).set(
                mapOf(
                    "sharedStreakDays" to s.sharedStreakDays,
                    "lastStreakUpdateDate" to s.lastStreakUpdateDate,
                    "longestStreakDays" to s.longestStreakDays
                ),
                SetOptions.merge()
            )
        }
    }

    private fun mirrorTask(t: Task) {
        if (isDemoUid(t.userId)) return
        val db = firestore() ?: return
        runCatching {
            db.collection("tasks").document(t.id).set(
                mapOf(
                    "id" to t.id,
                    "userId" to t.userId,
                    "userDisplayName" to t.userDisplayName,
                    "syndicateId" to t.syndicateId,
                    "action" to t.action,
                    "timeWindow" to t.timeWindow,
                    "proofDescription" to t.proofDescription,
                    "status" to t.status.name,
                    "proofPhotoUrl" to t.proofPhotoUrl?.takeIf { it.startsWith("http") },
                    "createdAt" to t.createdAt,
                    "verifiedByUid" to t.verifiedByUid,
                    "proofPhotoBase64" to t.proofPhotoBase64,
                    "passedMidTaskCheckIn" to t.passedMidTaskCheckIn,
                    "missedMidTaskCheckIn" to t.missedMidTaskCheckIn,
                    "aiConfidenceScore" to t.aiConfidenceScore,
                    "aiAuditVerdict" to t.aiAuditVerdict,
                    "aiAuditReason" to t.aiAuditReason
                )
            )
        }.onFailure { Log.e(TAG, "Could not mirror task ${t.id}", it) }
    }

    /** Pushes only the fields that change after creation, so concurrent edits by teammates are not clobbered. */
    private fun mirrorTaskFields(t: Task) {
        if (isDemoUid(t.userId)) return
        val db = firestore() ?: return
        runCatching {
            db.collection("tasks").document(t.id).set(
                mapOf(
                    "status" to t.status.name,
                    "verifiedByUid" to t.verifiedByUid,
                    "proofPhotoBase64" to t.proofPhotoBase64,
                    "userDisplayName" to t.userDisplayName,
                    "passedMidTaskCheckIn" to t.passedMidTaskCheckIn,
                    "missedMidTaskCheckIn" to t.missedMidTaskCheckIn,
                    "aiConfidenceScore" to t.aiConfidenceScore,
                    "aiAuditVerdict" to t.aiAuditVerdict,
                    "aiAuditReason" to t.aiAuditReason
                ),
                SetOptions.merge()
            )
        }.onFailure { Log.e(TAG, "Could not update task ${t.id}", it) }
    }

    private fun mirrorDeleteTask(taskId: String) {
        val db = firestore() ?: return
        runCatching { db.collection("tasks").document(taskId).delete() }
    }
}
