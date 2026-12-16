package com.advnotes.app.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.ai.DevLog
import com.advnotes.app.ai.Http
import com.advnotes.app.i18n.tr
import com.advnotes.app.mcp.McpHub
import com.advnotes.app.mcp.McpServerConfig
import com.advnotes.app.python.PyResult
import com.advnotes.app.python.PythonRuntime
import com.advnotes.app.tools.market.Marketplace
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** An entry of the MCP server list in the tools repository (mcp/index.json). */
@Serializable
data class McpStoreEntry(
    val id: String,
    val name: String,
    val description: String = "",
    val url: String,
    /** "none", "optional" or "token". */
    val auth: String = "none",
    val tokenHelp: String = "",
    val homepage: String = "",
    /** Checked to answer the MCP handshake when the list was last updated. */
    val verified: Boolean = false,
)

@Serializable
private data class McpStore(val servers: List<McpStoreEntry> = emptyList())

/** Settings → AI: Python on the device and MCP servers. */
@Composable
fun AiToolsSection() {
    val app = AdvNotesApp.instance
    val s by app.settings.state.collectAsState()
    val servers by McpHub.servers.collectAsState()
    val states by McpHub.states.collectAsState()
    val py by PythonRuntime.status.collectAsState()
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf<McpStoreEntry?>(null) }
    var addCustom by remember { mutableStateOf(false) }
    var store by remember { mutableStateOf(false) }

    FieldLabel(tr("Tools for the AI (MCP)"), tr("Let the AI call tools while it answers, instead of working everything out by hand."))
    SwitchRow(
        tr("Python on this device"),
        tr("Calculations, algebra and plots run in real Python (numpy, sympy, scipy, matplotlib). The first use downloads about 15 MB; libraries download when first needed. Nothing leaves the device."),
        s.pythonTool,
    ) { v -> app.settings.update { it.copy(pythonTool = v) } }
    if (s.pythonTool) {
        val stored = remember(py) { PythonRuntime.downloadedBytes() }
        Text(
            when (val p = py) {
                is PythonRuntime.Status.Ready -> tr("Python {0} is running.", p.version)
                is PythonRuntime.Status.Starting -> p.message
                is PythonRuntime.Status.Failed -> tr("Python couldn't start: {0}", p.message)
                PythonRuntime.Status.Stopped -> if (stored > 0) tr("Downloaded ({0} MB); starts when needed.", stored / 1_000_000) else tr("Not downloaded yet; it downloads the first time the AI needs it.")
            },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (py !is PythonRuntime.Status.Ready) OutlinedButton(onClick = { scope.launch { runCatching { PythonRuntime.start() } } }) { Text(tr("Download & start now")) }
            if (stored > 0) TextButton(onClick = { PythonRuntime.clearDownloads() }) { Text(tr("Delete downloads")) }
        }
    }

    Spacer(Modifier.size(4.dp))
    Text(tr("MCP servers"), style = MaterialTheme.typography.titleSmall)
    if (servers.isEmpty()) Text(tr("None yet. Add one from the list, or by URL."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    servers.forEach { cfg ->
        val st = states[cfg.id]
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClickLabel = tr("Reconnect"), role = Role.Button) { scope.launch { McpHub.connect(cfg, force = true) } }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(cfg.name, style = MaterialTheme.typography.bodyLarge)
                Text(
                    when (st) {
                        is McpHub.State.Ready -> tr("{0} tools", st.tools.size)
                        is McpHub.State.Failed -> st.message
                        McpHub.State.Connecting -> tr("Connecting…")
                        else -> cfg.url
                    },
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    color = if (st is McpHub.State.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (st is McpHub.State.Connecting) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Switch(cfg.enabled, { McpHub.setEnabled(cfg.id, it) }, Modifier.semantics { contentDescription = tr("Enable {0}", cfg.name) })
            IconButton(onClick = { McpHub.remove(cfg.id) }) { Icon(Icons.Default.Delete, tr("Remove {0}", cfg.name)) }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { store = true }) { Text(tr("Browse MCP servers")) }
        OutlinedButton(onClick = { addCustom = true }) { Text(tr("Add by URL")) }
    }
    Text(tr("Only remote (HTTP) MCP servers work on a phone. Tools you enable are offered to the AI in the chat and the solver."),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    if (store) McpStoreDialog(installed = servers.mapNotNull { it.storeId }.toSet(), onDismiss = { store = false }) { e -> store = false; adding = e }
    adding?.let { e ->
        AddMcpServerDialog(e.name, e.url, e.auth, e.tokenHelp, onDismiss = { adding = null }) { name, url, token ->
            adding = null
            val cfg = McpServerConfig(name = name, url = url, storeId = e.id)
            McpHub.add(cfg, token); scope.launch { McpHub.connect(cfg) }
        }
    }
    if (addCustom) AddMcpServerDialog("", "", "optional", "", onDismiss = { addCustom = false }) { name, url, token ->
        addCustom = false
        val cfg = McpServerConfig(name = name, url = url)
        McpHub.add(cfg, token); scope.launch { McpHub.connect(cfg) }
    }
}

@Composable
private fun AddMcpServerDialog(name0: String, url0: String, auth: String, help: String, onDismiss: () -> Unit, onAdd: (String, String, String?) -> Unit) {
    var name by remember { mutableStateOf(name0) }
    var url by remember { mutableStateOf(url0) }
    var token by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (name0.isBlank()) tr("Add MCP server") else name0) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text(tr("Name")) }, singleLine = true)
                OutlinedTextField(url, { url = it }, label = { Text("URL") }, singleLine = true, placeholder = { Text("https://example.com/mcp") })
                if (auth != "none") OutlinedTextField(token, { token = it }, singleLine = true,
                    label = { Text(if (auth == "token") tr("Token (required)") else tr("Token (optional)")) })
                if (help.isNotBlank()) Text(help, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank() && url.startsWith("http") && (auth != "token" || token.isNotBlank()),
                onClick = { onAdd(name.trim(), url.trim(), token.ifBlank { null }) }) { Text(tr("Add")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel")) } },
    )
}

