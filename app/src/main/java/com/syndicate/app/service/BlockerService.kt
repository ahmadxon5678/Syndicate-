package com.syndicate.app.service

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import com.syndicate.app.MainActivity
import com.syndicate.app.data.game.GameEngine
import com.syndicate.app.data.model.TaskStatus
import com.syndicate.app.data.repository.SyndicateRepository
import com.syndicate.app.ui.ember.EmberArt
import com.syndicate.app.ui.ember.EmberStage
import com.syndicate.app.ui.ember.moodFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Foreground service (specialUse) that watches which app is in front using UsageEvents and,
 * when a blocklisted app is opened with no active unlock, attaches a fullscreen WindowManager
 * overlay built from plain Views (no ComposeView, so no ViewTreeLifecycleOwner is needed).
 */
class BlockerService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pollJob: Job? = null

    private lateinit var windowManager: WindowManager
    private lateinit var usageStatsManager: UsageStatsManager
    private lateinit var notificationManager: NotificationManager
    private lateinit var powerManager: PowerManager

    private var overlayView: View? = null
    private var overlayPackage: String? = null
    private var lastKnownForegroundPackage: String = ""
    private var ignoredPackages: Set<String> = emptySet()
    private var lastNotificationText: String = ""
    private var dismissGraceUntilMs: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        SyndicateRepository.init(applicationContext)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        usageStatsManager = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        powerManager = getSystemService(POWER_SERVICE) as PowerManager
        notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val text = notificationText(System.currentTimeMillis())
        lastNotificationText = text
        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(text),
                foregroundServiceType()
            )
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (pollJob?.isActive != true) {
            ignoredPackages = resolveIgnoredPackages()
            _isRunning.value = true
            pollJob = scope.launch { pollLoop() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        hideOverlay()
        _isRunning.value = false
        super.onDestroy()
    }

    // ------------------------------------------------------------------ polling

    private suspend fun pollLoop() {
        SyndicateRepository.ready.first { it }
        if (!SyndicateRepository.lockEnabled.value) {
            stopSelf()
            return
        }

        // Everything below runs on Dispatchers.Main (the scope's dispatcher); only the
        // UsageStats queries hop to Default. Overlay add/remove therefore always happen on the UI thread.
        while (currentCoroutineContext().isActive) {
            val now = System.currentTimeMillis()
            try {
                // A dark screen can't open apps, so skip the work and save battery.
                if (powerManager.isInteractive) {
                    val detected = withContext(Dispatchers.Default) { detectForegroundPackage(now) }
                    if (detected != null) lastKnownForegroundPackage = detected
                    evaluateOverlay(now)
                }
                refreshNotification(now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Poll tick failed", e)
            }
            delay(POLL_INTERVAL_MILLIS)
        }
    }

    /**
     * Finds the app currently in front. Walks every event of the last 60s in order and keeps the
     * latest ACTIVITY_RESUMED package (System UI is skipped; our own package and the launcher are
     * kept so the overlay dismisses when the user goes home or back to Syndicate). Falls back to
     * the most recently used package from queryUsageStats. Returns null when nothing is found, in
     * which case the cached [lastKnownForegroundPackage] stays valid.
     */
    private fun detectForegroundPackage(now: Long): String? {
        var latestPackage: String? = null
        // While a dismissal is fresh, ignore everything that happened before it (the blocked app's
        // own resume event) so only the launcher's newer event can change the cached package.
        val inGrace = now < dismissGraceUntilMs
        val startWindow = if (inGrace) {
            dismissGraceUntilMs - DISMISS_GRACE_MILLIS
        } else {
            now - DETECT_WINDOW_MILLIS
        }
        try {
            val events = usageStatsManager.queryEvents(startWindow, now)
            val event = UsageEvents.Event()
            while (events != null && events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED && !isSystemDialog(event.packageName)) {
                    latestPackage = event.packageName
                }
            }
        } catch (e: SecurityException) {
            Log.e(TAG, "queryEvents denied: usage access missing?", e)
            return null
        }
        if (latestPackage != null || inGrace) return latestPackage

        return try {
            usageStatsManager
                .queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - DETECT_WINDOW_MILLIS, now)
                ?.filter { !isSystemDialog(it.packageName) && it.lastTimeUsed >= now - DETECT_WINDOW_MILLIS }
                ?.maxByOrNull { it.lastTimeUsed }
                ?.packageName
        } catch (e: SecurityException) {
            Log.e(TAG, "queryUsageStats denied", e)
            null
        }
    }

    /**
     * System UI and runtime permission prompts float over the app that opened them, so they never
     * count as a new foreground app. Android hides our overlay while a permission screen is up, but
     * keeping the cached package leaves it attached, so it returns the moment the screen closes.
     * OEMs ship their own controller package, hence the suffix match.
     */
    private fun isSystemDialog(pkg: String): Boolean =
        pkg == SYSTEM_UI_PACKAGE || pkg.endsWith(PERMISSION_CONTROLLER_SUFFIX)

    private fun evaluateOverlay(now: Long) {
        val pkg = lastKnownForegroundPackage
        val blocked = SyndicateRepository.isBlocklisted(pkg)
        val unlocked = SyndicateRepository.isUnlockActive(now)
        val active = GameEngine.isWithinLockHours() || SyndicateRepository.isFocusActive(now)
        val shouldBlock = pkg.isNotEmpty() &&
            pkg !in ignoredPackages &&
            blocked &&
            !unlocked &&
            active &&
            now >= dismissGraceUntilMs
        if (shouldBlock) {
            if (overlayView == null || overlayPackage != pkg) showOverlay(pkg)
        } else {
            hideOverlay()
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveIgnoredPackages(): Set<String> {
        val ignored = mutableSetOf(packageName, SYSTEM_UI_PACKAGE)
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        packageManager.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            .forEach { ignored += it.activityInfo.packageName }
        packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName?.let { ignored += it }
        return ignored
    }

    // ------------------------------------------------------------------ overlay

    private fun showOverlay(blockedPackage: String) {
        hideOverlay()
        val view = buildOverlay(blockedPackage)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) params.fitInsetsTypes = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        try {
            windowManager.addView(view, params)
            overlayView = view
            overlayPackage = blockedPackage
            view.post { view.requestFocus() }
            SyndicateRepository.recordDistractionBlocked()
        } catch (e: Exception) {
            Log.e(TAG, "windowManager.addView failed for $blockedPackage", e)
            overlayView = null
            overlayPackage = null
        }
    }

    private fun hideOverlay() {
        overlayView?.let { runCatching { windowManager.removeView(it) } }
        overlayView = null
        overlayPackage = null
    }

    private fun goHome() {
        dismissAndLaunch(
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_HOME)
                .apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK }
        )
    }

    private fun openSyndicate() {
        dismissAndLaunch(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
    }

    /**
     * Leaves the blocked app. Starts a grace period in which only events newer than this moment
     * count, forgets the blocked package so the next tick can't re-trigger, then hides the overlay.
     */
    private fun dismissAndLaunch(intent: Intent) {
        dismissGraceUntilMs = System.currentTimeMillis() + DISMISS_GRACE_MILLIS
        lastKnownForegroundPackage = ""
        launchFromBackground(intent)
        hideOverlay()
    }

    /**
     * Android 14+ blocks plain startActivity from a service on many OEM skins, so the intent goes
     * through a PendingIntent that opts into background activity starts on both the creator and
     * the sender side. Falls back to startActivity if that fails.
     */
    private fun launchFromBackground(intent: Intent) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val creatorOptions = ActivityOptions.makeBasic()
                    .setPendingIntentCreatorBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                    .toBundle()
                val pendingIntent = PendingIntent.getActivity(
                    this,
                    intent.hashCode(),
                    intent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    creatorOptions
                )
                val senderOptions = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                    .toBundle()
                pendingIntent.send(this, 0, null, null, null, null, senderOptions)
            } else {
                startActivity(intent)
            }
        } catch (e: Exception) {
            Log.e(TAG, "PendingIntent launch failed, falling back to startActivity", e)
            try {
                startActivity(intent)
            } catch (e2: Exception) {
                Log.e(TAG, "startActivity fallback failed", e2)
            }
        }
    }

    /**
     * The pause screen. "Back to work" is available at once and pays XP; every way into the blocked app
     * waits out a short breath first, because a delay plus an easy exit is what actually changes behaviour.
     */
    private fun buildOverlay(blockedPackage: String): View {
        val user = SyndicateRepository.currentUser.value
        val game = GameEngine.state.value
        val todays = SyndicateRepository.tasksForToday(user.uid)
        val pending = todays.count { it.status == TaskStatus.PENDING }
        val finishedNames = SyndicateRepository.membersFinishedToday()
            .filter { it.uid != user.uid }
            .map { it.displayName }
        val earned = user.earnedMinutes
        val appName = labelFor(blockedPackage)

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.argb(250, 10, 11, 18))
            isFocusableInTouchMode = true
            setOnKeyListener { _, keyCode, event ->
                if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    backToWork()
                    true
                } else {
                    false
                }
            }
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
            setPadding(dp(26), dp(44), dp(26), dp(36))
        }
        root.addView(
            column,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )

        val ember = ImageView(this).apply {
            setImageBitmap(EmberArt.bitmap(dp(150), moodFor(game), EmberStage.forLevel(game.level), game.emberSkin))
        }
        column.addView(ember, LinearLayout.LayoutParams(dp(150), dp(150)).apply { gravity = Gravity.CENTER_HORIZONTAL })

        column.addView(
            textView("Take a breath.", 32f, Color.WHITE, bold = true, center = true),
            linearParams(top = dp(10))
        )
        val headline = when {
            SyndicateRepository.isFocusActive() -> "You're in a focus session. $appName can wait."
            game.streak >= 2 -> "Your ${game.streak}-day streak didn't come from $appName."
            else -> "You opened $appName. Is this what you meant to do?"
        }
        column.addView(textView(headline, 16f, Color.rgb(180, 182, 194), center = true), linearParams(top = dp(6)))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(Color.rgb(20, 22, 31), 20)
            setPadding(dp(18), dp(14), dp(18), dp(14))
        }
        val pendingLine = when {
            todays.isEmpty() -> "No mission set yet today."
            pending == 0 -> "All today's missions are proven. Nice."
            pending == 1 -> "1 mission still open today."
            else -> "$pending missions still open today."
        }
        card.addView(textView(pendingLine, 15f, Color.WHITE))
        if (finishedNames.isNotEmpty()) {
            card.addView(
                textView("Already done: ${finishedNames.joinToString(", ")}", 15f, Color.rgb(53, 224, 161)),
                linearParams(top = dp(4))
            )
        }
        column.addView(card, linearParams(top = dp(18)))

        val back = button("Back to work  +${com.syndicate.app.data.game.Xp.RESISTED} XP", Color.rgb(255, 106, 43), Color.rgb(26, 10, 2), true) { backToWork() }
        column.addView(back, linearParams(top = dp(22)))

        val tasks = button("Open my missions", Color.rgb(29, 32, 41), Color.WHITE, true) {
            GameEngine.onResisted()
            openSyndicate()
        }
        column.addView(tasks, linearParams(top = dp(10)))

        val focusActive = SyndicateRepository.isFocusActive()
        val canSpend = !focusActive && earned >= SyndicateRepository.UNLOCK_COST_MINUTES
        val canPass = !focusActive && GameEngine.freePassAvailable()
        val unlockText = when {
            focusActive -> "Unlocking is off during focus"
            canPass -> "Use today's free ${GameEngine.FREE_PASS_MINUTES}-minute pass"
            canSpend -> "Spend ${SyndicateRepository.UNLOCK_COST_MINUTES} of your ${earned}m to unlock"
            else -> "No minutes left. Prove a mission to earn more"
        }
        val enabledAfterBreath = canPass || canSpend
        val unlock = button(unlockText, Color.rgb(20, 22, 31), Color.rgb(125, 128, 144), false) {
            val opened = if (canPass) GameEngine.useFreePass()
            else SyndicateRepository.spendEarnedMinutes(SyndicateRepository.UNLOCK_COST_MINUTES)
            if (opened) {
                hideOverlay()
                refreshNotification(System.currentTimeMillis())
            }
        }
        column.addView(unlock, linearParams(top = dp(10)))

        if (enabledAfterBreath) {
            var seconds = BREATH_SECONDS
            unlock.text = "$unlockText ($seconds)"
            val tick = object : Runnable {
                override fun run() {
                    seconds -= 1
                    if (seconds > 0) {
                        unlock.text = "$unlockText ($seconds)"
                        unlock.postDelayed(this, 1_000L)
                    } else {
                        unlock.text = unlockText
                        unlock.isEnabled = true
                        unlock.setTextColor(Color.WHITE)
                    }
                }
            }
            unlock.postDelayed(tick, 1_000L)
        }

        return root
    }

    /** The behaviour we most want to reward: choosing to leave. */
    private fun backToWork() {
        GameEngine.onResisted()
        goHome()
    }

    private val brandFont: Typeface by lazy {
        ResourcesCompat.getFont(this, com.syndicate.app.R.font.outfit) ?: Typeface.DEFAULT
    }

    private fun brandTypeface(weight: Int): Typeface =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            Typeface.create(brandFont, weight, false)
        } else {
            Typeface.create(brandFont, if (weight >= 600) Typeface.BOLD else Typeface.NORMAL)
        }

    private fun labelFor(packageName: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    } catch (e: Exception) {
        packageName
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun linearParams(top: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { topMargin = top }

    private fun textView(
        text: String,
        sizeSp: Float,
        color: Int,
        bold: Boolean = false,
        center: Boolean = false
    ) = TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = brandTypeface(if (bold) 700 else 400)
        if (center) gravity = Gravity.CENTER
    }

    private fun button(
        text: String,
        background: Int,
        textColor: Int,
        enabled: Boolean,
        onClick: () -> Unit
    ) = Button(this).apply {
        this.text = text
        isAllCaps = false
        typeface = brandTypeface(600)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(textColor)
        this.background = rounded(background, 16)
        stateListAnimator = null
        minHeight = dp(56)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        isEnabled = enabled
        setOnClickListener { onClick() }
    }

    // ------------------------------------------------------------------ notification

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Friction lock",
            NotificationManager.IMPORTANCE_LOW
        ).apply { description = "Shows while Syndicate is guarding your distracting apps." }
        notificationManager.createNotificationChannel(channel)
    }

    private fun notificationText(now: Long): String {
        val endsAt = SyndicateRepository.unlockEndsAt.value
        val status = if (endsAt > now) {
            val remaining = (endsAt - now + 999) / 1000
            "Unlocked: about ${(remaining + 59) / 60} min left"
        } else {
            "Friction Lock armed. ${SyndicateRepository.currentUser.value.earnedMinutes} unlock minutes banked."
        }
        return status
    }

    private fun buildNotification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(com.syndicate.app.R.drawable.ic_notification)
            .setColor(0xFFFF6A2B.toInt())
            .setContentTitle("Syndicate")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun refreshNotification(now: Long) {
        val text = notificationText(now)
        if (text == lastNotificationText) return
        lastNotificationText = text
        notificationManager.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun foregroundServiceType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }

    companion object {
        private const val CHANNEL_ID = "syndicate_blocker"
        private const val NOTIFICATION_ID = 1001
        private const val POLL_INTERVAL_MILLIS = 800L
        private const val DETECT_WINDOW_MILLIS = 60_000L
        private const val DISMISS_GRACE_MILLIS = 2_500L
        private const val BREATH_SECONDS = 5
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        private const val PERMISSION_CONTROLLER_SUFFIX = ".permissioncontroller"
        private const val TAG = "BlockerService"

        private val _isRunning = MutableStateFlow(false)

        /** True while the service is alive. */
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, BlockerService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BlockerService::class.java))
        }
    }
}
