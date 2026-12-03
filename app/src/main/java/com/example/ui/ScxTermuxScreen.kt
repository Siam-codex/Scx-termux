package com.example.ui

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.engine.SessionStatus
import com.example.engine.SessionSummary
import com.example.service.TermuxSessionService
import com.example.ui.components.FileManagerDialog
import com.example.ui.components.GitTokenDialog
import com.example.ui.components.LiveConsoleCard
import com.example.ui.components.LocalhostWebViewDialog
import com.example.ui.components.NanoEditorDialog
import com.example.ui.components.OverlayPermissionDialog
import com.example.ui.components.ScxTermuxLogo
import com.example.ui.components.StoragePermissionDialog
import com.example.ui.components.cyberMeshBackground
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.ConsoleHeaderBg
import com.example.ui.theme.ConsoleSurface
import com.example.ui.theme.ElevatedSurface
import com.example.ui.theme.InputBarBg
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCrimson
import com.example.ui.theme.NeonCrimsonDim
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonCyanDim
import com.example.ui.theme.NeonEmerald
import com.example.ui.theme.NeonEmeraldDim
import com.example.ui.theme.NeonViolet
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun ScxTermuxScreen(
    viewModel: TerminalViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val drawerScope = rememberCoroutineScope()

    // Android 13+ notification permission so Termux persistent notification (EXIT / WAKELOCK) displays
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        TermuxSessionService.start(context)
    }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            TermuxSessionService.start(context)
        }
    }

    val openFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> viewModel.onSystemFilePicked(uri) }

    val openFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri -> viewModel.onSystemFolderPicked(treeUri) }

    val runtimeStoragePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants.values.any { it }
        viewModel.onSystemStoragePermissionResult(granted)
    }

    val allFilesSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            true
        }
        viewModel.onSystemStoragePermissionResult(granted)
    }

    val overlaySettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { viewModel.onOverlayPermissionReturned() }

    LaunchedEffect(uiState.shouldLaunchSystemFilePicker) {
        if (uiState.shouldLaunchSystemFilePicker) {
            viewModel.consumeSystemFilePickerTrigger()
            openFileLauncher.launch(arrayOf("*/*"))
        }
    }

    LaunchedEffect(uiState.shouldLaunchSystemFolderPicker) {
        if (uiState.shouldLaunchSystemFolderPicker) {
            viewModel.consumeSystemFolderPickerTrigger()
            openFolderLauncher.launch(null)
        }
    }

    LaunchedEffect(uiState.shouldRequestRuntimeStoragePermission) {
        if (uiState.shouldRequestRuntimeStoragePermission) {
            viewModel.consumeRuntimeStoragePermissionTrigger()
            runtimeStoragePermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                )
            )
        }
    }

    LaunchedEffect(uiState.shouldOpenAllFilesAccessSettings) {
        if (uiState.shouldOpenAllFilesAccessSettings) {
            viewModel.consumeAllFilesAccessSettingsTrigger()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    )
                    allFilesSettingsLauncher.launch(intent)
                } catch (_: Exception) {
                    val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                    allFilesSettingsLauncher.launch(fallback)
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // Left-edge swipe-to-middle real Termux Sessions Navigation Drawer
        ModalNavigationDrawer(
            drawerState = drawerState,
            gesturesEnabled = !uiState.isBooting,
            drawerContent = {
                SessionsDrawerSheet(
                    sessions = uiState.engine.sessions,
                    activeSessionId = uiState.engine.activeSessionId,
                    isWakeLockHeld = uiState.isWakeLockHeld,
                    onSelectSession = { id ->
                        viewModel.onSelectSession(id)
                        drawerScope.launch { drawerState.close() }
                    },
                    onDeleteSession = { id -> viewModel.onDeleteSession(id) },
                    onCreateNewSession = {
                        viewModel.onCreateNewSession()
                        drawerScope.launch { drawerState.close() }
                    },
                    onToggleWakeLock = viewModel::onToggleWakeLock,
                    onExitApp = viewModel::onExitAppRequested
                )
            }
        ) {
            Box(
                contentAlignment = Alignment.TopCenter,
                modifier = Modifier
                    .fillMaxSize()
                    .cyberMeshBackground()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 840.dp)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // 1. TOP BAR: Termux Logo + SCX TERMUX + Status + File Manager + Floating Window
                    TopStatusHeader(
                        status = uiState.engine.status,
                        isOnline = uiState.engine.isFileOrProcessOnline,
                        elapsedSeconds = uiState.engine.elapsedSeconds,
                        isFloatingActive = uiState.isFloatingOverlayActive,
                        onLogoClick = { drawerScope.launch { drawerState.open() } },
                        onOpenFilesClick = viewModel::onOpenFileManagerTapped,
                        onFloatingToggleClick = viewModel::onFloatingOverlayToggleClicked
                    )

                    // 2. MAIN LIVE CONSOLE WITH NEON GRADIENT BORDER + "+" NEW SESSION BUTTON
                    LiveConsoleCard(
                        sessionTitle = uiState.engine.activeSessionTitle,
                        sessionCount = uiState.engine.sessions.size,
                        lines = uiState.engine.consoleLines,
                        isOnline = uiState.engine.isFileOrProcessOnline,
                        activeLocalhost = uiState.engine.activeLocalhost,
                        onOpenSessionsDrawer = { drawerScope.launch { drawerState.open() } },
                        onCreateNewSession = viewModel::onCreateNewSession,
                        onOpenLocalhost = viewModel::onOpenLocalhostClicked,
                        onShareLocalhost = viewModel::onShareLocalhostClicked,
                        onDismissLocalhost = viewModel::onDismissLocalhostBanner,
                        modifier = Modifier.weight(1f)
                    )

                    // 3. DIRECTORY-AWARE START / STOP / RESTART BUTTONS
                    ControlActionRow(
                        isRunning = uiState.engine.isFileOrProcessOnline,
                        detectedMainCommand = uiState.engine.detectedMainCommand,
                        onStart = viewModel::onStartClicked,
                        onStop = viewModel::onStopClicked,
                        onRestart = viewModel::onRestartClicked
                    )

                    // 4. TERMUX MAIN TERMINAL CONTROL & EXTRA KEYS BAR (CTRL, ^C, ESC, TAB, ↑, ↓, ^L, /, -, |, ~)
                    TerminalControlKeysBar(
                        ctrlArmed = uiState.mainCtrlArmed,
                        onToggleCtrl = viewModel::toggleMainCtrl,
                        onCtrlC = { viewModel.onSendCtrlKey('c') },
                        onCtrlL = { viewModel.onSendCtrlKey('l') },
                        onEsc = viewModel::onEscKeyPressed,
                        onTab = viewModel::onTabComplete,
                        onUp = viewModel::recallPreviousCommand,
                        onDown = viewModel::recallNextCommand,
                        onInsertText = viewModel::onInsertExtraKey
                    )

                    // 5. BOTTOM COMMAND INPUT: "$ Enter command..." + Send [>]
                    CommandInputBar(
                        value = uiState.commandInput,
                        isAwaitingStdin = uiState.engine.isAwaitingStdin,
                        stdinPrompt = uiState.engine.stdinPrompt,
                        ctrlArmed = uiState.mainCtrlArmed,
                        onValueChange = viewModel::onCommandInputChange,
                        onRecallHistory = viewModel::recallPreviousCommand,
                        onSend = { viewModel.submitCommand() }
                    )
                }
            }
        }

        // Animated Dark Neon Boot Loading Screen on App Open
        AnimatedVisibility(
            visible = uiState.isBooting,
            exit = fadeOut(animationSpec = tween(360))
        ) {
            ScxBootLoadingScreen(
                progress = uiState.bootProgress,
                statusLine = uiState.bootStatusLine
            )
        }
    }

    // --- MODALS & DIALOGS ---

    if (uiState.showStoragePermissionDialog) {
        StoragePermissionDialog(
            onGrantFullStorage = viewModel::onGrantFullStorageClicked,
            onPickFolder = viewModel::onPickFolderFallbackClicked,
            onDeny = viewModel::onStorageDenyClicked
        )
    }

    if (uiState.showFileManagerDialog) {
        FileManagerDialog(
            files = uiState.workspaceFiles,
            onPickFile = {
                viewModel.dismissFileManager()
                openFileLauncher.launch(arrayOf("*/*"))
            },
            onMountFolder = {
                viewModel.dismissFileManager()
                openFolderLauncher.launch(null)
            },
            onRunFile = viewModel::onRunWorkspaceItem,
            onEditFile = viewModel::onEditWorkspaceItem,
            onDismiss = viewModel::dismissFileManager
        )
    }

    uiState.gitAuthRequest?.let { req ->
        GitTokenDialog(
            request = req,
            initialToken = uiState.savedGitToken,
            onSubmit = viewModel::onSubmitGitToken,
            onDismiss = viewModel::onDismissGitDialog
        )
    }

    uiState.nanoSession?.let { session ->
        NanoEditorDialog(
            session = session,
            onWriteOut = viewModel::onWriteNano,
            onSaveAndClose = viewModel::onSaveAndCloseNano,
            onDismiss = viewModel::onDismissNano
        )
    }

    uiState.webViewTarget?.let { target ->
        LocalhostWebViewDialog(
            url = target.url,
            port = target.port,
            shareUrl = target.shareUrl,
            onSharePort = viewModel::onShareLocalhostClicked,
            onDismiss = viewModel::onDismissWebView
        )
    }

    if (uiState.showOverlayPermissionDialog) {
        OverlayPermissionDialog(
            onOpenSettings = {
                viewModel.dismissOverlayPermissionDialog()
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                )
                overlaySettingsLauncher.launch(intent)
            },
            onDismiss = viewModel::dismissOverlayPermissionDialog
        )
    }
}

