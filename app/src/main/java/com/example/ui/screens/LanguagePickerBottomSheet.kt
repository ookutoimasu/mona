package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.i18n.AppLocaleManager
import com.example.ui.player.GlassBottomSheetScaffold
import com.example.ui.theme.LocalMonoGlass

/**
 * Open-bottom Monochrome Optical Liquid Glass language picker sheet
 * showing System default + all 10 supported languages in their native scripts.
 */
@Composable
fun LanguagePickerBottomSheet(
    selectedTag: String,
    onSelectLanguage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    val context = LocalContext.current
    val systemResolvedNative = remember(context) {
        AppLocaleManager.resolveOsSystemNativeName(context)
    }

    GlassBottomSheetScaffold(
        title = stringResource(R.string.settings_language),
        onDismiss = onDismiss,
        testTag = "language_picker_sheet",
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 480.dp)
                .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
            item(key = "lang_system_default") {
                LanguageOptionRow(
                    title = stringResource(R.string.language_system_default),
                    subtitle = systemResolvedNative,
                    selected = selectedTag.isBlank(),
                    testTag = "language_option_system",
                    onClick = {
                        onDismiss()
                        onSelectLanguage(AppLocaleManager.SYSTEM_DEFAULT_TAG)
                    },
                )
                HorizontalDivider(color = glass.divider)
            }

            items(AppLocaleManager.SUPPORTED_LANGUAGES, key = { it.tag }) { option ->
                LanguageOptionRow(
                    title = option.nativeName,
                    subtitle = null,
                    selected = selectedTag.equals(option.tag, ignoreCase = true),
                    testTag = "language_option_${option.tag}",
                    onClick = {
                        onDismiss()
                        onSelectLanguage(option.tag)
                    },
                )
            }
        }
    }
}

@Composable
private fun LanguageOptionRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    val glass = LocalMonoGlass.current
    Row(
        modifier = Modifier
            .testTag(testTag)
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = glass.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = glass.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Spacer(modifier = Modifier.width(10.dp))
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                tint = glass.textPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
