package com.advnotes.app.ui

import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.layout.onGloballyPositioned
import com.advnotes.app.model.FolderTree
import com.advnotes.app.model.Folder
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import com.advnotes.app.i18n.tr
import com.advnotes.app.i18n.trn

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.export.PdfExporter
import com.advnotes.app.model.COVER_COLORS
import com.advnotes.app.model.Notebook
import com.advnotes.app.model.NotebookSummary
import com.advnotes.app.model.PaperColor
import com.advnotes.app.model.PaperStyle
import com.advnotes.app.model.TRASH_DAYS
import com.advnotes.app.sync.SyncStatus
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

@Composable
fun LibraryScreen(
    onOpen: (String) -> Unit,
    onSettings: () -> Unit,
    onTrash: () -> Unit = {},
    sharedFiles: List<android.net.Uri> = emptyList(),
    onShareConsumed: () -> Unit = {},
) {
    val app = AdvNotesApp.instance
    val allNotebooks by app.repo.summaries.collectAsState()
    val notebooks = remember(allNotebooks) { allNotebooks.filter { it.trashedAt == null } }
    val sync by app.drive.status.collectAsState()
    val settings by app.settings.state.collectAsState()
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var creating by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<NotebookSummary?>(null) }
    var deleting by remember { mutableStateOf<NotebookSummary?>(null) }

    var importing by remember { mutableStateOf(false) }
    var importInto by remember { mutableStateOf<String?>(null) }
    // PDFs wait here for "how should new pages look?" before they are imported.
    class PendingImport(val uris: List<android.net.Uri>, val done: () -> Unit)
    var pendingImport by remember { mutableStateOf<PendingImport?>(null) }

    suspend fun runImport(uris: List<android.net.Uri>, pdf: com.advnotes.app.importer.PdfImportOptions?, done: () -> Unit) {
        importing = true
        try {
            val result = app.importer.importShared(uris, pdf, importInto)
            // Imported while in a folder: that is where they belong.
            importInto?.let { f -> app.repo.moveTo(result.notebooks.filter { it.notebook.folder == null }.map { it.notebook.id }, f) }
            done()
            when {
                result.notebooks.isEmpty() -> snackbar.showSnackbar(result.errors.firstOrNull() ?: "Import failed")
                result.notebooks.size == 1 && result.errors.isEmpty() -> {
                    result.notebooks[0].warnings.firstOrNull()?.let { scope.launch { snackbar.showSnackbar(it) } }
                    onOpen(result.notebooks[0].notebook.id)
                }
                else -> snackbar.showSnackbar(
                    "Imported ${result.notebooks.size} notebook(s)" + (result.errors.firstOrNull()?.let { " · $it" } ?: "")
                )
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            done()
            snackbar.showSnackbar(e.message ?: "Import failed")
        } finally {
            importing = false
        }
    }

    /** Starts an import; asks about the paper for new pages first when any file is a PDF. */
    suspend fun beginImport(uris: List<android.net.Uri>, done: () -> Unit = {}) {
        if (uris.any { app.importer.isPdf(it) }) pendingImport = PendingImport(uris, done)
        else runImport(uris, null, done)
    }

    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> if (uris.isNotEmpty()) scope.launch { beginImport(uris) } }

    LaunchedEffect(sharedFiles) {
        if (sharedFiles.isNotEmpty()) beginImport(sharedFiles, onShareConsumed)
    }

    val driveAuth = rememberDriveAuthLauncher { ok ->
        if (ok) com.advnotes.app.sync.SyncWorker.runNow(ctx)
    }

    var update by remember { mutableStateOf<com.advnotes.app.update.Update?>(null) }
    LaunchedEffect(Unit) {
        if (app.settings.state.value.checkUpdates) update = com.advnotes.app.update.Updater.checkQuietly()
    }
    update?.let { UpdateDialog(it) { update = null } }
    if (update == null) com.advnotes.app.timetable.LessonPrompt(notebooks, onOpen)
    com.advnotes.app.timetable.ReminderPermission()

    LaunchedEffect(Unit) {
        app.repo.refresh()
        app.repo.purgeTrash()
        launch { app.repo.prepareOutlines() }
        if (settings.autoSync) app.drive.sync()
    }
    LaunchedEffect(sync) {
        when (val s = sync) {
            is SyncStatus.Error -> snackbar.showSnackbar(tr("Backup failed: {0}", s.message))
            SyncStatus.NeedsSignIn -> {
                val r = snackbar.showSnackbar("Google Drive needs permission again", actionLabel = "Reconnect")
                if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) driveAuth()
            }
            else -> Unit
        }
    }

    val folders by app.repo.folders.collectAsState()
    val tree = remember(folders) { FolderTree(folders) }
    var query by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var searching by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var byName by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var at by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val here = tree[at]
    // Notebooks ("n:id") and folders ("f:id") ticked for moving or deleting; null when not choosing.
    var picked by remember { mutableStateOf<Set<String>?>(null) }
    var folderDialog by remember { mutableStateOf<Pair<Folder?, String?>?>(null) }   // folder to edit (or null), parent
    var deletingFolder by remember { mutableStateOf<Folder?>(null) }
    var moving by remember { mutableStateOf<Set<String>?>(null) }
    val openImport = { importInto = if (searching) null else here?.id; importLauncher.launch(arrayOf("*/*")) }
    val shownFolders = if (searching) (if (query.isNotBlank()) folders.filter { it.name.contains(query.trim(), ignoreCase = true) } else emptyList()) else tree.children(here?.id)
    val shown = remember(notebooks, query, byName, searching, at, tree) {
        notebooks.filter { nb ->
            if (searching) query.isBlank() || nb.title.contains(query.trim(), ignoreCase = true) else tree[nb.folder]?.id == tree[at]?.id
        }.let { l -> if (byName) l.sortedBy { it.title.lowercase() } else l.sortedByDescending { it.updatedAt } }
    }
    val drag = remember { LibraryDrag() }
    drag.allowed = { to ->
        val id = to.ifEmpty { null }
        drag.keys.all { k -> if (k.startsWith("f:")) k.drop(2).let { tree.canMove(it, id) && tree[tree[it]?.parent]?.id != id } else tree[notebooks.firstOrNull { n -> n.id == k.drop(2) }?.folder]?.id != id }
    }
    /** Moves folders and notebooks by key, with a way back. */
    fun moveTo(what: Set<String>, to: String?, undo: Boolean) {
        val fs = what.filter { it.startsWith("f:") }.map { it.drop(2) }; val ns = what.filter { it.startsWith("n:") }.map { it.drop(2) }
        val was = folders.filter { it.id in fs }.associate { it.id to it.parent }; val wasN = notebooks.filter { it.id in ns }.groupBy({ it.folder }, { it.id })
        picked = null
        scope.launch {
            if (fs.isNotEmpty()) app.repo.updateFolders { l -> l.map { if (it.id in fs) it.copy(parent = to) else it } }
            app.repo.moveTo(ns, to)
            if (!undo) return@launch
            val r = snackbar.showSnackbar(tr("Moved to {0}", tree[to]?.name ?: tr("Home")), actionLabel = tr("Undo"))
            if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) {
                if (was.isNotEmpty()) app.repo.updateFolders { l -> l.map { if (it.id in was) it.copy(parent = was[it.id]) else it } }
                wasN.forEach { (f, ids) -> app.repo.moveTo(ids, f) }
            }
        }
    }
    /** A ticked item takes the other ticked ones along. */
    fun carried(k: String) = picked?.takeIf { k in it } ?: setOf(k)
    fun go(folder: String?) { at = folder; searching = false; picked = null }
    androidx.activity.compose.BackHandler(enabled = picked != null || searching || here != null) {
        if (!com.advnotes.app.PenGuard.backIsFromPen()) when { picked != null -> picked = null; searching -> { searching = false; query = "" }; else -> go(here?.parent) }
    }

    val cs = MaterialTheme.colorScheme; val rows = settings.listView
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val plain = LocalScenery.current == null
    val full = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.dp
    val bar = if (full >= 1000.dp) 260.dp else if (full >= 600.dp) 224.dp else 0.dp
    BoxWithConstraints(Modifier.fillMaxSize().then(if (plain) Modifier.background(cs.surfaceContainer) else Modifier.scenery(bar)).onGloballyPositioned { origin = it.localToWindow(androidx.compose.ui.geometry.Offset.Zero) }.windowInsetsPadding(WindowInsets.systemBars)) {
        val wide = bar > 0.dp; val side = bar
        Row(Modifier.fillMaxSize()) {
            if (wide) Column(Modifier.width(side).fillMaxHeight()) {
                Row(Modifier.padding(start = 20.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(settings.appName, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    BarButton(L.Trash, tr("Trash"), Modifier.size(36.dp), onClick = onTrash)
                    BarButton(L.Gear, tr("Settings"), Modifier.size(36.dp), onClick = onSettings)
                }
                SideItem(L.Search, tr("Search"), searching) { searching = true; picked = null }
                SideItem(L.Home, tr("Home"), !searching || drag.over == "", drag.place(null)) { go(null) }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    if (plain) LocalAppTheme.current?.let { ThemeScene(it, Modifier.fillMaxWidth().heightIn(max = 190.dp).aspectRatio(1.35f)) }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight().then(if (plain) Modifier.background(cs.surface) else Modifier)) {
                Column(Modifier.fillMaxSize()) {
                    if (picked != null) PageHeader(trn(picked!!.size, "{0} selected", "{0} selected"), onBack = { picked = null }) {
                        TextButton({ picked = shown.map { "n:" + it.id }.toSet() + shownFolders.map { "f:" + it.id } }) { Text(tr("Select all")) }
                        BarButton(L.FolderUp, tr("Move to a folder"), enabled = picked!!.isNotEmpty()) { moving = picked }
                        BarButton(L.Trash, tr("Move to trash"), enabled = picked!!.any { it.startsWith("n:") }) {
                            val ids = picked!!.filter { it.startsWith("n:") }.map { it.drop(2) }; picked = null
                            scope.launch {
                                ids.forEach { app.repo.trash(it) }
                                val r = snackbar.showSnackbar(trn(ids.size, "Moved {0} notebook to the trash", "Moved {0} notebooks to the trash"), actionLabel = tr("Undo"))
                                if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) ids.forEach { app.repo.restore(it) }
                            }
                        }
                    } else PageHeader(
                        when { searching -> tr("Search"); here != null -> here.name; else -> tr("Home") },
                        onBack = if (here != null && !searching) ({ go(here.parent) }) else null,
                    ) {
                        if (!wide) { BarButton(L.Search, tr("Search")) { searching = !searching }; BarButton(L.Trash, tr("Trash"), onClick = onTrash); BarButton(L.Gear, tr("Settings"), onClick = onSettings) }
                        BarButton(if (byName) L.Sort else L.Recent, if (byName) tr("Sorted by name") else tr("Newest first")) { byName = !byName }
                        if (notebooks.isNotEmpty() || folders.isNotEmpty()) BarButton(L.Select, tr("Select several")) { picked = emptySet() }
                        BarButton(L.Import, tr("Import (PDF, images, StarNote, Samsung Notes, Xournal++)"), onClick = openImport)
                        if (settings.driveAccount != null) {
                            if (sync == SyncStatus.Running) Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
                            else BarButton(
                                when (sync) { is SyncStatus.Done -> L.CloudOk; is SyncStatus.Error, SyncStatus.NeedsSignIn -> L.CloudOff; else -> L.CloudSync },
                                when (sync) { is SyncStatus.Done -> tr("Backed up"); is SyncStatus.Error, SyncStatus.NeedsSignIn -> tr("Backup problem"); else -> tr("Back up now") },
                            ) { com.advnotes.app.sync.SyncWorker.runNow(ctx) }
                        }
                        BarButton(if (rows) L.Tiles else L.ListRows, if (rows) tr("Show as pictures") else tr("Show as a list")) { app.settings.update { it.copy(listView = !it.listView) } }
                    }
                    if (searching) SearchPill(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp))
                    // Where this folder is, each step a way back.
                    if (here != null && !searching) Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
                    ) {
                        @Composable fun step(label: String, to: String?) = Text(label, (if (to != null || !wide) drag.place(to) else Modifier).clip(RoundedCornerShape(8.dp))
                            .background(if (to != null && drag.over == to) cs.primary.copy(alpha = 0.3f) else androidx.compose.ui.graphics.Color.Transparent).clickable { go(to) }.padding(horizontal = 6.dp, vertical = 4.dp),
                            color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                        step(tr("Home"), null)
                        tree.path(here.parent).forEach { f -> androidx.compose.material3.Icon(L.Forward, null, Modifier.size(14.dp), tint = cs.onSurfaceVariant); step(f.name, f.id) }
                    }
                    LazyVerticalGrid(
                        columns = if (rows) GridCells.Fixed(1) else GridCells.Adaptive(118.dp),
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(18.dp, 10.dp, 18.dp, 40.dp),
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                        verticalArrangement = Arrangement.spacedBy(if (rows) 2.dp else 18.dp),
                    ) {
                        if (searching && query.isNotBlank()) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { com.advnotes.app.search.PageSearchResults(query, onOpen) }
                        if (!searching && picked == null) item(key = "create") {
                            CreateTile(row = rows, canFolder = tree.canCreateIn(here?.id), onNotebook = { creating = true }, onFolder = { folderDialog = null to here?.id }, onImport = openImport)
                        }
                        items(shownFolders, key = { "f:" + it.id }) { f ->
                            val k = "f:" + f.id; val inside = remember(tree, notebooks) { tree.subtree(f.id).let { t -> notebooks.count { it.folder in t } } }
                            LibraryTile(
                                k, f.name, trn(inside, "{0} note", "{0} notes"), drag.place(f.id), drag.over == f.id, drag, { carried(k) }, { moveTo(drag.keys, it, undo = true) }, ticked = picked?.let { k in it },
                                onClick = { picked?.let { p -> picked = if (k in p) p - k else p + k } ?: go(f.id) },
                                onLong = { picked = (picked ?: emptySet()) + k }, row = rows,
                                menu = { close ->
                                    PanelItem(tr("Rename and colour"), L.Edit) { close(); folderDialog = f to f.parent }
                                    PanelItem(tr("Move to a folder"), L.FolderUp) { close(); moving = setOf(k) }
                                    PanelItem(tr("Delete folder"), L.Trash, danger = true) { close(); deletingFolder = f }
                                },
                            ) { FolderPicture(f.color, Modifier.fillMaxSize()) }
                        }
                        items(shown, key = { "n:" + it.id }) { nb ->
                            val k = "n:" + nb.id
                            LibraryTile(
                                k, nb.title, DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(nb.updatedAt)), Modifier, false, drag, { carried(k) }, { moveTo(drag.keys, it, undo = true) }, ticked = picked?.let { k in it },
                                onClick = { picked?.let { p -> picked = if (k in p) p - k else p + k } ?: onOpen(nb.id) },
                                onLong = { picked = (picked ?: emptySet()) + k }, row = rows,
                                menu = { close ->
                                    PanelItem(tr("Edit"), L.Edit) { close(); editing = nb }
                                    PanelItem(tr("Move to a folder"), L.FolderUp) { close(); moving = setOf(k) }
                                    PanelItem(tr("Export PDF"), L.Export) {
                                        close()
                                        scope.launch { app.repo.load(nb.id)?.let { PdfExporter.share(ctx, PdfExporter.export(ctx, it, settings.pressureCurve)) } }
                                    }
                                    PanelItem(tr("Move to trash"), L.Trash, danger = true) { close(); deleting = nb }
                                },
                            ) { NotebookCover(nb, Modifier.fillMaxSize()) }
                        }
                        if (notebooks.isEmpty() && folders.isEmpty() && !searching) item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                            Text(tr("Write with your S Pen on grid, Oxford or plain paper — or bring in a PDF, images,\na Samsung Notes or a Xournal++ file."),
                                Modifier.padding(top = 24.dp), color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
            }
        }
        // What is being carried, beside the hand.
        if (drag.keys.isNotEmpty()) androidx.compose.material3.Surface(
            Modifier.offset { androidx.compose.ui.unit.IntOffset((drag.at.x - origin.x).toInt() + 14.dp.roundToPx(), (drag.at.y - origin.y).toInt() - 52.dp.roundToPx()) },
            shape = RoundedCornerShape(12.dp), color = cs.surfaceContainerHigh, contentColor = cs.onSurface, shadowElevation = 8.dp,
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                androidx.compose.material3.Icon(if (drag.over != null) L.FolderUp else L.Folder, null, Modifier.size(18.dp), tint = if (drag.over != null) cs.primary else cs.onSurfaceVariant)
                Text(if (drag.keys.size > 1) trn(drag.keys.size, "{0} item", "{0} items") else drag.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
            }
        }
    }

    folderDialog?.let { (f, parent) ->
        FolderDialog(f, onDismiss = { folderDialog = null }) { name, color ->
            folderDialog = null
            scope.launch { app.repo.updateFolders { l -> if (f == null) l + Folder(name = name, parent = parent, color = color) else l.map { if (it.id == f.id) it.copy(name = name, color = color) else it } } }
        }
    }
    deletingFolder?.let { f ->
        val inside = tree.subtree(f.id).let { t -> notebooks.count { it.folder in t } }
        fun go2(trash: Boolean) { deletingFolder = null; scope.launch { app.repo.deleteFolder(f.id, trash) } }
        AlertDialog(
            onDismissRequest = { deletingFolder = null },
            title = { Text(tr("Delete “{0}”?", f.name)) },
            text = { Text(if (inside == 0) tr("There are no notebooks in it.") else trn(inside, "There is {0} notebook in it.", "There are {0} notebooks in it, counting the folders inside.")) },
            confirmButton = {
                if (inside > 0) TextButton({ go2(true) }) { Text(tr("Move notebooks to trash"), color = cs.error) }
                TextButton({ go2(false) }) { Text(if (inside > 0) tr("Keep notebooks") else tr("Delete folder")) }
            },
            dismissButton = { TextButton({ deletingFolder = null }) { Text(tr("Cancel")) } },
        )
    }
    moving?.let { what ->
        val movedFolders = what.filter { it.startsWith("f:") }.map { it.drop(2) }
        FolderPickerDialog(tree, allowed = { to -> movedFolders.all { tree.canMove(it, to) } }, onDismiss = { moving = null }) { to ->
            moving = null; moveTo(what, to, undo = false)
        }
    }

    if (creating) {
        NotebookDialog(null) { title, paper, color, cover ->
            creating = false
            if (title != null) scope.launch {
                val nb = app.repo.save(Notebook(title = title, paper = paper, paperColor = color, cover = cover, folder = here?.id))
                onOpen(nb.id)
            }
        }
    }
    editing?.let { s ->
        NotebookDialog(s) { title, paper, color, cover ->
            editing = null
            if (title != null) scope.launch {
                app.repo.load(s.id)?.let { app.repo.save(it.copy(title = title, paper = paper, paperColor = color, cover = cover)) }
            }
        }
    }
    pendingImport?.let { p ->
        var paper by remember(p) { mutableStateOf(runCatching { PaperStyle.valueOf(settings.pdfPaper) }.getOrDefault(PaperStyle.NARROW_GRID)) }
        var addPages by remember(p) { mutableStateOf(!settings.pdfLockPages) }
        AlertDialog(
            onDismissRequest = { pendingImport = null; p.done() },
            title = { Text(if (p.uris.size > 1) tr("Import PDFs") else tr("Import PDF")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        tr("The imported pages keep the PDF's own look, so a Samsung Notes export keeps its note style."),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(tr("Allow adding new pages"), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                if (addPages) tr("New pages use this Adv Notes paper:") else tr("The notebook keeps exactly the PDF's pages."),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        androidx.compose.material3.Switch(addPages, { addPages = it }, Modifier.semantics { contentDescription = tr("Allow adding new pages") })
                    }
                    if (addPages) PaperPicker(paper) { paper = it }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    app.settings.update { it.copy(pdfPaper = paper.name, pdfLockPages = !addPages) }
                    pendingImport = null
                    scope.launch { runImport(p.uris, com.advnotes.app.importer.PdfImportOptions(paper, lockPages = !addPages), p.done) }
                }) { Text(tr("Import")) }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null; p.done() }) { Text(tr("Cancel")) } },
        )
    }
    if (importing) {
        AlertDialog(
            onDismissRequest = {},
            confirmButton = {},
            title = { Text(tr("Importing…")) },
            text = {
                val at by app.importer.progress.collectAsState()
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    at?.let { (i, n) -> if (n > 1) Text(tr("Note {0} of {1}", i + 1, n)) }
                    val (i, n) = at ?: (0 to 0)
                    if (n > 1) androidx.compose.material3.LinearProgressIndicator({ i / n.toFloat() }, Modifier.fillMaxWidth())
                    else androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
        )
    }
    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(tr("Move “{0}” to the trash?", s.title)) },
            text = { Text(tr("It stays in the trash for {0} days, so you can restore it, and is then deleted for good", TRASH_DAYS) + if (settings.driveAccount != null) tr(" (also from Google Drive).") else ".") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        app.repo.trash(s.id)
                        val r = snackbar.showSnackbar("Moved “${s.title}” to the trash", actionLabel = "Undo")
                        if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) app.repo.restore(s.id)
                    }
                }) { Text(tr("Move to trash")) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr("Cancel")) } },
        )
    }
}

