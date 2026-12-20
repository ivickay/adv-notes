package com.advnotes.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.i18n.tr

/** The app's themes as small landscapes, applied at once; plain and code-editor colours under "More". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThemePicker(modifier: Modifier = Modifier) {
    val app = AdvNotesApp.instance
    val s by app.settings.state.collectAsState()
    val own = APP_THEMES.any { it.key == s.editorTheme }
    var more by remember { mutableStateOf(!own) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            APP_THEMES.forEach { t -> ThemeCard(t, s.editorTheme == t.key) { app.settings.update { it.copy(editorTheme = t.key) } } }
        }
        if (!more) { TextButton({ more = true }) { Text(tr("Plain and code-editor colours")) }; return@Column }
        FieldLabel(tr("Plain colours"), if (android.os.Build.VERSION.SDK_INT >= 31) tr("Wallpaper colours follow your phone's theme (Material You).") else null)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(s.themeSeed == 0 && s.editorTheme.isEmpty(), { app.settings.update { it.copy(themeSeed = 0, editorTheme = "") } },
                label = { Text(if (android.os.Build.VERSION.SDK_INT >= 31) tr("Wallpaper") else tr("Default")) })
            THEME_SEEDS.forEach { c -> ColorDot(c, s.themeSeed == c && s.editorTheme.isEmpty(), 34.dp) { app.settings.update { it.copy(themeSeed = c, editorTheme = "") } } }
            CustomColorDots(s.themeSeed.takeIf { it != 0 && s.editorTheme.isEmpty() }, 34.dp) { c -> app.settings.update { it.copy(themeSeed = c or 0xFF000000.toInt(), editorTheme = "") } }
        }
        FieldLabel(tr("Code-editor colours"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            EDITOR_THEMES.forEach { t -> EditorThemeSwatch(t, s.editorTheme == t.key, LocalAppDark.current) { app.settings.update { it.copy(editorTheme = t.key) } } }
        }
        if (!own) {
            FieldLabel(tr("Light or dark"), tr("For the plain and code-editor colours."))
            Segmented(listOf("SYSTEM" to tr("System"), "LIGHT" to tr("Light"), "DARK" to tr("Dark")), s.themeMode, { k -> app.settings.update { it.copy(themeMode = k) } })
        }
    }
}

/** A tiny app in the theme's colours in front of its landscape. */
@Composable
private fun ThemeCard(t: AppTheme, selected: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    Column(Modifier.width(132.dp).selectable(selected, role = Role.RadioButton, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().height(84.dp).clip(shape).background(Color(t.bg))
                .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, shape),
        ) {
            ThemeScene(t, Modifier.fillMaxSize())
            Row(Modifier.fillMaxWidth().height(15.dp).background(Color(t.rail)).padding(horizontal = 7.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(22.dp, 5.dp).background(Color(t.ink), CircleShape))
                Box(Modifier.size(7.dp).background(Color(t.accent), CircleShape)); Box(Modifier.size(7.dp).background(Color(t.second), CircleShape))
            }
            if (selected) Box(Modifier.align(Alignment.BottomEnd).padding(7.dp).size(22.dp).background(MaterialTheme.colorScheme.primary, CircleShape), contentAlignment = Alignment.Center) {
                Icon(L.Check, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
        Text(t.name, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelLarge)
    }
}
