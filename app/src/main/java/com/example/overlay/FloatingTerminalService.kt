package com.example.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.MainActivity
import com.example.R
import com.example.engine.SessionStatus
import com.example.engine.TerminalSessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Floating draggable >_ Termux bubble & expandable mini-console overlay over other apps.
 * Syncs live output and commands directly with TerminalSessionManager.
 */
class FloatingTerminalService : Service() {

    companion object {
        private const val CHANNEL_ID = "scx_floating_terminal_channel"
        private const val NOTIFICATION_ID = 4107

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, FloatingTerminalService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FloatingTerminalService::class.java))
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager

    private var bubbleView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var bubbleStatusDot: View? = null

    private var windowView: View? = null
    private var windowParams: WindowManager.LayoutParams? = null
    private var windowTitleView: TextView? = null
    private var windowToggleBtn: TextView? = null
    private var windowConsoleText: TextView? = null
    private var windowConsoleScroll: ScrollView? = null

    private var isExpanded = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        TerminalSessionManager.initialize(applicationContext)
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }

        isRunning = true
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        startForegroundNotification()
        showBubble()
        observeTerminalState()
    }

    override fun onDestroy() {
        isRunning = false
        serviceScope.cancel()
        removeViews()
        super.onDestroy()
    }

    private fun startForegroundNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.floating_notif_channel),
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pendingIntent = PendingIntent.getActivity(this, 0, launchIntent, piFlags)

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder
            .setContentTitle(getString(R.string.floating_notif_title))
            .setContentText(getString(R.string.floating_notif_text))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun overlayType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics).toInt()

    @SuppressLint("ClickableViewAccessibility")
    private fun showBubble() {
        removeViews()
        isExpanded = false

        val size = dp(58)
        val container = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#EE080D16"))
                setStroke(dp(2), Color.parseColor("#00E5FF"))
            }
            elevation = dp(10).toFloat()
        }

        val promptIcon = TextView(this).apply {
            text = ">_"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.MONOSPACE
            paint.isFakeBoldText = true
            gravity = Gravity.CENTER
        }
        container.addView(
            promptIcon,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )

        val statusDot = View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#00E676"))
                setStroke(dp(1), Color.parseColor("#080D16"))
            }
        }
        bubbleStatusDot = statusDot
        container.addView(
            statusDot,
            FrameLayout.LayoutParams(dp(12), dp(12)).apply {
                gravity = Gravity.TOP or Gravity.END
                topMargin = dp(4)
                marginEnd = dp(4)
            }
        )

        val params = WindowManager.LayoutParams(
            size,
            size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(16)
            y = dp(180)
        }

        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false

        container.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) {
                        isDragging = true
                    }
                    params.x = initialX + dx
                    params.y = initialY + dy
                    windowManager.updateViewLayout(container, params)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging) {
                        showExpandedWindow(params.x, params.y)
                    }
                    true
                }
                else -> false
            }
        }

        bubbleView = container
        bubbleParams = params
        windowManager.addView(container, params)
        updateVisualState()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showExpandedWindow(startX: Int, startY: Int) {
        removeViews()
        isExpanded = true

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#F50B101A"))
                setStroke(dp(2), Color.parseColor("#00E5FF"))
            }
            elevation = dp(12).toFloat()
        }

        // Draggable Header Bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat(), dp(14).toFloat(), 0f, 0f, 0f, 0f)
                setColor(Color.parseColor("#FF111827"))
            }
        }

        val badgeIcon = TextView(this).apply {
            text = ">_"
            setTextColor(Color.parseColor("#00E5FF"))
            typeface = Typeface.MONOSPACE
            paint.isFakeBoldText = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, dp(8), 0)
        }
        val titleText = TextView(this).apply {
            text = "SCX Termux"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            paint.isFakeBoldText = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        windowTitleView = titleText

        val toggleBtn = TextView(this).apply {
            text = "ON"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            paint.isFakeBoldText = true
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener {
                if (TerminalSessionManager.state.value.isFileOrProcessOnline) {
                    TerminalSessionManager.stopSession()
                } else {
                    TerminalSessionManager.startSession()
                }
            }
        }
        windowToggleBtn = toggleBtn

        val minimizeBtn = TextView(this).apply {
            text = "—"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(10), dp(2), dp(10), dp(2))
            setOnClickListener { showBubble() }
        }

        val closeBtn = TextView(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#FF4D6D"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(8), dp(2), dp(6), dp(2))
            setOnClickListener { stopSelf() }
        }

        header.addView(badgeIcon)
        header.addView(titleText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(toggleBtn)
        header.addView(minimizeBtn)
        header.addView(closeBtn)

        // Scrollable Console Output
        val scroll = ScrollView(this).apply {
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val consoleTv = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#D8E4F8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setLineSpacing(dp(2).toFloat(), 1f)
        }
        scroll.addView(consoleTv)
        windowConsoleText = consoleTv
        windowConsoleScroll = scroll

        // Bottom Input Row
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(8))
        }
        val inputField = EditText(this).apply {
            hint = "$ Enter command..."
            setHintTextColor(Color.parseColor("#64748B"))
            setTextColor(Color.WHITE)
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#FF0F1624"))
                setStroke(dp(1), Color.parseColor("#FF1E2B42"))
            }
        }
        val sendAction = {
            val cmd = inputField.text.toString().trim()
            if (cmd.isNotEmpty()) {
                inputField.setText("")
                TerminalSessionManager.executeCommand(cmd)
            }
        }
        inputField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendAction()
                true
            } else {
                false
            }
        }

        val sendBtn = TextView(this).apply {
            text = "Send"
            setTextColor(Color.parseColor("#06090F"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            paint.isFakeBoldText = true
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#00E5FF"))
            }
            setOnClickListener { sendAction() }
        }

        inputRow.addView(
            inputField,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            }
        )
        inputRow.addView(sendBtn)

        root.addView(header)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(220)))
        root.addView(inputRow)

        val params = WindowManager.LayoutParams(
            dp(320),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = startX.coerceIn(dp(8), dp(60))
            y = startY.coerceIn(dp(40), dp(220))
        }

        var dragX = 0
        var dragY = 0
        var touchX = 0f
        var touchY = 0f
        header.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    dragX = params.x
                    dragY = params.y
                    touchX = ev.rawX
                    touchY = ev.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = dragX + (ev.rawX - touchX).toInt()
                    params.y = dragY + (ev.rawY - touchY).toInt()
                    windowManager.updateViewLayout(root, params)
                    true
                }
                else -> false
            }
        }

        windowView = root
        windowParams = params
        windowManager.addView(root, params)
        updateVisualState()
    }

    private fun observeTerminalState() {
        serviceScope.launch {
            TerminalSessionManager.state.collectLatest {
                updateVisualState()
            }
        }
    }

    private fun updateVisualState() {
        val st = TerminalSessionManager.state.value
        val online = st.isFileOrProcessOnline
        val dotColor = if (online) Color.parseColor("#00E676") else Color.parseColor("#FF4D6D")

        (bubbleStatusDot?.background as? GradientDrawable)?.setColor(dotColor)

        if (isExpanded) {
            val label = when {
                online -> "SCX Termux · ONLINE"
                st.status == SessionStatus.STOPPED -> "SCX Termux · Stopped"
                else -> "SCX Termux · OFFLINE"
            }
            windowTitleView?.text = label

            windowToggleBtn?.apply {
                text = if (online) "OFF" else "ON"
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(if (online) Color.parseColor("#FF4D6D") else Color.parseColor("#00E676"))
                }
                setTextColor(if (online) Color.WHITE else Color.parseColor("#06090F"))
            }

            val recentText = st.consoleLines.takeLast(45).joinToString("\n") { line ->
                "${line.timestamp} ${line.text}"
            }
            windowConsoleText?.text = recentText
            windowConsoleScroll?.post {
                windowConsoleScroll?.fullScroll(View.FOCUS_DOWN)
            }
        }
    }

    private fun removeViews() {
        bubbleView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        bubbleView = null
        windowView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        windowView = null
    }
}
