package com.advnotes.app.tools

import com.advnotes.app.ui.L
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.collectAsState
import com.advnotes.app.ui.apply
import com.advnotes.app.i18n.tr

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import com.advnotes.app.ui.PanelMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.advnotes.app.ai.ChatMessage
import com.advnotes.app.ai.MathSolver
import com.advnotes.app.ai.VisionRequest
import com.advnotes.app.data.AppJson
import com.advnotes.app.model.newId
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** General-purpose AI chat for everything the solver doesn't cover. */
object AiChatTool : NotebookTool {
    override val id = "aichat"
    override val requiresAi = true
    override val name  get() = tr("AI chat")
    override val description  get() = tr("Ask anything: explanations, essays, languages, quizzes, flashcards; can look at your selection or page")
    override val icon = L.Chat

    private const val SYSTEM = """You are a helpful study assistant inside a handwriting note-taking app.
Help with anything the student asks: explanations, summaries, essays and writing feedback, languages and translation,
quizzes and flashcards, planning, coding. If an image is attached it is part of their notebook (handwriting or a printed page).
Answer in plain text without Markdown headings, tables or LaTeX; use "•" for lists and Unicode for math (x², √, π, →).
Be concise unless asked for detail."""

    @Serializable
    data class Msg(val user: Boolean, val text: String, val attached: String? = null, val steps: List<com.advnotes.app.ui.ToolStep> = emptyList())

    @Serializable
    data class Chat(val id: String = newId(), val title: String = "New chat", val messages: List<Msg> = emptyList(), val updated: Long = System.currentTimeMillis())

    private val chatsSer = ListSerializer(Chat.serializer())

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    override fun Content(host: ToolHost) {
        val scope = rememberCoroutineScope()
        val clipboard = LocalClipboardManager.current
        val chats = remember {
            mutableStateListOf<Chat>().apply { runCatching { addAll(AppJson.decodeFromString(chatsSer, host.storage.get("chats")!!)) } }
        }
        var current by remember { mutableStateOf(chats.maxByOrNull { it.updated } ?: Chat()) }
        var input by remember { mutableStateOf("") }
        var attach by remember { mutableStateOf<String?>(null) }   // null, "selection", "page"
        var streaming by remember { mutableStateOf<String?>(null) }
        var job by remember { mutableStateOf<Job?>(null) }
        var error by remember { mutableStateOf<String?>(null) }
        var historyMenu by remember { mutableStateOf(false) }
        var liveSteps by remember { mutableStateOf<List<com.advnotes.app.ui.ToolStep>>(emptyList()) }
        val devMode = com.advnotes.app.AdvNotesApp.instance.settings.state.collectAsState().value.developerMode
        var confirmDelete by remember { mutableStateOf<Chat?>(null) }
        fun deleteChat(c: Chat) {
            chats.removeAll { it.id == c.id }
            host.storage.set("chats", AppJson.encodeToString(chatsSer, chats.toList()))
            if (current.id == c.id) { job?.cancel(); current = Chat(); error = null }
            if (chats.isEmpty()) historyMenu = false
        }
        var photo by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
        val context = LocalContext.current
        var cameraUri by remember { mutableStateOf<android.net.Uri?>(null) }
        fun loadPhoto(uri: android.net.Uri?) {
            if (uri == null) return
            val bmp = loadScaled(context, uri)
            if (bmp == null) error = tr("Couldn't open that image.") else { photo = bmp; error = null }
        }
        val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { loadPhoto(it) }
        val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> if (ok) loadPhoto(cameraUri) }
        val listState = rememberLazyListState()

        fun save(c: Chat) {
            current = c
            val i = chats.indexOfFirst { it.id == c.id }
            if (i >= 0) chats[i] = c else chats.add(c)
            while (chats.size > 30) chats.remove(chats.minByOrNull { it.updated })
            host.storage.set("chats", AppJson.encodeToString(chatsSer, chats.toList()))
        }

