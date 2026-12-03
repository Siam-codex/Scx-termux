package com.example.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.engine.GitAuthRequest
import com.example.engine.LogLevel
import com.example.engine.NanoEditorSession
import com.example.engine.PendingStorageAction
import com.example.engine.StoragePromptReason
import com.example.engine.TerminalEngineState
import com.example.engine.TerminalSessionManager
import com.example.engine.TerminalUiEvent
import com.example.engine.WorkspaceFileItem
import com.example.overlay.FloatingTerminalService
import com.example.service.TermuxSessionService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

data class WebViewSessionTarget(
    val url: String,
    val port: Int,
    val shareUrl: String?
)

data class TerminalUiState(
    val isBooting: Boolean = true,
    val bootProgress: Float = 0f,
    val bootStatusLine: String = "Initializing SCX Linux environment...",
    val engine: TerminalEngineState = TerminalEngineState(),
    val commandInput: String = "",
    val historyCursor: Int = -1,
    val mainCtrlArmed: Boolean = false,
    val isWakeLockHeld: Boolean = false,
    val showStoragePermissionDialog: Boolean = false,
    val pendingStorageAction: PendingStorageAction? = null,
    val showFileManagerDialog: Boolean = false,
    val workspaceFiles: List<WorkspaceFileItem> = emptyList(),
    val gitAuthRequest: GitAuthRequest? = null,
    val savedGitToken: String = "",
    val nanoSession: NanoEditorSession? = null,
    val webViewTarget: WebViewSessionTarget? = null,
    val showOverlayPermissionDialog: Boolean = false,
    val isFloatingOverlayActive: Boolean = false,
    val shouldLaunchSystemFilePicker: Boolean = false,
    val shouldLaunchSystemFolderPicker: Boolean = false,
    val shouldRequestRuntimeStoragePermission: Boolean = false,
    val shouldOpenAllFilesAccessSettings: Boolean = false
)

class TerminalViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext

    private val _uiState = MutableStateFlow(TerminalUiState())
    val uiState: StateFlow<TerminalUiState> = _uiState.asStateFlow()

    init {
        TerminalSessionManager.initialize(appContext)
        _uiState.update {
            it.copy(
                savedGitToken = TerminalSessionManager.getSavedGitToken().orEmpty(),
                isFloatingOverlayActive = FloatingTerminalService.isRunning,
                isWakeLockHeld = TermuxSessionService.isWakeLockHeld.value
            )
        }

        // Animated startup loading screen sequence
        viewModelScope.launch {
            val steps = listOf(
                0.22f to "Mounting \$HOME & /usr/bin workspace...",
                0.50f to "Loading pkg & smart pip registries...",
                0.78f to "Starting Python 3.11 / Flask / TG / UDP runtime...",
                1.00f to "SCX Termux session ready."
            )
            for ((prog, msg) in steps) {
                _uiState.update { it.copy(bootProgress = prog, bootStatusLine = msg) }
                delay(240L)
            }
            delay(180L)
            _uiState.update { it.copy(isBooting = false) }
        }

        viewModelScope.launch {
            TerminalSessionManager.state.collect { engineState ->
                _uiState.update {
                    it.copy(
                        engine = engineState,
                        isFloatingOverlayActive = FloatingTerminalService.isRunning
                    )
                }
            }
        }

        viewModelScope.launch {
            TermuxSessionService.isWakeLockHeld.collect { held ->
                _uiState.update { it.copy(isWakeLockHeld = held) }
            }
        }

        viewModelScope.launch {
            TerminalSessionManager.events.collect { event ->
                when (event) {
                    is TerminalUiEvent.OpenLocalhostWebView -> {
                        _uiState.update {
                            it.copy(webViewTarget = WebViewSessionTarget(event.url, event.port, event.shareUrl))
                        }
                    }
                    is TerminalUiEvent.RequestGitAuth -> {
                        _uiState.update {
                            it.copy(
                                gitAuthRequest = event.request,
                                savedGitToken = TerminalSessionManager.getSavedGitToken().orEmpty()
                            )
                        }
                    }
                    is TerminalUiEvent.OpenNanoEditor -> {
                        _uiState.update { it.copy(nanoSession = event.session) }
                    }
                    is TerminalUiEvent.RequestStoragePermission -> {
                        _uiState.update {
                            it.copy(
                                showStoragePermissionDialog = true,
                                pendingStorageAction = event.pendingAction
                            )
                        }
                    }
                }
            }
        }
    }

    fun syncOverlayClosedOnAppForeground() {
        TerminalSessionManager.refreshStoragePermissionState(appContext)
        _uiState.update {
            it.copy(
                isFloatingOverlayActive = FloatingTerminalService.isRunning,
                isWakeLockHeld = TermuxSessionService.isWakeLockHeld.value
            )
        }
    }

    fun onCommandInputChange(value: String) {
        val current = _uiState.value
        if (current.mainCtrlArmed && value.length == current.commandInput.length + 1) {
            val typed = value.last()
            _uiState.update { it.copy(mainCtrlArmed = false) }
            when (typed.lowercaseChar()) {
                'c', 'l', 'd', 'z' -> {
                    TerminalSessionManager.sendCtrlKey(typed)
                    return
                }
                'u' -> {
                    _uiState.update { it.copy(commandInput = "") }
                    return
                }
            }
        }
        _uiState.update { it.copy(commandInput = value) }
    }

    fun toggleMainCtrl() {
        _uiState.update { it.copy(mainCtrlArmed = !it.mainCtrlArmed) }
    }

    fun onSendCtrlKey(key: Char) {
        _uiState.update { it.copy(mainCtrlArmed = false) }
        TerminalSessionManager.sendCtrlKey(key)
    }

    fun onEscKeyPressed() {
        _uiState.update { it.copy(mainCtrlArmed = false, historyCursor = -1) }
    }

    fun onTabComplete() {
        val completed = TerminalSessionManager.tabComplete(_uiState.value.commandInput)
        _uiState.update { it.copy(commandInput = completed, mainCtrlArmed = false) }
    }

    fun onInsertExtraKey(text: String) {
        _uiState.update { it.copy(commandInput = it.commandInput + text, mainCtrlArmed = false) }
    }

    fun submitCommand(overrideCommand: String? = null) {
        val text = (overrideCommand ?: _uiState.value.commandInput).trim()
        if (text.isEmpty()) return
        if (overrideCommand == null) {
            _uiState.update { it.copy(commandInput = "", historyCursor = -1, mainCtrlArmed = false) }
        }
        TerminalSessionManager.executeCommand(text)
    }

    fun recallPreviousCommand() {
        val history = _uiState.value.engine.commandHistory
        if (history.isEmpty()) return
        val nextCursor = if (_uiState.value.historyCursor < 0) {
            history.lastIndex
        } else {
            (_uiState.value.historyCursor - 1).coerceAtLeast(0)
        }
        _uiState.update {
            it.copy(
                historyCursor = nextCursor,
                commandInput = history[nextCursor]
            )
        }
    }

    fun recallNextCommand() {
        val history = _uiState.value.engine.commandHistory
        val cursor = _uiState.value.historyCursor
        if (history.isEmpty() || cursor < 0) return
        if (cursor >= history.lastIndex) {
            _uiState.update { it.copy(historyCursor = -1, commandInput = "") }
        } else {
            val next = cursor + 1
            _uiState.update { it.copy(historyCursor = next, commandInput = history[next]) }
        }
    }

    // --- Sessions & Notification Service ---
    fun onCreateNewSession() = TerminalSessionManager.createNewSession()
    fun onSelectSession(sessionId: Int) = TerminalSessionManager.switchSession(sessionId)
    fun onDeleteSession(sessionId: Int) = TerminalSessionManager.deleteSession(sessionId)

    fun onToggleWakeLock() {
        if (TermuxSessionService.isWakeLockHeld.value) {
            TermuxSessionService.releaseWakeLock(appContext)
        } else {
            TermuxSessionService.acquireWakeLock(appContext)
        }
    }

    fun onExitAppRequested() {
        TermuxSessionService.exitApp(appContext)
    }

    // --- Start / Stop / Restart Controls ---
    fun onStartClicked() = TerminalSessionManager.startSession()
    fun onStopClicked() = TerminalSessionManager.stopSession()
    fun onRestartClicked() = TerminalSessionManager.restartSession()
    fun onDismissLocalhostBanner() = TerminalSessionManager.dismissLocalhostBanner()
    fun onOpenLocalhostClicked(port: Int) = TerminalSessionManager.openLastLocalhost(port)
    fun onShareLocalhostClicked(port: Int) {
        TerminalSessionManager.shareLocalhostPort(port)
        val updated = TerminalSessionManager.state.value.activeLocalhost
        _uiState.update { st ->
            st.webViewTarget?.let { target ->
                st.copy(webViewTarget = target.copy(shareUrl = updated?.shareUrl))
            } ?: st
        }
    }

    // --- Real Storage Permission & File Manager Flow ---
    fun onOpenFileManagerTapped() {
        if (TerminalSessionManager.refreshStoragePermissionState(appContext)) {
            refreshWorkspaceFiles()
            _uiState.update { it.copy(showFileManagerDialog = true) }
        } else {
            _uiState.update {
                it.copy(
                    showStoragePermissionDialog = true,
                    pendingStorageAction = PendingStorageAction(StoragePromptReason.FILE_MANAGER_BUTTON)
                )
            }
        }
    }

    fun onGrantFullStorageClicked() {
        _uiState.update { it.copy(showStoragePermissionDialog = false) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                onSystemStoragePermissionResult(granted = true)
            } else {
                _uiState.update { it.copy(shouldOpenAllFilesAccessSettings = true) }
            }
        } else {
            _uiState.update { it.copy(shouldRequestRuntimeStoragePermission = true) }
        }
    }

    fun onPickFolderFallbackClicked() {
        _uiState.update {
            it.copy(
                showStoragePermissionDialog = false,
                shouldLaunchSystemFolderPicker = true
            )
        }
    }

    fun onStorageDenyClicked() {
        _uiState.update {
            it.copy(
                showStoragePermissionDialog = false,
                pendingStorageAction = null
            )
        }
        TerminalSessionManager.appendLine(
            "❌ Storage permission denied. Run 'termux-setup-storage' anytime to grant access.",
            LogLevel.ERROR
        )
    }

    fun consumeSystemFilePickerTrigger() {
        _uiState.update { it.copy(shouldLaunchSystemFilePicker = false) }
    }

    fun consumeSystemFolderPickerTrigger() {
        _uiState.update { it.copy(shouldLaunchSystemFolderPicker = false) }
    }

    fun consumeRuntimeStoragePermissionTrigger() {
        _uiState.update { it.copy(shouldRequestRuntimeStoragePermission = false) }
    }

    fun consumeAllFilesAccessSettingsTrigger() {
        _uiState.update { it.copy(shouldOpenAllFilesAccessSettings = false) }
    }

    fun onSystemStoragePermissionResult(granted: Boolean) {
        val pending = _uiState.value.pendingStorageAction
        val effectiveGranted = granted || TerminalSessionManager.hasSystemStoragePermission(appContext)
        _uiState.update { it.copy(pendingStorageAction = null) }

        if (!effectiveGranted) {
            TerminalSessionManager.appendLine(
                "⚠️ Full storage permission not granted yet. You can grant it in Settings or run 'termux-setup-storage' and choose Pick Folder.",
                LogLevel.WARN
            )
            return
        }

        TerminalSessionManager.markStoragePermissionResult(appContext, granted = true, dontAskAgain = false)
        val extRoot = Environment.getExternalStorageDirectory()?.absolutePath ?: "/storage/emulated/0"
        TerminalSessionManager.appendLine(
            "✓ Full Storage Permission granted! ~/storage linked -> $extRoot",
            LogLevel.SUCCESS
        )
        TerminalSessionManager.appendLine(
            "  Folders ready: ~/storage/shared, ~/storage/downloads, ~/storage/documents, ~/storage/dcim",
            LogLevel.INFO
        )
        refreshWorkspaceFiles()

        when (pending?.reason) {
            StoragePromptReason.COMMAND_STORAGE_ACCESS -> {
                pending.pendingCommand?.let { cmd ->
                    TerminalSessionManager.executeCommand(cmd, bypassStorageGate = true)
                }
            }
            StoragePromptReason.TERMUX_SETUP_STORAGE -> Unit
            StoragePromptReason.FILE_MANAGER_BUTTON -> {
                _uiState.update { it.copy(showFileManagerDialog = true) }
            }
            else -> Unit
        }
    }

    fun onSystemFilePicked(uri: Uri?) {
        if (uri == null) {
            _uiState.update { it.copy(pendingStorageAction = null) }
            return
        }

        TerminalSessionManager.markStoragePermissionResult(appContext, granted = true, dontAskAgain = false)
        viewModelScope.launch {
            val imported = importFileFromUri(uri)
            if (imported != null) {
                TerminalSessionManager.appendLine(
                    "📁 Imported '${imported.name}' -> ~/storage/downloads/${imported.name}",
                    LogLevel.SUCCESS
                )
                refreshWorkspaceFiles()
                _uiState.update { it.copy(showFileManagerDialog = false, pendingStorageAction = null) }
                TerminalSessionManager.runWorkspaceFile(imported)
            } else {
                TerminalSessionManager.appendLine("❌ Failed to read selected file.", LogLevel.ERROR)
            }
        }
    }

    fun onSystemFolderPicked(treeUri: Uri?) {
        val pending = _uiState.value.pendingStorageAction
        if (treeUri == null) {
            if (!TerminalSessionManager.isStorageGranted()) {
                TerminalSessionManager.appendLine(
                    "❌ Folder selection cancelled.",
                    LogLevel.WARN
                )
            }
            _uiState.update { it.copy(pendingStorageAction = null) }
            return
        }

        try {
            appContext.contentResolver.takePersistableUriPermission(
                treeUri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        } catch (_: Exception) {
        }

        TerminalSessionManager.markStoragePermissionResult(appContext, granted = true, dontAskAgain = false)
        viewModelScope.launch {
            val syncedCount = syncTreeFolderToMount(treeUri)
            TerminalSessionManager.appendLine(
                "✓ Folder mounted! ~/storage/shared & ~/storage/downloads synced ($syncedCount file(s)).",
                LogLevel.SUCCESS
            )
            refreshWorkspaceFiles()
            _uiState.update { it.copy(pendingStorageAction = null) }

            when (pending?.reason) {
                StoragePromptReason.COMMAND_STORAGE_ACCESS -> {
                    pending.pendingCommand?.let { cmd ->
                        TerminalSessionManager.executeCommand(cmd, bypassStorageGate = true)
                    }
                }
                StoragePromptReason.TERMUX_SETUP_STORAGE -> Unit
                else -> {
                    _uiState.update { it.copy(showFileManagerDialog = true) }
                }
            }
        }
    }

    fun refreshWorkspaceFiles() {
        viewModelScope.launch(Dispatchers.IO) {
            val dirs = mutableListOf(
                TerminalSessionManager.getCurrentDirectory(),
                TerminalSessionManager.getHomeDirectory(),
                TerminalSessionManager.getImportedStorageDir()
            )
            if (TerminalSessionManager.hasSystemStoragePermission(appContext)) {
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)?.let { dirs.add(it) }
            }

            val collected = LinkedHashMap<String, WorkspaceFileItem>()
            for (dir in dirs.distinctBy { it.absolutePath }) {
                dir.listFiles()
                    ?.filter { !it.name.startsWith(".") }
                    ?.sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase(Locale.US) })
                    ?.take(60)
                    ?.forEach { file ->
                        collected.putIfAbsent(
                            file.absolutePath,
                            WorkspaceFileItem(
                                name = file.name,
                                absolutePath = file.absolutePath,
                                isDirectory = file.isDirectory,
                                sizeBytes = file.length(),
                                extension = file.extension.lowercase(Locale.US)
                            )
                        )
                    }
            }
            _uiState.update { it.copy(workspaceFiles = collected.values.toList()) }
        }
    }

    fun dismissFileManager() {
        _uiState.update { it.copy(showFileManagerDialog = false) }
    }

    fun onRunWorkspaceItem(item: WorkspaceFileItem) {
        _uiState.update { it.copy(showFileManagerDialog = false) }
        val file = File(item.absolutePath)
        if (file.isDirectory) {
            TerminalSessionManager.executeCommand("cd \"${file.absolutePath}\"", bypassStorageGate = true)
        } else {
            TerminalSessionManager.runWorkspaceFile(file)
        }
    }

    fun onEditWorkspaceItem(item: WorkspaceFileItem) {
        _uiState.update { it.copy(showFileManagerDialog = false) }
        TerminalSessionManager.openFileInNano(File(item.absolutePath))
    }

    // --- Git Token Dialog ---
    fun onSubmitGitToken(token: String, rememberToken: Boolean, usePublicNoToken: Boolean) {
        val req = _uiState.value.gitAuthRequest ?: return
        val effectiveToken = if (usePublicNoToken) null else token.trim().ifBlank { null }
        if (rememberToken && !usePublicNoToken) {
            TerminalSessionManager.saveGitToken(appContext, effectiveToken)
        }
        _uiState.update {
            it.copy(
                gitAuthRequest = null,
                savedGitToken = TerminalSessionManager.getSavedGitToken().orEmpty()
            )
        }
        TerminalSessionManager.executeGitWithToken(req.sessionId, req.fullCommand, effectiveToken)
    }

    fun onDismissGitDialog() {
        _uiState.update { it.copy(gitAuthRequest = null) }
    }

    // --- Nano Editor ---
    fun onWriteNano(filePath: String, content: String) {
        TerminalSessionManager.saveNanoFile(filePath, content)
        refreshWorkspaceFiles()
    }

    fun onSaveAndCloseNano(filePath: String, content: String, runAfterSave: Boolean) {
        TerminalSessionManager.saveNanoFile(filePath, content)
        _uiState.update { it.copy(nanoSession = null) }
        refreshWorkspaceFiles()
        if (runAfterSave) {
            TerminalSessionManager.runWorkspaceFile(File(filePath))
        }
    }

    fun onDismissNano() {
        _uiState.update { it.copy(nanoSession = null) }
    }

    // --- WebView ---
    fun onDismissWebView() {
        _uiState.update { it.copy(webViewTarget = null) }
    }

    // --- Floating Window Overlay ---
    fun onFloatingOverlayToggleClicked() {
        if (FloatingTerminalService.isRunning) {
            FloatingTerminalService.stop(appContext)
            _uiState.update { it.copy(isFloatingOverlayActive = false) }
            TerminalSessionManager.appendLine("Floating terminal closed.", LogLevel.SYSTEM)
            return
        }

        if (Settings.canDrawOverlays(appContext)) {
            FloatingTerminalService.start(appContext)
            _uiState.update { it.copy(isFloatingOverlayActive = true) }
            TerminalSessionManager.appendLine("✓ Floating >_ bubble active! Minimizing app keeps it running over other apps.", LogLevel.SUCCESS)
        } else {
            _uiState.update { it.copy(showOverlayPermissionDialog = true) }
        }
    }

    fun onOverlayPermissionReturned() {
        _uiState.update { it.copy(showOverlayPermissionDialog = false) }
        if (Settings.canDrawOverlays(appContext)) {
            FloatingTerminalService.start(appContext)
            _uiState.update { it.copy(isFloatingOverlayActive = true) }
            TerminalSessionManager.appendLine("✓ Overlay permission granted. Floating >_ bubble launched!", LogLevel.SUCCESS)
        } else {
            TerminalSessionManager.appendLine("⚠️ Overlay permission not granted.", LogLevel.WARN)
        }
    }

    fun dismissOverlayPermissionDialog() {
        _uiState.update { it.copy(showOverlayPermissionDialog = false) }
    }

    private suspend fun importFileFromUri(uri: Uri): File? = withContext(Dispatchers.IO) {
        try {
            val resolver = appContext.contentResolver
            var displayName = "script.py"
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) displayName = cursor.getString(idx) ?: displayName
                }
            }
            val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val dest = File(TerminalSessionManager.getImportedStorageDir(), safeName)
            dest.parentFile?.mkdirs()
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { out -> input.copyTo(out) }
            }
            dest
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun syncTreeFolderToMount(treeUri: Uri): Int = withContext(Dispatchers.IO) {
        var count = 0
        try {
            val resolver = appContext.contentResolver
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE
            )
            val mountDir = TerminalSessionManager.getImportedStorageDir().apply { mkdirs() }
            resolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                while (cursor.moveToNext() && count < 80) {
                    val docId = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    val mime = cursor.getString(2) ?: ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue
                    val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                    if (ext in listOf("py", "html", "htm", "js", "css", "json", "txt", "sh", "md", "jar", "properties", "env", "cfg")) {
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        val dest = File(mountDir, name.replace(Regex("[^a-zA-Z0-9._-]"), "_"))
                        resolver.openInputStream(docUri)?.use { input ->
                            FileOutputStream(dest).use { out -> input.copyTo(out) }
                            count++
                        }
                    }
                }
            }
        } catch (_: Exception) {
        }
        count
    }
}
