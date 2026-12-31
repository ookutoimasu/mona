package com.example.ui.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.jam.MonaJamGuestMode
import com.example.jam.MonaJamProtocol
import com.example.jam.MonaJamRole
import com.example.jam.MonaJamUiState
import com.example.ui.designsystem.LiquidGlassSwitch
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.LiquidPillButton
import com.example.ui.designsystem.MonoSegmentedTabs
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.OledBlack

/**
 * Active Mona Jam session sheet (Host & Guest views):
 * - Large 6-digit code in Onest + tnum, Copy code & Share link (`mona://jam?code=...`)
 * - Live participants list with role badges
 * - Host toggle: "Let guests control playback"
 * - Guest mode switcher: "Remote control only" / "Listen on this device"
 * - End Jam / Leave Jam button
 */
@Composable
fun MonaJamSessionSheet(
    jamState: MonaJamUiState,
    onSetAllowGuestControl: (Boolean) -> Unit,
    onSetGuestMode: (MonaJamGuestMode) -> Unit,
    onCopiedFeedback: (String) -> Unit,
    onEndJam: () -> Unit,
    onLeaveJam: () -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val context = LocalContext.current
    val cardFill = if (glass.isOledDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)
    val formattedCode = remember(jamState.code) { MonaJamProtocol.formatCodeForDisplay(jamState.code) }
    val shareLink = remember(jamState.code) { MonaJamProtocol.buildShareLink(jamState.code) }

    GlassBottomSheetScaffold(
        title = stringResource(R.string.jam_title),
        subtitle = stringResource(R.string.jam_active_pill, jamState.listenerCount),
        onDismiss = onDismiss,
        testTag = "jam_session_sheet",
        headerAction = {
            LiquidPillButton(
                onClick = onDismiss,
                horizontalPadding = 14.dp,
                useBackdropBlur = false,
                testTag = "jam_session_done",
            ) {
                Text(
                    text = stringResource(R.string.action_done),
                    style = MaterialTheme.typography.labelMedium,
                    color = glass.textPrimary,
                )
            }
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Invite Code Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(cardFill)
                    .border(width = 0.5.dp, color = glass.divider, shape = RoundedCornerShape(20.dp))
                    .padding(18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.jam_code_label).uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = glass.textMuted,
                )
                Text(
                    text = formattedCode,
                    style = MaterialTheme.typography.displaySmall.copy(
                        fontSize = 34.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 4.sp,
                        fontFeatureSettings = "tnum",
                    ),
                    color = glass.textPrimary,
                    modifier = Modifier.testTag("jam_session_code_text"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LiquidPillButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("Mona Jam code", jamState.code))
                            onCopiedFeedback("Jam code copied")
                        },
                        modifier = Modifier.weight(1f),
                        useBackdropBlur = false,
                        testTag = "jam_copy_code_button",
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = null,
                            tint = glass.textPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.jam_copy_code),
                            style = MaterialTheme.typography.labelLarge,
                            color = glass.textPrimary,
                        )
                    }

                    LiquidPillButton(
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "Join my Mona Jam session · Code: ${jamState.code}\n$shareLink",
                                )
                            }
                            runCatching {
                                context.startActivity(Intent.createChooser(send, "Share Mona Jam"))
                            }
                        },
                        modifier = Modifier.weight(1f),
                        useBackdropBlur = false,
                        testTag = "jam_share_link_button",
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Share,
                            contentDescription = null,
                            tint = glass.textPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.jam_share_link),
                            style = MaterialTheme.typography.labelLarge,
                            color = glass.textPrimary,
                        )
                    }
                }
            }

            // Host controls OR Guest listening mode selector
            if (jamState.role == MonaJamRole.HOST) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardFill)
                        .border(width = 0.5.dp, color = glass.divider, shape = RoundedCornerShape(18.dp))
                        .clickable { onSetAllowGuestControl(!jamState.allowGuestControl) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.jam_allow_guest_control),
                            style = MaterialTheme.typography.titleSmall,
                            color = glass.textPrimary,
                        )
                        Text(
                            text = stringResource(R.string.jam_allow_guest_control_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = glass.textSecondary,
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    LiquidGlassSwitch(
                        checked = jamState.allowGuestControl,
                        onCheckedChange = onSetAllowGuestControl,
                        contentDescription = stringResource(R.string.jam_allow_guest_control),
                        testTag = "jam_guest_control_switch",
                    )
                }
            } else if (jamState.role == MonaJamRole.GUEST) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.jam_guest_mode_label).uppercase(),
                        style = MaterialTheme.typography.labelMedium,
                        color = glass.textMuted,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                    MonoSegmentedTabs(
                        tabs = listOf(
                            stringResource(R.string.jam_mode_listen_short),
                            stringResource(R.string.jam_mode_remote_short),
                        ),
                        selectedIndex = if (jamState.guestMode == MonaJamGuestMode.LISTEN_ON_DEVICE) 0 else 1,
                        onSelect = { idx ->
                            onSetGuestMode(
                                if (idx == 0) MonaJamGuestMode.LISTEN_ON_DEVICE
                                else MonaJamGuestMode.REMOTE_CONTROL,
                            )
                        },
                    )
                }
            }

            // Participants List
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.jam_participants_header, jamState.listenerCount).uppercase(),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = glass.textMuted,
                    modifier = Modifier.padding(start = 4.dp),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(cardFill)
                        .border(width = 0.5.dp, color = glass.divider, shape = RoundedCornerShape(18.dp)),
                ) {
                    jamState.participants.forEachIndexed { idx, participant ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (glass.isOledDark) Color.White.copy(alpha = 0.12f)
                                        else Color.Black.copy(alpha = 0.07f),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Person,
                                    contentDescription = null,
                                    tint = glass.textPrimary,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = participant.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = if (participant.isHost) FontWeight.Bold else FontWeight.Medium,
                                    color = glass.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = when {
                                        participant.isHost -> stringResource(R.string.jam_role_host)
                                        participant.mode == MonaJamGuestMode.LISTEN_ON_DEVICE ->
                                            stringResource(R.string.jam_role_listening)
                                        else -> stringResource(R.string.jam_role_remote)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = glass.textSecondary,
                                )
                            }
                        }
                        if (idx < jamState.participants.lastIndex) {
                            HorizontalDivider(
                                color = glass.divider,
                                modifier = Modifier.padding(horizontal = 14.dp),
                            )
                        }
                    }
                }
            }

            // End / Leave Jam action
            LiquidPillButton(
                onClick = {
                    if (jamState.role == MonaJamRole.HOST) onEndJam() else onLeaveJam()
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
                useBackdropBlur = false,
                testTag = "jam_end_or_leave_button",
            ) {
                Text(
                    text = stringResource(
                        if (jamState.role == MonaJamRole.HOST) R.string.jam_end_session else R.string.jam_leave_session,
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = glass.textPrimary,
                )
            }
        }
    }
}

