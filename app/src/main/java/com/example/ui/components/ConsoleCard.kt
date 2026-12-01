package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.engine.ConsoleLine
import com.example.engine.DetectedServer
import com.example.engine.LogLevel
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.ConsoleHeaderBg
import com.example.ui.theme.ConsoleSurface
import com.example.ui.theme.DotGreen
import com.example.ui.theme.DotRed
import com.example.ui.theme.DotYellow
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.NeonAmber
import com.example.ui.theme.NeonCrimson
import com.example.ui.theme.NeonCyan
import com.example.ui.theme.NeonCyanDim
import com.example.ui.theme.NeonEmerald
import com.example.ui.theme.NeonEmeraldDim
import com.example.ui.theme.TextConsoleDefault
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextSecondary

@Composable
fun LiveConsoleCard(
    sessionTitle: String,
    sessionCount: Int,
    lines: List<ConsoleLine>,
    isOnline: Boolean,
    activeLocalhost: DetectedServer?,
    onOpenSessionsDrawer: () -> Unit,
    onCreateNewSession: () -> Unit,
    onOpenLocalhost: (Int) -> Unit,
    onShareLocalhost: (Int) -> Unit,
    onDismissLocalhost: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val cornerRadius = 18.dp
    val shape = RoundedCornerShape(cornerRadius)

    LaunchedEffect(lines.size, sessionTitle) {
        if (lines.isNotEmpty()) {
            listState.animateScrollToItem(lines.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .neonConsoleFrame(cornerRadius = cornerRadius)
            .clip(shape)
            .background(ConsoleSurface.copy(alpha = 0.94f))
            .testTag("live_console_card")
    ) {
        // Console Header: 3 dots + LIVE CONSOLE / Session title + ONLINE/OFFLINE + "+" New Session button (matching screenshot 1!)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(ConsoleHeaderBg)
                .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenSessionsDrawer)
                    .padding(horizontal = 4.dp, vertical = 6.dp)
                    .testTag("open_sessions_drawer_button")
            ) {
                Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(DotRed))
                Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(DotYellow))
                Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(DotGreen))
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Rounded.Menu,
                    contentDescription = "Sessions drawer",
                    tint = TextMuted,
                    modifier = Modifier.size(15.dp)
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            Text(
                text = "SCX TERMUX · $sessionTitle",
                style = MaterialTheme.typography.labelMedium,
                color = TextSecondary,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            // ONLINE / OFFLINE status pill
            val badgeColor = if (isOnline) NeonEmerald else NeonCrimson
            val badgeBg = if (isOnline) NeonEmeraldDim else Color(0xFF1F1219)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(badgeBg)
                    .border(1.dp, badgeColor.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
                    .testTag("console_online_badge")
            ) {
                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(badgeColor))
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = if (isOnline) stringResource(R.string.badge_online) else stringResource(R.string.badge_offline),
                    style = MaterialTheme.typography.labelSmall,
                    color = badgeColor,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(modifier = Modifier.width(4.dp))

            // Glowing cyan '+' button to create a new session (matching screenshot 1!)
            IconButton(
                onClick = onCreateNewSession,
                modifier = Modifier
                    .size(36.dp)
                    .testTag("new_session_plus_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = "Create new session ($sessionCount active)",
                    tint = NeonCyan,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

        // Console Output Stream + Floating Localhost Auto-Detection Banner
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            SelectionContainer {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(
                        start = 12.dp,
                        end = 12.dp,
                        top = if (activeLocalhost != null) 62.dp else 10.dp,
                        bottom = 12.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("console_output_list")
                ) {
                    items(lines, key = { it.id }) { line ->
                        ConsoleLogRow(line = line)
                    }
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = activeLocalhost != null,
                enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                activeLocalhost?.let { server ->
                    LocalhostFloatingBanner(
                        port = server.port,
                        onOpenClick = { onOpenLocalhost(server.port) },
                        onShareClick = { onShareLocalhost(server.port) },
                        onDismissClick = onDismissLocalhost
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalhostFloatingBanner(
    port: Int,
    onOpenClick: () -> Unit,
    onShareClick: () -> Unit,
    onDismissClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.horizontalGradient(
                    colors = listOf(NeonCyanDim, Color(0xFF0A2E25))
                )
            )
            .border(
                width = 1.2.dp,
                brush = Brush.horizontalGradient(colors = listOf(NeonCyan, NeonEmerald)),
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onOpenClick)
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
            .testTag("open_localhost_banner")
    ) {
        Icon(
            imageVector = Icons.Rounded.Language,
            contentDescription = null,
            tint = NeonCyan,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = stringResource(R.string.localhost_banner_template, port),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(
            onClick = onShareClick,
            modifier = Modifier
                .size(34.dp)
                .testTag("share_localhost_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Share,
                contentDescription = "Share Localhost URL on LAN",
                tint = NeonEmerald,
                modifier = Modifier.size(17.dp)
            )
        }
        IconButton(
            onClick = onDismissClick,
            modifier = Modifier.size(34.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = stringResource(R.string.cd_close_dialog),
                tint = TextSecondary,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun ConsoleLogRow(line: ConsoleLine) {
    val textColor = when (line.level) {
        LogLevel.COMMAND -> NeonCyan
        LogLevel.SUCCESS -> NeonEmerald
        LogLevel.INFO -> Color(0xFF7DD3FC)
        LogLevel.WARN -> NeonAmber
        LogLevel.ERROR -> NeonCrimson
        LogLevel.ACCENT -> Color(0xFF38F9D7)
        LogLevel.SYSTEM -> TextMuted
        LogLevel.DEFAULT -> TextConsoleDefault
    }

    Text(
        text = line.text,
        fontFamily = JetBrainsMonoFontFamily,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        fontWeight = if (line.level == LogLevel.COMMAND || line.level == LogLevel.SUCCESS) {
            FontWeight.Medium
        } else {
            FontWeight.Normal
        },
        color = textColor,
        modifier = Modifier.fillMaxWidth()
    )
}