@Composable
private fun ScxBootLoadingScreen(
    progress: Float,
    statusLine: String
) {
    val animatedProgress by animateFloatAsState(
        targetValue = progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "boot_progress"
    )
    val pulseTransition = rememberInfiniteTransition(label = "boot_pulse")
    val pulseScale by pulseTransition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_scale"
    )
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .cyberMeshBackground()
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("boot_loading_screen")
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .widthIn(max = 320.dp)
                .padding(horizontal = 24.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier = Modifier
                        .size(106.dp)
                        .scale(pulseScale)
                        .alpha(pulseAlpha)
                        .clip(CircleShape)
                        .border(
                            width = 2.dp,
                            brush = Brush.sweepGradient(listOf(NeonCyan, NeonViolet, NeonEmerald, NeonCyan)),
                            shape = CircleShape
                        )
                )
                ScxTermuxLogo(size = 76.dp)
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = stringResource(R.string.brand_header),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = TextPrimary,
                    letterSpacing = 2.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.loading_subtitle),
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 11.sp,
                    color = NeonCyan,
                    letterSpacing = 1.4.sp
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Glowing Neon Progress Bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(ElevatedSurface)
                    .border(1.dp, BorderSubtle, RoundedCornerShape(999.dp))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedProgress.coerceAtLeast(0.06f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(Brush.horizontalGradient(listOf(NeonCyan, NeonViolet, NeonEmerald)))
                )
            }

            Text(
                text = statusLine,
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 11.5.sp,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TerminalControlKeysBar(
    ctrlArmed: Boolean,
    onToggleCtrl: () -> Unit,
    onCtrlC: () -> Unit,
    onCtrlL: () -> Unit,
    onEsc: () -> Unit,
    onTab: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onInsertText: (String) -> Unit
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .testTag("terminal_control_keys_bar")
    ) {
        TerminalKeyChip(
            label = if (ctrlArmed) "CTRL ●" else "CTRL",
            color = if (ctrlArmed) NeonCyan else TextPrimary,
            highlighted = ctrlArmed,
            onClick = onToggleCtrl,
            modifier = Modifier.testTag("terminal_ctrl_button")
        )
        TerminalKeyChip(
            label = "^C",
            color = NeonCrimson,
            highlighted = false,
            onClick = onCtrlC,
            modifier = Modifier.testTag("terminal_ctrl_c_button")
        )
        TerminalKeyChip(
            label = "ESC",
            color = TextSecondary,
            highlighted = false,
            onClick = onEsc
        )
        TerminalKeyChip(
            label = "TAB",
            color = NeonEmerald,
            highlighted = false,
            onClick = onTab,
            modifier = Modifier.testTag("terminal_tab_button")
        )
        TerminalKeyChip(
            label = "↑",
            color = NeonCyan,
            highlighted = false,
            onClick = onUp
        )
        TerminalKeyChip(
            label = "↓",
            color = NeonCyan,
            highlighted = false,
            onClick = onDown
        )
        TerminalKeyChip(
            label = "^L",
            color = NeonAmber,
            highlighted = false,
            onClick = onCtrlL
        )
        TerminalKeyChip(label = "/", color = TextSecondary, highlighted = false, onClick = { onInsertText("/") })
        TerminalKeyChip(label = "-", color = TextSecondary, highlighted = false, onClick = { onInsertText("-") })
        TerminalKeyChip(label = "|", color = TextSecondary, highlighted = false, onClick = { onInsertText(" | ") })
        TerminalKeyChip(label = "~", color = TextSecondary, highlighted = false, onClick = { onInsertText("~/") })
        TerminalKeyChip(label = "&&", color = TextSecondary, highlighted = false, onClick = { onInsertText(" && ") })
    }
}

