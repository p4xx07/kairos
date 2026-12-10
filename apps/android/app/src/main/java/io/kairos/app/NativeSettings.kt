package io.ripiano.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Settings actions handed to the Compose tree; the activity persists and applies them. */
internal class NativeSettingsActions(
    val open: () -> Unit,
    val back: () -> Unit,
    val setTheme: (NativeThemePreference) -> Unit,
    val setLanguage: (NativeLanguagePreference) -> Unit,
    val systemBars: (Boolean) -> Unit,
)

@Composable
internal fun AppearanceScreen(theme: NativeThemePreference, language: NativeLanguagePreference, actions: NativeSettingsActions) {
    BackHandler(onBack = actions.back)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TextButton(actions.back) { Text(stringResource(R.string.back)) }
        Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.settings_intro), color = Tone.muted)
        ChoiceGroup(stringResource(R.string.appearance), listOf(
            NativeThemePreference.SYSTEM to stringResource(R.string.theme_system),
            NativeThemePreference.LIGHT to stringResource(R.string.theme_light),
            NativeThemePreference.DARK to stringResource(R.string.theme_dark),
            NativeThemePreference.AMOLED to stringResource(R.string.theme_amoled)), theme, actions.setTheme)
        ChoiceGroup(stringResource(R.string.language), listOf(
            NativeLanguagePreference.SYSTEM to stringResource(R.string.language_system),
            NativeLanguagePreference.ENGLISH to "English",
            NativeLanguagePreference.ITALIAN to "Italiano"), language, actions.setLanguage)
        Text(stringResource(R.string.language_help), style = MaterialTheme.typography.bodySmall, color = Tone.muted)
    }
}

@Composable
private fun <T> ChoiceGroup(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = Tone.card)) {
        Column(Modifier.padding(vertical = 8.dp).selectableGroup()) {
            Text(title, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.titleMedium)
            options.forEach { (value, label) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(value == selected, role = Role.RadioButton) { if (value != selected) onSelect(value) }
                    .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = value == selected, onClick = null)
                    Text(label, Modifier.padding(start = 12.dp))
                }
            }
        }
    }
}
