package com.example.service

import android.annotation.SuppressLint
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
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.engine.LogLevel
import com.example.engine.TerminalSessionManager
import com.example.overlay.FloatingTerminalService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Real Termux-style persistent Foreground Service & Notification Panel:
 * - Shows active session count & running script/server status
 * - Notification buttons: EXIT and ACQUIRE WAKELOCK / RELEASE WAKELOCK
 * - Holds/releases a real Android PowerManager.PARTIAL_WAKE_LOCK
 */
class TermuxSessionService : Service() {

    companion object {
        private const val CHANNEL_ID = "scx_termux_session_channel"
        private const val NOTIFICATION_ID = 1337

        const val ACTION_START = "com.example.scx.ACTION_START_SESSION_SERVICE"
        const val ACTION_ACQUIRE_WAKELOCK = "com.example.scx.ACTION_ACQUIRE_WAKELOCK"
        const val ACTION_RELEASE_WAKELOCK = "com.example.scx.ACTION_RELEASE_WAKELOCK"
        const val ACTION_EXIT = "com.example.scx.ACTION_EXIT_TERMUX"

        @Volatile
        var isRunning: Boolean = false
            private set

        private val _isWakeLockHeld = MutableStateFlow(false)
        val isWakeLockHeld: StateFlow<Boolean> = _isWakeLockHeld.asStateFlow()

        private val _exitRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        val exitRequests: SharedFlow<Unit> = _exitRequests.asSharedFlow()

        fun start(context: Context) {
            val intent = Intent(context, TermuxSessionService::class.java).apply {
                action = ACTION_START
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
                try {
                    context.startService(intent)
                } catch (_: Exception) {
                }
            }
        }

        fun acquireWakeLock(context: Context) {
            val intent = Intent(context, TermuxSessionService::class.java).apply {
                action = ACTION_ACQUIRE_WAKELOCK
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
                start(context)
            }
        }

        fun releaseWakeLock(context: Context) {
            val intent = Intent(context, TermuxSessionService::class.java).apply {
                action = ACTION_RELEASE_WAKELOCK
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
            }
        }

        fun exitApp(context: Context) {
            val intent = Intent(context, TermuxSessionService::class.java).apply {
                action = ACTION_EXIT
            }
            try {
                context.startService(intent)
            } catch (_: Exception) {
                _exitRequests.tryEmit(Unit)
            }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        TerminalSessionManager.initialize(applicationContext)
        isRunning = true
        ensureChannel()
        promoteForeground(buildNotification())

        serviceScope.launch {
            TerminalSessionManager.state.collectLatest {
                updateNotification()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_ACQUIRE_WAKELOCK -> {
                acquireWakeLockInternal()
                updateNotification()
            }
            ACTION_RELEASE_WAKELOCK -> {
                releaseWakeLockInternal()
                updateNotification()
            }
            ACTION_EXIT -> {
                performFullExit()
                return START_NOT_STICKY
            }
            else -> {
                promoteForeground(buildNotification())
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        releaseWakeLockInternal(silent = true)
        serviceScope.cancel()
        super.onDestroy()
    }

    @SuppressLint("WakelockTimeout")
    private fun acquireWakeLockInternal() {
        if (wakeLock?.isHeld == true) return
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "scx_termux:wakelock").apply {
                setReferenceCounted(false)
                acquire()
            }
            _isWakeLockHeld.value = true
            TerminalSessionManager.appendLine(
                "[Wake lock acquired — CPU stays active in background]",
                LogLevel.SUCCESS
            )
        } catch (e: Exception) {
            TerminalSessionManager.appendLine(
                "termux-wake-lock: failed (${e.message})",
                LogLevel.ERROR
            )
        }
    }

    private fun releaseWakeLockInternal(silent: Boolean = false) {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        } finally {
            wakeLock = null
            val wasHeld = _isWakeLockHeld.value
            _isWakeLockHeld.value = false
            if (!silent && wasHeld) {
                TerminalSessionManager.appendLine("[Wake lock released]", LogLevel.WARN)
            }
        }
    }

    private fun performFullExit() {
        releaseWakeLockInternal(silent = true)
        TerminalSessionManager.stopAllSessions()
        if (FloatingTerminalService.isRunning) {
            FloatingTerminalService.stop(applicationContext)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        isRunning = false
        _exitRequests.tryEmit(Unit)
        stopSelf()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.termux_notif_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "SCX Termux active sessions, wake lock, and exit controls"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun promoteForeground(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
        }
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIFICATION_ID, buildNotification())
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(): Notification {
        val st = TerminalSessionManager.state.value
        val sessionCount = st.sessions.size.coerceAtLeast(1)
        val wakeHeld = _isWakeLockHeld.value
        val title = if (wakeHeld) {
            getString(R.string.termux_notif_title_wakelock)
        } else {
            getString(R.string.termux_notif_title)
        }
        val sessionWord = if (sessionCount == 1) "session" else "sessions"
        val runningInfo = st.runningProcessLabel?.let { " · $it" }.orEmpty()
        val contentText = "$sessionCount $sessionWord$runningInfo"

        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val openPending = PendingIntent.getActivity(this, 100, openAppIntent, piFlags)

        val exitIntent = Intent(this, TermuxSessionService::class.java).apply {
            action = ACTION_EXIT
        }
        val exitPending = PendingIntent.getService(this, 101, exitIntent, piFlags)

        val wakeIntent = Intent(this, TermuxSessionService::class.java).apply {
            action = if (wakeHeld) ACTION_RELEASE_WAKELOCK else ACTION_ACQUIRE_WAKELOCK
        }
        val wakePending = PendingIntent.getService(this, 102, wakeIntent, piFlags)
        val wakeLabel = if (wakeHeld) {
            getString(R.string.termux_action_release_wakelock)
        } else {
            getString(R.string.termux_action_acquire_wakelock)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(contentText)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(openPending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, getString(R.string.termux_action_exit), exitPending)
            .addAction(0, wakeLabel, wakePending)
            .build()
    }
}
