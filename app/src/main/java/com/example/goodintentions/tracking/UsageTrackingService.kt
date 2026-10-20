package com.example.goodintentions.tracking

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
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.goodintentions.GoodIntentionsApplication
import com.example.goodintentions.R
import com.example.goodintentions.data.ActivityEvent
import com.example.goodintentions.data.AppDatabase
import com.example.goodintentions.domain.ResolvedRoutine
import com.example.goodintentions.domain.TriggerClause
import com.example.goodintentions.ui.alert.AlertActivity
import com.google.android.gms.location.ActivityRecognition
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * File: app/src/main/java/com/example/goodintentions/tracking/UsageTrackingService.kt
 *
 * Foreground service (type specialUse) that checks the foreground app every
 * [CHECK_INTERVAL_MS] and shows the check-in screen when the active routine says so.
 *
 * Decision logic lives in [UsageSessionEvaluator] and foreground detection in
 * [ForegroundAppTracker]; both are plain Kotlin and unit tested. This class only
 * wires them to Android: usage events, routines, home detection, snooze, alerts.
 *
 * Showing AlertActivity from the background needs "Display over other apps"
 * (SYSTEM_ALERT_WINDOW); without it Android blocks the launch.
 */
class UsageTrackingService : Service() {

    companion object {
        const val CHANNEL_ID      = "tracking_channel"
        const val NOTIFICATION_ID = 1001
        private const val CHECK_INTERVAL_MS = 30_000L
        /**
         * While the active routine has on-open apps and the screen is on, check this
         * often so "check in when I open Facebook" fires within a couple of seconds
         * (at 30 s it lagged, and a quick visit was missed entirely).
         */
        private const val ON_OPEN_INTERVAL_MS = 2_000L
        private const val TAG = "UsageTrackingService"

        private const val EXTRA_SNOOZE_MINUTES = "snooze_minutes"
        private const val EXTRA_ALERT_RESPONSE = "alert_response"

        const val ACTION_UPDATE_ACTIVITY_STATE = "com.example.goodintentions.UPDATE_ACTIVITY_STATE"
        const val EXTRA_ACTIVITY_TYPE          = "activity_type"
        const val EXTRA_ACTIVITY_CONFIDENCE    = "activity_confidence"

        /** First look-back when the service starts, to learn what is already in front. */
        private const val INITIAL_EVENT_WINDOW_MS = 60 * 60_000L

        fun snoozeIntent(context: Context, minutes: Int): Intent =
            Intent(context, UsageTrackingService::class.java).putExtra(EXTRA_SNOOZE_MINUTES, minutes)

        /**
         * Starts tracking from a foreground screen. Debug builds use startService()
         * (project convention: avoids Android 14 foreground-type crash loops while
         * iterating); release uses startForegroundService() so the OS keeps it alive.
         */
        fun start(context: Context) {
            val intent = Intent(context, UsageTrackingService::class.java)
            if (com.example.goodintentions.BuildConfig.DEBUG || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
                context.startService(intent)
            } else {
                context.startForegroundService(intent)
            }
        }

        /** True while the tracking loop runs in this process. */
        @Volatile var isRunning = false
            private set

        /** Recorded on the check-in event once the user has seen and acknowledged it. */
        const val ACK = "ACKNOWLEDGED"

        /** Tell the service a check-in was acknowledged (button, Home or app switcher). */
        fun acknowledgedIntent(context: Context): Intent =
            Intent(context, UsageTrackingService::class.java).putExtra(EXTRA_ALERT_RESPONSE, ACK)
    }

    private val configRepository get() = (applicationContext as GoodIntentionsApplication).configRepository
    private lateinit var database: AppDatabase
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var trackingJob: Job? = null

    private val evaluator         = UsageSessionEvaluator()
    private val foregroundTracker = ForegroundAppTracker()
    private val reAlertTracker    = ReAlertTracker()
    private var lastEventQueryMs  = 0L
    private val launcherPackages by lazy { findLauncherPackages() }

