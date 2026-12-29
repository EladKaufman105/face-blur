package com.elad.faceblur.subs

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.elad.faceblur.prefs.AppPrefs
import com.elad.faceblur.MainActivity
import com.elad.faceblur.i18n.t
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Keeps a subtitle run going with the screen off and the app in the background (docs/specs/long-video.md, section 4): a foreground
 * service with a progress notification, like [com.elad.faceblur.batch.BatchService]. The run itself is [SubtitleJobs]' (the app's,
 * not the editor's); the service only keeps the process alive, holds a wake lock, shows the progress, and says when it ends.
 */
class SubtitleService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wake: PowerManager.WakeLock? = null
    private var watching = false
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AppPrefs.applySavedLang(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // The run the notification was made for: a Stop left over from an earlier run does not stop the current one (no id: any run, as before).
            val id = intent.getLongExtra(EXTRA_JOB, -1L)
            SubtitleJobs.current?.takeIf { it.running && (id < 0 || it.id == id) }?.let { SubtitleJobs.stop(it) }
            return START_NOT_STICKY
        }
        val job = SubtitleJobs.current?.takeIf { it.running && it.request.background }
        ensureChannel()
        if (job == null) {
            // Started by the system for a run that is gone (the process was restarted): nothing to do. The journal is there to continue from.
            startAsForeground(notification(null))
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        lastStartId = startId
        if (watching) return START_NOT_STICKY
        watching = true
        startAsForeground(notification(job))
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "onit:subtitles").apply { acquire(WAKE_LIMIT_MS) }
        scope.launch {
            // One run after another while there are any (a run started as the last one ended is watched too).
            var j: SubtitleJobs.Job? = job
            while (j != null) {
                while (isActive && j.running) {
                    runCatching { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(j)) }
                    delay(1000)
                }
                finish(j, last = SubtitleJobs.current?.takeIf { it.running && it !== j } == null)
                val ended = j
                j = SubtitleJobs.current?.takeIf { it.running && it !== ended && it.request.background }
            }
            watching = false
            // Only if no newer start arrived meanwhile: that one starts this service's work again.
            stopSelf(lastStartId)
        }
        return START_NOT_STICKY
    }

    /** The system's time limit for this kind of service was reached: the run stops between its chunks and keeps its journal. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        SubtitleJobs.current?.takeIf { it.running }?.let { SubtitleJobs.stop(it) }
        paused = true
        stopForeground(STOP_FOREGROUND_REMOVE)
        runCatching {
            getSystemService(NotificationManager::class.java).notify(DONE_ID, NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(t("הכתוביות בהמתנה"))
                .setContentText(t("הקש כדי להמשיך מאיפה שעצרנו"))
                .setContentIntent(openApp(null)).setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).build())
        }
        stopSelf()
    }

    private var paused = false

    override fun onDestroy() {
        scope.cancel()
        runCatching { wake?.takeIf { it.isHeld }?.release() }
        super.onDestroy()
    }

    /** Foreground as media processing where the system has it (Android 15+), else data sync, each tried in turn on the platform directly (see BatchService). */
    private fun startAsForeground(n: Notification): Boolean {
        val types = buildList {
            if (Build.VERSION.SDK_INT >= 35) add(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            add(ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }
        for (type in types) {
            try {
                startForeground(NOTIFICATION_ID, n, type)
                return true
            } catch (e: RuntimeException) {
                android.util.Log.w("ONIT", "foreground service type $type refused", e)
            }
        }
        return false
    }

    private fun finish(job: SubtitleJobs.Job, last: Boolean) {
        if (last) {
            runCatching { wake?.takeIf { it.isHeld }?.release() }
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        // A run nobody owns any more (its project was deleted) says nothing: its notification would open a project that is gone.
        if (!paused && !job.forget) {
            val nm = getSystemService(NotificationManager::class.java)
            val (title, text) = when (job.status) {
                SubtitleJobs.Status.DONE -> t("הכתוביות מוכנות") to t("הקש כדי לפתוח את הפרויקט")
                SubtitleJobs.Status.STOPPED -> t("יצירת הכתוביות נעצרה") to t("הקש כדי להמשיך מאיפה שעצרנו")
                else -> t("יצירת הכתוביות נכשלה") to t("הקש כדי לפתוח את האפליקציה")
            }
            // Never the video's name: the lock screen can show it.
            val n = NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(openApp(job.request.projectId))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .build()
            runCatching { nm.notify(DONE_ID, n) }
        }
    }

    private fun notification(job: SubtitleJobs.Job?): Notification {
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(openApp(job?.request?.projectId))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (job == null) return b.setContentTitle("ONIT").build()
        // On the lock screen: the fact only, never the video's name.
        b.setPublicVersion(
            NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(t("יוצר כתוביות"))
                .build(),
        )
        b.setContentTitle(t("יוצר כתוביות"))
        val pct = (job.overall * 100).roundToInt().coerceIn(0, 100)
        val where = if (job.stage == SubtitleEngine.Stage.SPEECH && job.chunks > 1) t("חלק %d מתוך %d").format((job.chunk + 1).coerceAtMost(job.chunks), job.chunks) else ""
        b.setContentText(listOf("$pct%", where).filter { it.isNotEmpty() }.joinToString(" · "))
        left(job)?.let { b.setSubText(it) }
        b.setProgress(100, pct, false)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, SubtitleService::class.java).setAction(ACTION_STOP).putExtra(EXTRA_JOB, job.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        b.addAction(0, t("עצור"), stop)
        return b.build()
    }

    /** The time left, from the speed so far ("about 12 min left"), once there is something to go by. */
    private fun left(job: SubtitleJobs.Job): String? {
        val done = job.overall
        val elapsed = (SystemClock.elapsedRealtime() - job.startedAt) / 1000f
        if (done < 0.03f || elapsed < 20f) return null
        val minutes = (elapsed / done * (1f - done) / 60f).roundToInt()
        return if (minutes < 1) t("פחות מדקה") else t("נשארו כ-%d דקות").format(minutes)
    }

    private fun openApp(projectId: String?): PendingIntent = PendingIntent.getActivity(
        this, if (projectId == null) 0 else 2,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .also { i -> projectId?.let { i.putExtra(EXTRA_PROJECT, it) } },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, t("כתוביות"), NotificationManager.IMPORTANCE_LOW))
        }
    }

    companion object {
        private const val CHANNEL = "subtitles"
        private const val NOTIFICATION_ID = 43
        private const val DONE_ID = 44
        private const val ACTION_STOP = "com.elad.faceblur.subs.STOP"
        private const val EXTRA_JOB = "job"
        /** The extra of the notification's intent: the project to open. */
        const val EXTRA_PROJECT = "open_project"
        private const val WAKE_LIMIT_MS = 6L * 60 * 60 * 1000

        /** Starts the foreground service for [SubtitleJobs.current]. */
        fun start(context: Context) {
            val intent = Intent(context, SubtitleService::class.java)
            // A run starts from a tap, so a plain start is allowed; the service then goes foreground itself, and if the system refuses
            // that it stays an ordinary service (the run goes on while the app is open).
            try {
                context.startService(intent)
            } catch (e: IllegalStateException) {
                ContextCompat.startForegroundService(context, intent)
            }
        }
    }
}
