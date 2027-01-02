package com.example.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.designsystem.GlassLevel
import com.example.ui.designsystem.LiquidGlassSurface
import com.example.ui.theme.LocalMonoGlass

/**
 * Monochrome 2-tone illustrations for the 4-slide Mona Loader onboarding guide.
 * Strictly adapts to White Studio & Black OLED themes with zero brand colors.
 */
@Composable
internal fun GuideSlide1DriveIllustration(modifier: Modifier = Modifier) {
    val glass = LocalMonoGlass.current
    val ink = glass.textPrimary
    val muted = glass.textPrimary.copy(alpha = if (glass.isOledDark) 0.22f else 0.14f)
    val mid = glass.textPrimary.copy(alpha = if (glass.isOledDark) 0.55f else 0.45f)

    LiquidGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .height(164.dp),
        shape = RoundedCornerShape(24.dp),
        cornerRadius = 24.dp,
        level = GlassLevel.Base,
        useBackdropBlur = false,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(164.dp),
        ) {
            val driveIconSize = 38.dp
            val leftOffsetX = maxWidth * 0.24f - driveIconSize / 2
            val centerOffsetY = (maxHeight - driveIconSize) / 2

            Canvas(modifier = Modifier.fillMaxSize()) {
                val cy = size.height * 0.5f
                val leftCenterX = size.width * 0.24f
                val rightCenterX = size.width * 0.76f

                // Subtle halo rings behind Drive mark and Mona vinyl
                drawCircle(color = muted, radius = 44.dp.toPx(), center = Offset(leftCenterX, cy))
                drawCircle(color = muted, radius = 44.dp.toPx(), center = Offset(rightCenterX, cy))

                // Audio stream wave bars connecting Drive -> Mona Vinyl
                val waveStartX = size.width * 0.42f
                val waveEndX = size.width * 0.58f
                val barHeights = listOf(10f, 22f, 32f, 18f, 28f, 14f)
                val step = (waveEndX - waveStartX) / (barHeights.size - 1)
                barHeights.forEachIndexed { idx, hDp ->
                    val x = waveStartX + step * idx
                    val halfH = (hDp * 0.5f).dp.toPx()
                    drawLine(
                        color = if (idx % 2 == 0) ink else mid,
                        start = Offset(x, cy - halfH),
                        end = Offset(x, cy + halfH),
                        strokeWidth = 2.6.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }

                // Mona monochrome vinyl disc (right)
                val discR = 32.dp.toPx()
                drawCircle(color = ink, radius = discR, center = Offset(rightCenterX, cy))
                drawCircle(
                    color = if (glass.isOledDark) Color.Black.copy(alpha = 0.32f) else Color.White.copy(alpha = 0.22f),
                    radius = discR * 0.76f,
                    center = Offset(rightCenterX, cy),
                    style = Stroke(width = 1.2.dp.toPx()),
                )
                drawCircle(
                    color = if (glass.isOledDark) Color.Black.copy(alpha = 0.32f) else Color.White.copy(alpha = 0.22f),
                    radius = discR * 0.54f,
                    center = Offset(rightCenterX, cy),
                    style = Stroke(width = 1.2.dp.toPx()),
                )
                drawCircle(
                    color = if (glass.isOledDark) Color.Black else Color.White,
                    radius = discR * 0.26f,
                    center = Offset(rightCenterX, cy),
                )
                drawCircle(
                    color = ink,
                    radius = discR * 0.08f,
                    center = Offset(rightCenterX, cy),
                )
            }

            // Official monochrome 3-ribbon Google Drive vector logo (left)
            Icon(
                painter = painterResource(id = R.drawable.ic_brand_google_drive),
                contentDescription = "Google Drive",
                tint = glass.textPrimary,
                modifier = Modifier
                    .offset(x = leftOffsetX, y = centerOffsetY)
                    .size(driveIconSize),
            )
        }
    }
}