    // Quiet end-of-session note when the screen turns off (rate-limited inside)
    private val sessionSummaryReceiver = SessionSummaryReceiver()

    private val heuristicsEngine = MovementHeuristicsEngine()
    private var isUserMoving = true
    private var activityRecognitionPendingIntent: PendingIntent? = null

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getDatabase(applicationContext)
        createNotificationChannel()
        androidx.core.content.ContextCompat.registerReceiver(
            this, sessionSummaryReceiver,
            android.content.IntentFilter(Intent.ACTION_SCREEN_OFF),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )

        val intent = Intent(this, ActivityTransitionReceiver::class.java)
        activityRecognitionPendingIntent = PendingIntent.getBroadcast(
            this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_UPDATE_ACTIVITY_STATE) {
            val type = intent.getIntExtra(EXTRA_ACTIVITY_TYPE, -1)
            val conf = intent.getIntExtra(EXTRA_ACTIVITY_CONFIDENCE, 0)
            if (type != -1) isUserMoving = !heuristicsEngine.processNewState(type, conf)
            return START_STICKY
        }

        intent?.getStringExtra(EXTRA_ALERT_RESPONSE)?.let { action ->
            when (action) {
                // Acknowledged and still in the app: the next check-in this sitting
                // uses the "still here" wording. Screen-off resets it.
                ACK -> reAlertTracker.recordContinue()
            }
            Log.d(TAG, "Alert response $action -> next level ${reAlertTracker.currentAlertLevel()}")
            return START_STICKY
        }

        val snoozeMinutes = intent?.getIntExtra(EXTRA_SNOOZE_MINUTES, 0) ?: 0
        if (snoozeMinutes > 0) {
            serviceScope.launch {
                configRepository.setSnoozedUntilMs(System.currentTimeMillis() + snoozeMinutes * 60_000L)
            }
            reAlertTracker.recordDone()
            Log.d(TAG, "Snoozed for $snoozeMinutes min")
            return START_STICKY
        }

