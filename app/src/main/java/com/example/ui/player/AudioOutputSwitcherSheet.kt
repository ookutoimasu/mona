package com.example.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.playback.AudioOutputKind
import com.example.playback.AudioOutputSwitcher
import com.example.ui.components.MonaSmartphoneIcon
import com.example.ui.components.toIcon
import com.example.ui.designsystem.LiquidPillButton
import com.example.ui.theme.LocalMonoGlass
import com.example.ui.theme.OledBlack
import kotlin.math.roundToInt

/**
 * Compact monochrome glass Output Switcher fallback sheet shown over Mona when the device OS
 * does not expose a native MediaRouter2 / SystemUI output switcher dialog.
 * Provides 1-tap switching across Phone speaker, Wired/USB-C, and Bluetooth routes, a live
 * media volume slider (Onest + tnum), and an explicit bottom "Pair new device" action.
 */
@Composable
fun AudioOutputSwitcherSheet(
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val glass = LocalMonoGlass.current

    var outputs by remember { mutableStateOf(AudioOutputSwitcher.loadAvailableOutputs(context)) }
    var volume01 by remember { mutableFloatStateOf(AudioOutputSwitcher.getMusicVolume01(context)) }

    val cardFill = if (glass.isOledDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.045f)
    val badgeBg = if (glass.isOledDark) Color.White else Color(0xFF111111)
    val badgeTint = if (glass.isOledDark) OledBlack else Color.White

    GlassBottomSheetScaffold(
        title = stringResource(R.string.output_switcher_title),
        subtitle = stringResource(R.string.output_switcher_subtitle),
        onDismiss = onDismiss,
        testTag = "output_switcher_sheet",
        headerAction = {
            LiquidPillButton(
                onClick = onDismiss,
                horizontalPadding = 14.dp,
                useBackdropBlur = false,
                testTag = "output_switcher_done",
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
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(cardFill)
                    .border(width = 0.5.dp, color = glass.divider, shape = RoundedCornerShape(18.dp)),
            ) {
                outputs.forEachIndexed { index, output ->
                    Row(
                        modifier = Modifier
                            .testTag("output_route_${output.id}")
                            .fillMaxWidth()
                            .clickable {
                                AudioOutputSwitcher.selectOutput(context, output)
                                outputs = AudioOutputSwitcher.loadAvailableOutputs(context).map { item ->
                                    if (item.id == output.id) item.copy(isSelected = true)
                                    else if (output.isMediaRouterRoute) item
                                    else item.copy(isSelected = false)
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    if (output.isSelected) badgeBg
                                    else if (glass.isOledDark) Color.White.copy(alpha = 0.1f)
                                    else Color.Black.copy(alpha = 0.06f),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            val icon = if (output.kind == AudioOutputKind.PHONE_SPEAKER) {
                                MonaSmartphoneIcon
                            } else {
                                output.kind.toIcon()
                            }
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                tint = if (output.isSelected) badgeTint else glass.textSecondary,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = output.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = if (output.isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = glass.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = output.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = glass.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (output.isSelected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = glass.textPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    if (index < outputs.lastIndex) {
                        HorizontalDivider(
                            color = glass.divider,
                            modifier = Modifier.padding(horizontal = 14.dp),
                        )
                    }
                }
            }

            // Live media volume control with Onest tnum percentage
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(cardFill)
                    .border(width = 0.5.dp, color = glass.divider, shape = RoundedCornerShape(18.dp))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.output_switcher_volume),
                        style = MaterialTheme.typography.labelMedium,
                        color = glass.textSecondary,
                    )
                    Text(
                        text = "${(volume01 * 100f).roundToInt()}%",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFeatureSettings = "tnum",
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = glass.textPrimary,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.VolumeDown,
                        contentDescription = null,
                        tint = glass.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                    Slider(
                        value = volume01,
                        onValueChange = { next ->
                            volume01 = next.coerceIn(0f, 1f)
                            AudioOutputSwitcher.setMusicVolume01(context, volume01)
                        },
                        modifier = Modifier
                            .testTag("output_switcher_volume_slider")
                            .weight(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = glass.textPrimary,
                            activeTrackColor = glass.textPrimary,
                            inactiveTrackColor = glass.textPrimary.copy(alpha = 0.2f),
                        ),
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = null,
                        tint = glass.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Explicit bottom action: the ONLY button that opens Android Bluetooth Settings
            LiquidPillButton(
                onClick = { AudioOutputSwitcher.openBluetoothPairSettings(context) },
                modifier = Modifier.fillMaxWidth(),
                useBackdropBlur = false,
                testTag = "output_switcher_pair_new",
            ) {
                Icon(
                    imageVector = Icons.Rounded.Bluetooth,
                    contentDescription = null,
                    tint = glass.textPrimary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.output_switcher_pair_new),
                    style = MaterialTheme.typography.labelLarge,
                    color = glass.textPrimary,
                )
            }
        }
    }
}
