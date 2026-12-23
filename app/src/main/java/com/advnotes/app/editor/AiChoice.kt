package com.advnotes.app.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.data.ProviderType
import com.advnotes.app.data.SettingsStore
import com.advnotes.app.i18n.tr
import com.advnotes.app.ui.L
import com.advnotes.app.ui.PanelItem
import com.advnotes.app.ui.PanelMenu
import com.advnotes.app.ui.effortSuffix

/** The AIs set up in Settings (signed in, a key, a server or a downloaded model), in the order Settings lists them. */
fun linkedAis(st: SettingsStore): List<ProviderType> {
    val app = AdvNotesApp.instance
    return ProviderType.entries.filter { p ->
        when (p) {
            ProviderType.CLAUDE_CODE -> app.claudeCode.isSignedIn()
            ProviderType.CHATGPT -> app.chatGpt.isSignedIn()
            ProviderType.CUSTOM_OPENAI, ProviderType.CUSTOM_ANTHROPIC -> st.baseUrl(p).isNotBlank()
            ProviderType.LOCAL -> st.state.value.localModel != null
            else -> st.apiKey(p).isNotBlank()
        }
    }
}

/** A short name for an AI: "Claude", "Gemini", or a custom server's own name ("DeepSeek" for api.deepseek.com). */
fun aiName(p: ProviderType, st: SettingsStore): String = when (p) {
    ProviderType.CLAUDE_CODE -> "Claude"
    ProviderType.ANTHROPIC -> "Claude (API)"
    ProviderType.GEMINI -> "Gemini"
    ProviderType.OPENAI -> "OpenAI"
    ProviderType.CHATGPT -> "ChatGPT"
    ProviderType.OPENROUTER -> "OpenRouter"
    ProviderType.LOCAL -> tr("On this device")
    ProviderType.CUSTOM_OPENAI, ProviderType.CUSTOM_ANTHROPIC -> serverName(st.baseUrl(p))
}

internal fun serverName(url: String): String {
    val host = url.substringAfter("://").substringBefore('/').substringBefore(':')
    val parts = host.split('.').filter { it.isNotBlank() }
    val name = when {
        host.isBlank() -> return tr("Custom")
        host.first().isDigit() || parts.size < 2 -> return host
        else -> parts[parts.size - 2]
    }
    return KNOWN[name] ?: name.replaceFirstChar { it.uppercase() }
}
private val KNOWN = mapOf("deepseek" to "DeepSeek", "openai" to "OpenAI", "mistral" to "Mistral", "groq" to "Groq", "x" to "xAI", "moonshot" to "Moonshot")

/** "claude-opus-5-5" → "Opus 5.5", "gemini-4-hydrogen" → "Hydrogen", "deepseek-flash" → "Flash"; anything else as it is. */
internal fun modelName(id: String): String {
    Regex("""^claude-([a-z]+)-(\d+)-(\d+)""").find(id)?.let { m -> return m.groupValues[1].replaceFirstChar { it.uppercase() } + " " + m.groupValues[2] + "." + m.groupValues[3] }
    Regex("""^gemini-(?:\d+(?:\.\d+)?-)?([a-z]+)$""").find(id)?.let { m -> return m.groupValues[1].replaceFirstChar { it.uppercase() } }
    Regex("""^deepseek-([a-z]+)$""").find(id)?.let { m -> return m.groupValues[1].replaceFirstChar { it.uppercase() } }
    return id.substringAfterLast('/')
}

private fun model(p: ProviderType, st: SettingsStore) = if (p == ProviderType.LOCAL) st.state.value.localModel.orEmpty() else st.model(p)

/**
 * Beside the AI lasso's shape choice: which AI answers, picked from those set up in Settings. The same choice as in
 * Settings, so it holds everywhere until changed again.
 */
@Composable
fun AiChoice(vertical: Boolean) {
    val st = AdvNotesApp.instance.settings
    val s by st.state.collectAsState()
    var open by remember { mutableStateOf(false) }
    val now = s.provider
    val cs = MaterialTheme.colorScheme
    Box {
        Row(
            Modifier.height(40.dp).clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainerHighest)
                .clickable { open = true }.padding(horizontal = 10.dp).semantics { contentDescription = tr("Choose the AI") },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(L.AutoAwesome, null, Modifier.size(18.dp), tint = cs.primary)
            if (!vertical) {
                Spacer(Modifier.width(6.dp))
                Text(aiName(now, st) + " · " + modelName(model(now, st)), Modifier.widthIn(max = 170.dp),
                    style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(L.UnfoldMore, null, Modifier.size(16.dp))
            }
        }
        PanelMenu(open, { open = false }, title = tr("AI for the lasso")) {
            val linked = linkedAis(st).ifEmpty { listOf(now) }
            for (p in linked) {
                PanelItem(aiName(p, st) + " · " + modelName(model(p, st)) + effortSuffix(st.effort(p)), L.AutoAwesome,
                    trailing = if (p == now) ({ Icon(L.Check, tr("In use"), Modifier.size(18.dp), tint = cs.primary) }) else null) {
                    st.update { it.copy(provider = p) }; open = false
                }
            }
            if (linked.size < 2) Text(tr("Set up more AIs in Settings → AI to switch between them here."),
                Modifier.padding(horizontal = 18.dp, vertical = 8.dp).widthIn(max = 260.dp),
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}
