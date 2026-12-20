package com.advnotes.app.editor

import com.advnotes.app.ui.PanelItem
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import com.advnotes.app.model.source
import com.advnotes.app.ui.L
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import com.advnotes.app.i18n.tr
import com.advnotes.app.i18n.trn

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.advnotes.app.ink.Backgrounds
import com.advnotes.app.ink.StrokeRenderer
import com.advnotes.app.model.Notebook
import com.advnotes.app.model.PAGE_WIDTH
import com.advnotes.app.model.Page
import com.advnotes.app.model.PageGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private fun renderThumb(nb: Notebook, page: Page, widthPx: Int, pressureCurve: Float, onBgReady: () -> Unit): Bitmap {
    val h = (widthPx * page.height / PAGE_WIDTH).roundToInt().coerceAtLeast(1)
    val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val s = widthPx / PAGE_WIDTH
    c.scale(s, s)
    val bg = page.background?.let { Backgrounds.getThumb(nb.id, it, widthPx * 2, onBgReady) }
    StrokeRenderer(pressureCurve).drawPage(c, page, nb.paper, nb.paperColor, background = bg,
        images = { Backgrounds.getThumb(nb.id, it.source, widthPx, onBgReady) })
    return bmp
}

/**
 * The pages beside the notebook. Tap one to go to it, hold and drag it to another place, and use the menu under it
 * (or pick several) to turn, copy, delete it or change its paper. Groups filter the pages down to bookmarked ones.
 */
