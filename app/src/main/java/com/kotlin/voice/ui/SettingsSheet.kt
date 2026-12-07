package com.kotlin.voice.ui

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.kotlin.voice.BuildConfig
import com.kotlin.voice.R
import com.kotlin.voice.SearchEngine
import com.kotlin.voice.ThemeMode
import com.kotlin.voice.VoiceSettings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    settings: VoiceSettings,
    onEngineSelected: (SearchEngine) -> Unit,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onDynamicColorChanged: (Boolean) -> Unit,
    onSpokenPunctuationChanged: (Boolean) -> Unit,
    onKeepScreenOnChanged: (Boolean) -> Unit,
    onExportNotes: () -> Unit,
    showAdPrivacyOptions: Boolean,
    onAdPrivacyOptions: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(
                text = stringResource(R.string.settings),
                style = MaterialTheme.typography.headlineSmall,
            )

            SettingsSection(stringResource(R.string.settings_dictation)) {
                SwitchRow(
                    title = R.string.settings_spoken_punctuation,
                    body = R.string.settings_spoken_punctuation_body,
                    checked = settings.spokenPunctuation,
                    onCheckedChange = onSpokenPunctuationChanged,
                )
                SwitchRow(
                    title = R.string.settings_keep_screen_on,
                    body = R.string.settings_keep_screen_on_body,
                    checked = settings.keepScreenOn,
                    onCheckedChange = onKeepScreenOnChanged,
                )
            }

            SettingsSection(stringResource(R.string.settings_notes)) {
                ClickableRow(
                    title = R.string.export_notes,
                    body = R.string.export_notes_body,
                    onClick = onExportNotes,
                )
            }

            SettingsSection(stringResource(R.string.settings_search_engine)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SearchEngine.entries.forEach { engine ->
                        FilterChip(
                            selected = settings.engine == engine,
                            onClick = { onEngineSelected(engine) },
                            label = { Text(engine.label) },
                        )
                    }
                }
            }

            SettingsSection(stringResource(R.string.settings_appearance)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.themeMode == mode,
                            onClick = { onThemeModeSelected(mode) },
                            label = { Text(stringResource(mode.labelRes())) },
                        )
                    }
                }
                // Material You only exists from Android 12; below that the switch would do nothing.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    SwitchRow(
                        title = R.string.settings_dynamic_color,
                        body = R.string.settings_dynamic_color_body,
                        checked = settings.dynamicColor,
                        onCheckedChange = onDynamicColorChanged,
                    )
                }
            }

            // Only where a consent choice was asked for. The consent message tells people to look
            // for this in the app, and Google's EU consent policy requires that it exists.
            if (showAdPrivacyOptions) {
                ClickableRow(
                    title = R.string.settings_ad_privacy,
                    body = R.string.settings_ad_privacy_body,
                    onClick = onAdPrivacyOptions,
                )
            }

            Text(
                text = stringResource(R.string.settings_version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        content()
    }
}

@Composable
private fun SwitchRow(
    @StringRes title: Int,
    @StringRes body: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = stringResource(body),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun ClickableRow(@StringRes title: Int, @StringRes body: Int, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Text(text = stringResource(title), style = MaterialTheme.typography.bodyLarge)
        Text(
            text = stringResource(body),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@StringRes
private fun ThemeMode.labelRes(): Int = when (this) {
    ThemeMode.SYSTEM -> R.string.theme_system
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
}
