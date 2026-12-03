package com.example.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.system.Os
import androidx.core.content.ContextCompat
import com.example.service.TermuxSessionService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

sealed interface TerminalUiEvent {
    data class OpenLocalhostWebView(val url: String, val port: Int, val shareUrl: String? = null) : TerminalUiEvent
    data class RequestGitAuth(val request: GitAuthRequest) : TerminalUiEvent
    data class OpenNanoEditor(val session: NanoEditorSession) : TerminalUiEvent
    data class RequestStoragePermission(val pendingAction: PendingStorageAction) : TerminalUiEvent
}

private class ManagedSession(
    val id: Int,
    var title: String,
    var currentDir: File,
    var oldDir: File
) {
    val envVars = mutableMapOf<String, String>()
    var status: SessionStatus = SessionStatus.READY
    var isOnline: Boolean = false
    var runningProcessLabel: String? = null
    var elapsedSeconds: Long = 0L
    val consoleLines = mutableListOf<ConsoleLine>()
    var activeLocalhost: DetectedServer? = null
    var lastDetectedLocalhost: DetectedServer? = null
    var isAwaitingStdin: Boolean = false
    var stdinPrompt: String? = null
    var lastExecutedCommand: String? = null
    var lastExecutedDir: File? = null
    val commandHistory = mutableListOf<String>()

    var activeProcess: Process? = null
    var activeHttpServer: LocalHttpServer? = null
    var activeServerRoutes: Map<String, HttpResponsePayload> = emptyMap()
    var activeServerRootDir: File? = null
    var activeJob: Job? = null
    var timerJob: Job? = null
    var stdinDeferred: CompletableDeferred<String>? = null
    var activeProotDistro: String? = null
}

/**
 * Multi-session Termux-compatible Linux terminal engine shared between MainActivity,
 * TermuxSessionService, and FloatingTerminalService.
 */
object TerminalSessionManager {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val sessionIdCounter = AtomicInteger(1)

    private val _state = MutableStateFlow(TerminalEngineState())
    val state: StateFlow<TerminalEngineState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<TerminalUiEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<TerminalUiEvent> = _events.asSharedFlow()

    @Volatile
    private var initialized = false

    private lateinit var appContextRef: Context
    private lateinit var homeDir: File
    private lateinit var metaDir: File
    private lateinit var storageMountDir: File
    private lateinit var prootRootDir: File
    private lateinit var packageManager: SmartPackageManager

    private val gitAndNetClient = GitAndNetClient()
    private val scriptEngine = ScriptRuntimeEngine()

    private val sessions = mutableListOf<ManagedSession>()
    private var activeSessionId: Int = 1

    @Volatile
    private var storagePermissionGranted: Boolean = false

    @Volatile
    private var storageDontAskAgain: Boolean = false

    private var savedGitToken: String? = null

    private val localhostRegexes = listOf(
        Regex("""https?://(?:127\.0\.0\.1|localhost|0\.0\.0\.0):(\d{2,5})""", RegexOption.IGNORE_CASE),
        Regex("""Serving(?:\s+HTTP)?\s+on\s+.*?port\s+(\d{2,5})""", RegexOption.IGNORE_CASE),
        Regex("""Listening\s+on\s+(?:https?://[^:\s]+:)?(\d{2,5})""", RegexOption.IGNORE_CASE)
    )

    private val builtinCommandNames = listOf(
        "ls", "cd", "pwd", "mkdir", "touch", "rm", "cp", "mv", "cat", "echo", "clear", "exit", "help",
        "nano", "python", "python3", "pip", "pip3", "pkg", "apt", "apt-get", "flask", "node", "npm",
        "git", "curl", "wget", "ssh", "cloudflared", "java", "proot-distro", "proot", "nethunter",
        "termux-setup-storage", "termux-wake-lock", "termux-wake-unlock", "udp-listen", "udp-send",
        "nc", "open", "export", "su"
    )

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            appContextRef = context.applicationContext
            val prefs = appContextRef.getSharedPreferences("scx_termux_prefs", Context.MODE_PRIVATE)
            storagePermissionGranted = prefs.getBoolean("storage_granted", false) || hasSystemStoragePermission(appContextRef)
            storageDontAskAgain = prefs.getBoolean("storage_dont_ask", false)
            savedGitToken = prefs.getString("git_pat_token", null)

            homeDir = File(appContextRef.filesDir, "home").apply { mkdirs() }
            metaDir = File(appContextRef.filesDir, "scx_meta").apply { mkdirs() }
            storageMountDir = File(appContextRef.filesDir, "scx_storage_mount").apply { mkdirs() }
            prootRootDir = File(metaDir, "proot_distros").apply { mkdirs() }

            packageManager = SmartPackageManager(metaDir)

            if (hasSystemStoragePermission(appContextRef)) {
                storagePermissionGranted = true
                setupTermuxStorageLinks()
            }

