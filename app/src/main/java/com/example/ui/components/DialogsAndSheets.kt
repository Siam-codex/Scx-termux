package com.example.ui.components

import android.annotation.SuppressLint
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.engine.GitAuthRequest
import com.example.engine.NanoEditorSession
import com.example.engine.WorkspaceFileItem
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.ConsoleHeaderBg
import com.example.ui.theme.ConsoleSurface
import com.example.ui.theme.ElevatedSurface
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCrimson
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonCyanDim
import com.example.ui.theme.NeonEmerald
import com.example.ui.theme.NeonEmeraldDim
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun StoragePermissionDialog(
    onAllow: () -> Unit,
    onDeny: () -> Unit,
    onDontAskAgain: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDeny,
        containerColor = ElevatedSurface,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        icon = {
            Icon(
                imageVector = Icons.Rounded.FolderOpen,
                contentDescription = null,
                tint = NeonCyan,
                modifier = Modifier.size(30.dp)
            )
        },
        title = {
            Text(
                text = stringResource(R.string.storage_dialog_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.storage_dialog_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TextButton(
                        onClick = onDontAskAgain,
                        modifier = Modifier.testTag("storage_dont_ask_button")
                    ) {
                        Text(
                            text = stringResource(R.string.storage_dont_ask),
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    TextButton(
                        onClick = onDeny,
                        modifier = Modifier.testTag("storage_deny_button")
                    ) {
                        Text(
                            text = stringResource(R.string.storage_deny),
                            color = NeonCrimson,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Button(
                        onClick = onAllow,
                        colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianBg),
                        modifier = Modifier.testTag("storage_allow_button")
                    ) {
                        Text(stringResource(R.string.storage_allow), fontWeight = FontWeight.Bold)
                    }
                }
            }
        },
        confirmButton = {}
    )
}

@Composable
fun OverlayPermissionDialog(
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ElevatedSurface,
        titleContentColor = TextPrimary,
        textContentColor = TextSecondary,
        title = {
            Text(stringResource(R.string.overlay_dialog_title), style = MaterialTheme.typography.titleMedium)
        },
        text = {
            Text(stringResource(R.string.overlay_dialog_message), style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.overlay_cancel), color = TextSecondary)
            }
        },
        confirmButton = {
            Button(
                onClick = onOpenSettings,
                colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianBg),
                modifier = Modifier.testTag("overlay_grant_button")
            ) {
                Text(stringResource(R.string.overlay_open_settings), fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
fun GitTokenDialog(
    request: GitAuthRequest,
    initialToken: String,
    onSubmit: (token: String, remember: Boolean, publicNoToken: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var tokenInput by remember(request) { mutableStateOf(initialToken) }
    var rememberToken by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = ElevatedSurface,
        icon = { Icon(Icons.Rounded.Key, contentDescription = null, tint = NeonCyan) },
        title = {
            Text(
                text = "${stringResource(R.string.git_dialog_title)} · git ${request.subCommand}",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = stringResource(R.string.git_dialog_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary
                )
                OutlinedTextField(
                    value = tokenInput,
                    onValueChange = { tokenInput = it },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    placeholder = { Text(stringResource(R.string.git_token_hint), color = TextMuted) },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NeonCyan,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("git_token_input")
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { rememberToken = !rememberToken }
                ) {
                    Checkbox(
                        checked = rememberToken,
                        onCheckedChange = { rememberToken = it },
                        colors = CheckboxDefaults.colors(checkedColor = NeonCyan, checkmarkColor = ObsidianBg)
                    )
                    Text("Remember token for this session", style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
                }
            }
        },
        dismissButton = {
            if (request.subCommand != "push") {
                TextButton(
                    onClick = { onSubmit("", false, true) },
                    modifier = Modifier.testTag("git_public_button")
                ) {
                    Text(stringResource(R.string.git_continue_public), color = TextSecondary)
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.overlay_cancel), color = TextSecondary)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSubmit(tokenInput, rememberToken, false) },
                colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianBg),
                modifier = Modifier.testTag("git_run_token_button")
            ) {
                Text(stringResource(R.string.git_continue_with_token), fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
fun FileManagerDialog(
    files: List<WorkspaceFileItem>,
    onPickFile: () -> Unit,
    onMountFolder: () -> Unit,
    onRunFile: (WorkspaceFileItem) -> Unit,
    onEditFile: (WorkspaceFileItem) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = ConsoleSurface,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .fillMaxHeight(0.82f)
                .border(1.2.dp, NeonCyan.copy(alpha = 0.6f), RoundedCornerShape(20.dp))
                .testTag("file_manager_dialog")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ConsoleHeaderBg)
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, tint = NeonCyan)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.file_manager_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_close_dialog), tint = TextSecondary)
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                ) {
                    Button(
                        onClick = onPickFile,
                        colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianBg),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pick_external_file_button")
                    ) {
                        Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.pick_external_file),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OutlinedButton(
                        onClick = onMountFolder,
                        modifier = Modifier.testTag("mount_folder_button")
                    ) {
                        Icon(Icons.Rounded.Folder, contentDescription = null, tint = NeonEmerald, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.mount_external_folder), color = NeonEmerald, fontSize = 12.sp)
                    }
                }

                HorizontalDivider(color = BorderSubtle)

                if (files.isEmpty()) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize().padding(24.dp)
                    ) {
                        Text(
                            text = "Workspace is empty. Create a file with 'nano app.py' or tap Pick File above.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = TextMuted
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(files, key = { it.absolutePath }) { item ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(ElevatedSurface)
                                    .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
                                    .clickable { onRunFile(item) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Icon(
                                    imageVector = when {
                                        item.isDirectory -> Icons.Rounded.Folder
                                        item.extension in listOf("py", "js", "html", "sh") -> Icons.Rounded.Code
                                        else -> Icons.Rounded.Description
                                    },
                                    contentDescription = null,
                                    tint = when {
                                        item.isDirectory -> NeonAmber
                                        item.extension == "py" -> NeonEmerald
                                        item.extension == "js" -> NeonAmber
                                        item.extension == "html" -> NeonCyan
                                        else -> TextSecondary
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (item.isDirectory) "Directory" else "${item.sizeBytes} bytes",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = TextMuted
                                    )
                                }
                                if (!item.isDirectory) {
                                    IconButton(onClick = { onEditFile(item) }) {
                                        Icon(Icons.Rounded.Edit, contentDescription = "Edit in nano", tint = NeonCyan)
                                    }
                                    IconButton(onClick = { onRunFile(item) }) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Run file", tint = NeonEmerald)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Authentic GNU nano editor with Termux extra-keys & Ctrl shortcuts (^O Write Out, ^X Exit,
 * ^K Cut, ^U Paste, ^W Where Is, CTRL modifier, TAB, ESC) docked cleanly above the keyboard!
 */
@Composable
fun NanoEditorDialog(
    session: NanoEditorSession,
    onWriteOut: (filePath: String, content: String) -> Unit,
    onSaveAndClose: (filePath: String, content: String, runAfter: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var editorText by remember(session.filePath) { mutableStateOf(session.content) }
    var lastSavedText by remember(session.filePath) { mutableStateOf(session.content) }
    var statusBanner by remember(session.filePath) { mutableStateOf<String?>(null) }
    var ctrlArmed by remember { mutableStateOf(false) }
    var showSavePromptOnExit by remember { mutableStateOf(false) }
    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var cutBuffer by remember { mutableStateOf("") }

    val isModified = editorText != lastSavedText

    fun handleWriteOut() {
        onWriteOut(session.filePath, editorText)
        lastSavedText = editorText
        val lineCount = if (editorText.isEmpty()) 0 else editorText.lines().size
        statusBanner = "[ Wrote $lineCount line(s) to ${session.fileName} ]"
        showSavePromptOnExit = false
        ctrlArmed = false
    }

    fun handleExitRequest() {
        ctrlArmed = false
        if (isModified) {
            showSavePromptOnExit = true
            statusBanner = "Save modified buffer?"
        } else {
            onDismiss()
        }
    }

    fun handleCutLine() {
        val lines = editorText.lines().toMutableList()
        if (lines.isNotEmpty()) {
            cutBuffer = lines.removeAt(lines.lastIndex)
            editorText = lines.joinToString("\n")
            statusBanner = "[ Cut 1 line ]"
        }
        ctrlArmed = false
    }

    fun handleUncutPaste() {
        if (cutBuffer.isNotEmpty()) {
            editorText = if (editorText.isEmpty()) cutBuffer else "$editorText\n$cutBuffer"
            statusBanner = "[ Uncut 1 line ]"
        }
        ctrlArmed = false
    }

    Dialog(
        onDismissRequest = { handleExitRequest() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            color = ObsidianBg,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth(0.97f)
                .fillMaxHeight(0.92f)
                .imePadding()
                .border(1.5.dp, NeonCyan.copy(alpha = 0.7f), RoundedCornerShape(16.dp))
                .testTag("nano_editor_dialog")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Classic GNU nano top title bar
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ConsoleHeaderBg)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "GNU nano 8.1   ${session.fileName}",
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = NeonCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (isModified) {
                        Text(
                            text = "Modified",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            color = NeonAmber,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                    }
                    TextButton(
                        onClick = { onSaveAndClose(session.filePath, editorText, true) },
                        modifier = Modifier.testTag("nano_run_button")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = NeonEmerald, modifier = Modifier.size(16.dp))
                        Text("Run", color = NeonEmerald, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                }
                HorizontalDivider(color = BorderSubtle)

                // Main VS Code Dark+ syntax-highlighted code editor with live line numbers gutter
                val lineNumbersText = remember(editorText) {
                    val count = editorText.count { it == '\n' } + 1
                    (1..count).joinToString("\n")
                }
                val syntaxVisual = remember(session.fileName) {
                    VsCodeSyntaxTransformation(session.fileName)
                }

                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(ConsoleSurface)
                ) {
                    Text(
                        text = lineNumbersText,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp,
                        lineHeight = 19.sp,
                        color = TextMuted.copy(alpha = 0.6f),
                        modifier = Modifier
                            .background(Color(0xFF090E18))
                            .padding(start = 8.dp, end = 8.dp, top = 16.dp, bottom = 16.dp)
                    )
                    OutlinedTextField(
                        value = editorText,
                        onValueChange = { updated ->
                            if (ctrlArmed && updated.length == editorText.length + 1) {
                                val typed = updated.last().lowercaseChar()
                                when (typed) {
                                    'o' -> {
                                        handleWriteOut()
                                        return@OutlinedTextField
                                    }
                                    'x' -> {
                                        handleExitRequest()
                                        return@OutlinedTextField
                                    }
                                    'k' -> {
                                        handleCutLine()
                                        return@OutlinedTextField
                                    }
                                    'u' -> {
                                        handleUncutPaste()
                                        return@OutlinedTextField
                                    }
                                    'w' -> {
                                        showFindBar = !showFindBar
                                        ctrlArmed = false
                                        return@OutlinedTextField
                                    }
                                }
                                ctrlArmed = false
                            }
                            editorText = updated
                        },
                        visualTransformation = syntaxVisual,
                        textStyle = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = TextPrimary
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            focusedContainerColor = ConsoleSurface,
                            unfocusedContainerColor = ConsoleSurface,
                            cursorColor = NeonCyan
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .testTag("nano_editor_input")
                    )
                }

                // Optional inline Find bar (^W Where Is)
                if (showFindBar) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ElevatedSurface)
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text("Search: ", fontFamily = JetBrainsMonoFontFamily, fontSize = 11.sp, color = NeonCyan)
                        OutlinedTextField(
                            value = findQuery,
                            onValueChange = { q ->
                                findQuery = q
                                val matches = if (q.isEmpty()) 0 else editorText.split(q, ignoreCase = true).size - 1
                                statusBanner = if (q.isEmpty()) null else "[ Found $matches match(es) for '$q' ]"
                            },
                            singleLine = true,
                            textStyle = TextStyle(fontFamily = JetBrainsMonoFontFamily, fontSize = 12.sp, color = TextPrimary),
                            modifier = Modifier.weight(1f).height(46.dp)
                        )
                        IconButton(onClick = { showFindBar = false }) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close find", tint = TextSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                }

                // Classic GNU nano bottom status & Save-on-Exit Y/N/C prompt
                if (showSavePromptOnExit) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF1A2234))
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "Save modified buffer?",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.5.sp,
                            color = NeonAmber,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        NanoKeyPill("Y Yes", NeonEmerald, true) {
                            onSaveAndClose(session.filePath, editorText, false)
                        }
                        NanoKeyPill("N No", NeonCrimson, false) {
                            onDismiss()
                        }
                        NanoKeyPill("^C Cancel", TextSecondary, false) {
                            showSavePromptOnExit = false
                            statusBanner = "[ Cancelled ]"
                        }
                    }
                } else if (statusBanner != null) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF132030))
                            .padding(vertical = 4.dp)
                    ) {
                        Text(
                            text = statusBanner.orEmpty(),
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            color = NeonEmerald
                        )
                    }
                }

                HorizontalDivider(color = BorderSubtle)

                // Termux-style GNU Nano Control Bar docked right above the keyboard!
                Column(
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ConsoleHeaderBg)
                        .padding(horizontal = 8.dp, vertical = 7.dp)
                        .testTag("nano_control_bar")
                ) {
                    // Row 1: Primary GNU Nano shortcuts (^O Write Out, ^X Exit, ^K Cut, ^U Paste, ^W Find)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        NanoShortcutButton("^O", "Write", NeonEmerald, Modifier.testTag("nano_ctrl_o")) {
                            handleWriteOut()
                        }
                        NanoShortcutButton("^X", "Exit", NeonCrimson, Modifier.testTag("nano_ctrl_x")) {
                            handleExitRequest()
                        }
                        NanoShortcutButton("^K", "Cut", NeonCyan, Modifier.testTag("nano_ctrl_k")) {
                            handleCutLine()
                        }
                        NanoShortcutButton("^U", "Paste", NeonCyan, Modifier.testTag("nano_ctrl_u")) {
                            handleUncutPaste()
                        }
                        NanoShortcutButton("^W", "Find", NeonAmber, Modifier.testTag("nano_ctrl_w")) {
                            showFindBar = !showFindBar
                        }
                    }

                    // Row 2: Termux Extra Keys row (ESC, TAB, CTRL toggle, INDENT, NEWLINE)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        NanoKeyPill("CTRL", if (ctrlArmed) NeonCyan else TextSecondary, ctrlArmed) {
                            ctrlArmed = !ctrlArmed
                            statusBanner = if (ctrlArmed) "[ CTRL armed: press O to save, X to exit ]" else null
                        }
                        NanoKeyPill("ESC", TextSecondary, false) {
                            ctrlArmed = false
                            showFindBar = false
                            showSavePromptOnExit = false
                        }
                        NanoKeyPill("TAB", TextSecondary, false) {
                            editorText += "    "
                        }
                        NanoKeyPill("{ }", TextSecondary, false) {
                            editorText += "{}"
                        }
                        NanoKeyPill("( )", TextSecondary, false) {
                            editorText += "()"
                        }
                        NanoKeyPill("\" \"", TextSecondary, false) {
                            editorText += "\"\""
                        }
                        NanoKeyPill("=", TextSecondary, false) {
                            editorText += " = "
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NanoShortcutButton(
    hotkey: String,
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(ElevatedSurface)
            .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
    ) {
        Text(
            text = hotkey,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = ObsidianBg,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(accent)
                .padding(horizontal = 4.dp, vertical = 1.dp)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.5.sp,
            color = TextPrimary
        )
    }
}