@Composable
internal fun GuideSlide2AgentsIllustration(modifier: Modifier = Modifier) {
    val glass = LocalMonoGlass.current
    val badgeBg = if (glass.isOledDark) Color.White.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.74f)
    val badgeBorder = if (glass.isOledDark) Color.White.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.10f)

    LiquidGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .height(164.dp),
        shape = RoundedCornerShape(24.dp),
        cornerRadius = 24.dp,
        level = GlassLevel.Base,
        useBackdropBlur = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(164.dp)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GuideAgentBadge(
                    label = "Antigravity",
                    iconRes = R.drawable.ic_brand_antigravity,
                    bg = badgeBg,
                    border = badgeBorder,
                    modifier = Modifier.weight(1f),
                )
                GuideAgentBadge(
                    label = "Claude Code",
                    iconRes = R.drawable.ic_brand_claude,
                    bg = badgeBg,
                    border = badgeBorder,
                    modifier = Modifier.weight(1f),
                )
                GuideAgentBadge(
                    label = "Codex",
                    iconRes = R.drawable.ic_brand_codex,
                    bg = badgeBg,
                    border = badgeBorder,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .height(1.dp)
                        .width(32.dp)
                        .background(glass.divider),
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = glass.textMuted,
                    modifier = Modifier.size(16.dp),
                )
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(badgeBg)
                        .border(0.8.dp, badgeBorder, CircleShape)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Folder,
                        contentDescription = null,
                        tint = glass.textPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Google Drive / Music",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = glass.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .height(1.dp)
                        .width(32.dp)
                        .background(glass.divider),
                )
            }
        }
    }
}

@Composable
private fun GuideAgentBadge(
    label: String,
    @DrawableRes iconRes: Int,
    bg: Color,
    border: Color,
    modifier: Modifier = Modifier,
) {
    val glass = LocalMonoGlass.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(0.8.dp, border, RoundedCornerShape(16.dp))
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(glass.textPrimary.copy(alpha = if (glass.isOledDark) 0.14f else 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(id = iconRes),
                contentDescription = label,
                tint = glass.textPrimary,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
            fontWeight = FontWeight.SemiBold,
            color = glass.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun GuideSlide3TerminalIllustration(modifier: Modifier = Modifier) {
    val glass = LocalMonoGlass.current
    val badgeBg = if (glass.isOledDark) Color.White.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.74f)
    val badgeBorder = if (glass.isOledDark) Color.White.copy(alpha = 0.22f) else Color.Black.copy(alpha = 0.10f)

    LiquidGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .height(164.dp),
        shape = RoundedCornerShape(24.dp),
        cornerRadius = 24.dp,
        level = GlassLevel.Base,
        useBackdropBlur = false,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(164.dp)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GuideAgentBadge(
                    label = "OpenCode",
                    iconRes = R.drawable.ic_brand_opencode,
                    bg = badgeBg,
                    border = badgeBorder,
                    modifier = Modifier.weight(1f),
                )
                GuideAgentBadge(
                    label = "Qwen CLI",
                    iconRes = R.drawable.ic_brand_qwen,
                    bg = badgeBg,
                    border = badgeBorder,
                    modifier = Modifier.weight(1f),
                )
                GuideAgentBadge(
                    label = "Gemini CLI",
                    iconRes = R.drawable.ic_brand_gemini,
                    bg = badgeBg,
                    border = badgeBorder,
                    modifier = Modifier.weight(1f),
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .height(1.dp)
                        .width(32.dp)
                        .background(glass.divider),
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = glass.textMuted,
                    modifier = Modifier.size(16.dp),
                )
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(badgeBg)
                        .border(0.8.dp, badgeBorder, CircleShape)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FolderOpen,
                        contentDescription = null,
                        tint = glass.textPrimary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = "Downloads/mona_loader",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = glass.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Box(
                    modifier = Modifier
                        .height(1.dp)
                        .width(32.dp)
                        .background(glass.divider),
                )
            }
        }
    }
}

@Composable
internal fun GuideSlide4ManualIllustration(modifier: Modifier = Modifier) {
    val glass = LocalMonoGlass.current
    val softFill = glass.textPrimary.copy(alpha = if (glass.isOledDark) 0.12f else 0.07f)
    val midStroke = glass.textPrimary.copy(alpha = if (glass.isOledDark) 0.34f else 0.22f)

    LiquidGlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .height(164.dp),
        shape = RoundedCornerShape(24.dp),
        cornerRadius = 24.dp,
        level = GlassLevel.Base,
        useBackdropBlur = false,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(164.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left tile: Nova Video Saver monochrome emblem inside rounded glass tile
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(softFill)
                    .border(1.2.dp, midStroke, RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_brand_nova_video_saver),
                    contentDescription = "Nova Video Saver",
                    tint = glass.textPrimary,
                    modifier = Modifier.size(40.dp),
                )
            }

            // Center plus separator
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = glass.textSecondary,
                modifier = Modifier.size(18.dp),
            )

            // Right tile: Telegram official monochrome emblem inside circular glass tile
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .clip(CircleShape)
                    .background(softFill)
                    .border(1.2.dp, midStroke, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(id = R.drawable.ic_brand_telegram),
                    contentDescription = "Telegram",
                    tint = glass.textPrimary,
                    modifier = Modifier.size(38.dp),
                )
            }
        }
    }
}