@Composable
fun PagesSidebar(
    nb: Notebook,
    pageIndex: Int,
    pressureCurve: Float,
    onGo: (Int) -> Unit,
    onClose: () -> Unit,
    vm: EditorViewModel,
    modifier: Modifier = Modifier,
) {
    var filter by remember { mutableStateOf<String?>(null) }          // group id, or null for all pages
    var chooserFor by remember { mutableStateOf<Int?>(null) }          // page index whose groups are being edited
    var newGroup by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<PageGroup?>(null) }
    var selecting by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf(setOf<String>()) }
    var confirmDelete by remember { mutableStateOf<Set<String>?>(null) }
    // Forget picks for pages that no longer exist.
    val liveIds = nb.pages.map { it.id }.toSet()
    if (!liveIds.containsAll(picked)) picked = picked intersect liveIds
    val group = nb.groups.firstOrNull { it.id == filter }
    if (filter != null && group == null) filter = null                 // the group was deleted

    val indices = remember(nb.pages, nb.bookmarks, filter) {
        if (filter == null) nb.pages.indices.toList()
        else { val ids = nb.bookmarks.filter { it.groupId == filter }.map { it.pageId }.toSet(); nb.pages.indices.filter { nb.pages[it].id in ids } }
    }
    var paperFor by remember { mutableStateOf<Set<String>?>(null) }
    val grid = rememberLazyGridState()
    LaunchedEffect(pageIndex, filter) {
        val at = indices.indexOf(pageIndex)
        if (at >= 0 && grid.layoutInfo.visibleItemsInfo.none { it.index == at && it.offset.y >= 0 && it.offset.y + it.size.height <= grid.layoutInfo.viewportEndOffset }) grid.animateScrollToItem(at)
    }
    // Dragging a page to another place: the order shown meanwhile, the page, and where its top left corner is in the grid.
    var order by remember(indices) { mutableStateOf(indices) }
    var dragged by remember { mutableStateOf<String?>(null) }
    var dragAt by remember { mutableStateOf(Offset.Zero) }
    val canMove = filter == null && !selecting && !nb.lockPages
    /** Makes room where the dragged page is now held. */
    fun settle() {
        val id = dragged ?: return
        val me = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id } ?: return
        val mid = dragAt + Offset(me.size.width / 2f, me.size.height / 2f)
        val over = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key != id && mid.x >= it.offset.x && mid.x < it.offset.x + it.size.width && mid.y >= it.offset.y && mid.y < it.offset.y + it.size.height } ?: return
        val from = order.indexOfFirst { nb.pages[it].id == id }; val to = order.indexOfFirst { nb.pages[it].id == over.key }
        if (from >= 0 && to >= 0) order = order.toMutableList().apply { add(to, removeAt(from)) }
    }
    // Held near the top or bottom, the pages scroll along.
    fun edge(): Float {
        val me = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == dragged } ?: return 0f
        val below = dragAt.y + me.size.height - grid.layoutInfo.viewportEndOffset
        return (if (dragAt.y < 0) dragAt.y / 12 else if (below > 0) below / 12 else 0f).coerceIn(-28f, 28f)
    }
    val atEdge by remember { androidx.compose.runtime.derivedStateOf { dragged != null && edge() != 0f } }
    LaunchedEffect(atEdge) {
        while (atEdge) {
            androidx.compose.runtime.withFrameNanos { }
            if (grid.scrollBy(edge()) == 0f) break
            settle()
        }
    }

    Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (selecting) tr("{0} selected", picked.size) else tr("Pages"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f),
                    maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (selecting) {
                    IconButton(onClick = { vm.rotatePages(picked) }, Modifier.size(40.dp), enabled = picked.isNotEmpty()) { Icon(L.Rotate, tr("Rotate")) }
                    IconButton(onClick = { paperFor = picked }, Modifier.size(40.dp), enabled = picked.isNotEmpty()) { Icon(L.GridOn, tr("Change template…")) }
                    IconButton(onClick = { confirmDelete = picked }, Modifier.size(40.dp), enabled = picked.isNotEmpty() && !nb.lockPages) {
                        Icon(L.Delete, tr("Delete selected pages"))
                    }
                    IconButton(onClick = { selecting = false; picked = emptySet() }, Modifier.size(40.dp)) {
                        Icon(L.Check, tr("Done"))
                    }
                } else if (!nb.lockPages) IconButton(onClick = { selecting = true }, Modifier.size(40.dp)) {
                    Icon(L.Checklist, tr("Select"))
                }
                IconButton(onClick = onClose, Modifier.size(40.dp)) { Icon(L.Close, tr("Close pages")) }
            }
            LazyRow(Modifier.fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                item { FilterChip(filter == null, { filter = null }, label = { Text(tr("All")) }) }
                items(nb.groups, key = { it.id }) { g ->
                    FilterChip(
                        filter == g.id, { filter = g.id },
                        label = { Text(g.name, maxLines = 1) },
                        leadingIcon = { Box(Modifier.size(10.dp).background(Color(g.color), CircleShape)) },
                    )
                }
                item { AssistChip(onClick = { newGroup = true }, label = { Text(tr("+ Group")) }) }
            }
            if (group != null) {
                val tight = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        trn(indices.size, "{0} page", "{0} pages"), style = MaterialTheme.typography.labelMedium,
                        maxLines = 1, softWrap = false, modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { renaming = group }, contentPadding = tight) { Text(tr("Rename"), maxLines = 1, softWrap = false) }
                    TextButton(onClick = { vm.deleteGroup(group.id) }, contentPadding = tight) { Text(tr("Delete"), maxLines = 1, softWrap = false) }
                }
            }
            if (indices.isEmpty()) {
                Text(
                    tr("No pages in this group yet. Tap the star on a page to add it."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            }
            androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            LazyVerticalGrid(
                GridCells.Fixed(if (maxWidth >= 230.dp) 2 else 1),
                Modifier.fillMaxSize(),
                state = grid,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp, 8.dp, 12.dp, 24.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(order, key = { nb.pages[it].id }) { i ->
                    val id = nb.pages[i].id
                    val mine = dragged == id
                    val canMoveNow by rememberUpdatedState(canMove)
                    PageItem(
                        nb, i, number = order.indexOf(i) + 1, selected = i == pageIndex, pressureCurve,
                        onGo = { if (selecting) picked = if (id in picked) picked - id else picked + id else onGo(i) },
                        picked = if (selecting) id in picked else null,
                        modifier = (if (mine) Modifier.zIndex(1f).graphicsLayer {
                            val o = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }?.offset
                            if (o != null) { translationX = dragAt.x - o.x; translationY = dragAt.y - o.y }
                            scaleX = 1.05f; scaleY = 1.05f; alpha = 0.92f
                        } else Modifier.animateItem()),
                        dragger = Modifier.pointerInput(id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { if (canMoveNow) { dragged = id; dragAt = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == id }?.offset?.let { Offset(it.x.toFloat(), it.y.toFloat()) } ?: Offset.Zero } },
                                onDragCancel = { dragged = null; order = indices },
                                onDragEnd = { if (dragged != null) { dragged = null; vm.orderPages(order.map { nb.pages[it].id }) } },
                            ) { change, d -> change.consume(); if (dragged == id) { dragAt += d; settle() } }
                        },
                        menu = { close ->
                            PanelItem(tr("Rotate"), L.Rotate) { close(); vm.rotatePages(setOf(id)) }
                            if (nb.pages[i].background == null) PanelItem(tr("Change template…"), L.GridOn) { close(); paperFor = setOf(id) }
                            PanelItem(tr("Bookmark…"), L.Star) { close(); chooserFor = i }
                            if (!nb.lockPages) {
                                PanelItem(tr("Duplicate"), L.ContentCopy) { close(); vm.duplicatePages(setOf(id)) }
                                PanelItem(tr("New page after this one"), L.AddPage) { close(); vm.addPageAfter(id) }
                                PanelItem(tr("Delete"), L.Trash, danger = true) { close(); confirmDelete = setOf(id) }
                            }
                        },
                    )
                }
            }
            }
        }
    }

    paperFor?.let { ids ->
        var style by remember { mutableStateOf(nb.pages.firstOrNull { it.id in ids }?.paper ?: nb.paper) }
        AlertDialog(
            onDismissRequest = { paperFor = null },
            title = { Text(tr("Template")) },
            text = { com.advnotes.app.ui.PaperPicker(style) { style = it } },
            confirmButton = { TextButton({ vm.setPaper(style, ids); paperFor = null; selecting = false; picked = emptySet() }) { Text(tr("Apply")) } },
            dismissButton = { TextButton({ paperFor = null }) { Text(tr("Cancel")) } },
        )
    }
    chooserFor?.let { i ->
        val page = nb.pages.getOrNull(i)
        if (page == null) chooserFor = null
        else GroupChooser(nb, page, i, vm) { chooserFor = null }
    }
    confirmDelete?.let { ids ->
        val n = ids.size
        val label = if (n == 1) "page ${nb.pages.indexOfFirst { it.id in ids } + 1}" else "$n pages"
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(tr("Delete {0}?", label)) },
            text = { Text(tr("Undo brings it back while the notebook is open.")) },
            confirmButton = {
                TextButton(onClick = {
                    vm.deletePages(ids); confirmDelete = null
                    picked = picked - ids; if (selecting && n > 1) selecting = false
                }) { Text(tr("Delete"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text(tr("Cancel")) } },
        )
    }
    if (newGroup) NameDialog(tr("New group"), tr("e.g. Exam, To review"), "") { name ->
        newGroup = false
        if (name != null) vm.addGroup(name)?.let { filter = it }
    }
    renaming?.let { g ->
        NameDialog(tr("Rename group"), tr("Group name"), g.name) { name -> renaming = null; if (name != null) vm.renameGroup(g.id, name) }
    }
}