@Composable
private fun TerminalKeyChip(
    label: String,
    color: Color,
    highlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (highlighted) color.copy(alpha = 0.24f) else ConsoleHeaderBg)
            .border(
                width = 1.dp,
                color = if (highlighted) color else BorderSubtle,
                shape = RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp)
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

@Composable
private fun SessionsDrawerSheet(
    sessions: List<SessionSummary>,
    activeSessionId: Int,
    isWakeLockHeld: Boolean,
    onSelectSession: (Int) -> Unit,
    onDeleteSession: (Int) -> Unit,
    onCreateNewSession: () -> Unit,
    onToggleWakeLock: () -> Unit,
    onExitApp: () -> Unit
) {
    ModalDrawerSheet(
        drawerContainerColor = ConsoleSurface,
        drawerContentColor = TextPrimary,
        modifier = Modifier
            .width(292.dp)
            .fillMaxHeight()
            .testTag("sessions_navigation_drawer")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ConsoleHeaderBg)
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                ScxTermuxLogo(size = 32.dp)
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SCX TERMUX",
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "${sessions.size} active session(s)",
                        style = MaterialTheme.typography.labelSmall,
                        color = NeonCyan
                    )
                }
            }

            HorizontalDivider(color = BorderSubtle)

            LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                items(sessions, key = { it.id }) { session ->
                    val isSelected = session.id == activeSessionId
                    val borderColor = if (isSelected) NeonCyan else BorderSubtle
                    val bgColor = if (isSelected) NeonCyanDim.copy(alpha = 0.55f) else ElevatedSurface
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(bgColor)
                            .border(1.2.dp, borderColor, RoundedCornerShape(12.dp))
                            .clickable { onSelectSession(session.id) }
                            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
                            .testTag("drawer_session_item_${session.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Terminal,
                            contentDescription = null,
                            tint = if (session.isOnline) NeonEmerald else NeonCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = session.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimary,
                                    maxLines = 1
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (session.isOnline) NeonEmerald else NeonCrimson)
                                )
                            }
                            Text(
                                text = session.runningLabel ?: session.currentDirectory,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (session.isOnline) NeonEmerald else TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = { onDeleteSession(session.id) },
                            modifier = Modifier
                                .size(36.dp)
                                .testTag("delete_session_${session.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete ${session.title}",
                                tint = NeonCrimson,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = BorderSubtle)

            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(12.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = onToggleWakeLock,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = if (isWakeLockHeld) NeonEmerald else NeonAmber,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isWakeLockHeld) "UNLOCK" else "WAKELOCK",
                            color = if (isWakeLockHeld) NeonEmerald else NeonAmber,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                    OutlinedButton(
                        onClick = onExitApp,
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PowerSettingsNew,
                            contentDescription = "Exit SCX Termux",
                            tint = NeonCrimson,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "EXIT",
                            color = NeonCrimson,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Button(
                    onClick = onCreateNewSession,
                    colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianBg),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("drawer_new_session_button")
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("NEW SESSION", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun TopStatusHeader(
    status: SessionStatus,
    isOnline: Boolean,
    elapsedSeconds: Long,
    isFloatingActive: Boolean,
    onLogoClick: () -> Unit,
    onOpenFilesClick: () -> Unit,
    onFloatingToggleClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
    ) {
        ScxTermuxLogo(
            size = 38.dp,
            contentDescriptionText = stringResource(R.string.cd_app_logo),
            modifier = Modifier.clickable(onClick = onLogoClick)
        )

        Spacer(modifier = Modifier.width(10.dp))

        Text(
            text = stringResource(R.string.brand_header),
            style = MaterialTheme.typography.titleLarge,
            color = TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.width(8.dp))

        val (dotColor, bgColor, labelText) = when {
            isOnline -> {
                val mins = elapsedSeconds / 60
                val secs = elapsedSeconds % 60
                val formatted = String.format(Locale.US, "%02d:%02d", mins, secs)
                Triple(NeonEmerald, NeonEmeraldDim, "${stringResource(R.string.status_running)} · $formatted")
            }
            status == SessionStatus.STARTING -> Triple(NeonAmber, Color(0xFF28200A), stringResource(R.string.status_starting))
            status == SessionStatus.STOPPED -> Triple(NeonCrimson, NeonCrimsonDim, stringResource(R.string.status_stopped))
            else -> Triple(NeonCyan, NeonCyanDim, stringResource(R.string.status_ready))
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(bgColor)
                .border(1.dp, dotColor.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .testTag("top_status_pill")
        ) {
            Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(dotColor))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = labelText,
                style = MaterialTheme.typography.labelSmall,
                color = dotColor,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }

        Spacer(modifier = Modifier.weight(1f))

        IconButton(
            onClick = onOpenFilesClick,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(10.dp))
                .background(ElevatedSurface)
                .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
                .size(40.dp)
                .testTag("open_file_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = stringResource(R.string.cd_open_files),
                tint = NeonCyan,
                modifier = Modifier.size(20.dp)
            )
        }

        Spacer(modifier = Modifier.width(6.dp))

        IconButton(
            onClick = onFloatingToggleClick,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(10.dp))
                .background(if (isFloatingActive) NeonCyanDim else ElevatedSurface)
                .border(1.dp, if (isFloatingActive) NeonCyan else BorderSubtle, RoundedCornerShape(10.dp))
                .size(40.dp)
                .testTag("floating_window_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.PictureInPictureAlt,
                contentDescription = stringResource(R.string.cd_floating_window),
                tint = if (isFloatingActive) NeonCyan else TextSecondary,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun ControlActionRow(
    isRunning: Boolean,
    detectedMainCommand: String?,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit
) {
    val startSubtitle = detectedMainCommand?.substringAfter(" ")?.trim('"')
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        ConsoleControlButton(
            label = stringResource(R.string.action_start),
            subtitle = if (!isRunning) startSubtitle else null,
            icon = Icons.Rounded.PlayArrow,
            accentColor = NeonEmerald,
            fillColor = NeonEmeraldDim,
            active = !isRunning,
            onClick = onStart,
            modifier = Modifier.weight(1f).testTag("start_button")
        )
        ConsoleControlButton(
            label = stringResource(R.string.action_stop),
            subtitle = null,
            icon = Icons.Rounded.Stop,
            accentColor = NeonCrimson,
            fillColor = NeonCrimsonDim,
            active = isRunning,
            onClick = onStop,
            modifier = Modifier.weight(1f).testTag("stop_button")
        )
        ConsoleControlButton(
            label = stringResource(R.string.action_restart),
            subtitle = null,
            icon = Icons.Rounded.Refresh,
            accentColor = NeonCyan,
            fillColor = NeonCyanDim,
            active = true,
            onClick = onRestart,
            modifier = Modifier.weight(1f).testTag("restart_button")
        )
    }
}

@Composable
private fun ConsoleControlButton(
    label: String,
    subtitle: String?,
    icon: ImageVector,
    accentColor: Color,
    fillColor: Color,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shape = RoundedCornerShape(999.dp)
    val contentAlpha = if (active) 1f else 0.45f

    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .height(48.dp)
            .clip(shape)
            .background(fillColor.copy(alpha = if (active) 0.95f else 0.45f))
            .border(1.3.dp, accentColor.copy(alpha = if (active) 0.85f else 0.25f), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accentColor.copy(alpha = contentAlpha),
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = accentColor.copy(alpha = contentAlpha),
                maxLines = 1
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 9.sp,
                    color = accentColor.copy(alpha = 0.82f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CommandInputBar(
    value: String,
    isAwaitingStdin: Boolean,
    stdinPrompt: String?,
    ctrlArmed: Boolean,
    onValueChange: (String) -> Unit,
    onRecallHistory: () -> Unit,
    onSend: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        val pillShape = RoundedCornerShape(16.dp)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .height(50.dp)
                .clip(pillShape)
                .background(InputBarBg)
                .border(
                    width = 1.2.dp,
                    color = when {
                        ctrlArmed -> NeonCyan
                        isAwaitingStdin -> NeonEmerald
                        else -> BorderSubtle
                    },
                    shape = pillShape
                )
                .padding(horizontal = 12.dp)
        ) {
            Text(
                text = when {
                    ctrlArmed -> "^"
                    isAwaitingStdin -> ">"
                    else -> "$"
                },
                fontFamily = JetBrainsMonoFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = if (isAwaitingStdin) NeonEmerald else NeonCyan
            )
            Spacer(modifier = Modifier.width(8.dp))

            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier.weight(1f)
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = when {
                            ctrlArmed -> "CTRL armed: press C, L, D, or Z..."
                            stdinPrompt != null -> stdinPrompt
                            else -> stringResource(R.string.input_placeholder)
                        },
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 13.sp,
                        color = if (ctrlArmed) NeonCyan else TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 14.sp,
                        color = TextPrimary
                    ),
                    cursorBrush = SolidColor(NeonCyan),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSend() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("command_input_field")
                )
            }

            IconButton(
                onClick = onRecallHistory,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("command_history_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = "Previous command",
                    tint = TextMuted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(50.dp)
                .shadow(elevation = 10.dp, shape = CircleShape, ambientColor = NeonCyan, spotColor = NeonCyan)
                .clip(CircleShape)
                .background(Brush.linearGradient(colors = listOf(NeonCyan, Color(0xFF00B8D4))))
                .clickable(onClick = onSend)
                .testTag("send_command_button")
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Send,
                contentDescription = stringResource(R.string.cd_send_command),
                tint = ObsidianBg,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