        fun send(text: String, attachment: String? = attach) {
            val pic = photo
            if ((text.isBlank() && pic == null) || streaming != null) return
            error = null
            val image = when (attachment) {
                "selection" -> host.selectionImage() ?: run { error = tr("Select something with the lasso first."); return }
                "page" -> host.pageImage()
                else -> null
            }
            val images = listOfNotNull(image, pic).map { MathSolver.png(it) }
            val label = listOfNotNull(attachment, pic?.let { "photo" }).joinToString("+").ifEmpty { null }
            val prompt = text.trim().ifEmpty { "What's in this photo?" }
            val msgs = current.messages + Msg(true, prompt, label)
            val title = if (current.messages.isEmpty()) prompt.take(40) else current.title
            save(current.copy(messages = msgs, title = title, updated = System.currentTimeMillis()))
            input = ""; attach = null; photo = null
            streaming = ""
            liveSteps = emptyList()
            job = scope.launch {
                try {
                    // Only the newest turn carries the image; earlier ones are text.
                    val history = msgs.mapIndexed { i, m ->
                        ChatMessage(m.user, m.text, if (i == msgs.size - 1) images else emptyList())
                    }
                    val tools = com.advnotes.app.mcp.McpHub.aiTools()
                    val req = VisionRequest((if (tools.isEmpty()) SYSTEM else SYSTEM + com.advnotes.app.ui.TOOL_GUIDANCE) + com.advnotes.app.ui.replyLanguageRule(), history, tools,
                        onTool = { e -> liveSteps = liveSteps.apply(e) })
                    val answer = host.ai().complete(req) { streaming = it }
                    save(current.copy(messages = current.messages + Msg(false, answer.trim(), steps = liveSteps), updated = System.currentTimeMillis()))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    streaming?.takeIf { it.isNotBlank() }?.let { save(current.copy(messages = current.messages + Msg(false, "$it …"))) }
                } catch (e: Exception) {
                    error = e.message ?: e.toString()
                }
                streaming = null
            }
        }

        LaunchedEffect(current.messages.size, streaming != null) {
            val n = current.messages.size + (if (streaming != null) 1 else 0)
            if (n > 0) listState.animateScrollToItem(n - 1)
        }