@Composable
private fun McpStoreDialog(installed: Set<String>, onDismiss: () -> Unit, onPick: (McpStoreEntry) -> Unit) {
    var list by remember { mutableStateOf<List<McpStoreEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        try {
            list = Http.json.decodeFromString(McpStore.serializer(), Marketplace.fetchText("mcp/index.json")).servers
        } catch (e: Exception) { error = e.message ?: e.toString() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("MCP servers")) },
        text = {
            when {
                error != null -> Text(error!!, color = MaterialTheme.colorScheme.error)
                list == null -> Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                else -> LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(list!!, key = { it.id }) { e ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable(enabled = e.id !in installed) { onPick(e) }.padding(12.dp)) {
                            Text(e.name + if (e.id in installed) " · " + tr("Added") else "", style = MaterialTheme.typography.titleSmall)
                            Text(e.description, style = MaterialTheme.typography.bodySmall)
                            Text(
                                listOfNotNull(
                                    when (e.auth) { "token" -> tr("needs a token"); "optional" -> tr("token optional"); else -> tr("no sign-up") },
                                    if (!e.verified) tr("not yet verified") else null,
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("Close")) } },
    )
}

// ---------------------------------------------------------------------------------------------
// Developer mode screens
// ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DevScaffold(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    Scaffold(topBar = {
        TopAppBar(title = { Text(title) }, navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Back")) } },
            actions = { actions() })
    }) { pad ->
        // Edge-to-edge: make room for the keyboard ourselves, so the console's input stays above it.
        Box(Modifier.padding(pad).consumeWindowInsets(pad).imePadding().fillMaxSize()) { content() }
    }
}

/** Everything the app logged: AI requests, tool calls, MCP traffic, Python, web tools and the on-device model. */
@Composable
fun DevLogsScreen(onBack: () -> Unit) {
    val v by DevLog.version.collectAsState()
    var tab by remember { mutableStateOf("ai") }
    val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.ROOT) }
    DevScaffold(tr("Logs"), onBack, actions = {
        IconButton(onClick = { DevLog.clear(); com.advnotes.app.ai.LlamaLog.clear() }) { Icon(Icons.Default.Delete, tr("Clear")) }
    }) {
        Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("ai" to "AI", "tool" to tr("Tool calls"), "mcp" to "MCP", "python" to "Python", "all" to tr("All"), "llama" to tr("On-device model"), "crash" to tr("Last crash"))
                    .forEach { (k, l) -> FilterChip(tab == k, { tab = k }, label = { Text(l) }) }
            }
            val lines = remember(v, tab) {
                if (tab == "llama") com.advnotes.app.ai.LlamaLog.text().lines()
                else if (tab == "crash") com.advnotes.app.AdvNotesApp.instance.crashFile.let { f ->
                    // Shown oldest line first: the list below is reversed.
                    if (f.exists()) f.readText().lines().reversed() else listOf(tr("No crash recorded."))
                }
                else DevLog.all().filter { tab == "all" || it.tag == tab }.map { "${fmt.format(Date(it.time))} [${it.tag}] ${it.text}" }
            }
            SelectionContainer {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(lines.reversed()) { l -> Text(l, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp)) }
                }
            }
        }
    }
}