@Composable
private fun PageItem(
    nb: Notebook, index: Int, number: Int, selected: Boolean, pressureCurve: Float, onGo: () -> Unit, picked: Boolean?,
    modifier: Modifier, dragger: Modifier, menu: @Composable (close: () -> Unit) -> Unit,
) {
    val page = nb.pages[index]
    val cs = MaterialTheme.colorScheme
    val widthPx = with(LocalDensity.current) { 130.dp.roundToPx() }
    var tick by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf(false) }
    val img by produceState<ImageBitmap?>(null, page, nb.paper, nb.paperColor, tick) {
        value = withContext(Dispatchers.Default) { renderThumb(nb, page, widthPx, pressureCurve) { tick++ }.asImageBitmap() }
    }
    val groups = nb.bookmarks.filter { it.pageId == page.id }.mapNotNull { b -> nb.groups.firstOrNull { it.id == b.groupId } }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(PAGE_WIDTH / page.height).clip(RoundedCornerShape(8.dp)).background(Color.White)
                .border(if (selected) BorderStroke(2.5.dp, cs.primary) else BorderStroke(1.dp, cs.outlineVariant), RoundedCornerShape(8.dp))
                .clickable(onClickLabel = tr("Go to page"), role = Role.Button, onClick = onGo).then(dragger)
                .semantics {
                    this.selected = selected
                    if (picked != null) stateDescription = if (picked) tr("Picked") else tr("Not picked")
                },
        ) {
            img?.let { Image(it, tr("Page {0}", number), Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
            if (picked != null) {
                if (picked) Box(Modifier.matchParentSize().background(cs.primary.copy(alpha = 0.18f)))
                Icon(
                    if (picked) L.CheckCircle else L.RadioButtonUnchecked, null,
                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp).background(Color.White, CircleShape),
                    tint = if (picked) Color(0xFF3B6CFF) else Color.Gray,
                )
            }
            if (groups.isNotEmpty()) Row(Modifier.align(Alignment.TopStart).padding(6.dp)
                .semantics { contentDescription = tr("Bookmarked in: {0}", groups.joinToString(", ") { it.name }) }, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                groups.forEach { g -> Box(Modifier.size(10.dp).background(Color(g.color), CircleShape).border(1.dp, Color.White, CircleShape)) }
            }
        }
        Box {
            Row(Modifier.clip(RoundedCornerShape(9.dp)).clickable(enabled = picked == null) { open = true }.semantics { contentDescription = tr("Options for page {0}", number) }
                .padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                val ink = if (selected) cs.primary else cs.onSurface
                Text("$number", style = MaterialTheme.typography.labelLarge, color = ink)
                if (picked == null) Icon(L.Down, null, Modifier.padding(start = 3.dp).size(14.dp), tint = ink)
            }
            com.advnotes.app.ui.PanelMenu(open, { open = false }) { menu { open = false } }
        }
    }
}

