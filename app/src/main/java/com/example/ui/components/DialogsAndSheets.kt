package com.example.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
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
import androidx.compose.material.icons.rounded.Save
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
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
    onGrantFullStorage: () -> Unit,
    onPickFolder: () -> Unit,
    onDeny: () -> Unit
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
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onGrantFullStorage,
                        colors = ButtonDefaults.buttonColors(containerColor = NeonCyan, contentColor = ObsidianBg),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("storage_allow_button")
                    ) {
                        Text(stringResource(R.string.storage_allow), fontWeight = FontWeight.Bold)
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedButton(
                            onClick = onPickFolder,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("storage_pick_folder_button")
                        ) {
                            Text(
                                text = stringResource(R.string.storage_pick_folder),
                                color = NeonEmerald,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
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
 * Crash-free GNU nano editor featuring:
 * - Prominent top Save + Run + Close buttons
 * - Crash-proof TextFieldValue cursor tracking & CTRL shortcut handling (soft keyboard + hardware keyboard + direct chips)
 * - Synchronized scrolling line-number gutter + VS Code syntax highlighting
 */
@Composable
fun NanoEditorDialog(
    session: NanoEditorSession,
    onWriteOut: (filePath: String, content: String) -> Unit,
    onSaveAndClose: (filePath: String, content: String, runAfter: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    var editorValue by remember(session.filePath) {
        mutableStateOf(TextFieldValue(text = session.content, selection = TextRange(session.content.length)))
    }
    var lastSavedText by remember(session.filePath) { mutableStateOf(session.content) }
    var statusBanner by remember(session.filePath) { mutableStateOf<String?>(null) }
    var ctrlArmed by remember { mutableStateOf(false) }
    var showSavePromptOnExit by remember { mutableStateOf(false) }
    var showFindBar by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var cutBuffer by remember { mutableStateOf("") }

    val clipboard = LocalClipboardManager.current
    val verticalScrollState = rememberScrollState()
    val isModified = editorValue.text != lastSavedText

    fun insertAtCursor(snippet: String, cursorBackOffset: Int = 0) {
        val text = editorValue.text
        val start = editorValue.selection.min.coerceIn(0, text.length)
        val end = editorValue.selection.max.coerceIn(start, text.length)
        val newText = text.substring(0, start) + snippet + text.substring(end)
        val newCursor = (start + snippet.length - cursorBackOffset).coerceIn(0, newText.length)
        editorValue = TextFieldValue(newText, TextRange(newCursor))
    }

    fun handleWriteOut() {
        onWriteOut(session.filePath, editorValue.text)
        lastSavedText = editorValue.text
        val lineCount = if (editorValue.text.isEmpty()) 0 else editorValue.text.lines().size
        statusBanner = "[ Saved $lineCount line(s) to ${session.fileName} ]"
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
        val text = editorValue.text
        if (text.isEmpty()) {
            ctrlArmed = false
            return
        }
        val cursor = editorValue.selection.start.coerceIn(0, text.length)
        val lineStart = text.lastIndexOf('\n', (cursor - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', cursor).let { if (it < 0) text.length else it + 1 }
        cutBuffer = text.substring(lineStart, lineEnd).trimEnd('\n')
        val updated = text.removeRange(lineStart, lineEnd)
        val newCursor = lineStart.coerceIn(0, updated.length)
        editorValue = TextFieldValue(updated, TextRange(newCursor))
        statusBanner = "[ Cut 1 line ]"
        ctrlArmed = false
    }

    fun handleUncutPaste() {
        val toPaste = cutBuffer.ifEmpty { clipboard.getText()?.text.orEmpty() }
        if (toPaste.isNotEmpty()) {
            insertAtCursor(if (editorValue.text.isEmpty() || editorValue.text.endsWith("\n")) toPaste else "\n$toPaste")
            statusBanner = "[ Pasted ]"
        }
        ctrlArmed = false
    }

    fun handleCtrlShortcut(keyChar: Char): Boolean {
        ctrlArmed = false
        return when (keyChar.lowercaseChar()) {
            'o', 's' -> {
                handleWriteOut()
                true
            }
            'x' -> {
                handleExitRequest()
                true
            }
            'k' -> {
                handleCutLine()
                true
            }
            'u', 'v' -> {
                handleUncutPaste()
                true
            }
            'w', 'f' -> {
                showFindBar = !showFindBar
                true
            }
            'a' -> {
                editorValue = editorValue.copy(selection = TextRange(0, editorValue.text.length))
                statusBanner = "[ Selected all ]"
                true
            }
            'c' -> {
                val sel = editorValue.selection
                val copied = if (!sel.collapsed) {
                    editorValue.text.substring(sel.min.coerceIn(0, editorValue.text.length), sel.max.coerceIn(0, editorValue.text.length))
                } else {
                    editorValue.text
                }
                clipboard.setText(AnnotatedString(copied))
                statusBanner = "[ Copied to clipboard ]"
                true
            }
            else -> false
        }
    }

    Dialog(
        onDismissRequest = { handleExitRequest() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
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
                // Top GNU nano bar with prominent SAVE + RUN + CLOSE buttons
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ConsoleHeaderBg)
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "GNU nano · ${session.fileName}",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = NeonCyan,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (isModified) {
                            Text(
                                text = "● Modified",
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 10.sp,
                                color = NeonAmber
                            )
                        }
                    }

                    // Prominent Top SAVE Button
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isModified) NeonCyan else NeonCyanDim)
                            .border(1.dp, NeonCyan, RoundedCornerShape(8.dp))
                            .clickable { handleWriteOut() }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .testTag("nano_top_save_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Save,
                            contentDescription = "Save file",
                            tint = if (isModified) ObsidianBg else NeonCyan,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = stringResource(R.string.nano_save),
                            color = if (isModified) ObsidianBg else NeonCyan,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }

                    // Top RUN Button
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(NeonEmeraldDim)
                            .border(1.dp, NeonEmerald.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
                            .clickable { onSaveAndClose(session.filePath, editorValue.text, true) }
                            .padding(horizontal = 9.dp, vertical = 6.dp)
                            .testTag("nano_run_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = "Save and run",
                            tint = NeonEmerald,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                        Text(
                            text = stringResource(R.string.nano_run),
                            color = NeonEmerald,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }

                    // Close Button
                    IconButton(
                        onClick = { handleExitRequest() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Exit nano",
                            tint = TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                HorizontalDivider(color = BorderSubtle)

                // Main VS Code Dark+ syntax-highlighted code editor with synchronized scrolling gutter
                val lineNumbersText = remember(editorValue.text) {
                    val count = (editorValue.text.count { it == '\n' } + 1).coerceAtLeast(1)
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
                        .verticalScroll(verticalScrollState)
                ) {
                    Text(
                        text = lineNumbersText,
                        fontFamily = JetBrainsMonoFontFamily,
                        fontSize = 12.sp,
                        lineHeight = 19.sp,
                        color = TextMuted.copy(alpha = 0.6f),
                        modifier = Modifier
                            .background(Color(0xFF090E18))
                            .padding(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)
                    )
                    BasicTextField(
                        value = editorValue,
                        onValueChange = { updated ->
                            if (ctrlArmed && updated.text.length == editorValue.text.length + 1) {
                                val insertIdx = (updated.selection.start - 1).coerceIn(0, updated.text.lastIndex)
                                val typed = updated.text[insertIdx]
                                if (handleCtrlShortcut(typed)) {
                                    return@BasicTextField
                                }
                                ctrlArmed = false
                            }
                            editorValue = updated
                        },
                        visualTransformation = syntaxVisual,
                        cursorBrush = SolidColor(NeonCyan),
                        textStyle = TextStyle(
                            fontFamily = JetBrainsMonoFontFamily,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = TextPrimary
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 10.dp, vertical = 12.dp)
                            .onPreviewKeyEvent { keyEvent ->
                                if (keyEvent.type == KeyEventType.KeyDown && keyEvent.isCtrlPressed) {
                                    when (keyEvent.key) {
                                        Key.O, Key.S -> handleCtrlShortcut('o')
                                        Key.X -> handleCtrlShortcut('x')
                                        Key.K -> handleCtrlShortcut('k')
                                        Key.U -> handleCtrlShortcut('u')
                                        Key.W, Key.F -> handleCtrlShortcut('w')
                                        Key.A -> handleCtrlShortcut('a')
                                        else -> false
                                    }
                                } else {
                                    false
                                }
                            }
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
                                val matches = if (q.isEmpty()) 0 else editorValue.text.split(q, ignoreCase = true).size - 1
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
                            onSaveAndClose(session.filePath, editorValue.text, false)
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
                            color = if (ctrlArmed) NeonCyan else NeonEmerald
                        )
                    }
                }

                HorizontalDivider(color = BorderSubtle)

                // Termux-style GNU Nano Control Bar docked right above the keyboard
                Column(
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ConsoleHeaderBg)
                        .padding(horizontal = 8.dp, vertical = 7.dp)
                        .testTag("nano_control_bar")
                ) {
                    // Row 1: Primary GNU Nano shortcuts
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        NanoShortcutButton("^O", "Save", NeonEmerald, Modifier.testTag("nano_ctrl_o")) {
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
                        NanoShortcutButton("^A", "All", TextSecondary, Modifier.testTag("nano_ctrl_a")) {
                            handleCtrlShortcut('a')
                        }
                    }

                    // Row 2: Termux Extra Keys (CTRL toggle + quick symbols)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        NanoKeyPill(
                            label = if (ctrlArmed) "CTRL ●" else "CTRL",
                            color = if (ctrlArmed) NeonCyan else TextSecondary,
                            highlighted = ctrlArmed
                        ) {
                            ctrlArmed = !ctrlArmed
                            statusBanner = if (ctrlArmed) {
                                "[ CTRL armed: press O/S Save, X Exit, K Cut, U Paste, W Find, A All ]"
                            } else {
                                null
                            }
                        }
                        NanoKeyPill("ESC", TextSecondary, false) {
                            ctrlArmed = false
                            showFindBar = false
                            showSavePromptOnExit = false
                            statusBanner = null
                        }
                        NanoKeyPill("TAB", TextSecondary, false) {
                            insertAtCursor("    ")
                        }
                        NanoKeyPill("{ }", TextSecondary, false) {
                            insertAtCursor("{}", cursorBackOffset = 1)
                        }
                        NanoKeyPill("( )", TextSecondary, false) {
                            insertAtCursor("()", cursorBackOffset = 1)
                        }
                        NanoKeyPill("\" \"", TextSecondary, false) {
                            insertAtCursor("\"\"", cursorBackOffset = 1)
                        }
                        NanoKeyPill(":", TextSecondary, false) {
                            insertAtCursor(":")
                        }
                        NanoKeyPill("=", TextSecondary, false) {
                            insertAtCursor(" = ")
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
    val context = LocalContext.current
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
                    IconButton(onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)))
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = "Open in browser", tint = NeonCyan)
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
                    factory = { ctx ->
                        WebView(ctx).apply {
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
                                        target.startsWith("http://0.0.0.0") ||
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