/** A small Python REPL on the same interpreter the AI uses. */
@Composable
fun PythonConsoleScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val status by PythonRuntime.status.collectAsState()
    var code by remember { mutableStateOf("import sympy as sp\nx = sp.symbols('x')\nsp.integrate(sp.sin(x)**2, x)") }
    var history by remember { mutableStateOf<List<Pair<String, PyResult>>>(emptyList()) }
    var running by remember { mutableStateOf(false) }
    DevScaffold(tr("Python console"), onBack, actions = {
        IconButton(onClick = { PythonRuntime.restart(); history = emptyList() }) { Icon(Icons.Default.Refresh, tr("Restart Python")) }
    }) {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                when (val st = status) {
                    is PythonRuntime.Status.Ready -> "Python ${st.version} · Pyodide ${PythonRuntime.VERSION}"
                    is PythonRuntime.Status.Starting -> st.message
                    is PythonRuntime.Status.Failed -> st.message
                    PythonRuntime.Status.Stopped -> tr("Starts on the first run.")
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(history) { (c, r) ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(10.dp)) {
                        Text(c.lines().joinToString("\n") { ">>> $it" }, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        SelectionContainer { Text(r.text(), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                            color = if (r.ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error) }
                        r.images.forEach { png ->
                            android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size)?.let {
                                Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(8.dp)).background(androidx.compose.ui.graphics.Color.White))
                            }
                        }
                    }
                }
            }
            OutlinedTextField(code, { code = it }, Modifier.fillMaxWidth().heightIn(min = 110.dp, max = 260.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = !running && code.isNotBlank(), onClick = {
                    running = true
                    val c = code
                    scope.launch {
                        val r = runCatching { PythonRuntime.run(c) }.getOrElse { PyResult("", "", null, it.message ?: it.toString(), emptyList()) }
                        history = history + (c to r); running = false
                    }
                }) { Icon(Icons.Default.PlayArrow, null); Spacer(Modifier.width(6.dp)); Text(tr("Run")) }
                if (running) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
    }
}

/** Lists each MCP server's tools and calls one with JSON arguments. */
@Composable
fun McpInspectorScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val servers by McpHub.servers.collectAsState()
    val states by McpHub.states.collectAsState()
    var selected by remember { mutableStateOf<Pair<McpServerConfig?, String>?>(null) }   // server (null = Python), tool
    var args by remember { mutableStateOf("{}") }
    var output by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(servers) { servers.forEach { scope.launch { McpHub.connect(it) } } }
    DevScaffold(tr("MCP inspector"), onBack) {
        Column(Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Python (${tr("on this device")})", style = MaterialTheme.typography.titleSmall)
            McpHub.pythonTools().forEach { t ->
                FilterChip(selected?.first == null && selected?.second == t.name, { selected = null to t.name; args = if (t.name == "run_python") "{\"code\": \"print(2**100)\"}" else "{\"name\": \"\"}" },
                    label = { Text(t.name) })
            }
            servers.forEach { cfg ->
                HorizontalDivider()
                Text(cfg.name + " · " + cfg.url, style = MaterialTheme.typography.titleSmall)
                when (val st = states[cfg.id]) {
                    is McpHub.State.Ready -> st.tools.forEach { t ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(if (selected?.first?.id == cfg.id && selected?.second == t.name) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable { selected = cfg to t.name; args = "{}" }.padding(10.dp)) {
                            Text(t.name, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelLarge)
                            if (t.description.isNotBlank()) Text(t.description, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Text(t.inputSchema.toString(), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    is McpHub.State.Failed -> Text(st.message, color = MaterialTheme.colorScheme.error)
                    else -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            }
            selected?.let { (cfg, tool) ->
                HorizontalDivider()
                Text(tr("Call {0}", tool), style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(args, { args = it }, Modifier.fillMaxWidth().heightIn(min = 90.dp), label = { Text(tr("Arguments (JSON)")) },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                Button(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        output = try {
                            val a: JsonObject = Http.json.parseToJsonElement(args).jsonObject
                            val r = if (cfg == null) McpHub.pythonTools().first { it.name == tool }.run(a) else McpHub.call(cfg, tool, a)
                            (if (r.isError) "ERROR\n" else "") + r.text + if (r.images.isNotEmpty()) "\n[${r.images.size} image(s)]" else ""
                        } catch (e: Exception) { "ERROR\n" + (e.message ?: e.toString()) }
                        busy = false
                    }
                }) { Text(tr("Call")) }
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                if (output.isNotEmpty()) SelectionContainer {
                    Text(output, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest).padding(10.dp))
                }
            }
        }
    }
}

@Suppress("unused") private val unusedSer = ListSerializer(McpStoreEntry.serializer())