        confirmDelete?.let { c ->
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { confirmDelete = null },
                title = { Text(tr("Delete chat?")) },
                text = { Text(tr("“{0}” will be deleted.", c.title)) },
                confirmButton = { androidx.compose.material3.TextButton(onClick = { deleteChat(c); confirmDelete = null }) { Text(tr("Delete"), color = MaterialTheme.colorScheme.error) } },
                dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmDelete = null }) { Text(tr("Cancel")) } },
            )
        }
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(current.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(host.aiLabel(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box {
                    IconButton(onClick = { historyMenu = true }, enabled = chats.isNotEmpty()) { Icon(L.History, tr("Past chats")) }
                    PanelMenu(historyMenu, { historyMenu = false }, Modifier.heightIn(max = 400.dp)) {
                        chats.sortedByDescending { it.updated }.forEach { c ->
                            DropdownMenuItem(
                                text = { Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                onClick = { current = c; historyMenu = false },
                                trailingIcon = {
                                    IconButton(onClick = { confirmDelete = c }) { Icon(L.Delete, tr("Delete chat")) }
                                },
                            )
                        }
                    }
                }
                if (current.messages.isNotEmpty()) IconButton(onClick = { confirmDelete = current }) { Icon(L.Delete, tr("Delete this chat")) }
                IconButton(onClick = { job?.cancel(); current = Chat(); error = null }) { Icon(L.Add, tr("New chat")) }
            }
            HorizontalDivider()

            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (current.messages.isEmpty() && streaming == null) item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(tr("Ask anything — this chat can also look at your lasso selection or the visible page."),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        listOf(
                            tr("Explain my selection simply") to "selection",
                            tr("Quiz me on this page with 5 questions") to "page",
                            tr("Make flashcards (front – back) from this page") to "page",
                            tr("Translate my selection into English") to "selection",
                            tr("Check the grammar of my selection") to "selection",
                        ).forEach { (p, a) -> AssistChip(onClick = { send(p, a) }, label = { Text(p) }) }
                    }
                }
                itemsIndexed(current.messages) { _, m ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (!m.user && m.steps.isNotEmpty()) com.advnotes.app.ui.ToolStepsView(m.steps, devMode)
                        Bubble(m.user, m.text, m.attached,
                            onInsert = { host.insertText(m.text) }, onCopy = { clipboard.setText(AnnotatedString(m.text)) })
                    }
                }
                streaming?.let { s ->
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            com.advnotes.app.ui.ToolStepsView(liveSteps, devMode)
                            if (s.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.size(8.dp)); Text(tr("Thinking…"))
                            } else Bubble(false, s, null, {}, {})
                        }
                    }
                }
                error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
            }

            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(attach == "selection", { attach = if (attach == "selection") null else "selection" }, label = { Text(tr("📎 Selection")) })
                FilterChip(attach == "page", { attach = if (attach == "page") null else "page" }, label = { Text(tr("📎 Visible page")) })
            }
            photo?.let { bmp ->
                Box(Modifier.padding(start = 12.dp, top = 6.dp)) {
                    Image(bmp.asImageBitmap(), "Attached photo", Modifier.height(72.dp).widthIn(max = 160.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
                    IconButton(onClick = { photo = null }, Modifier.align(Alignment.TopEnd).size(24.dp)
                        .photoCloseBg()) { Icon(L.Close, tr("Remove photo"), Modifier.size(16.dp), tint = androidx.compose.ui.graphics.Color.White) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = {
                    runCatching {
                        val dir = java.io.File(context.cacheDir, "camera").apply { mkdirs() }
                        val f = java.io.File(dir, "chat.jpg")
                        val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", f)
                        cameraUri = uri
                        takePhoto.launch(uri)
                    }.onFailure { error = tr("No camera app available.") }
                }) { Icon(L.PhotoCamera, tr("Take photo")) }
                IconButton(onClick = {
                    pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }) { Icon(L.PhotoLibrary, tr("Choose photo")) }
                OutlinedTextField(input, { input = it }, Modifier.weight(1f).heightIn(max = 140.dp), placeholder = { Text(tr("Message")) })
                if (streaming != null) IconButton(onClick = { job?.cancel() }) { Icon(L.Stop, tr("Stop")) }
                else IconButton(onClick = { send(input) }, enabled = input.isNotBlank() || photo != null) { Icon(L.Send, tr("Send")) }
            }
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun Bubble(user: Boolean, text: String, attached: String?, onInsert: () -> Unit, onCopy: () -> Unit) {
        var menu by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = if (user) Arrangement.End else Arrangement.Start) {
            Box {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (user) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.widthIn(max = 520.dp).combinedClickable(onLongClickLabel = if (user) null else tr("More"), onClick = {}, onLongClick = { if (!user) menu = true }),
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        if (attached != null) Text("📎 " + attached.split("+").joinToString(" + ") { if (it == "page") "visible page" else it },
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (user) Text(text) else SelectionContainer { Text(text) }
                        if (!user) Row {
                            Text(tr("Write on page"), Modifier.combinedClickable(role = Role.Button, onClick = onInsert).padding(top = 6.dp, end = 12.dp),
                                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                            Text(tr("Copy"), Modifier.combinedClickable(role = Role.Button, onClick = onCopy).padding(top = 6.dp),
                                color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                PanelMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text(tr("Write on page")) }, onClick = { onInsert(); menu = false })
                    DropdownMenuItem(text = { Text(tr("Copy")) }, onClick = { onCopy(); menu = false })
                }
            }
        }
    }

    /** Decodes an image, downscaled so its longer side is at most [maxSide] and upright. */
    private fun loadScaled(context: android.content.Context, uri: android.net.Uri, maxSide: Int = 1600): android.graphics.Bitmap? = runCatching {
        if (android.os.Build.VERSION.SDK_INT < 28) {
            val cr = context.contentResolver
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            cr.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
            var sample = 1
            while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
            return@runCatching cr.openInputStream(uri)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
            }
        }
        val src = android.graphics.ImageDecoder.createSource(context.contentResolver, uri)
        android.graphics.ImageDecoder.decodeBitmap(src) { dec, info, _ ->
            val w = info.size.width; val h = info.size.height
            val f = maxSide.toFloat() / maxOf(w, h)
            if (f < 1f) dec.setTargetSize((w * f).toInt().coerceAtLeast(1), (h * f).toInt().coerceAtLeast(1))
            dec.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
        }
    }.getOrNull()
}

private fun Modifier.photoCloseBg() =
    this.then(Modifier.background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.55f), androidx.compose.foundation.shape.CircleShape))