/**
 * Join a Mona Jam sheet: 6-digit code (or `mona://jam?code=...` link) + guest mode picker.
 * Uses single combined IME + navigationBars inset to prevent keyboard overlap or double spacing.
 */
@Composable
fun JoinJamSheet(
    initialCode: String?,
    isBusy: Boolean,
    errorMessage: String?,
    onJoin: (code: String, mode: MonaJamGuestMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    var codeInput by remember(initialCode) { mutableStateOf(initialCode.orEmpty()) }
    var selectedMode by remember { mutableStateOf(MonaJamGuestMode.LISTEN_ON_DEVICE) }
    val parsedCode = remember(codeInput) { MonaJamProtocol.parseJamCodeFromInput(codeInput) }

    GlassBottomSheetScaffold(
        title = stringResource(R.string.jam_join_title),
        subtitle = stringResource(R.string.jam_join_subtitle),
        onDismiss = onDismiss,
        testTag = "jam_join_sheet",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                .padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            OutlinedTextField(
                value = codeInput,
                onValueChange = { codeInput = it },
                singleLine = true,
                label = { Text(stringResource(R.string.jam_code_input_label)) },
                placeholder = { Text("482917") },
                textStyle = MaterialTheme.typography.titleMedium.copy(
                    fontFeatureSettings = "tnum",
                    letterSpacing = 2.sp,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (parsedCode != null && !isBusy) {
                            onJoin(parsedCode, selectedMode)
                        }
                    },
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = glass.textPrimary,
                    unfocusedBorderColor = glass.divider,
                    focusedTextColor = glass.textPrimary,
                    unfocusedTextColor = glass.textPrimary,
                    focusedLabelColor = glass.textSecondary,
                    unfocusedLabelColor = glass.textMuted,
                    cursorColor = glass.textPrimary,
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .testTag("jam_join_code_input")
                    .fillMaxWidth(),
            )

            JamModeOptionCard(
                icon = Icons.Rounded.Headphones,
                title = stringResource(R.string.jam_mode_listen_title),
                subtitle = stringResource(R.string.jam_mode_listen_subtitle),
                selected = selectedMode == MonaJamGuestMode.LISTEN_ON_DEVICE,
                onClick = { selectedMode = MonaJamGuestMode.LISTEN_ON_DEVICE },
                testTag = "jam_mode_listen_option",
            )

            JamModeOptionCard(
                icon = Icons.Rounded.TouchApp,
                title = stringResource(R.string.jam_mode_remote_title),
                subtitle = stringResource(R.string.jam_mode_remote_subtitle),
                selected = selectedMode == MonaJamGuestMode.REMOTE_CONTROL,
                onClick = { selectedMode = MonaJamGuestMode.REMOTE_CONTROL },
                testTag = "jam_mode_remote_option",
            )

            if (!errorMessage.isNullOrBlank()) {
                Text(
                    text = errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.textPrimary,
                    modifier = Modifier
                        .testTag("jam_join_error")
                        .padding(horizontal = 4.dp),
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            LiquidInkButton(
                onClick = {
                    if (parsedCode != null && !isBusy) {
                        onJoin(parsedCode, selectedMode)
                    }
                },
                enabled = parsedCode != null && !isBusy,
                modifier = Modifier.fillMaxWidth(),
                testTag = "jam_join_submit_button",
            ) {
                if (isBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = if (glass.isOledDark) OledBlack else Color.White,
                    )
                } else {
                    Text(
                        text = stringResource(R.string.jam_join_button),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (glass.isOledDark) OledBlack else Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun JamModeOptionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    val glass = LocalMonoGlass.current
    val fill = when {
        selected && glass.isOledDark -> Color.White.copy(alpha = 0.14f)
        selected && !glass.isOledDark -> Color.Black.copy(alpha = 0.08f)
        glass.isOledDark -> Color.White.copy(alpha = 0.06f)
        else -> Color.Black.copy(alpha = 0.035f)
    }
    Row(
        modifier = Modifier
            .testTag(testTag)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(fill)
            .border(
                width = if (selected) 1.dp else 0.5.dp,
                color = if (selected) glass.textPrimary.copy(alpha = 0.55f) else glass.divider,
                shape = RoundedCornerShape(16.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) glass.textPrimary else glass.textSecondary,
            modifier = Modifier.size(21.dp),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = glass.textPrimary,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = glass.textSecondary,
            )
        }
        if (selected) {
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = glass.textPrimary,
                modifier = Modifier.size(19.dp),
            )
        }
    }
}