        if (!startForegroundCompat()) {
            // Android refused (we were started while not in the foreground). Stop cleanly
            // instead of crashing; TrackingStarter tries again when a screen opens.
            stopSelf()
            return START_NOT_STICKY
        }
        startTracking()
        isRunning = true
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // removeActivityUpdates is wrapped in try/catch; lint can't see that.
    @android.annotation.SuppressLint("MissingPermission")
    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        trackingJob?.cancel()
        serviceScope.cancel()
        runCatching { unregisterReceiver(sessionSummaryReceiver) }
        activityRecognitionPendingIntent?.let {
            try {
                ActivityRecognition.getClient(this).removeActivityUpdates(it)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to remove activity updates", e)
            }
        }
    }

    // ─── Foreground notification ──────────────────────────────────────────────

    /** Returns false when Android doesn't allow becoming a foreground service right now. */
    private fun startForegroundCompat(): Boolean = try {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID, notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        true
    } catch (e: Exception) {
        // ForegroundServiceStartNotAllowedException (API 31+) or a SecurityException
        Log.w(TAG, "Not allowed to start in the foreground right now: ${e.javaClass.simpleName}")
        false
    }

    /** What the ongoing notification shows; rebuilt only when this changes. */
    private data class OngoingContent(
        val title: String,
        val text: String,
        val addedTasks: List<String> = emptyList(),
        val canSnooze: Boolean = false
    )
    private var ongoing: OngoingContent? = null
    /** Default tasks the current routine added when it started (kept until the routine changes). */
    private var lastAdded: Pair<Long?, List<String>> = null to emptyList()

    private fun buildNotification(content: OngoingContent? = ongoing): Notification {
        val launchIntent  = packageManager.getLaunchIntentForPackage(packageName)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val c = content ?: OngoingContent(getString(R.string.app_name), getString(R.string.status_active))
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(c.title)
            .setContentText(c.text)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(com.example.goodintentions.ui.theme.Appearance
                .previewContext(this, com.example.goodintentions.ui.theme.Appearance.palette(this))
                .let { com.google.android.material.color.MaterialColors.getColor(it, androidx.appcompat.R.attr.colorPrimary, 0) })
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
        if (c.addedTasks.isNotEmpty()) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(
                c.text + "\n" + getString(R.string.ongoing_added_tasks) + "\n" +
                    c.addedTasks.joinToString("\n") { "• $it" }
            ))
        }
        if (c.canSnooze) {
            builder.addAction(0, getString(R.string.main_snooze_15), PendingIntent.getService(
                this, 15, snoozeIntent(this, 15),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            ))
        }
        return builder.build()
    }

    /** "💼 Weekday Focus · every 5m" / "Until 6 PM · 🏠 Home", or why check-ins are off. */
    private suspend fun refreshOngoingNotification(now: Long, routine: com.example.goodintentions.domain.ResolvedRoutine?) {
        val time = android.text.format.DateFormat.getTimeFormat(this)
        val snoozedUntil = configRepository.getSnoozedUntilMs()
        if (lastAdded.first != routine?.id) lastAdded = routine?.id to emptyList()
        val content = when {
            configRepository.areCheckInsPaused() ->
                OngoingContent(getString(R.string.app_name), getString(R.string.ongoing_paused))
            now < snoozedUntil ->
                OngoingContent(getString(R.string.app_name),
                    getString(R.string.ongoing_snoozed, time.format(java.util.Date(snoozedUntil))))
            routine != null -> {
                val until = time.format(java.util.Calendar.getInstance().apply {
                    set(java.util.Calendar.HOUR_OF_DAY, routine.endHour); set(java.util.Calendar.MINUTE, 0)
                }.time)
                val place = routine.placeId?.let { id -> configRepository.getPlaces().firstOrNull { it.id == id }?.label }
                OngoingContent(
                    getString(R.string.ongoing_routine_title, routine.emoji, routine.name, routine.alertThresholdMinutes),
                    if (place != null) getString(R.string.ongoing_routine_text_at, until, place)
                    else getString(R.string.ongoing_routine_text, until),
                    addedTasks = lastAdded.second,
                    canSnooze = true
                )
            }
            else -> OngoingContent(getString(R.string.app_name), getString(R.string.ongoing_no_routine))
        }
        if (content == ongoing) return
        ongoing = content
        runCatching {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(content))
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Focus Tracking", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps focus tracking active in the background"
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
            }
            getSystemService(NotificationManager::class.java).apply {
                createNotificationChannel(channel)
                deleteNotificationChannel("adhd_tracking_channel") // pre-rename channel
            }
        }
    }

    // ─── Tracking loop ────────────────────────────────────────────────────────

    private fun startTracking() {
        trackingJob?.cancel()

        try {
            ActivityRecognition.getClient(this)
                .requestActivityUpdates(10_000L, activityRecognitionPendingIntent!!)
        } catch (e: SecurityException) {
            Log.w(TAG, "Activity recognition permission not granted; movement data unavailable")
        }

        trackingJob = serviceScope.launch {
            while (isActive) {
                try { tick() }
                catch (e: kotlinx.coroutines.CancellationException) { throw e } // tracking restarted: not an error
                catch (e: Exception) { Log.e(TAG, "Tick failed", e) }
                val interactive = (getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
                delay(if (watchingOnOpen && interactive) ON_OPEN_INTERVAL_MS else CHECK_INTERVAL_MS)
            }
        }
    }

    // ─── Diagnostics (adb shell dumpsys activity service <pkg>/.tracking.UsageTrackingService) ─

    @Volatile private var lastTickMs = 0L
    @Volatile private var lastTickForeground: String? = null
    @Volatile private var lastTickOutcome = "no tick yet"
    @Volatile private var tickCount = 0L

    private fun note(outcome: String) {
        if (outcome != lastTickOutcome) Log.d(TAG, "Tick: $outcome (foreground=$lastTickForeground)")
        lastTickOutcome = outcome
    }

    override fun dump(fd: java.io.FileDescriptor?, writer: java.io.PrintWriter, args: Array<out String>?) {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
        writer.println("Good Intentions tracking service")
        writer.println("  tracking job active: ${trackingJob?.isActive}")
        writer.println("  ticks: $tickCount, last tick: ${if (lastTickMs == 0L) "never" else fmt.format(java.util.Date(lastTickMs))}")
        writer.println("  last foreground: $lastTickForeground")
        writer.println("  last outcome: $lastTickOutcome")
        writer.println("  session: ${evaluator.currentPackage}")
        writer.println("  alert level: ${reAlertTracker.currentAlertLevel()}")
        writer.println("  fast on-open polling: $watchingOnOpen")
        writer.println("  home screens (not counted): $launcherPackages")
    }

    /** True when the last tick found an active routine with on-open apps (fast polling). */
    @Volatile private var watchingOnOpen = false

    private suspend fun tick() {
        watchingOnOpen = false
        val now = System.currentTimeMillis()
        val foreground = getForegroundPackage(now)
        lastTickMs = now
        lastTickForeground = foreground
        tickCount++

        if (configRepository.areCheckInsPaused()) {
            evaluator.reset()
            note("skipped: check-ins paused")
            return
        }

        // A routine that just started puts its default intentions on the task list
        val applying = configRepository.getActiveResolvedRoutines().map { it.id }.toSet()
        configRepository.applyRoutineStarts(applying, now).takeIf { it.isNotEmpty() }?.let {
            Log.i(TAG, "Routine started; added default intentions: $it")
            lastAdded = configRepository.getActiveResolvedRoutine()?.id to it
        }
        refreshOngoingNotification(now, configRepository.getActiveResolvedRoutine())

        if (now < configRepository.getSnoozedUntilMs()) {
            evaluator.reset()
            note("skipped: snoozed")
            return
        }

        // No tasks on the list: nothing to remind the user of, so no check-ins.
        if (configRepository.getTopIntention() == null) {
            evaluator.reset()
            heuristicsEngine.resetBuffer()
            note("skipped: no tasks")
            return
        }

        // No routine active right now (off-day, outside hours, manual routine switched
        // off, or the routine's place isn't where the user is)
        val routine = configRepository.getActiveResolvedRoutine()
        if (routine == null) {
            evaluator.reset()
            heuristicsEngine.resetBuffer()
            note(if (configRepository.getRoutinesWaitingForPlace().isNotEmpty()) "skipped: not at the routine's place"
                 else "skipped: no routine active")
            return
        }

        // Screen off / idle ends the "keep going" streak.
        if (foreground == null) reAlertTracker.reset()

        val excluded = if (configRepository.isProVersion()) routine.excludedApps else emptySet()
        watchingOnOpen = routine.onOpenPromptPackages.isNotEmpty()
        val rules = UsageSessionEvaluator.Rules(
            thresholdMs     = routine.alertThresholdMinutes * 60_000L,
            onOpenPackages  = routine.onOpenPromptPackages,
            ignoredPackages     = excluded + launcherPackages,
            transparentPackages = setOf(packageName)
        )

        when (val decision = evaluator.evaluate(now, foreground, rules)) {
            is UsageSessionEvaluator.Decision.Alert -> { note("check-in"); triggerAlert(decision, routine) }
            UsageSessionEvaluator.Decision.None     -> note(
                if (evaluator.currentPackage == null) "watching: no app session" else "watching: ${routine.name}"
            )
        }
    }

    /**
     * Folds usage events since the last tick into [foregroundTracker].
     * Returns null when the screen is off.
     */
    private fun getForegroundPackage(now: Long): String? {
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!power.isInteractive) {
            foregroundTracker.clear()
            return null
        }
        return try {
            val usm   = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val from  = if (lastEventQueryMs == 0L) now - INITIAL_EVENT_WINDOW_MS else lastEventQueryMs
            val events = usm.queryEvents(from, now)
            val event  = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED ->
                        foregroundTracker.onEvent(ForegroundAppTracker.AppEvent.RESUMED, event.packageName)
                    UsageEvents.Event.ACTIVITY_PAUSED ->
                        foregroundTracker.onEvent(ForegroundAppTracker.AppEvent.PAUSED, event.packageName)
                }
            }
            lastEventQueryMs = now
            foregroundTracker.current
        } catch (e: Exception) {
            Log.e(TAG, "queryEvents failed", e)
            null
        }
    }

    /**
     * The home screen(s) to treat as "not using an app". Settings also registers a
     * HOME activity (FallbackHome, used while the phone boots), so a plain query made
     * Settings itself exempt from check-ins; it's filtered out here.
     */
    private fun findLauncherPackages(): Set<String> {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val default = packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName
        val all = packageManager.queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY)
            .map { it.activityInfo.packageName }
        return (all + listOfNotNull(default))
            .filterNot { it == "android" || it == "com.android.settings" }
            .toSet()
    }

    // ─── Alert ────────────────────────────────────────────────────────────────

    private suspend fun triggerAlert(alert: UsageSessionEvaluator.Decision.Alert, routine: ResolvedRoutine) {
        val onOpen = alert.trigger == UsageSessionEvaluator.Trigger.ON_OPEN
        Log.d(TAG, "Check-in: ${alert.trigger} in ${alert.packageName} after ${alert.durationMs / 1000}s (${routine.name})")

        val task = configRepository.getTopIntention()
        val clause = if (onOpen) {
            TriggerClause.OnOpen(routineId = routine.id, routineName = routine.name)
        } else {
            TriggerClause.ContinuousUsage(
                thresholdMinutes = routine.alertThresholdMinutes,
                routineId        = routine.id,
                routineName      = routine.name
            )
        }

        database.activityEventDao().insertEvent(
            ActivityEvent(
                activeRoutineIds      = Json.encodeToString(listOf(routine.id)),
                activeRoutineNames    = Json.encodeToString(listOf(routine.name)),
                triggeringRoutineId   = routine.id,
                triggeringRoutineName = routine.name,
                triggerClause         = clause.toJson(),
                timestamp             = System.currentTimeMillis(),
                appPackage            = alert.packageName,
                durationMs            = alert.durationMs,
                actionTaken           = "TRIGGERED",
                intentionId           = task?.id,
                intentionText         = task?.text
            )
        )

        val intention = task?.text
        val alertIntent = Intent(this, AlertActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(AlertActivity.EXTRA_DURATION_MS, alert.durationMs)
            putExtra(AlertActivity.EXTRA_APP_PACKAGE, alert.packageName)
            putExtra(AlertActivity.EXTRA_INTENTION_TEXT, intention)
            putExtra(AlertActivity.EXTRA_ALERT_LEVEL, reAlertTracker.currentAlertLevel().name)
            putExtra(
                AlertActivity.EXTRA_TRIGGER_TYPE,
                if (onOpen) AlertActivity.TRIGGER_TYPE_ON_OPEN else AlertActivity.TRIGGER_TYPE_THRESHOLD
            )
            putExtra(AlertActivity.EXTRA_ROUTINE_ID, routine.id)
            putExtra(AlertActivity.EXTRA_ROUTINE_LABEL, "${routine.emoji} ${routine.name}")
            putExtra(AlertActivity.EXTRA_THRESHOLD_MINUTES, routine.alertThresholdMinutes)
        }
        startActivity(alertIntent)
    }
}
