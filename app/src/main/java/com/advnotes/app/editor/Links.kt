package com.advnotes.app.editor

import com.advnotes.app.ui.L
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import com.advnotes.app.ui.PanelMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.i18n.tr
import com.advnotes.app.model.Notebook
import com.advnotes.app.model.Page
import com.advnotes.app.model.PageLink
import com.advnotes.app.search.SearchIndex
import com.advnotes.app.timetable.Timetable

/** A short name for a page: its top text line, else the first line the AI read, else "Page n". */
fun pageTitle(p: Page, index: Int): String {
    val typed = p.texts.minByOrNull { it.y }?.text?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()
    val read = SearchIndex.textFor(p.id)?.lineSequence()?.firstOrNull { it.isNotBlank() && !it.startsWith("[") }?.trim()
    return (typed ?: read)?.take(48) ?: tr("Page {0}", index + 1)
}

/** Where a link points, resolved for showing and opening. */
data class LinkTarget(val notebookId: String, val notebookTitle: String, val pageId: String, val pageIndex: Int, val title: String)

/** A link into the current page from another page. */
data class Backlink(val from: LinkTarget, val link: PageLink)

/** Lasso → "Link to page…": pick a notebook, then a page. */
@Composable
fun LinkPickerDialog(current: Notebook, onPick: (LinkTarget) -> Unit, onDismiss: () -> Unit) {
    var books by remember { mutableStateOf<List<Notebook>?>(null) }
    var book by remember { mutableStateOf<Notebook?>(current) }
    var filter by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        books = listOf(current) + AdvNotesApp.instance.repo.loadAll().filter { it.trashedAt == null && it.id != current.id }.sortedByDescending { it.updatedAt }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (book == null) tr("Link to a notebook") else tr("Link to a page in “{0}”", book!!.title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(filter, { filter = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text(tr("Search")) })
                val f = Timetable.fold(filter)
                LazyColumn(Modifier.heightIn(max = 380.dp)) {
                    val b = book
                    if (b == null) items(books.orEmpty().filter { f.isEmpty() || Timetable.fold(it.title).contains(f) }, key = { it.id }) { nb ->
                        Text(nb.title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().clickable { book = nb; filter = "" }.padding(vertical = 12.dp))
                    } else {
                        val pages = b.pages.mapIndexed { i, p -> Triple(i, p, pageTitle(p, i)) }
                            .filter { (_, p, t) -> f.isEmpty() || Timetable.fold(t).contains(f) || Timetable.fold(p.texts.joinToString(" ") { it.text }).contains(f) ||
                                Timetable.fold(SearchIndex.textFor(p.id).orEmpty()).contains(f) }
                        items(pages, key = { it.second.id }) { (i, p, t) ->
                            Row(Modifier.fillMaxWidth().clickable { onPick(LinkTarget(b.id, b.title, p.id, i, t)) }.padding(vertical = 12.dp)) {
                                Text("${i + 1}", Modifier.padding(end = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(t, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr("Cancel")) } },
        dismissButton = { if (book != null) TextButton({ book = null; filter = "" }) { Text(tr("Other notebooks")) } },
    )
}

/** Pages anywhere that link to [pageId]; [live] is the open notebook (its unsaved state counts). */
suspend fun backlinks(pageId: String, live: Notebook): List<Backlink> {
    val all = listOf(live) + AdvNotesApp.instance.repo.loadAll().filter { it.trashedAt == null && it.id != live.id }
    return all.flatMap { nb ->
        nb.pages.withIndex().flatMap { (i, p) ->
            p.links.filter { it.pageId == pageId }.map { Backlink(LinkTarget(nb.id, nb.title, p.id, i, pageTitle(p, i)), it) }
        }
    }
}

/** Top-bar 🔗 button: links on this page and pages that link here. */
@Composable
fun LinksButton(page: Page, notebook: Notebook, onGo: (notebookId: String, pageId: String) -> Unit, onRemove: (PageLink) -> Unit) {
    var back by remember { mutableStateOf<List<Backlink>>(emptyList()) }
    LaunchedEffect(page.id, notebook.updatedAt) { back = runCatching { backlinks(page.id, notebook) }.getOrDefault(emptyList()) }
    if (page.links.isEmpty() && back.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        IconButton({ open = true }) {
            BadgedBox(badge = { if (back.isNotEmpty()) Badge { Text("${back.size}") } }) { Icon(L.Link, tr("Links")) }
        }
        PanelMenu(open, { open = false }) {
            if (back.isNotEmpty()) {
                Text(tr("Linked from"), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                back.forEach { b ->
                    DropdownMenuItem(
                        text = { Text((if (b.from.notebookId != notebook.id) b.from.notebookTitle + " · " else "") + "${b.from.pageIndex + 1}. ${b.from.title}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        onClick = { open = false; onGo(b.from.notebookId, b.from.pageId) },
                    )
                }
            }
            if (page.links.isNotEmpty()) {
                if (back.isNotEmpty()) HorizontalDivider()
                Text(tr("Links on this page"), Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                page.links.forEach { l ->
                    DropdownMenuItem(
                        text = { Text("🔗 " + l.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        onClick = { open = false; onGo(l.notebookId, l.pageId) },
                        trailingIcon = { IconButton({ onRemove(l) }) { Icon(L.Close, tr("Remove link")) } },
                    )
                }
            }
        }
    }
}