@Composable
private fun NanoKeyPill(
    label: String,
    color: Color,
    highlighted: Boolean,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (highlighted) color.copy(alpha = 0.22f) else Color(0xFF151E30))
            .border(1.dp, if (highlighted) color else BorderSubtle, RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
    ) {
        Text(
            text = label,
            fontFamily = JetBrainsMonoFontFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = color
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LocalhostWebViewDialog(
    url: String,
    port: Int,
    shareUrl: String?,
    onSharePort: (Int) -> Unit,
    onDismiss: () -> Unit
) {
    var currentUrl by remember(url) { mutableStateOf(url) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val clipboard = LocalClipboardManager.current
    var copiedShare by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = ConsoleSurface,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.88f)
                .border(1.5.dp, NeonEmerald.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
                .testTag("localhost_webview_dialog")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ConsoleHeaderBg)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Rounded.Language, contentDescription = null, tint = NeonEmerald, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Localhost:$port",
                            style = MaterialTheme.typography.labelMedium,
                            color = NeonEmerald,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = currentUrl,
                            style = MaterialTheme.typography.labelSmall,
                            color = TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(onClick = { onSharePort(port) }) {
                        Icon(Icons.Rounded.Share, contentDescription = "Share port on LAN", tint = NeonEmerald)
                    }
                    IconButton(onClick = { webViewRef?.reload() }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.cd_reload_webview), tint = NeonCyan)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.cd_close_dialog), tint = TextSecondary)
                    }
                }

                if (!shareUrl.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(NeonEmeraldDim)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "LAN Share: $shareUrl",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 11.sp,
                            color = NeonEmerald,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(shareUrl))
                                copiedShare = true
                            }
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = NeonCyan, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (copiedShare) "Copied" else "Copy", color = NeonCyan, fontSize = 11.sp)
                        }
                    }
                }

                HorizontalDivider(color = BorderSubtle)

                AndroidView(
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.allowFileAccess = false
                            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            webChromeClient = WebChromeClient()
                            webViewClient = object : WebViewClient() {
                                private fun isAllowedLocalUrl(target: String): Boolean {
                                    return target.startsWith("http://127.0.0.1") ||
                                        target.startsWith("http://localhost") ||
                                        (shareUrl != null && target.startsWith(shareUrl.substringBeforeLast(":")))
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val target = request?.url?.toString().orEmpty()
                                    if (isAllowedLocalUrl(target)) {
                                        currentUrl = target
                                        return false
                                    }
                                    return true
                                }

                                @Deprecated("Deprecated in API 24; required for Android 6.0.1 API 23 compatibility")
                                @Suppress("DEPRECATION")
                                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                                    val target = url.orEmpty()
                                    if (isAllowedLocalUrl(target)) {
                                        currentUrl = target
                                        return false
                                    }
                                    return true
                                }

                                override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                                    if (!loadedUrl.isNullOrBlank()) currentUrl = loadedUrl
                                }
                            }
                            loadUrl(url)
                            webViewRef = this
                        }
                    },
                    update = { view ->
                        if (view.url == null) view.loadUrl(url)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            }
        }
    }
}