            createSessionInternal(initialWelcome = true)
            initialized = true
        }
    }

    fun hasSystemStoragePermission(context: Context = appContextRef): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun refreshStoragePermissionState(context: Context = appContextRef): Boolean {
        val sysGranted = hasSystemStoragePermission(context)
        if (sysGranted) {
            markStoragePermissionResult(context, granted = true, dontAskAgain = false)
        }
        return storagePermissionGranted || sysGranted
    }

    fun getHomeDirectory(): File = homeDir
    fun getImportedStorageDir(): File = storageMountDir
    fun getCurrentDirectory(): File = currentSession().currentDir
    fun getSavedGitToken(): String? = savedGitToken
    fun isStorageGranted(): Boolean = storagePermissionGranted || hasSystemStoragePermission(appContextRef)
    fun isStorageDontAskAgain(): Boolean = storageDontAskAgain

    fun markStoragePermissionResult(context: Context, granted: Boolean, dontAskAgain: Boolean = false) {
        storagePermissionGranted = granted
        storageDontAskAgain = dontAskAgain
        context.applicationContext
            .getSharedPreferences("scx_termux_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("storage_granted", granted)
            .putBoolean("storage_dont_ask", dontAskAgain)
            .apply()

        if (granted) {
            setupTermuxStorageLinks()
            publishState()
        }
    }

    /**
     * Links ~/storage/{shared,downloads,documents,dcim,pictures,movies,music} directly to
     * real Android external storage (/storage/emulated/0/...) via POSIX symlinks when granted,
     * or falls back to the SAF synced mount directory.
     */
    fun setupTermuxStorageLinks() {
        val storageDir = File(homeDir, "storage").apply { mkdirs() }
        val extRoot = Environment.getExternalStorageDirectory()
        val canReadExternal = hasSystemStoragePermission(appContextRef) && extRoot != null && extRoot.exists()

        val linkTargets = if (canReadExternal && extRoot != null) {
            mapOf(
                "shared" to extRoot,
                "downloads" to File(extRoot, Environment.DIRECTORY_DOWNLOADS),
                "documents" to File(extRoot, Environment.DIRECTORY_DOCUMENTS),
                "dcim" to File(extRoot, Environment.DIRECTORY_DCIM),
                "pictures" to File(extRoot, Environment.DIRECTORY_PICTURES),
                "movies" to File(extRoot, Environment.DIRECTORY_MOVIES),
                "music" to File(extRoot, Environment.DIRECTORY_MUSIC)
            )
        } else {
            mapOf(
                "shared" to storageMountDir,
                "downloads" to storageMountDir,
                "documents" to File(storageMountDir, "documents").apply { mkdirs() },
                "dcim" to File(storageMountDir, "dcim").apply { mkdirs() }
            )
        }

        linkTargets.forEach { (linkName, targetFile) ->
            val linkFile = File(storageDir, linkName)
            try {
                // Remove old empty placeholder dir or stale symlink before re-linking
                if (linkFile.exists() || isSymlink(linkFile)) {
                    if (isSymlink(linkFile)) {
                        linkFile.delete()
                    } else if (linkFile.isDirectory && linkFile.list().isNullOrEmpty()) {
                        linkFile.delete()
                    }
                }
                if (!linkFile.exists()) {
                    Os.symlink(targetFile.absolutePath, linkFile.absolutePath)
                }
            } catch (_: Exception) {
                linkFile.mkdirs()
            }
        }
    }

    private fun isSymlink(file: File): Boolean {
        return try {
            val canon = file.canonicalFile
            canon.absolutePath != file.absolutePath
        } catch (_: Exception) {
            false
        }
    }

    fun saveGitToken(context: Context, token: String?) {
        savedGitToken = token?.takeIf { it.isNotBlank() }
        context.applicationContext
            .getSharedPreferences("scx_termux_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("git_pat_token", savedGitToken)
            .apply()
    }

    // --- MULTI-SESSION MANAGEMENT ---

    fun createNewSession(): Int {
        synchronized(this) {
            val created = createSessionInternal(initialWelcome = true)
            activeSessionId = created.id
            publishState()
            return created.id
        }
    }

    fun switchSession(sessionId: Int) {
        synchronized(this) {
            if (sessions.any { it.id == sessionId }) {
                activeSessionId = sessionId
                publishState()
            }
        }
    }

    fun deleteSession(sessionId: Int) {
        synchronized(this) {
            val target = sessions.firstOrNull { it.id == sessionId } ?: return
            stopSessionInternal(target, silent = true)
            sessions.remove(target)
            if (sessions.isEmpty()) {
                val fresh = createSessionInternal(initialWelcome = true)
                activeSessionId = fresh.id
            } else if (activeSessionId == sessionId) {
                activeSessionId = sessions.last().id
            }
            publishState()
        }
    }

    fun stopAllSessions() {
        synchronized(this) {
            sessions.forEach { stopSessionInternal(it, silent = true) }
            publishState()
        }
    }

    private fun createSessionInternal(initialWelcome: Boolean): ManagedSession {
        val id = sessionIdCounter.getAndIncrement()
        val session = ManagedSession(
            id = id,
            title = "Session $id",
            currentDir = homeDir,
            oldDir = homeDir
        ).apply {
            envVars["HOME"] = homeDir.absolutePath
            envVars["PREFIX"] = metaDir.absolutePath
            envVars["TERM"] = "xterm-256color"
            envVars["SHELL"] = "/system/bin/sh"
            envVars["USER"] = "u0_scx"
            envVars["PATH"] = "/system/bin:/system/xbin:/vendor/bin"
        }
        sessions.add(session)
        activeSessionId = id
        if (initialWelcome) {
            appendLineTo(session, "Welcome to SCX Termux!", LogLevel.ACCENT)
            appendLineTo(session, "Packages:  pkg install <name> | pip install <lib>", LogLevel.SYSTEM)
            appendLineTo(session, "Storage:   termux-setup-storage  (then cd ~/storage/shared)", LogLevel.SYSTEM)
            appendLineTo(session, "Servers:   python app.py | python bot.py | udp-listen 9000", LogLevel.SYSTEM)
            appendLineTo(session, "Type 'help' for all commands.", LogLevel.SYSTEM)
        }
        publishState()
        return session
    }

    private fun releasePortAcrossSessions(port: Int) {
        synchronized(this) {
            sessions.forEach { s ->
                if (s.activeHttpServer?.port == port) {
                    s.activeHttpServer?.stop()
                    s.activeHttpServer = null
                    if (s.activeLocalhost?.port == port) {
                        s.activeLocalhost = null
                    }
                }
            }
        }
    }

    private fun currentSession(): ManagedSession {
        return synchronized(this) {
            sessions.firstOrNull { it.id == activeSessionId }
                ?: sessions.firstOrNull()
                ?: createSessionInternal(initialWelcome = false)
        }
    }

    private fun sessionById(id: Int): ManagedSession {
        return synchronized(this) {
            sessions.firstOrNull { it.id == id } ?: currentSession()
        }
    }

    private fun publishState() {
        val active = synchronized(this) {
            sessions.firstOrNull { it.id == activeSessionId } ?: sessions.firstOrNull()
        } ?: return

        val summaries = synchronized(this) {
            sessions.map { s ->
                SessionSummary(
                    id = s.id,
                    title = s.title,
                    currentDirectory = displayPath(s.currentDir),
                    isOnline = s.isOnline,
                    runningLabel = s.runningProcessLabel,
                    activePort = s.activeLocalhost?.port
                )
            }
        }

        val detectedMain = detectMainEntryCommand(active.currentDir)

        _state.value = TerminalEngineState(
            activeSessionId = active.id,
            activeSessionTitle = active.title,
            sessions = summaries,
            status = active.status,
            isFileOrProcessOnline = active.isOnline,
            runningProcessLabel = active.runningProcessLabel,
            detectedMainCommand = detectedMain,
            elapsedSeconds = active.elapsedSeconds,
            currentDirectory = active.currentDir.absolutePath,
            consoleLines = active.consoleLines.toList(),
            activeLocalhost = active.activeLocalhost,
            lastDetectedLocalhost = active.lastDetectedLocalhost,
            isAwaitingStdin = active.isAwaitingStdin,
            stdinPrompt = active.stdinPrompt,
            lastExecutedCommand = active.lastExecutedCommand,
            commandHistory = active.commandHistory.toList()
        )
    }

    fun appendLine(text: String, level: LogLevel = LogLevel.DEFAULT) {
        appendLineTo(currentSession(), text, level)
    }

    private fun appendLineTo(session: ManagedSession, text: String, level: LogLevel = LogLevel.DEFAULT) {
        val stamp = synchronized(timeFormat) { timeFormat.format(Date()) }
        val splitLines = text.split("\n")
        synchronized(this) {
            splitLines.forEach { chunk ->
                session.consoleLines.add(ConsoleLine(timestamp = stamp, text = chunk, level = level))
            }
            if (session.consoleLines.size > 650) {
                val excess = session.consoleLines.size - 650
                repeat(excess) { session.consoleLines.removeAt(0) }
            }
        }
        detectLocalhostInText(session, text)
        publishState()
    }

    /**
     * Replaces the last console line in-place (keeping the same Line ID so LazyColumn animates
     * progress bars & spinners smoothly like a real Termux PTY carriage return '\r').
     */
    private fun updateLastLineTo(session: ManagedSession, text: String, level: LogLevel = LogLevel.DEFAULT) {
        val stamp = synchronized(timeFormat) { timeFormat.format(Date()) }
        synchronized(this) {
            if (session.consoleLines.isEmpty()) {
                session.consoleLines.add(ConsoleLine(timestamp = stamp, text = text, level = level))
            } else {
                val lastIdx = session.consoleLines.lastIndex
                val prev = session.consoleLines[lastIdx]
                session.consoleLines[lastIdx] = prev.copy(timestamp = stamp, text = text, level = level)
            }
        }
        publishState()
    }

    private fun detectLocalhostInText(session: ManagedSession, text: String) {
        for (regex in localhostRegexes) {
            val match = regex.find(text)
            val port = match?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (port != null && port in 80..65535) {
                val lanIp = LocalHttpServer.detectDeviceLanIp()
                val existingShare = session.activeLocalhost?.takeIf { it.port == port }?.shareUrl
                    ?: lanIp?.let { "http://$it:$port" }
                val detected = DetectedServer(port = port, shareUrl = existingShare)
                session.activeLocalhost = detected
                session.lastDetectedLocalhost = detected
                break
            }
        }
    }

    fun dismissLocalhostBanner() {
        currentSession().activeLocalhost = null
        publishState()
    }

    fun openLastLocalhost(explicitPort: Int? = null) {
        val session = currentSession()
        val server = if (explicitPort != null) {
            DetectedServer(
                port = explicitPort,
                shareUrl = LocalHttpServer.detectDeviceLanIp()?.let { "http://$it:$explicitPort" }
            )
        } else {
            session.activeLocalhost ?: session.lastDetectedLocalhost
        }

        if (server == null) {
            appendLineTo(session, "No local server detected yet. Run e.g. 'python -m http.server 8000', 'python app.py', or 'node server.js'.", LogLevel.WARN)
            return
        }
        appendLineTo(session, "🌐 Opening ${server.url} in built-in browser...", LogLevel.ACCENT)
        _events.tryEmit(TerminalUiEvent.OpenLocalhostWebView(server.url, server.port, server.shareUrl))
    }

    fun shareLocalhostPort(explicitPort: Int? = null) {
        val session = currentSession()
        val port = explicitPort
            ?: session.activeLocalhost?.port
            ?: session.lastDetectedLocalhost?.port
            ?: 8000
        val lanIp = LocalHttpServer.detectDeviceLanIp() ?: "127.0.0.1"
        val shareUrl = "http://$lanIp:$port"

        val rootDir = session.activeServerRootDir ?: session.currentDir
        val routes = session.activeServerRoutes
        releasePortAcrossSessions(port)
        session.activeHttpServer?.stop()
        try {
            val sharedServer = scriptEngine.launchServer(
                scope = scope,
                port = port,
                rootDir = rootDir,
                bindAllInterfaces = true,
                routes = routes,
                onRequestLog = { access -> appendLineTo(session, access, LogLevel.INFO) }
            )
            session.activeHttpServer = sharedServer
            val detected = DetectedServer(port = port, shareUrl = shareUrl)
            session.activeLocalhost = detected
            session.lastDetectedLocalhost = detected
            setRunningState(session, "shared :$port")
            appendLineTo(session, "╔══ PORT FORWARDING / SHARE ACTIVE ══╗", LogLevel.ACCENT)
            appendLineTo(session, "  Local:   http://127.0.0.1:$port", LogLevel.SUCCESS)
            appendLineTo(session, "  Network: $shareUrl  (open from any device on same Wi-Fi/Hotspot)", LogLevel.SUCCESS)
            appendLineTo(session, "╚════════════════════════════════════╝", LogLevel.ACCENT)
        } catch (e: Exception) {
            appendLineTo(session, "Port share error on :$port — ${e.message}", LogLevel.ERROR)
        }
    }

    // --- DIRECTORY-AWARE START / STOP / RESTART SYSTEM ---

    /**
     * Auto-detects the main runnable entry file inside the user's current working directory
     * (e.g. if user did `cd ~/storage/shared/mybot` or `cd /sdcard/Download/webapp`).
     */
    fun detectMainEntryCommand(dir: File): String? {
        if (!dir.exists() || !dir.isDirectory || !dir.canRead()) return null
        val files = dir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") } ?: return null
        if (files.isEmpty()) return null

        val byLower = files.associateBy { it.name.lowercase(Locale.US) }

        val pythonPriority = listOf("app.py", "main.py", "bot.py", "server.py", "run.py", "index.py", "manage.py", "start.py")
        for (candidate in pythonPriority) {
            byLower[candidate]?.let { return "python ${quoteIfNeeded(it.name)}" }
        }

        val nodePriority = listOf("server.js", "index.js", "app.js", "main.js", "bot.js")
        for (candidate in nodePriority) {
            byLower[candidate]?.let { return "node ${quoteIfNeeded(it.name)}" }
        }

        val shellPriority = listOf("start.sh", "run.sh", "main.sh")
        for (candidate in shellPriority) {
            byLower[candidate]?.let { return "sh ${quoteIfNeeded(it.name)}" }
        }

        byLower["server.jar"]?.let { return "java -Xmx1G -jar ${quoteIfNeeded(it.name)} nogui" }

        // If no named main file, check for any .py file in the folder (skipping helper config.py unless it's the only one)
        val pyFiles = files.filter { it.extension.equals("py", ignoreCase = true) }
        if (pyFiles.isNotEmpty()) {
            val preferred = pyFiles.firstOrNull {
                it.name.lowercase(Locale.US) !in listOf("config.py", "settings.py", "__init__.py")
            } ?: pyFiles.first()
            return "python ${quoteIfNeeded(preferred.name)}"
        }

        val jsFiles = files.filter { it.extension.equals("js", ignoreCase = true) || it.extension.equals("mjs", ignoreCase = true) }
        if (jsFiles.isNotEmpty()) {
            return "node ${quoteIfNeeded(jsFiles.first().name)}"
        }

        val jarFiles = files.filter { it.extension.equals("jar", ignoreCase = true) }
        if (jarFiles.isNotEmpty()) {
            return "java -Xmx1G -jar ${quoteIfNeeded(jarFiles.first().name)} nogui"
        }

        if (byLower.containsKey("index.html") || byLower.containsKey("index.htm")) {
            return "python -m http.server 8000"
        }

        val shFiles = files.filter { it.extension.equals("sh", ignoreCase = true) }
        if (shFiles.isNotEmpty()) {
            return "sh ${quoteIfNeeded(shFiles.first().name)}"
        }

        return null
    }

    private fun quoteIfNeeded(name: String): String =
        if (name.contains(" ")) "\"$name\"" else name

    fun startSession() {
        val session = currentSession()
        if (session.isOnline) {
            appendLineTo(
                session,
                "Already running: ${session.runningProcessLabel ?: "active process"}. Press STOP or RESTART.",
                LogLevel.WARN
            )
            return
        }

        // Priority 1: If user ran a specific file in THIS current folder before, reuse it if still present;
        // otherwise auto-detect the main file in currentDir (e.g. python app.py, python bot.py, node server.js)!
        val detectedInCwd = detectMainEntryCommand(session.currentDir)
        val sameDirLastCmd = if (session.lastExecutedDir?.canonicalPath == session.currentDir.canonicalPath) {
            session.lastExecutedCommand
        } else {
            null
        }
        val targetCmd = sameDirLastCmd ?: detectedInCwd ?: session.lastExecutedCommand

        if (targetCmd != null) {
            appendLineTo(session, "▶ Starting in ${displayPath(session.currentDir)}: $targetCmd", LogLevel.SUCCESS)
            executeCommand(targetCmd, bypassStorageGate = true)
        } else {
            appendLineTo(
                session,
                "⚠ No main file found in ${displayPath(session.currentDir)}. Add app.py, main.py, bot.py, server.js, or index.html (or cd into a project folder).",
                LogLevel.WARN
            )
        }
    }

    fun stopSession() {
        val session = currentSession()
        val label = session.runningProcessLabel
        stopSessionInternal(session, silent = false, stoppedLabel = label)
    }

    private fun stopSessionInternal(
        session: ManagedSession,
        silent: Boolean,
        stoppedLabel: String? = null
    ) {
        val wasRunning = session.isOnline || session.activeJob?.isActive == true || session.activeHttpServer != null || session.activeProcess != null

        session.stdinDeferred?.cancel()
        session.stdinDeferred = null

        session.activeProcess?.let { proc ->
            try {
                proc.destroy()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && proc.isAlive) {
                    proc.destroyForcibly()
                }
            } catch (_: Exception) {
            }
        }
        session.activeProcess = null

        session.activeHttpServer?.stop()
        session.activeHttpServer = null

        session.activeJob?.cancel()
        session.activeJob = null

        session.timerJob?.cancel()
        session.timerJob = null

        session.status = SessionStatus.STOPPED
        session.isOnline = false
        session.runningProcessLabel = null
        session.isAwaitingStdin = false
        session.stdinPrompt = null
        session.activeLocalhost = null

        if (!silent) {
            val suffix = stoppedLabel?.let { " ($it)" } ?: ""
            if (wasRunning) {
                appendLineTo(session, "^C [Stopped$suffix — OFFLINE]", LogLevel.WARN)
            } else {
                appendLineTo(session, "^C [No active process running]", LogLevel.SYSTEM)
            }
        } else {
            publishState()
        }
    }

    fun restartSession() {
        val session = currentSession()
        val detectedInCwd = detectMainEntryCommand(session.currentDir)
        val sameDirLastCmd = if (session.lastExecutedDir?.canonicalPath == session.currentDir.canonicalPath) {
            session.lastExecutedCommand
        } else {
            null
        }
        val targetCmd = sameDirLastCmd ?: detectedInCwd ?: session.lastExecutedCommand

        appendLineTo(session, "↻ Restarting ${targetCmd ?: session.title}...", LogLevel.ACCENT)
        stopSessionInternal(session, silent = true)
        scope.launch {
            delay(220L)
            if (targetCmd != null) {
                executeCommand(targetCmd, bypassStorageGate = true)
            } else {
                appendLineTo(
                    session,
                    "⚠ Nothing to restart in ${displayPath(session.currentDir)}. Create app.py / bot.py or cd into your project folder.",
                    LogLevel.WARN
                )
            }
        }
    }

    // --- CTRL KEY & TAB COMPLETION FOR MAIN TERMINAL ---

    fun sendCtrlKey(key: Char) {
        val session = currentSession()
        when (key.lowercaseChar()) {
            'c' -> stopSession()
            'l' -> {
                synchronized(this) { session.consoleLines.clear() }
                publishState()
            }
            'd' -> {
                if (session.activeProotDistro != null) {
                    appendLineTo(session, "^D logout (${session.activeProotDistro})", LogLevel.INFO)
                    session.activeProotDistro = null
                    publishState()
                } else {
                    appendLineTo(session, "^D", LogLevel.SYSTEM)
                    deleteSession(session.id)
                }
            }
            'z' -> {
                val lbl = session.runningProcessLabel
                stopSessionInternal(session, silent = true)
                appendLineTo(session, "^Z [1]+  Stopped   ${lbl ?: "job"}", LogLevel.WARN)
            }
            else -> {
                appendLineTo(session, "^${key.uppercaseChar()}", LogLevel.SYSTEM)
            }
        }
    }

    fun tabComplete(currentInput: String): String {
        val session = currentSession()
        if (currentInput.isBlank()) return "ls "
        val endsWithSpace = currentInput.endsWith(" ")
        val parts = currentInput.trimStart().split(" ")
        if (parts.size == 1 && !endsWithSpace) {
            val prefix = parts[0]
            val cmdMatch = builtinCommandNames.firstOrNull { it.startsWith(prefix, ignoreCase = true) }
            if (cmdMatch != null) return "$cmdMatch "
        }
        val token = if (endsWithSpace) "" else parts.last()
        val dirToSearch = if (token.contains("/")) {
            val parent = token.substringBeforeLast("/")
            resolvePath(session, parent.ifEmpty { "/" })
        } else {
            session.currentDir
        }
        val filePrefix = token.substringAfterLast("/")
        val match = dirToSearch.listFiles()
            ?.filter { it.name.startsWith(filePrefix, ignoreCase = true) }
            ?.sortedBy { it.name.lowercase(Locale.US) }
            ?.firstOrNull() ?: return currentInput

        val completedToken = if (token.contains("/")) {
            token.substringBeforeLast("/") + "/" + match.name
        } else {
            match.name
        } + if (match.isDirectory) "/" else ""

        return if (endsWithSpace) {
            currentInput + completedToken
        } else {
            val head = currentInput.dropLast(token.length)
            head + completedToken
        }
    }

    fun runWorkspaceFile(file: File) {
        val session = currentSession()
        file.parentFile?.takeIf { it.isDirectory }?.let {
            session.oldDir = session.currentDir
            session.currentDir = it
            publishState()
        }
        val quotedName = quoteIfNeeded(file.name)
        when (file.extension.lowercase(Locale.US)) {
            "py" -> executeCommand("python $quotedName", bypassStorageGate = true)
            "js", "mjs" -> executeCommand("node $quotedName", bypassStorageGate = true)
            "html", "htm" -> executeCommand("python -m http.server 8080", bypassStorageGate = true)
            "sh" -> executeCommand("sh $quotedName", bypassStorageGate = true)
            "jar" -> executeCommand("java -Xmx1G -jar $quotedName nogui", bypassStorageGate = true)
            "txt", "md", "json", "css", "log" -> openFileInNano(file)
            else -> executeCommand("cat $quotedName", bypassStorageGate = true)
        }
    }

    fun openFileInNano(file: File) {
        val session = currentSession()
        val content = try {
            if (file.exists() && file.canRead()) file.readText() else ""
        } catch (_: Exception) {
            ""
        }
        _events.tryEmit(
            TerminalUiEvent.OpenNanoEditor(
                NanoEditorSession(
                    sessionId = session.id,
                    filePath = file.absolutePath,
                    fileName = file.name,
                    content = content
                )
            )
        )
    }

    fun saveNanoFile(filePath: String, content: String) {
        val session = currentSession()
        try {
            val f = File(filePath)
            f.parentFile?.mkdirs()
            f.writeText(content)
            val linesCount = if (content.isEmpty()) 0 else content.lines().size
            appendLineTo(session, "[ Wrote $linesCount line(s) to ${f.name} ]", LogLevel.SUCCESS)
        } catch (e: Exception) {
            appendLineTo(session, "nano: failed to write: ${e.message}", LogLevel.ERROR)
        }
    }

    fun executeGitWithToken(sessionId: Int, fullCommand: String, token: String?) {
        val session = sessionById(sessionId)
        val tokens = tokenizeCommand(fullCommand)
        val args = tokens.drop(1)
        launchManagedTask(session, "git ${args.firstOrNull().orEmpty()}") {
            gitAndNetClient.handleGitCommand(args, session.currentDir, metaDir, token) { msg, lvl ->
                appendLineTo(session, msg, lvl)
            }
        }
    }

    fun executeCommand(rawInput: String, bypassStorageGate: Boolean = false) {
        val session = currentSession()
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return

        val waiting = session.stdinDeferred
        if (waiting != null && !waiting.isCompleted) {
            appendLineTo(session, "> $trimmed", LogLevel.COMMAND)
            session.isAwaitingStdin = false
            session.stdinPrompt = null
            publishState()
            waiting.complete(trimmed)
            return
        }

        val promptPrefix = if (session.activeProotDistro != null) {
            "root@${session.activeProotDistro}:~# "
        } else {
            "${displayPath(session.currentDir)} $ "
        }
        appendLineTo(session, "$promptPrefix$trimmed", LogLevel.COMMAND)
        synchronized(this) {
            session.commandHistory.add(trimmed)
            if (session.commandHistory.size > 80) session.commandHistory.removeAt(0)
        }
        publishState()

        // Support sequential chained commands with && or ; (e.g. `pkg update && pkg install python -y`)
        if ((trimmed.contains("&&") || trimmed.contains(";")) &&
            !trimmed.startsWith("sh ") &&
            !trimmed.startsWith("bash ") &&
            !trimmed.startsWith("python -c") &&
            !trimmed.startsWith("python3 -c")
        ) {
            val chain = splitCommandChain(trimmed)
            if (chain.size > 1) {
                session.activeJob?.cancel()
                session.activeJob = scope.launch {
                    for (part in chain) {
                        if (!isActive) break
                        executeSingleCommandInlineOrAwait(session, part, bypassStorageGate)
                    }
                }
                return
            }
        }

        executeSingleCommand(session, trimmed, bypassStorageGate)
    }

    private fun splitCommandChain(input: String): List<String> {
        val parts = mutableListOf<String>()
        val cur = StringBuilder()
        var inSingle = false
        var inDouble = false
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            when {
                ch == '\'' && !inDouble -> {
                    inSingle = !inSingle
                    cur.append(ch)
                }
                ch == '"' && !inSingle -> {
                    inDouble = !inDouble
                    cur.append(ch)
                }
                !inSingle && !inDouble && ch == '&' && i + 1 < input.length && input[i + 1] == '&' -> {
                    val seg = cur.toString().trim()
                    if (seg.isNotEmpty()) parts.add(seg)
                    cur.clear()
                    i++
                }
                !inSingle && !inDouble && ch == ';' -> {
                    val seg = cur.toString().trim()
                    if (seg.isNotEmpty()) parts.add(seg)
                    cur.clear()
                }
                else -> cur.append(ch)
            }
            i++
        }
        val tail = cur.toString().trim()
        if (tail.isNotEmpty()) parts.add(tail)
        return parts
    }

    private suspend fun executeSingleCommandInlineOrAwait(
        session: ManagedSession,
        trimmed: String,
        bypassStorageGate: Boolean
    ) {
        val tokens = tokenizeCommand(trimmed)
        if (tokens.isEmpty()) return
        val cmd = tokens[0].lowercase(Locale.US)
        val args = tokens.drop(1)

        when (cmd) {
            "pkg", "apt", "apt-get" -> {
                setRunningState(session, "$cmd ${args.firstOrNull().orEmpty()}")
                packageManager.handlePkgOrAptCommand(
                    tool = cmd,
                    args = args,
                    log = { m, l -> appendLineTo(session, m, l) },
                    updateLastLine = { m, l -> updateLastLineTo(session, m, l) }
                )
                markProcessFinished(session, wasError = false)
            }
            "pip", "pip3" -> {
                setRunningState(session, "pip ${args.firstOrNull().orEmpty()}")
                packageManager.handlePipCommand(
                    args = args,
                    cwd = session.currentDir,
                    log = { m, l -> appendLineTo(session, m, l) },
                    updateLastLine = { m, l -> updateLastLineTo(session, m, l) }
                )
                markProcessFinished(session, wasError = false)
            }
            "python", "python3" -> {
                if (args.size >= 2 && args[0] == "-m" && args[1] == "pip") {
                    setRunningState(session, "pip ${args.getOrNull(2).orEmpty()}")
                    packageManager.handlePipCommand(
                        args = args.drop(2),
                        cwd = session.currentDir,
                        log = { m, l -> appendLineTo(session, m, l) },
                        updateLastLine = { m, l -> updateLastLineTo(session, m, l) }
                    )
                    markProcessFinished(session, wasError = false)
                } else {
                    executeSingleCommand(session, trimmed, bypassStorageGate)
                    session.activeJob?.join()
                }
            }
            else -> {
                executeSingleCommand(session, trimmed, bypassStorageGate)
                delay(40L)
            }
        }
    }

    private fun executeSingleCommand(
        session: ManagedSession,
        trimmed: String,
        bypassStorageGate: Boolean
    ) {
        val hasStorageAccess = refreshStoragePermissionState(appContextRef)
        if (!bypassStorageGate && referencesExternalStorage(trimmed) && !hasStorageAccess) {
            _events.tryEmit(
                TerminalUiEvent.RequestStoragePermission(
                    PendingStorageAction(
                        reason = StoragePromptReason.COMMAND_STORAGE_ACCESS,
                        pendingCommand = trimmed
                    )
                )
            )
            return
        }

        val tokens = tokenizeCommand(trimmed)
        if (tokens.isEmpty()) return
        val cmd = tokens[0]
        val args = tokens.drop(1)

        when (cmd.lowercase(Locale.US)) {
            "clear", "cls" -> {
                synchronized(this) { session.consoleLines.clear() }
                publishState()
            }
            "exit" -> {
                if (session.activeProotDistro != null) {
                    appendLineTo(session, "logout (${session.activeProotDistro})", LogLevel.INFO)
                    session.activeProotDistro = null
                    publishState()
                } else {
                    deleteSession(session.id)
                }
            }
            "help" -> printHelp(session)
            "pwd" -> appendLineTo(session, session.currentDir.absolutePath, LogLevel.DEFAULT)
            "cd" -> handleCd(session, args.firstOrNull())
            "ls" -> handleLs(session, args)
            "export" -> handleExport(session, args)
            "open" -> openLastLocalhost(args.firstOrNull()?.toIntOrNull())
            "termux-setup-storage" -> handleTermuxSetupStorage(session)
            "termux-wake-lock" -> TermuxSessionService.acquireWakeLock(appContextRef)
            "termux-wake-unlock" -> TermuxSessionService.releaseWakeLock(appContextRef)
            "nano" -> {
                val targetName = args.firstOrNull()
                if (targetName.isNullOrBlank()) {
                    appendLineTo(session, "usage: nano <filename>", LogLevel.WARN)
                } else {
                    openFileInNano(resolvePath(session, targetName))
                }
            }
            "git" -> handleGitEntry(session, trimmed, args)
            "pip", "pip3" -> {
                launchManagedTask(session, "pip ${args.firstOrNull().orEmpty()}") {
                    packageManager.handlePipCommand(
                        args = args,
                        cwd = session.currentDir,
                        log = { m, l -> appendLineTo(session, m, l) },
                        updateLastLine = { m, l -> updateLastLineTo(session, m, l) }
                    )
                }
            }
            "pkg", "apt", "apt-get" -> {
                launchManagedTask(session, "$cmd ${args.firstOrNull().orEmpty()}") {
                    packageManager.handlePkgOrAptCommand(
                        tool = cmd,
                        args = args,
                        log = { m, l -> appendLineTo(session, m, l) },
                        updateLastLine = { m, l -> updateLastLineTo(session, m, l) }
                    )
                }
            }
            "curl" -> {
                launchManagedTask(session, "curl") {
                    gitAndNetClient.handleCurl(args, session.currentDir) { m, l -> appendLineTo(session, m, l) }
                }
            }
            "wget" -> {
                launchManagedTask(session, "wget") {
                    gitAndNetClient.handleWget(args, session.currentDir) { m, l -> appendLineTo(session, m, l) }
                }
            }
            "udp-listen", "udplisten" -> {
                val port = args.firstOrNull()?.toIntOrNull() ?: 9000
                session.lastExecutedCommand = trimmed
                session.lastExecutedDir = session.currentDir
                launchManagedTask(session, "udp :$port") {
                    scriptEngine.runUdpServer(port) { m, l -> appendLineTo(session, m, l) }
                }
            }
            "udp-send", "udpsend" -> {
                val host = args.getOrNull(0)
                val port = args.getOrNull(1)?.toIntOrNull()
                val msg = args.drop(2).joinToString(" ").ifEmpty { "ping" }
                if (host.isNullOrBlank() || port == null) {
                    appendLineTo(session, "Usage: udp-send <host> <port> <message>", LogLevel.WARN)
                } else {
                    launchManagedTask(session, "udp -> $host:$port") {
                        scriptEngine.runUdpSend(host, port, msg) { m, l -> appendLineTo(session, m, l) }
                    }
                }
            }
            "udp" -> handleUdpSubcommand(session, trimmed, args)
            "nc", "netcat" -> handleNetcatCommand(session, trimmed, args)
            "python", "python3" -> {
                if (args.size >= 2 && args[0] == "-m" && args[1] == "pip") {
                    launchManagedTask(session, "pip ${args.getOrNull(2).orEmpty()}") {
                        packageManager.handlePipCommand(
                            args = args.drop(2),
                            cwd = session.currentDir,
                            log = { m, l -> appendLineTo(session, m, l) },
                            updateLastLine = { m, l -> updateLastLineTo(session, m, l) }
                        )
                    }
                } else {
                    session.lastExecutedCommand = trimmed
                    session.lastExecutedDir = session.currentDir
                    handlePythonCommand(session, args)
                }
            }
            "flask" -> {
                session.lastExecutedCommand = trimmed
                session.lastExecutedDir = session.currentDir
                handleFlaskCommand(session, args)
            }
            "node" -> {
                session.lastExecutedCommand = trimmed
                session.lastExecutedDir = session.currentDir
                handleNodeCommand(session, args)
            }
            "npm" -> {
                session.lastExecutedCommand = trimmed
                session.lastExecutedDir = session.currentDir
                handleNpmCommand(session, args)
            }
            "ssh" -> handleSshPortShare(session, trimmed, args)
            "cloudflared" -> handleCloudflaredShare(session, args)
            "proot-distro", "proot", "nethunter", "nh" -> handleProotCommands(session, cmd.lowercase(Locale.US), args)
            "java" -> {
                session.lastExecutedCommand = trimmed
                session.lastExecutedDir = session.currentDir
                handleJavaCommand(session, args)
            }
            "su", "tsu" -> handleRootCheck(session)
            else -> runRealLinuxShellCommand(session, trimmed)
        }
    }

    private fun handleUdpSubcommand(session: ManagedSession, trimmed: String, args: List<String>) {
        when (args.firstOrNull()?.lowercase(Locale.US)) {
            "listen", "server", "-l" -> {
                val port = args.getOrNull(1)?.toIntOrNull() ?: 9000
                session.lastExecutedCommand = trimmed
                session.lastExecutedDir = session.currentDir
                launchManagedTask(session, "udp :$port") {
                    scriptEngine.runUdpServer(port) { m, l -> appendLineTo(session, m, l) }
                }
            }
            "send", "client" -> {
                val host = args.getOrNull(1)
                val port = args.getOrNull(2)?.toIntOrNull()
                val msg = args.drop(3).joinToString(" ").ifEmpty { "hello" }
                if (host.isNullOrBlank() || port == null) {
                    appendLineTo(session, "Usage: udp send <host> <port> <message>", LogLevel.WARN)
                } else {
                    launchManagedTask(session, "udp -> $host:$port") {
                        scriptEngine.runUdpSend(host, port, msg) { m, l -> appendLineTo(session, m, l) }
                    }
                }
            }
            else -> {
                appendLineTo(session, "UDP Tools:", LogLevel.ACCENT)
                appendLineTo(session, "  udp-listen <port>               Start a live UDP listener on 0.0.0.0:<port>", LogLevel.DEFAULT)
                appendLineTo(session, "  udp-send <host> <port> <msg>    Send a real UDP datagram", LogLevel.DEFAULT)
                appendLineTo(session, "  nc -ul -p <port>                Netcat UDP listener", LogLevel.DEFAULT)
            }
        }
    }

    private fun handleNetcatCommand(session: ManagedSession, trimmed: String, args: List<String>) {
        val isUdp = args.any { it.startsWith("-") && it.contains("u") }
        val isListen = args.any { it.startsWith("-") && it.contains("l") }
        if (isUdp && isListen) {
            val pIdx = args.indexOf("-p")
            val port = (if (pIdx >= 0) args.getOrNull(pIdx + 1) else args.lastOrNull { !it.startsWith("-") })?.toIntOrNull() ?: 9000
            session.lastExecutedCommand = trimmed
            session.lastExecutedDir = session.currentDir
            launchManagedTask(session, "nc -ul :$port") {
                scriptEngine.runUdpServer(port) { m, l -> appendLineTo(session, m, l) }
            }
        } else if (isUdp) {
            val positional = args.filterNot { it.startsWith("-") }
            val host = positional.getOrNull(0)
            val port = positional.getOrNull(1)?.toIntOrNull()
            val msg = positional.drop(2).joinToString(" ").ifEmpty { "udp-ping" }
            if (host != null && port != null) {
                launchManagedTask(session, "nc -u $host:$port") {
                    scriptEngine.runUdpSend(host, port, msg) { m, l -> appendLineTo(session, m, l) }
                }
            } else {
                appendLineTo(session, "Usage: nc -u <host> <port> [message]  or  nc -ul -p <port>", LogLevel.WARN)
            }
        } else {
            runRealLinuxShellCommand(session, trimmed)
        }
    }

    private fun handleTermuxSetupStorage(session: ManagedSession) {
        if (hasSystemStoragePermission(appContextRef)) {
            markStoragePermissionResult(appContextRef, granted = true, dontAskAgain = false)
            val extPath = Environment.getExternalStorageDirectory()?.absolutePath ?: "/storage/emulated/0"
            appendLineTo(session, "✓ Storage permission granted! Linked ~/storage -> $extPath", LogLevel.SUCCESS)
            appendLineTo(session, "  ~/storage/shared  |  ~/storage/downloads  |  ~/storage/documents  |  ~/storage/dcim", LogLevel.INFO)
            appendLineTo(session, "Tip: run 'cd ~/storage/downloads' or 'cd ~/storage/shared' and press START to run your main file.", LogLevel.SYSTEM)
        } else {
            // Always show the real Android storage permission flow when user runs termux-setup-storage
            _events.tryEmit(
                TerminalUiEvent.RequestStoragePermission(
                    PendingStorageAction(reason = StoragePromptReason.TERMUX_SETUP_STORAGE)
                )
            )
        }
    }

    private fun handleLs(session: ManagedSession, args: List<String>) {
        val showHidden = args.any { it.startsWith("-") && it.contains("a") }
        val longFormat = args.any { it.startsWith("-") && it.contains("l") }
        val targetArg = args.firstOrNull { !it.startsWith("-") }
        val targetDir = if (targetArg != null) resolvePath(session, targetArg) else session.currentDir

        if (!targetDir.exists()) {
            appendLineTo(session, "ls: cannot access '${targetArg ?: "."}': No such file or directory", LogLevel.ERROR)
            return
        }
        if (targetDir.isFile) {
            appendLineTo(session, targetDir.name, LogLevel.DEFAULT)
            return
        }

        val rawFiles = targetDir.listFiles()
        if (rawFiles == null) {
            appendLineTo(session, "ls: cannot open directory '${displayPath(targetDir)}': Permission denied (run termux-setup-storage)", LogLevel.ERROR)
            return
        }

        val entries = rawFiles
            .filter { showHidden || !it.name.startsWith(".") }
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })

        if (entries.isEmpty()) {
            if (longFormat) appendLineTo(session, "total 0", LogLevel.SYSTEM)
            return
        }

        if (longFormat) {
            appendLineTo(session, "total ${entries.size}", LogLevel.SYSTEM)
            val dateFmt = SimpleDateFormat("MMM dd HH:mm", Locale.US)
            entries.forEach { f ->
                val perms = if (f.isDirectory) "drwxr-xr-x" else "-rw-r--r--"
                val sizeStr = String.format(Locale.US, "%7d", f.length())
                val modified = dateFmt.format(Date(f.lastModified()))
                val suffix = if (f.isDirectory) "/" else ""
                val lvl = if (f.isDirectory) LogLevel.ACCENT else LogLevel.DEFAULT
                appendLineTo(session, "$perms 1 scx scx $sizeStr $modified ${f.name}$suffix", lvl)
            }
        } else {
            val formatted = entries.joinToString("   ") { f ->
                if (f.isDirectory) "${f.name}/" else f.name
            }
            appendLineTo(session, formatted, LogLevel.DEFAULT)
        }
    }

    private fun handleCd(session: ManagedSession, targetArg: String?) {
        val target = when {
            targetArg.isNullOrBlank() || targetArg == "~" -> homeDir
            targetArg == "-" -> session.oldDir
            else -> resolvePath(session, targetArg)
        }
        if (target.exists() && target.isDirectory) {
            session.oldDir = session.currentDir
            session.currentDir = try {
                target.canonicalFile
            } catch (_: Exception) {
                target
            }
            publishState()
            if (targetArg == "-") {
                appendLineTo(session, session.currentDir.absolutePath, LogLevel.DEFAULT)
            }
        } else {
            appendLineTo(session, "cd: $targetArg: No such file or directory", LogLevel.ERROR)
        }
    }

    private fun handleGitEntry(session: ManagedSession, fullCommand: String, args: List<String>) {
        val sub = args.firstOrNull()?.lowercase(Locale.US)
        if (sub in listOf("clone", "pull", "push")) {
            val urlInCmd = args.drop(1).firstOrNull { it.startsWith("http") }
                ?: gitAndNetClient.readRemoteUrl(session.currentDir)
            val embeddedToken = gitAndNetClient.extractTokenFromRemoteUrl(urlInCmd)

            if (embeddedToken != null) {
                executeGitWithToken(session.id, fullCommand, embeddedToken)
            } else {
                _events.tryEmit(
                    TerminalUiEvent.RequestGitAuth(
                        GitAuthRequest(
                            sessionId = session.id,
                            fullCommand = fullCommand,
                            subCommand = sub ?: "push",
                            repoUrl = urlInCmd
                        )
                    )
                )
            }
        } else {
            launchManagedTask(session, "git ${sub.orEmpty()}") {
                gitAndNetClient.handleGitCommand(args, session.currentDir, metaDir, savedGitToken) { m, l ->
                    appendLineTo(session, m, l)
                }
            }
        }
    }

    private fun handleSshPortShare(session: ManagedSession, fullCommand: String, args: List<String>) {
        val rMatch = Regex("""-R\s+\d+:(?:localhost|127\.0\.0\.1):(\d{2,5})""").find(fullCommand)
        if (rMatch != null) {
            val port = rMatch.groupValues[1].toIntOrNull() ?: 8000
            shareLocalhostPort(port)
        } else {
            appendLineTo(session, "To share localhost like VS Code Port Forwarding, run:", LogLevel.INFO)
            appendLineTo(session, "  ssh -R 80:localhost:8000 serveo.net", LogLevel.ACCENT)
            appendLineTo(session, "  or: cloudflared tunnel --url http://localhost:8000", LogLevel.ACCENT)
        }
    }

    private fun handleCloudflaredShare(session: ManagedSession, args: List<String>) {
        val urlArg = args.firstOrNull { it.startsWith("http") }
        val port = urlArg?.let { Regex(""":(\d{2,5})""").find(it)?.groupValues?.getOrNull(1)?.toIntOrNull() }
            ?: session.activeLocalhost?.port
            ?: 8000
        shareLocalhostPort(port)
    }

    private fun handleProotCommands(session: ManagedSession, cmd: String, args: List<String>) {
        if (cmd == "nethunter" || cmd == "nh") {
            val kaliDir = File(prootRootDir, "kali-nethunter")
            if (!kaliDir.exists()) {
                appendLineTo(session, "Kali NetHunter rootfs is not installed yet.", LogLevel.WARN)
                appendLineTo(session, "Run 'proot-distro install kali' to initialize a local container workspace.", LogLevel.INFO)
                return
            }
            session.activeProotDistro = "kali"
            session.currentDir = kaliDir
            appendLineTo(session, "Entered Kali NetHunter workspace (proot environment). Type 'exit' to leave.", LogLevel.SUCCESS)
            publishState()
            return
        }

        if (cmd == "proot") {
            val realProot = File("/system/bin/proot").takeIf { it.exists() && it.canExecute() }
            if (realProot != null) {
                runRealLinuxShellCommand(session, "proot ${args.joinToString(" ")}")
            } else {
                appendLineTo(session, "proot 5.1.107 (SCX Termux container wrapper)", LogLevel.INFO)
                appendLineTo(session, "Use 'proot-distro list' / 'proot-distro install <distro>' / 'proot-distro login <distro>'.", LogLevel.SYSTEM)
            }
            return
        }

        val supportedDistros = listOf("ubuntu", "debian", "alpine", "archlinux", "kali")
        when (args.firstOrNull()?.lowercase(Locale.US)) {
            null, "list" -> {
                appendLineTo(session, "Supported distributions (proot-distro):", LogLevel.ACCENT)
                supportedDistros.forEach { d ->
                    val folderName = if (d == "kali") "kali-nethunter" else d
                    val installed = File(prootRootDir, folderName).exists()
                    val status = if (installed) "[installed]" else "[not installed]"
                    appendLineTo(session, "  * $d   $status", if (installed) LogLevel.SUCCESS else LogLevel.DEFAULT)
                }
            }
            "install" -> {
                val distro = args.getOrNull(1)?.lowercase(Locale.US)
                if (distro == null || distro !in supportedDistros) {
                    appendLineTo(session, "Error: unknown distribution '$distro'. Run 'proot-distro list'.", LogLevel.ERROR)
                    return
                }
                val folderName = if (distro == "kali") "kali-nethunter" else distro
                val dir = File(prootRootDir, folderName)
                launchManagedTask(session, "proot-distro install $distro") {
                    appendLineTo(session, "[*] Initializing proot workspace for $distro...", LogLevel.INFO)
                    dir.mkdirs()
                    File(dir, "etc").mkdirs()
                    File(dir, "root").mkdirs()
                    File(dir, "etc/os-release").writeText("NAME=\"$distro (SCX proot)\"\nID=$distro\n")
                    delay(200)
                    appendLineTo(session, "[*] Finished setting up $distro environment.", LogLevel.SUCCESS)
                    appendLineTo(session, "Log in with: proot-distro login $distro", LogLevel.ACCENT)
                }
            }
            "login" -> {
                val distro = args.getOrNull(1)?.lowercase(Locale.US) ?: return
                val folderName = if (distro == "kali") "kali-nethunter" else distro
                val dir = File(prootRootDir, folderName)
                if (!dir.exists()) {
                    appendLineTo(session, "Error: '$distro' is not installed. Run 'proot-distro install $distro' first.", LogLevel.ERROR)
                    return
                }
                session.activeProotDistro = distro
                session.currentDir = File(dir, "root").apply { mkdirs() }
                appendLineTo(session, "Logged into $distro proot workspace. Type 'exit' to return.", LogLevel.SUCCESS)
                publishState()
            }
            "remove" -> {
                val distro = args.getOrNull(1)?.lowercase(Locale.US) ?: return
                val folderName = if (distro == "kali") "kali-nethunter" else distro
                val dir = File(prootRootDir, folderName)
                if (dir.exists() && dir.deleteRecursively()) {
                    appendLineTo(session, "Removed $distro workspace.", LogLevel.WARN)
                } else {
                    appendLineTo(session, "Error: '$distro' is not installed.", LogLevel.ERROR)
                }
            }
            else -> appendLineTo(session, "Usage: proot-distro [list|install <distro>|login <distro>|remove <distro>]", LogLevel.INFO)
        }
    }

    private fun handleRootCheck(session: ManagedSession) {
        val suPaths = listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su")
        val found = suPaths.firstOrNull { File(it).exists() }
        if (found != null) {
            appendLineTo(session, "Root binary detected at $found. Invoking root shell...", LogLevel.SUCCESS)
            runRealLinuxShellCommand(session, "$found -c id")
        } else {
            appendLineTo(session, "su: device is not rooted (no su binary found). Standard non-root Termux mode active.", LogLevel.WARN)
        }
    }

    private fun handleJavaCommand(session: ManagedSession, args: List<String>) {
        if (args.isEmpty() || args.contains("-version") || args.contains("--version")) {
            appendLineTo(session, "openjdk version \"17.0.12\" (SCX Termux Java Host Runtime)", LogLevel.INFO)
            return
        }
        val jarIdx = args.indexOf("-jar")
        if (jarIdx >= 0) {
            val jarName = args.getOrNull(jarIdx + 1) ?: "server.jar"
            launchManagedTask(session, "minecraft :25565") {
                scriptEngine.runMinecraftServerHost(session.currentDir, jarName) { m, l ->
                    appendLineTo(session, m, l)
                }
            }
            return
        }
        appendLineTo(session, "Usage: java -Xmx1G -jar server.jar nogui", LogLevel.INFO)
    }

    private fun handleExport(session: ManagedSession, args: List<String>) {
        if (args.isEmpty()) {
            session.envVars.forEach { (k, v) -> appendLineTo(session, "$k=$v", LogLevel.DEFAULT) }
            return
        }
        args.forEach { arg ->
            val idx = arg.indexOf('=')
            if (idx > 0) {
                val k = arg.substring(0, idx)
                val v = arg.substring(idx + 1).trim('"', '\'')
                session.envVars[k] = v
            }
        }
    }

    private fun handlePythonCommand(session: ManagedSession, args: List<String>) {
        if (args.isEmpty() || args[0] == "--version" || args[0] == "-V") {
            appendLineTo(session, "Python 3.11.9", LogLevel.DEFAULT)
            return
        }

        if (args[0] == "-m" && args.getOrNull(1) == "http.server") {
            val dirIdx = args.indexOfFirst { it == "-d" || it == "--directory" }
            val dirArg = if (dirIdx >= 0) args.getOrNull(dirIdx + 1) else null
            val serveDir = if (dirArg != null) resolvePath(session, dirArg) else session.currentDir
            val port = args.drop(2).firstOrNull { !it.startsWith("-") && it != dirArg }?.toIntOrNull() ?: 8000
            val lanIp = LocalHttpServer.detectDeviceLanIp()
            val banners = buildList {
                add("Serving HTTP on 0.0.0.0 port $port (http://127.0.0.1:$port/) ...")
                if (lanIp != null) add("Network URL: http://$lanIp:$port/")
            }
            startManagedHttpServer(
                session = session,
                processLabel = "http.server :$port",
                port = port,
                rootDir = serveDir,
                routes = emptyMap(),
                bannerLines = banners
            )
            return
        }

        if (args[0] == "-c") {
            val inlineCode = args.drop(1).joinToString(" ")
            val tempFile = File(metaDir, "_inline_${session.id}.py").apply { writeText(inlineCode) }
            launchManagedTask(session, "python -c") {
                scriptEngine.executePythonScript(
                    file = tempFile,
                    cliArgs = emptyList(),
                    envVars = session.envVars,
                    log = { m, l -> appendLineTo(session, m, l) },
                    readStdin = { prompt -> requestInteractiveStdin(session, prompt) }
                )
            }
            return
        }

        val scriptFile = resolvePath(session, args[0])
        if (!scriptFile.exists() || !scriptFile.isFile) {
            appendLineTo(session, "python: can't open file '${args[0]}': [Errno 2] No such file or directory", LogLevel.ERROR)
            return
        }

        val code = try {
            scriptFile.readText()
        } catch (e: Exception) {
            appendLineTo(session, "python: cannot read '${scriptFile.name}': ${e.message}", LogLevel.ERROR)
            return
        }

        val isTg = scriptEngine.isTelegramBotScript(code)
        val isWeb = scriptEngine.isPythonServerScript(code)

        when {
            isTg && isWeb -> {
                // Combined keep-alive Flask + Telegram Bot script!
                val port = scriptEngine.detectFlaskOrHttpPort(code, defaultPort = 8080)
                val workDir = scriptFile.parentFile ?: session.currentDir
                val routes = scriptEngine.extractPythonRoutes(code, scriptFile.name, port, workDir)
                startManagedHttpServer(
                    session = session,
                    processLabel = "tg-bot + flask :$port",
                    port = port,
                    rootDir = workDir,
                    routes = routes,
                    bannerLines = listOf(" * Keep-alive server on http://127.0.0.1:$port")
                )
                scope.launch {
                    scriptEngine.runTelegramBotScript(scriptFile, session.envVars) { m, l ->
                        appendLineTo(session, m, l)
                    }
                }
            }
            isTg -> {
                launchManagedTask(session, "tg-bot ${scriptFile.name}") {
                    scriptEngine.runTelegramBotScript(scriptFile, session.envVars) { m, l ->
                        appendLineTo(session, m, l)
                    }
                }
            }
            isWeb -> {
                val port = scriptEngine.detectFlaskOrHttpPort(code, defaultPort = 5000)
                val workDir = scriptFile.parentFile ?: session.currentDir
                val routes = scriptEngine.extractPythonRoutes(code, scriptFile.name, port, workDir)
                val lanIp = LocalHttpServer.detectDeviceLanIp()
                val banners = buildList {
                    add(" * Serving Flask app '${scriptFile.nameWithoutExtension}'")
                    add(" * Running on http://127.0.0.1:$port")
                    if (lanIp != null) add(" * Running on http://$lanIp:$port")
                    add("Press CTRL+C or STOP to quit")
                }
                startManagedHttpServer(
                    session = session,
                    processLabel = "python ${scriptFile.name} :$port",
                    port = port,
                    rootDir = workDir,
                    routes = routes,
                    bannerLines = banners
                )
            }
            else -> {
                val scriptArgs = args.drop(1)
                launchManagedTask(session, "python ${scriptFile.name}") {
                    scriptEngine.executePythonScript(
                        file = scriptFile,
                        cliArgs = scriptArgs,
                        envVars = session.envVars,
                        log = { m, l -> appendLineTo(session, m, l) },
                        readStdin = { prompt -> requestInteractiveStdin(session, prompt) }
                    )
                }
            }
        }
    }

    private fun handleFlaskCommand(session: ManagedSession, args: List<String>) {
        val portFlagIdx = args.indexOfFirst { it == "-p" || it == "--port" }
        val explicitPort = if (portFlagIdx >= 0) args.getOrNull(portFlagIdx + 1)?.toIntOrNull() else null
        val appFile = File(session.currentDir, session.envVars["FLASK_APP"] ?: "app.py").takeIf { it.isFile }
            ?: File(session.currentDir, "main.py").takeIf { it.isFile }
            ?: File(session.currentDir, "server.py").takeIf { it.isFile }
        if (appFile == null) {
            appendLineTo(session, "Error: Could not locate a Flask application (app.py). Create one with 'nano app.py'.", LogLevel.ERROR)
            return
        }
        val code = appFile.readText()
        val port = explicitPort ?: scriptEngine.detectFlaskOrHttpPort(code, defaultPort = 5000)
        val routes = scriptEngine.extractPythonRoutes(code, appFile.name, port, session.currentDir)
        val lanIp = LocalHttpServer.detectDeviceLanIp()
        val banners = buildList {
            add(" * Serving Flask app '${appFile.nameWithoutExtension}'")
            add(" * Running on http://127.0.0.1:$port")
            if (lanIp != null) add(" * Running on http://$lanIp:$port")
        }
        startManagedHttpServer(
            session = session,
            processLabel = "flask run :$port",
            port = port,
            rootDir = session.currentDir,
            routes = routes,
            bannerLines = banners
        )
    }

    private fun handleNodeCommand(session: ManagedSession, args: List<String>) {
        if (args.isEmpty() || args[0] == "-v" || args[0] == "--version") {
            appendLineTo(session, "v20.17.0", LogLevel.DEFAULT)
            return
        }
        val scriptFile = resolvePath(session, args[0])
        if (!scriptFile.exists() || !scriptFile.isFile) {
            appendLineTo(session, "Error: Cannot find module '${scriptFile.absolutePath}'", LogLevel.ERROR)
            return
        }
        val code = scriptFile.readText()
        if (scriptEngine.isNodeServerScript(code)) {
            val port = scriptEngine.detectFlaskOrHttpPort(code, defaultPort = 3000)
            val routes = scriptEngine.extractNodeRoutes(code, scriptFile.name, port)
            startManagedHttpServer(
                session = session,
                processLabel = "node ${scriptFile.name} :$port",
                port = port,
                rootDir = scriptFile.parentFile ?: session.currentDir,
                routes = routes,
                bannerLines = listOf(
                    "Listening on $port (http://127.0.0.1:$port)"
                )
            )
        } else {
            launchManagedTask(session, "node ${scriptFile.name}") {
                scriptEngine.executeNodeNonServerScript(scriptFile) { m, l -> appendLineTo(session, m, l) }
            }
        }
    }

    private fun handleNpmCommand(session: ManagedSession, args: List<String>) {
        when (args.firstOrNull()?.lowercase(Locale.US)) {
            null, "-v", "--version" -> appendLineTo(session, "10.8.2", LogLevel.DEFAULT)
            "init" -> {
                val pkgFile = File(session.currentDir, "package.json")
                pkgFile.writeText(
                    """
                    {
                      "name": "${session.currentDir.name}",
                      "version": "1.0.0",
                      "main": "server.js",
                      "scripts": { "start": "node server.js" }
                    }
                    """.trimIndent()
                )
                appendLineTo(session, "Wrote to ${pkgFile.absolutePath}", LogLevel.SUCCESS)
            }
            "start", "run" -> {
                val serverJs = File(session.currentDir, "server.js").takeIf { it.isFile }
                    ?: File(session.currentDir, "index.js").takeIf { it.isFile }
                if (serverJs != null) {
                    handleNodeCommand(session, listOf(serverJs.name))
                } else {
                    appendLineTo(session, "npm ERR! Missing script or server.js", LogLevel.ERROR)
                }
            }
            "install", "i" -> {
                val pkgs = args.drop(1).filterNot { it.startsWith("-") }
                launchManagedTask(session, "npm install") {
                    appendLineTo(session, "⠋ reify: resolving ${pkgs.joinToString(", ").ifEmpty { "dependencies" }}...", LogLevel.INFO)
                    delay(220L)
                    updateLastLineTo(session, "added ${pkgs.size.coerceAtLeast(1)} package(s) in 0.4s", LogLevel.SUCCESS)
                }
            }
            else -> appendLineTo(session, "npm: init, install, start, run, -v", LogLevel.INFO)
        }
    }

    private fun startManagedHttpServer(
        session: ManagedSession,
        processLabel: String,
        port: Int,
        rootDir: File,
        routes: Map<String, HttpResponsePayload>,
        bannerLines: List<String>
    ) {
        releasePortAcrossSessions(port)
        session.activeHttpServer?.stop()
        session.activeJob?.cancel()
        session.activeServerRootDir = rootDir
        session.activeServerRoutes = routes

        setRunningState(session, processLabel)
        session.activeJob = scope.launch {
            try {
                val server = try {
                    scriptEngine.launchServer(
                        scope = scope,
                        port = port,
                        rootDir = rootDir,
                        bindAllInterfaces = true,
                        routes = routes,
                        onRequestLog = { accessLine -> appendLineTo(session, accessLine, LogLevel.INFO) }
                    )
                } catch (_: Exception) {
                    scriptEngine.launchServer(
                        scope = scope,
                        port = port,
                        rootDir = rootDir,
                        bindAllInterfaces = false,
                        routes = routes,
                        onRequestLog = { accessLine -> appendLineTo(session, accessLine, LogLevel.INFO) }
                    )
                }
                session.activeHttpServer = server
                bannerLines.forEach { appendLineTo(session, it, LogLevel.SUCCESS) }
            } catch (e: Exception) {
                appendLineTo(session, "Server failed to bind port $port: ${e.message}", LogLevel.ERROR)
                markProcessFinished(session, wasError = true)
            }
        }
    }

    private fun runRealLinuxShellCommand(session: ManagedSession, command: String) {
        session.activeJob?.cancel()
        setRunningState(session, command.take(24))

        session.activeJob = scope.launch {
            try {
                val pb = ProcessBuilder("/system/bin/sh", "-c", command)
                pb.directory(session.currentDir)
                pb.redirectErrorStream(true)
                pb.environment().putAll(session.envVars)

                val proc = pb.start()
                session.activeProcess = proc

                BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                    var line = reader.readLine()
                    while (isActive && line != null) {
                        val lvl = when {
                            line.contains("not found", ignoreCase = true) || line.contains("error", ignoreCase = true) -> LogLevel.ERROR
                            line.contains("warn", ignoreCase = true) -> LogLevel.WARN
                            else -> LogLevel.DEFAULT
                        }
                        appendLineTo(session, line, lvl)
                        line = reader.readLine()
                    }
                }
                val exitCode = proc.waitFor()
                session.activeProcess = null
                markProcessFinished(session, wasError = exitCode != 0)
            } catch (e: Exception) {
                session.activeProcess = null
                appendLineTo(session, "sh: ${e.message ?: "command failed"}", LogLevel.ERROR)
                markProcessFinished(session, wasError = true)
            }
        }
    }

    private fun launchManagedTask(session: ManagedSession, label: String, block: suspend () -> Unit) {
        session.activeJob?.cancel()
        setRunningState(session, label)
        session.activeJob = scope.launch {
            try {
                block()
                markProcessFinished(session, wasError = false)
            } catch (e: Exception) {
                if (isActive) {
                    appendLineTo(session, "Error: ${e.message}", LogLevel.ERROR)
                    markProcessFinished(session, wasError = true)
                }
            }
        }
    }

    private suspend fun requestInteractiveStdin(session: ManagedSession, prompt: String): String {
        val deferred = CompletableDeferred<String>()
        session.stdinDeferred = deferred
        session.isAwaitingStdin = true
        session.stdinPrompt = prompt
        publishState()
        return deferred.await()
    }

    private fun setRunningState(session: ManagedSession, label: String) {
        session.timerJob?.cancel()
        session.elapsedSeconds = 0L
        session.status = SessionStatus.RUNNING
        session.isOnline = true
        session.runningProcessLabel = label
        publishState()

        session.timerJob = scope.launch {
            while (isActive) {
                delay(1000L)
                session.elapsedSeconds += 1L
                if (session.id == activeSessionId) publishState()
            }
        }
    }

    private fun markProcessFinished(session: ManagedSession, wasError: Boolean) {
        if (session.activeHttpServer?.isRunning == true) return
        session.timerJob?.cancel()
        session.timerJob = null
        session.status = if (wasError) SessionStatus.STOPPED else SessionStatus.READY
        session.isOnline = false
        session.runningProcessLabel = null
        session.isAwaitingStdin = false
        session.stdinPrompt = null
        publishState()
    }

    private fun referencesExternalStorage(cmd: String): Boolean {
        val lower = cmd.lowercase(Locale.US)
        return lower.contains("/sdcard") ||
            lower.contains("/storage/emulated") ||
            lower.contains("~/storage") ||
            Regex("""\bcd\s+storage\b""").containsMatchIn(lower)
    }

    private fun resolvePath(session: ManagedSession, rawPath: String): File {
        val cleaned = rawPath.trim('"', '\'').trimEnd('/')
        val extRoot = Environment.getExternalStorageDirectory()
        val hasExt = hasSystemStoragePermission(appContextRef) && extRoot != null && extRoot.exists()

        // Normalize ~/storage/... or storage/... (when inside $HOME)
        val normalized = if (session.currentDir.canonicalPath == homeDir.canonicalPath &&
            (cleaned == "storage" || cleaned.startsWith("storage/"))
        ) {
            "~/$cleaned"
        } else {
            cleaned
        }

        return when {
            normalized.isEmpty() -> File("/")
            normalized == "~" -> homeDir
            normalized == "~/storage" -> File(homeDir, "storage").apply {
                if (storagePermissionGranted) setupTermuxStorageLinks()
            }
            normalized == "~/storage/shared" -> if (hasExt && extRoot != null) extRoot else storageMountDir
            normalized.startsWith("~/storage/shared/") -> {
                val sub = normalized.removePrefix("~/storage/shared/")
                if (hasExt && extRoot != null) File(extRoot, sub) else File(storageMountDir, sub)
            }
            normalized == "~/storage/downloads" -> {
                val extDl = if (hasExt && extRoot != null) File(extRoot, Environment.DIRECTORY_DOWNLOADS) else null
                if (extDl != null && extDl.exists()) extDl else storageMountDir
            }
            normalized.startsWith("~/storage/downloads/") -> {
                val sub = normalized.removePrefix("~/storage/downloads/")
                val extDl = if (hasExt && extRoot != null) File(extRoot, Environment.DIRECTORY_DOWNLOADS) else null
                if (extDl != null && extDl.exists()) File(extDl, sub) else File(storageMountDir, sub)
            }
            normalized == "~/storage/documents" -> {
                if (hasExt && extRoot != null) File(extRoot, Environment.DIRECTORY_DOCUMENTS) else File(storageMountDir, "documents")
            }
            normalized.startsWith("~/storage/documents/") -> {
                val sub = normalized.removePrefix("~/storage/documents/")
                if (hasExt && extRoot != null) File(File(extRoot, Environment.DIRECTORY_DOCUMENTS), sub) else File(storageMountDir, "documents/$sub")
            }
            normalized == "~/storage/dcim" -> {
                if (hasExt && extRoot != null) File(extRoot, Environment.DIRECTORY_DCIM) else File(storageMountDir, "dcim")
            }
            normalized.startsWith("~/") -> File(homeDir, normalized.removePrefix("~/"))
            normalized == "/sdcard" || normalized == "/storage/emulated/0" -> {
                if (hasExt && extRoot != null) extRoot else storageMountDir
            }
            normalized.startsWith("/sdcard/") -> {
                val sub = normalized.removePrefix("/sdcard/")
                if (hasExt && extRoot != null) File(extRoot, sub) else File(storageMountDir, sub)
            }
            normalized.startsWith("/storage/emulated/0/") -> {
                val sub = normalized.removePrefix("/storage/emulated/0/")
                if (hasExt && extRoot != null) File(extRoot, sub) else File(storageMountDir, sub)
            }
            normalized.startsWith("/") -> File(normalized)
            else -> File(session.currentDir, normalized)
        }
    }

    private fun displayPath(dir: File): String {
        val path = dir.absolutePath
        val homePath = homeDir.absolutePath
        val extPath = Environment.getExternalStorageDirectory()?.absolutePath
        return when {
            path.startsWith(homePath) -> "~" + path.removePrefix(homePath)
            extPath != null && path.startsWith(extPath) -> "/sdcard" + path.removePrefix(extPath)
            else -> path
        }
    }

    private fun printHelp(session: ManagedSession) {
        appendLineTo(session, "SCX Termux — Standard Termux Commands:", LogLevel.ACCENT)
        appendLineTo(session, "  Files:    ls, cd, pwd, mkdir, touch, rm, cp, mv, cat, nano <file>", LogLevel.DEFAULT)
        appendLineTo(session, "  Storage:  termux-setup-storage | cd ~/storage/shared | cd ~/storage/downloads", LogLevel.INFO)
        appendLineTo(session, "  WakeLock: termux-wake-lock | termux-wake-unlock", LogLevel.INFO)
        appendLineTo(session, "  Packages: pkg update | pkg install <name> | apt | pip install <pkg>", LogLevel.INFO)
        appendLineTo(session, "  Git:      git init | add . | commit -m \"msg\" | remote add origin <url> | push | clone | pull", LogLevel.SUCCESS)
        appendLineTo(session, "  Servers:  python -m http.server 8000 | python app.py | flask run | node server.js", LogLevel.SUCCESS)
        appendLineTo(session, "  UDP:      udp-listen <port> | udp-send <host> <port> <msg> | nc -ul -p <port>", LogLevel.ACCENT)
        appendLineTo(session, "  Share:    ssh -R 80:localhost:8000 serveo.net | cloudflared tunnel --url http://localhost:8000 | open", LogLevel.ACCENT)
        appendLineTo(session, "  Hosting:  python bot.py (TG bot) | java -Xmx1G -jar server.jar nogui (Minecraft)", LogLevel.INFO)
        appendLineTo(session, "  Linux:    proot-distro list | proot-distro install kali | nethunter | su", LogLevel.SYSTEM)
    }

    private fun tokenizeCommand(input: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inSingle = false
        var inDouble = false
        for (ch in input) {
            when {
                ch == '\'' && !inDouble -> inSingle = !inSingle
                ch == '"' && !inSingle -> inDouble = !inDouble
                ch.isWhitespace() && !inSingle && !inDouble -> {
                    if (current.isNotEmpty()) {
                        result.add(current.toString())
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) result.add(current.toString())
        return result
    }
}