@Composable
private fun GroupChooser(nb: Notebook, page: Page, index: Int, vm: EditorViewModel, onDone: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(tr("Bookmark page {0}", index + 1)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (nb.groups.isEmpty()) Text(tr("Make a group first, like “Exam” or “To review”, then pages can be added to it."), style = MaterialTheme.typography.bodySmall)
                nb.groups.forEach { g ->
                    val inGroup = nb.bookmarks.any { it.pageId == page.id && it.groupId == g.id }
                    Row(Modifier.fillMaxWidth().toggleable(inGroup, role = Role.Checkbox) { vm.toggleBookmark(page.id, g.id) }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(inGroup, null)
                        Box(Modifier.size(10.dp).background(Color(g.color), CircleShape))
                        Spacer(Modifier.width(8.dp))
                        Text(g.name)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.weight(1f), placeholder = { Text(tr("New group")) })
                    TextButton(enabled = name.isNotBlank(), onClick = {
                        vm.addGroup(name)?.let { vm.toggleBookmark(page.id, it) }
                        name = ""
                    }) { Text(tr("Add")) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text(tr("Done")) } },
    )
}

@Composable
private fun NameDialog(title: String, hint: String, initial: String, onResult: (String?) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { onResult(null) },
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true, placeholder = { Text(hint) }) },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { onResult(text.trim()) }) { Text(tr("Save")) } },
        dismissButton = { TextButton(onClick = { onResult(null) }) { Text(tr("Cancel")) } },
    )
}
