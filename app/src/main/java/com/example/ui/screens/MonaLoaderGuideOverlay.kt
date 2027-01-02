package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.designsystem.CompactIconButton
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.GlassSlideSpringDp
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.designsystem.LiquidInkButton
import com.example.ui.designsystem.StudioCanvasBackground
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.OledBlack
import kotlinx.coroutines.launch

const val MONA_LOADER_GITHUB_URL = "https://github.com/ookutoimasu/mona/tree/main/tools/mona-loader"
const val NOVA_VIDEO_SAVER_URL = "https://github.com/confeden/Nova-Video-Saver/releases/tag/v1.10"

/**
 * Fullscreen 4-slide Monochrome Optical Liquid Glass onboarding guide for Mona Loader & Google Drive library setup.
 */
@Composable
fun MonaLoaderGuideOverlay(
    onDismiss: () -> Unit,
    onCopiedFeedback: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onDismiss)
    val glass = LocalMonoGlass.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { 4 })

    val copiedGeneric = stringResource(R.string.guide_copied_generic)
    val promptCopiedText = stringResource(R.string.guide_prompt_copied)

    fun copyToClipboard(label: String, text: String, toastMessage: String = copiedGeneric) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        onCopiedFeedback(toastMessage)
    }

    fun openExternalUrl(url: String) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    Box(
        modifier = modifier
            .testTag("mona_loader_guide_overlay")
            .fillMaxSize()
            .clickable(enabled = false, onClick = {}),
        contentAlignment = Alignment.TopCenter,
    ) {
        StudioCanvasBackground(modifier = Modifier.fillMaxSize()) {}

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 560.dp)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Top bar: close button + step counter (1 / 4)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                CompactIconButton(
                    onClick = onDismiss,
                    contentDescription = stringResource(R.string.action_close),
                    testTag = "guide_close_button",
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.action_close),
                        tint = glass.textPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Text(
                    text = stringResource(R.string.settings_mona_loader_guide),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = glass.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Box(
                    modifier = Modifier
                        .size(48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "${pagerState.currentPage + 1} / 4",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFeatureSettings = "tnum",
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = glass.textSecondary,
                        maxLines = 1,
                    )
                }
            }

            // 4-Slide HorizontalPager
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) { page ->
                when (page) {
                    0 -> GuideSlide1Content()
                    1 -> GuideSlide2Content(
                        onCopyPrompt = { prompt ->
                            copyToClipboard("Mona Loader AI Prompt", prompt, promptCopiedText)
                        },
                    )
                    2 -> GuideSlide3Content(
                        onCopyCommand = { cmd ->
                            copyToClipboard("Mona Loader Command", cmd, copiedGeneric)
                        },
                        onCopyPrompt = { prompt ->
                            copyToClipboard("Mona Loader AI Prompt", prompt, promptCopiedText)
                        },
                    )
                    else -> GuideSlide4Content(
                        onOpenNova = { openExternalUrl(NOVA_VIDEO_SAVER_URL) },
                        onCopyValue = { label, value ->
                            copyToClipboard(label, value, copiedGeneric)
                        },
                    )
                }
            }

            // Bottom indicator dots + primary ink CTA (Next -> Open on GitHub on slide 4)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    repeat(4) { idx ->
                        val isActive = pagerState.currentPage == idx
                        val dotWidth by animateDpAsState(
                            targetValue = if (isActive) 22.dp else 6.dp,
                            animationSpec = GlassSlideSpringDp,
                            label = "guideDotWidth",
                        )
                        Box(
                            modifier = Modifier
                                .height(6.dp)
                                .width(dotWidth)
                                .clip(CircleShape)
                                .background(
                                    if (isActive) glass.textPrimary else glass.textPrimary.copy(alpha = 0.22f),
                                ),
                        )
                    }
                }

                val isLastSlide = pagerState.currentPage == 3
                val inkTextColor = if (glass.isOledDark) OledBlack else Color.White

                LiquidInkButton(
                    onClick = {
                        if (isLastSlide) {
                            openExternalUrl(MONA_LOADER_GITHUB_URL)
                        } else {
                            scope.launch {
                                pagerState.animateScrollToPage((pagerState.currentPage + 1).coerceAtMost(3))
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    minHeight = 52.dp,
                    testTag = if (isLastSlide) "guide_open_github_btn" else "guide_next_btn",
                ) {
                    AnimatedContent(
                        targetState = isLastSlide,
                        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
                        label = "guideCtaLabel",
                    ) { last ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(
                                    if (last) R.string.guide_open_github else R.string.guide_next,
                                ),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = inkTextColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (last) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = null,
                                    tint = inkTextColor,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideSlide1Content() {
    val glass = LocalMonoGlass.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        GuideSlide1DriveIllustration()

        Text(
            text = stringResource(R.string.guide_slide1_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = glass.textPrimary,
        )

        Text(
            text = stringResource(R.string.guide_slide1_body),
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
            color = glass.textSecondary,
        )

        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            cornerRadius = 20.dp,
            level = GlassLevel.Base,
            useBackdropBlur = false,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(R.string.guide_slide1_desktop_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = glass.textPrimary,
                )
                Text(
                    text = stringResource(R.string.guide_slide1_desktop_body),
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                    color = glass.textSecondary,
                )
                Text(
                    text = "G:\\My Drive\\Music  ·  ~/Google Drive/My Drive/Music",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                    ),
                    color = glass.textPrimary,
                )
            }
        }
    }
}

@Composable
private fun GuideSlide2Content(
    onCopyPrompt: (String) -> Unit,
) {
    val glass = LocalMonoGlass.current
    val promptText = stringResource(R.string.guide_slide2_prompt_text)
    val pillBg = if (glass.isOledDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.68f)
    val pillBorder = if (glass.isOledDark) Color.White.copy(alpha = 0.24f) else Color.Black.copy(alpha = 0.10f)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        GuideSlide2AgentsIllustration()

        Text(
            text = stringResource(R.string.guide_slide2_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = glass.textPrimary,
        )

        Text(
            text = stringResource(R.string.guide_slide2_body),
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
            color = glass.textSecondary,
        )

        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            cornerRadius = 20.dp,
            level = GlassLevel.Base,
            useBackdropBlur = false,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = promptText,
                    style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                    color = glass.textPrimary,
                )
                Box(
                    modifier = Modifier
                        .testTag("guide_copy_prompt_btn")
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .clip(CircleShape)
                        .clickable(role = Role.Button) { onCopyPrompt(promptText) },
                    contentAlignment = Alignment.Center,
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp)
                            .clip(CircleShape)
                            .background(pillBg)
                            .border(0.8.dp, pillBorder, CircleShape)
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ContentCopy,
                            contentDescription = null,
                            tint = glass.textPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(R.string.guide_copy_prompt),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = glass.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GuideSlide3Content(
    onCopyCommand: (String) -> Unit,
    onCopyPrompt: (String) -> Unit,
) {
    val glass = LocalMonoGlass.current
    val promptText = stringResource(R.string.guide_slide2_prompt_text)
    val pillBg = if (glass.isOledDark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.68f)
    val pillBorder = if (glass.isOledDark) Color.White.copy(alpha = 0.24f) else Color.Black.copy(alpha = 0.10f)
    val agentCommands = listOf(
        "OpenCode" to "npm i -g @opencode/cli && opencode",
        "Qwen CLI" to "npm i -g @qwen-code/qwen-code@latest && qwen",
        "Gemini CLI" to "npm i -g @google/gemini-cli && gemini",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GuideSlide3TerminalIllustration()

        Text(
            text = stringResource(R.string.guide_slide3_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = glass.textPrimary,
        )

        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            cornerRadius = 20.dp,
            level = GlassLevel.Base,
            useBackdropBlur = false,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                GuideNumberedStep(number = "1", text = stringResource(R.string.guide_slide3_step1))
                GuideNumberedStep(number = "2", text = stringResource(R.string.guide_slide3_step2))
                GuideNumberedStep(number = "3", text = stringResource(R.string.guide_slide3_step3))
            }
        }

        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            cornerRadius = 20.dp,
            level = GlassLevel.Base,
            useBackdropBlur = false,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                agentCommands.forEachIndexed { idx, (label, cmd) ->
                    if (idx > 0) HorizontalDivider(color = glass.divider)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = glass.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = cmd,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                ),
                                color = glass.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        CompactIconButton(
                            onClick = { onCopyCommand(cmd) },
                            contentDescription = stringResource(R.string.action_copy),
                            testTag = "guide_cmd_copy_$idx",
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.ContentCopy,
                                contentDescription = stringResource(R.string.action_copy),
                                tint = glass.textPrimary,
                                modifier = Modifier.size(17.dp),
                            )
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .testTag("guide_slide3_copy_prompt_btn")
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .clip(CircleShape)
                .clickable(role = Role.Button) { onCopyPrompt(promptText) },
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(pillBg)
                    .border(0.8.dp, pillBorder, CircleShape)
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = null,
                    tint = glass.textPrimary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.guide_copy_prompt),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = glass.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun GuideSlide4Content(
    onOpenNova: () -> Unit,
    onCopyValue: (label: String, value: String) -> Unit,
) {
    val glass = LocalMonoGlass.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GuideSlide4ManualIllustration()

        Text(
            text = stringResource(R.string.guide_slide4_title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = glass.textPrimary,
        )

        Text(
            text = stringResource(R.string.guide_slide4_body),
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
            color = glass.textSecondary,
        )

        val cardIconBg = glass.textPrimary.copy(alpha = if (glass.isOledDark) 0.12f else 0.07f)

        // Nova Video Saver card
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            cornerRadius = 20.dp,
            level = GlassLevel.Base,
            useBackdropBlur = false,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onOpenNova)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(cardIconBg),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_brand_nova_video_saver),
                        contentDescription = "Nova Video Saver",
                        tint = glass.textPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Nova Video Saver",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = glass.textPrimary,
                    )
                    Text(
                        text = stringResource(R.string.guide_slide4_nova_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = glass.textSecondary,
                    )
                }
                CompactIconButton(
                    onClick = { onCopyValue("Nova Video Saver", NOVA_VIDEO_SAVER_URL) },
                    contentDescription = stringResource(R.string.action_copy),
                    testTag = "guide_copy_nova_btn",
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ContentCopy,
                        contentDescription = stringResource(R.string.action_copy),
                        tint = glass.textPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                CompactIconButton(
                    onClick = onOpenNova,
                    contentDescription = stringResource(R.string.guide_open_link),
                    testTag = "guide_open_nova_btn",
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = stringResource(R.string.guide_open_link),
                        tint = glass.textPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        // Telegram bots card
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            cornerRadius = 20.dp,
            level = GlassLevel.Base,
            useBackdropBlur = false,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(cardIconBg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_brand_telegram),
                            contentDescription = "Telegram",
                            tint = glass.textPrimary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        text = "Telegram",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = glass.textPrimary,
                    )
                }
                HorizontalDivider(color = glass.divider)
                GuideCopyRow(
                    primary = "@kpacu8omusic_bot",
                    secondary = stringResource(R.string.guide_slide4_bot_youtube),
                    monospace = true,
                    testTag = "guide_copy_bot_youtube",
                    onCopy = { onCopyValue("Telegram Bot", "@kpacu8omusic_bot") },
                )
                HorizontalDivider(color = glass.divider)
                GuideCopyRow(
                    primary = "@yndxapp",
                    secondary = stringResource(R.string.guide_slide4_bot_yandex),
                    monospace = true,
                    testTag = "guide_copy_bot_yandex",
                    onCopy = { onCopyValue("Telegram Bot", "@yndxapp") },
                )
            }
        }

        Text(
            text = stringResource(R.string.guide_slide4_tip),
            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
            color = glass.textMuted,
        )
    }
}

@Composable
private fun GuideNumberedStep(
    number: String,
    text: String,
) {
    val glass = LocalMonoGlass.current
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(glass.textPrimary.copy(alpha = if (glass.isOledDark) 0.14f else 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = FontWeight.Bold,
                ),
                color = glass.textPrimary,
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
            color = glass.textSecondary,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun GuideCopyRow(
    primary: String,
    secondary: String?,
    monospace: Boolean,
    testTag: String,
    onCopy: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = primary,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.5.sp,
                ),
                color = glass.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!secondary.isNullOrBlank()) {
                Text(
                    text = secondary,
                    style = MaterialTheme.typography.labelSmall,
                    color = glass.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        CompactIconButton(
            onClick = onCopy,
            contentDescription = stringResource(R.string.action_copy),
            testTag = testTag,
        ) {
            Icon(
                imageVector = Icons.Outlined.ContentCopy,
                contentDescription = stringResource(R.string.action_copy),
                tint = glass.textPrimary,
                modifier = Modifier.size(17.dp),
            )
        }
    }
}
