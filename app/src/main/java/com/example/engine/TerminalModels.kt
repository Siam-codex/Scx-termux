package com.example.engine

import java.util.concurrent.atomic.AtomicLong

private val lineIdGenerator = AtomicLong(1L)

enum class LogLevel {
    DEFAULT,
    COMMAND,
    SUCCESS,
    INFO,
    WARN,
    ERROR,
    ACCENT,
    SYSTEM
}

enum class SessionStatus {
    READY,
    STARTING,
    RUNNING,
    STOPPED
}

data class ConsoleLine(
    val id: Long = lineIdGenerator.getAndIncrement(),
    val timestamp: String,
    val text: String,
    val level: LogLevel = LogLevel.DEFAULT,
    val showTimestamp: Boolean = false
)

data class DetectedServer(
    val port: Int,
    val url: String = "http://127.0.0.1:$port",
    val shareUrl: String? = null,
    val label: String = "Localhost:$port",
    val detectedAtMs: Long = System.currentTimeMillis()
)

data class GitAuthRequest(
    val sessionId: Int,
    val fullCommand: String,
    val subCommand: String,
    val repoUrl: String?
)

data class NanoEditorSession(
    val sessionId: Int,
    val filePath: String,
    val fileName: String,
    val content: String
)

data class WorkspaceFileItem(
    val name: String,
    val absolutePath: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val extension: String
)

enum class StoragePromptReason {
    OPEN_FILE_BUTTON,
    FILE_MANAGER_BUTTON,
    TERMUX_SETUP_STORAGE,
    COMMAND_STORAGE_ACCESS
}

data class PendingStorageAction(
    val reason: StoragePromptReason,
    val pendingCommand: String? = null
)

data class PackageCompatibilityEntry(
    val packageName: String,
    val latestVersion: String,
    val minApiForLatest: Int,
    val fallbackVersions: List<String>,
    val description: String
)

data class SessionSummary(
    val id: Int,
    val title: String,
    val currentDirectory: String,
    val isOnline: Boolean,
    val runningLabel: String?,
    val activePort: Int?
)

data class TerminalEngineState(
    val activeSessionId: Int = 1,
    val activeSessionTitle: String = "Session 1",
    val sessions: List<SessionSummary> = emptyList(),
    val status: SessionStatus = SessionStatus.READY,
    val isFileOrProcessOnline: Boolean = false,
    val runningProcessLabel: String? = null,
    val detectedMainCommand: String? = null,
    val elapsedSeconds: Long = 0L,
    val currentDirectory: String = "",
    val consoleLines: List<ConsoleLine> = emptyList(),
    val activeLocalhost: DetectedServer? = null,
    val lastDetectedLocalhost: DetectedServer? = null,
    val isAwaitingStdin: Boolean = false,
    val stdinPrompt: String? = null,
    val lastExecutedCommand: String? = null,
    val commandHistory: List<String> = emptyList()
)
