package com.example.engine

import android.content.Context
import android.os.Build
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
 * Multi-session Termux-compatible Linux terminal engine shared between MainActivity
 * and FloatingTerminalService. Keeps $HOME completely clean on first launch.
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

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appCtx = context.applicationContext
            val prefs = appCtx.getSharedPreferences("scx_termux_prefs", Context.MODE_PRIVATE)
            storagePermissionGranted = prefs.getBoolean("storage_granted", false)
            storageDontAskAgain = prefs.getBoolean("storage_dont_ask", false)
            savedGitToken = prefs.getString("git_pat_token", null)

            // Keep internal metadata completely outside $HOME so `ls` starts 100% clean!
            homeDir = File(appCtx.filesDir, "home").apply { mkdirs() }
            metaDir = File(appCtx.filesDir, "scx_meta").apply { mkdirs() }
            storageMountDir = File(appCtx.filesDir, "scx_storage_mount").apply { mkdirs() }
            prootRootDir = File(metaDir, "proot_distros").apply { mkdirs() }

            packageManager = SmartPackageManager(metaDir)

            createSessionInternal(initialWelcome = true)
            initialized = true
        }
    }

    fun getHomeDirectory(): File = homeDir
    fun getImportedStorageDir(): File = storageMountDir
    fun getCurrentDirectory(): File = currentSession().currentDir
    fun getSavedGitToken(): String? = savedGitToken
    fun isStorageGranted(): Boolean = storagePermissionGranted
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
        }
    }

    fun setupTermuxStorageLinks() {
        val storageDir = File(homeDir, "storage").apply { mkdirs() }
        File(storageDir, "shared").mkdirs()
        File(storageDir, "downloads").mkdirs()
        File(storageDir, "documents").mkdirs()
        File(storageDir, "dcim").mkdirs()
    }

    fun saveGitToken(context: Context, token: String?) {
        savedGitToken = token?.takeIf { it.isNotBlank() }
        context.applicationContext
            .getSharedPreferences("scx_termux_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("git_pat_token", savedGitToken)
            .apply()
    }

    // --- MULTI-SESSION MANAGEMENT (Real Termux Drawer + `+` Button) ---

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
            appendLineTo(session, "Packages:  pkg search | pkg install | pkg upgrade", LogLevel.SYSTEM)
            appendLineTo(session, "Storage:   termux-setup-storage", LogLevel.SYSTEM)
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

        _state.value = TerminalEngineState(
            activeSessionId = active.id,
            activeSessionTitle = active.title,
            sessions = summaries,
            status = active.status,
            isFileOrProcessOnline = active.isOnline,
            runningProcessLabel = active.runningProcessLabel,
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
            if (session.consoleLines.size > 600) {
                val excess = session.consoleLines.size - 600
                repeat(excess) { session.consoleLines.removeAt(0) }
            }
        }
        detectLocalhostInText(session, text)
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

    /**
     * Shares a running localhost port on the LAN (0.0.0.0) like VS Code Port Forwarding,
     * displaying the reachable network URL for other devices on the same Wi-Fi/hotspot.
     */
    fun shareLocalhostPort(explicitPort: Int? = null) {
        val session = currentSession()
        val port = explicitPort
            ?: session.activeLocalhost?.port
            ?: session.lastDetectedLocalhost?.port
            ?: 8000
        val lanIp = LocalHttpServer.detectDeviceLanIp() ?: "127.0.0.1"
        val shareUrl = "http://$lanIp:$port"

        // Rebind active HTTP server on 0.0.0.0 so devices on LAN can connect directly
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

    fun startSession() {
        val session = currentSession()
        if (session.isOnline) {
            appendLineTo(session, "Session is already running (${session.runningProcessLabel ?: "active"}).", LogLevel.WARN)
            return
        }
        val targetCmd = session.lastExecutedCommand
        if (targetCmd != null) {
            appendLineTo(session, "▶ Starting: $targetCmd", LogLevel.SUCCESS)
            executeCommand(targetCmd)
        } else {
            setRunningState(session, "shell")
            appendLineTo(session, "▶ Interactive shell session ONLINE (${displayPath(session.currentDir)})", LogLevel.SUCCESS)
        }
    }

    fun stopSession() {
        stopSessionInternal(currentSession(), silent = false)
    }

    private fun stopSessionInternal(session: ManagedSession, silent: Boolean) {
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
            appendLineTo(session, "^C [Stopped — Session OFFLINE]", LogLevel.WARN)
        } else {
            publishState()
        }
    }

    fun restartSession() {
        val session = currentSession()
        val lastCmd = session.lastExecutedCommand
        appendLineTo(session, "↻ Restarting ${session.title}...", LogLevel.ACCENT)
        stopSessionInternal(session, silent = true)
        scope.launch {
            delay(180)
            if (lastCmd != null) {
                executeCommand(lastCmd)
            } else {
                setRunningState(session, "shell")
                appendLineTo(session, "▶ Session restarted (${displayPath(session.currentDir)})", LogLevel.SUCCESS)
            }
        }
    }

    fun runWorkspaceFile(file: File) {
        val quotedPath = if (file.absolutePath.contains(" ")) "\"${file.absolutePath}\"" else file.absolutePath
        when (file.extension.lowercase(Locale.US)) {
            "py" -> executeCommand("python $quotedPath")
            "js", "mjs" -> executeCommand("node $quotedPath")
            "html", "htm" -> {
                val session = currentSession()
                session.currentDir = file.parentFile ?: homeDir
                publishState()
                executeCommand("python -m http.server 8080")
            }
            "sh" -> executeCommand("sh $quotedPath")
            "jar" -> executeCommand("java -Xmx1G -jar $quotedPath nogui")
            "txt", "md", "json", "css", "log" -> openFileInNano(file)
            else -> executeCommand("cat $quotedPath")
        }
    }

    fun openFileInNano(file: File) {
        val session = currentSession()
        val content = if (file.exists() && file.canRead()) file.readText() else ""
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

        // Support chained commands with && (e.g. `cd folder && ls` or `mkdir test && cd test`)
        if (trimmed.contains(" && ") && !trimmed.startsWith("sh ") && !trimmed.startsWith("bash ")) {
            val chain = trimmed.split(" && ").map { it.trim() }.filter { it.isNotEmpty() }
            scope.launch {
                for (part in chain) {
                    executeSingleCommand(session, part, bypassStorageGate)
                    delay(60)
                }
            }
            return
        }

        executeSingleCommand(session, trimmed, bypassStorageGate)
    }

    private fun executeSingleCommand(
        session: ManagedSession,
        trimmed: String,
        bypassStorageGate: Boolean
    ) {
        if (!bypassStorageGate && referencesExternalStorage(trimmed) && !storagePermissionGranted) {
            if (storageDontAskAgain) {
                appendLineTo(session, "❌ Permission Denied. Cannot open file without storage permission.", LogLevel.ERROR)
            } else {
                _events.tryEmit(
                    TerminalUiEvent.RequestStoragePermission(
                        PendingStorageAction(
                            reason = StoragePromptReason.COMMAND_STORAGE_ACCESS,
                            pendingCommand = trimmed
                        )
                    )
                )
            }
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
                    packageManager.handlePipCommand(args, session.currentDir) { m, l -> appendLineTo(session, m, l) }
                }
            }
            "pkg", "apt", "apt-get" -> {
                launchManagedTask(session, "$cmd ${args.firstOrNull().orEmpty()}") {
                    packageManager.handlePkgOrAptCommand(cmd, args) { m, l -> appendLineTo(session, m, l) }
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
            "python", "python3" -> {
                session.lastExecutedCommand = trimmed
                handlePythonCommand(session, args)
            }
            "flask" -> {
                session.lastExecutedCommand = trimmed
                handleFlaskCommand(session, args)
            }
            "node" -> {
                session.lastExecutedCommand = trimmed
                handleNodeCommand(session, args)
            }
            "npm" -> {
                session.lastExecutedCommand = trimmed
                handleNpmCommand(session, args)
            }
            "ssh" -> handleSshPortShare(session, trimmed, args)
            "cloudflared" -> handleCloudflaredShare(session, args)
            "proot-distro", "proot", "nethunter", "nh" -> handleProotCommands(session, cmd.lowercase(Locale.US), args)
            "java" -> {
                session.lastExecutedCommand = trimmed
                handleJavaCommand(session, args)
            }
            "su", "tsu" -> handleRootCheck(session)
            else -> runRealLinuxShellCommand(session, trimmed)
        }
    }

    private fun handleTermuxSetupStorage(session: ManagedSession) {
        if (storagePermissionGranted) {
            setupTermuxStorageLinks()
            appendLineTo(session, "✓ ~/storage configured (shared, downloads, documents, dcim).", LogLevel.SUCCESS)
        } else {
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

        val entries = targetDir.listFiles()
            ?.filter { showHidden || !it.name.startsWith(".") }
            ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })
            .orEmpty()

        if (entries.isEmpty()) {
            // Real Termux prints nothing on empty dir `ls` (unless -l)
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
            session.currentDir = target.canonicalFile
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

            // If user already embedded token in URL (e.g. https://<token>@github.com/...) or saved it, run directly!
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
        // Supports VS Code / Serveo / localhost.run style: ssh -R 80:localhost:8000 serveo.net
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
                appendLineTo(session, "Run 'proot-distro install kali' to initialize a local container workspace (root users can also run 'su').", LogLevel.INFO)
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

        // proot-distro subcommands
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
            val port = args.getOrNull(2)?.toIntOrNull() ?: 8000
            startManagedHttpServer(
                session = session,
                processLabel = "python -m http.server $port",
                port = port,
                rootDir = session.currentDir,
                routes = emptyMap(),
                bannerLines = listOf(
                    "Serving HTTP on 127.0.0.1 port $port (http://127.0.0.1:$port/) ..."
                )
            )
            return
        }

        if (args[0] == "-c") {
            val inlineCode = args.drop(1).joinToString(" ")
            val tempFile = File(metaDir, "_inline_${session.id}.py").apply { writeText(inlineCode) }
            launchManagedTask(session, "python -c") {
                scriptEngine.executePythonScript(
                    file = tempFile,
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

        val code = scriptFile.readText()
        when {
            scriptEngine.isTelegramBotScript(code) -> {
                launchManagedTask(session, "tg-bot ${scriptFile.name}") {
                    scriptEngine.runTelegramBotScript(scriptFile) { m, l -> appendLineTo(session, m, l) }
                }
            }
            scriptEngine.isPythonServerScript(code) -> {
                val port = scriptEngine.detectFlaskOrHttpPort(code, defaultPort = 5000)
                val workDir = scriptFile.parentFile ?: session.currentDir
                val routes = scriptEngine.extractPythonRoutes(code, scriptFile.name, port, workDir)
                startManagedHttpServer(
                    session = session,
                    processLabel = "python ${scriptFile.name}",
                    port = port,
                    rootDir = workDir,
                    routes = routes,
                    bannerLines = listOf(
                        " * Serving Flask app '${scriptFile.nameWithoutExtension}'",
                        " * Running on http://127.0.0.1:$port"
                    )
                )
            }
            else -> {
                launchManagedTask(session, "python ${scriptFile.name}") {
                    scriptEngine.executePythonScript(
                        file = scriptFile,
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
        val appFile = File(session.currentDir, session.envVars["FLASK_APP"] ?: "app.py")
        if (!appFile.exists()) {
            appendLineTo(session, "Error: Could not locate a Flask application (app.py). Create one with 'nano app.py'.", LogLevel.ERROR)
            return
        }
        val code = appFile.readText()
        val port = explicitPort ?: scriptEngine.detectFlaskOrHttpPort(code, defaultPort = 5000)
        val routes = scriptEngine.extractPythonRoutes(code, appFile.name, port, session.currentDir)
        startManagedHttpServer(
            session = session,
            processLabel = "flask run :$port",
            port = port,
            rootDir = session.currentDir,
            routes = routes,
            bannerLines = listOf(
                " * Serving Flask app '${appFile.nameWithoutExtension}'",
                " * Running on http://127.0.0.1:$port"
            )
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
                processLabel = "node ${scriptFile.name}",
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
                val serverJs = File(session.currentDir, "server.js")
                if (serverJs.exists()) {
                    handleNodeCommand(session, listOf("server.js"))
                } else {
                    appendLineTo(session, "npm ERR! Missing script or server.js", LogLevel.ERROR)
                }
            }
            "install", "i" -> {
                val pkgs = args.drop(1).filterNot { it.startsWith("-") }
                launchManagedTask(session, "npm install") {
                    appendLineTo(session, "added ${pkgs.size.coerceAtLeast(1)} package(s) in 0.3s", LogLevel.SUCCESS)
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
                val server = scriptEngine.launchServer(
                    scope = scope,
                    port = port,
                    rootDir = rootDir,
                    bindAllInterfaces = false,
                    routes = routes,
                    onRequestLog = { accessLine -> appendLineTo(session, accessLine, LogLevel.INFO) }
                )
                session.activeHttpServer = server
                bannerLines.forEach { appendLineTo(session, it, LogLevel.SUCCESS) }
            } catch (e: Exception) {
                appendLineTo(session, "Server failed to bind 127.0.0.1:$port: ${e.message}", LogLevel.ERROR)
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
            lower.contains("~/storage")
    }

    private fun resolvePath(session: ManagedSession, rawPath: String): File {
        val cleaned = rawPath.trim('"', '\'')
        return when {
            cleaned == "~" -> homeDir
            cleaned.startsWith("~/storage/downloads/") -> {
                val sub = cleaned.removePrefix("~/storage/downloads/")
                val mounted = File(storageMountDir, sub)
                if (mounted.exists()) mounted else File(File(homeDir, "storage/downloads"), sub)
            }
            cleaned == "~/storage/downloads" -> storageMountDir
            cleaned.startsWith("~/") -> File(homeDir, cleaned.removePrefix("~/"))
            cleaned.startsWith("/sdcard/Download/") -> {
                val mounted = File(storageMountDir, cleaned.removePrefix("/sdcard/Download/"))
                if (mounted.exists()) mounted else File(cleaned)
            }
            cleaned == "/sdcard/Download" || cleaned == "/sdcard" -> {
                val realDir = File(cleaned)
                if (realDir.exists() && realDir.canRead()) realDir else storageMountDir
            }
            cleaned.startsWith("/") -> File(cleaned)
            else -> File(session.currentDir, cleaned)
        }
    }

    private fun displayPath(dir: File): String {
        val path = dir.absolutePath
        val homePath = homeDir.absolutePath
        return if (path.startsWith(homePath)) "~" + path.removePrefix(homePath) else path
    }

    private fun printHelp(session: ManagedSession) {
        appendLineTo(session, "SCX Termux — Standard Termux Commands:", LogLevel.ACCENT)
        appendLineTo(session, "  Files:    ls, cd, pwd, mkdir, touch, rm, cp, mv, cat, nano <file>", LogLevel.DEFAULT)
        appendLineTo(session, "  Storage:  termux-setup-storage", LogLevel.INFO)
        appendLineTo(session, "  Packages: pkg update | pkg install <name> | apt | pip install <pkg>", LogLevel.INFO)
        appendLineTo(session, "  Git:      git init | add . | commit -m \"msg\" | remote add origin <url> | push | clone | pull", LogLevel.SUCCESS)
        appendLineTo(session, "  Servers:  python -m http.server 8000 | python app.py | flask run | node server.js", LogLevel.SUCCESS)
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