@Composable
private fun SearchPill(value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = modifier.height(48.dp)) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(L.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) Text(tr("Search notebooks and pages"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                androidx.compose.foundation.text.BasicTextField(
                    value, onChange, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (value.isNotEmpty()) IconButton(onClick = { onChange("") }) { Icon(L.Close, tr("Clear search")) }
        }
    }
}

/** Create/edit dialog. Calls [onDone] with title == null when cancelled. */
@Composable
fun NotebookDialog(
    existing: NotebookSummary?,
    onDone: (title: String?, PaperStyle, PaperColor, Int) -> Unit,
) {
    var title by remember { mutableStateOf(existing?.title ?: "") }
    var paper by remember { mutableStateOf(existing?.paper ?: PaperStyle.NARROW_GRID) }
    var color by remember { mutableStateOf(existing?.paperColor ?: PaperColor.WHITE) }
    var cover by remember { mutableStateOf(existing?.cover ?: COVER_COLORS.random()) }
    AlertDialog(
        onDismissRequest = { onDone(null, paper, color, cover) },
        title = { Text(if (existing == null) tr("New notebook") else tr("Edit notebook")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(title, { title = it }, label = { Text(tr("Title")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(tr("Paper"), style = MaterialTheme.typography.labelLarge)
                PaperPicker(paper) { paper = it }
                Text(tr("Paper colour"), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaperColor.entries.forEach { c ->
                        FilterChip(selected = c == color, onClick = { color = c }, label = { Text(c.label) })
                    }
                }
                Text(tr("Cover"), style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(COVER_COLORS) { c -> ColorDot(c, c == cover) { cover = c } }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDone(title.trim().ifEmpty { "Untitled" }, paper, color, cover) }) {
                Text(if (existing == null) tr("Create") else tr("Save"))
            }
        },
        dismissButton = { TextButton(onClick = { onDone(null, paper, color, cover) }) { Text(tr("Cancel")) } },
    )
}

@Composable
fun PaperPicker(selected: PaperStyle, onPick: (PaperStyle) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(PaperStyle.entries) { st ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val border = if (st == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                Box(
                    Modifier
                        .size(64.dp, 80.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(border)
                        .padding(if (st == selected) 3.dp else 1.dp)
                        .selectable(st == selected, role = Role.RadioButton) { onPick(st) }
                        .semantics { contentDescription = st.label }
                ) {
                    PaperPreview(st, PaperColor.WHITE, Modifier.fillMaxSize(), zoom = 3.2f)
                }
                Spacer(Modifier.height(4.dp))
                Text(st.label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.clearAndSetSemantics {})
            }
        }
    }
}

