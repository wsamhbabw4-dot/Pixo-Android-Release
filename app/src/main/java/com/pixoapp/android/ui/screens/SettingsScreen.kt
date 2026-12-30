package com.pixoapp.android.ui.screens

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pixoapp.android.PixoLocaleManager
import com.pixoapp.android.R
import com.pixoapp.android.ui.theme.PixoThemePreferences

private val appearanceAccents = listOf(
    Color(0xFF54DDF2), Color(0xFF7C83FF), Color(0xFF22C58B),
    Color(0xFFFF9F43), Color(0xFFFF6B9A), Color(0xFFE0B84F),
)

@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val selectedMode = PixoThemePreferences.mode
    val selectedAccent = PixoThemePreferences.accentIndex
    var selectedLanguage by remember(context) {
        mutableStateOf(PixoLocaleManager.currentLanguage(context))
    }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(
            stringResource(R.string.settings_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_language_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.settings_language_description), style = MaterialTheme.typography.bodySmall)
                listOf(
                    PixoLocaleManager.ARABIC to R.string.language_arabic,
                    PixoLocaleManager.ENGLISH to R.string.language_english,
                    PixoLocaleManager.SYSTEM_LANGUAGE to R.string.language_system,
                ).forEach { (tag, labelRes) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            selectedLanguage = tag
                            PixoLocaleManager.setLanguage(context, tag)
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) PixoLocaleManager.recreateActivityForLegacyLanguage(context)
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedLanguage == tag,
                            onClick = {
                                selectedLanguage = tag
                                PixoLocaleManager.setLanguage(context, tag)
                                PixoLocaleManager.recreateActivityForLegacyLanguage(context)
                            },
                        )
                        Text(stringResource(labelRes), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        PixoSecurityAndHealthPanel()
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.settings_appearance), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                listOf(
                    "dark" to R.string.appearance_dark,
                    "light" to R.string.appearance_light,
                    "system" to R.string.appearance_system,
                ).forEach { (mode, labelRes) ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            PixoThemePreferences.update(context, newMode = mode)
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedMode == mode,
                            onClick = { PixoThemePreferences.update(context, newMode = mode) },
                        )
                        Text(stringResource(labelRes), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.settings_accent_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.settings_accent_description), style = MaterialTheme.typography.bodySmall)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    appearanceAccents.forEachIndexed { index, color ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Spacer(
                                modifier = Modifier.size(38.dp)
                                    .background(color, CircleShape)
                                    .clickable { PixoThemePreferences.update(context, newAccentIndex = index) },
                            )
                            if (selectedAccent == index) {
                                Text("✓", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.settings_privacy_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.settings_privacy_keys), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.settings_privacy_files), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.settings_about), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.settings_about_tagline), style = MaterialTheme.typography.bodyLarge)
                Text(stringResource(R.string.settings_version), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.settings_about_description), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

