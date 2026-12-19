package com.advnotes.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.i18n.tr

/** The app's themes as swatches, light or dark, applied at once. The same choice as in Settings → Appearance. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThemePicker(modifier: Modifier = Modifier) {
    val app = AdvNotesApp.instance
    val s by app.settings.state.collectAsState()
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("SYSTEM" to tr("System"), "LIGHT" to tr("Light"), "DARK" to tr("Dark")).forEach { (k, label) ->
                FilterChip(s.themeMode == k, { app.settings.update { it.copy(themeMode = k) } }, label = { Text(label) })
            }
            FilterChip(s.editorTheme.isEmpty(), { app.settings.update { it.copy(editorTheme = "") } }, label = { Text(tr("Default")) })
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            EDITOR_THEMES.forEach { t -> EditorThemeSwatch(t, s.editorTheme == t.key, LocalAppDark.current) { app.settings.update { it.copy(editorTheme = t.key) } } }
        }
    }
}
