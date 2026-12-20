package com.advnotes.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.advnotes.app.i18n.tr
import com.advnotes.app.model.Folder
import com.advnotes.app.model.FolderTree
import com.advnotes.app.model.NotebookSummary

val FOLDER_COLORS = listOf(0xFF3F7BE0, 0xFFE4574F, 0xFFF29F3D, 0xFFF2C744, 0xFF3FA66B, 0xFF2BA7A0, 0xFF8A63D2, 0xFFE06BA0, 0xFF6B7A90).map { it.toInt() }

private fun shade(c: Int, with: Long, by: Float) = Color(androidx.core.graphics.ColorUtils.blendARGB(c, with.toInt(), by))

/** A folder or notebook in the grid: its picture, its name with a menu, and a line about it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryTile(
    title: String, info: String, /** null: not choosing */ ticked: Boolean?, onClick: () -> Unit, onLong: () -> Unit,
    menu: @Composable (close: () -> Unit) -> Unit, picture: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).combinedClickable(onClickLabel = tr("Open"), role = Role.Button, onLongClickLabel = tr("Select"), onClick = onClick, onLongClick = onLong).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.8f)) {
            picture()
            if (ticked != null) Box(
                Modifier.align(Alignment.TopEnd).padding(6.dp).size(26.dp).background(if (ticked) cs.primary else cs.surfaceContainerHigh, CircleShape).border(1.5.dp, cs.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) { if (ticked) Icon(L.Check, tr("Selected"), Modifier.size(16.dp), tint = cs.onPrimary) }
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f, fill = false), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            if (ticked == null) Box {
                Box(Modifier.size(24.dp).clip(CircleShape).clickable { open = true }, contentAlignment = Alignment.Center) {
                    Icon(L.Down, tr("More about {0}", title), Modifier.size(16.dp), tint = cs.onSurfaceVariant)
                }
                PanelMenu(open, { open = false }) { menu { open = false } }
            }
        }
        Text(info, color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The first tile: a new notebook, a new folder, or something to import. */
@Composable
internal fun CreateTile(canFolder: Boolean, onNotebook: () -> Unit, onFolder: () -> Unit, onImport: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    var open by remember { mutableStateOf(false) }
    Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(0.8f).clip(RoundedCornerShape(12.dp)).background(accent.copy(alpha = 0.14f)).clickable { open = true }
                .semantics { contentDescription = tr("Create") },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                drawRoundRect(accent, style = Stroke(1.6.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))), cornerRadius = CornerRadius(12.dp.toPx()),
                    topLeft = Offset(1.dp.toPx(), 1.dp.toPx()), size = Size(size.width - 2.dp.toPx(), size.height - 2.dp.toPx()))
            }
            Icon(L.Plus, null, Modifier.size(30.dp), tint = accent)
            PanelMenu(open, { open = false }) {
                PanelItem(tr("New notebook"), L.Notes) { open = false; onNotebook() }
                if (canFolder) PanelItem(tr("New folder"), L.FolderPlus) { open = false; onFolder() }
                PanelItem(tr("Import"), L.Import) { open = false; onImport() }
            }
        }
        Text(tr("Create"), Modifier.padding(top = 10.dp), color = accent, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A folder with its tab; a sheet looks out when there is something in it. */
@Composable
internal fun FolderPicture(color: Int, filled: Boolean, modifier: Modifier = Modifier) = Canvas(modifier) {
    val w = size.width; val h = size.height; val r = CornerRadius(w * 0.09f)
    val top = h * 0.16f
    drawRoundRect(shade(color, 0xFF000000, 0.20f), Offset(0f, top), Size(w * 0.46f, h * 0.3f), r)
    drawRoundRect(shade(color, 0xFF000000, 0.20f), Offset(0f, top + h * 0.07f), Size(w, h * 0.5f), r)
    if (filled) {
        drawRoundRect(Color(0xFFDDE5F2), Offset(w * 0.12f, top + h * 0.02f), Size(w * 0.76f, h * 0.4f), CornerRadius(w * 0.05f))
        drawRoundRect(Color.White, Offset(w * 0.08f, top + h * 0.055f), Size(w * 0.84f, h * 0.4f), CornerRadius(w * 0.05f))
    }
    drawRoundRect(Brush.verticalGradient(listOf(shade(color, 0xFFFFFFFF, 0.16f), Color(color)), top + h * 0.14f, h), Offset(0f, top + h * 0.14f), Size(w, h - top - h * 0.14f), r)
    drawRoundRect(Color.White.copy(alpha = 0.35f), Offset(w * 0.1f, h * 0.88f), Size(w * 0.26f, h * 0.022f), CornerRadius(h))
}

/** A notebook seen from the front: coloured cover, spine, and a window onto its paper. */
@Composable
internal fun NotebookCover(nb: NotebookSummary, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(topStart = 5.dp, bottomStart = 5.dp, topEnd = 13.dp, bottomEnd = 13.dp)
    Box(modifier.shadow(5.dp, shape).clip(shape).background(Brush.linearGradient(listOf(shade(nb.cover, 0xFFFFFFFF, 0.22f), Color(nb.cover))))) {
        Box(Modifier.fillMaxHeight().width(9.dp).background(Color(0x26000000)))
        Surface(
            Modifier.align(Alignment.Center).padding(start = 9.dp).fillMaxWidth(0.66f).aspectRatio(0.86f),
            shape = RoundedCornerShape(7.dp), shadowElevation = 2.dp, color = Color(nb.paperColor.argb),
        ) { PaperPreview(nb.paper, nb.paperColor, Modifier.fillMaxSize(), zoom = 3.4f) }
        Text("${nb.pageCount}", Modifier.align(Alignment.BottomEnd).padding(end = 9.dp, bottom = 6.dp), color = Color.White, style = MaterialTheme.typography.labelSmall)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FolderDialog(existing: Folder?, onDismiss: () -> Unit, onDone: (String, Int) -> Unit) {
    var name by remember { mutableStateOf(existing?.name.orEmpty()) }
    var color by remember { mutableStateOf(existing?.color ?: FOLDER_COLORS[0]) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) tr("New folder") else tr("Folder")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                FolderPicture(color, true, Modifier.size(96.dp, 112.dp))
                OutlinedTextField(name, { name = it }, label = { Text(tr("Name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { FOLDER_COLORS.forEach { c -> ColorDot(c, c == color, 34.dp) { color = c } } }
            }
        },
        confirmButton = { TextButton({ onDone(name.trim().ifEmpty { tr("New folder") }, color) }) { Text(if (existing == null) tr("Create") else tr("Save")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Cancel")) } },
    )
}

/** Pick where something goes: every folder, indented by depth; places it can't go to are greyed out. */
@Composable
internal fun FolderPickerDialog(tree: FolderTree, allowed: (String?) -> Boolean, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    @Composable fun line(label: String, id: String?, depth: Int, color: Color) {
        val ok = allowed(id)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(enabled = ok) { onPick(id) }.padding(start = (10 + depth.coerceAtMost(9) * 18).dp, top = 11.dp, bottom = 11.dp, end = 10.dp).alpha(if (ok) 1f else 0.4f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(L.Folder, null, Modifier.size(20.dp), tint = color); Spacer(Modifier.width(12.dp))
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    val all = remember(tree) { tree.flat() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Move to a folder")) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item { line(tr("No folder (top level)"), null, 0, MaterialTheme.colorScheme.primary) }
                items(all, key = { it.id }) { f -> line(f.name, f.id, tree.depth(f.id), MaterialTheme.colorScheme.onSurface) }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr("Cancel")) } },
    )
}
