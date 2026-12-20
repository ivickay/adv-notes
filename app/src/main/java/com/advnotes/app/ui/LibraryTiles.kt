package com.advnotes.app.ui

import androidx.compose.ui.semantics.onLongClick
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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

/** Carrying folders and notebooks over the library, and the places they can be let go on. */
internal class LibraryDrag {
    /** "f:" folder and "n:" notebook keys on the move; empty when nothing is. */
    var keys by mutableStateOf<Set<String>>(emptySet())
    var label by mutableStateOf("")
    /** Where the pen or finger is, in window px. */
    var at by mutableStateOf(Offset.Zero)
    /** Places by folder id ("" is the top level). */
    val places = androidx.compose.runtime.mutableStateMapOf<String, androidx.compose.ui.geometry.Rect>()
    var allowed: (String) -> Boolean = { false }
    val over: String? get() = if (keys.isEmpty()) null else places.entries.firstOrNull { it.value.contains(at) && allowed(it.key) }?.key

    /** Makes this a place to let go on; [id] is null for the top level. */
    @Composable fun place(id: String?): Modifier {
        val k = id.orEmpty()
        androidx.compose.runtime.DisposableEffect(k) { onDispose { places.remove(k) } }
        return Modifier.onGloballyPositioned { places[k] = it.boundsInWindow() }
    }
}

/** A folder or notebook in the grid: its picture, its name with a menu, and a line about it. Hold and drag to carry it. */
@Composable
internal fun LibraryTile(
    id: String, title: String, info: String, modifier: Modifier, /** something is held over it */ target: Boolean, drag: LibraryDrag, /** what a drag carries */ carries: () -> Set<String>, onDrop: (String?) -> Unit, /** null: not choosing */ ticked: Boolean?, onClick: () -> Unit, onLong: () -> Unit, /** a line of a list, with room for the whole name */ row: Boolean = false,
    menu: @Composable (close: () -> Unit) -> Unit, picture: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    var spot by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val longNow by rememberUpdatedState(onLong); val dropNow by rememberUpdatedState(onDrop)
    val carriesNow by rememberUpdatedState(carries); val titleNow by rememberUpdatedState(title)
    val grow by androidx.compose.animation.core.animateFloatAsState(if (target) 1.06f else 1f, label = "target")
    @Composable fun tick() {
        if (ticked != null) Box(
            Modifier.padding(6.dp).size(26.dp).background(if (ticked) cs.primary else cs.surfaceContainerHigh, CircleShape).border(1.5.dp, cs.primary, CircleShape), contentAlignment = Alignment.Center,
        ) { if (ticked) Icon(L.Check, tr("Selected"), Modifier.size(16.dp), tint = cs.onPrimary) }
    }
    @Composable fun more(size: androidx.compose.ui.unit.Dp) {
        if (ticked == null) Box {
            Box(Modifier.size(size).clip(CircleShape).clickable { open = true }, contentAlignment = Alignment.Center) {
                Icon(L.Down, tr("More about {0}", title), Modifier.size(16.dp), tint = cs.onSurfaceVariant)
            }
            PanelMenu(open, { open = false }) { menu { open = false } }
        }
    }
    val base =
        modifier.graphicsLayer { scaleX = if (row) 1f else grow; scaleY = if (row) 1f else grow }.clip(RoundedCornerShape(14.dp)).background(if (target) cs.primary.copy(alpha = 0.25f) else Color.Transparent)
            .clickable(onClickLabel = tr("Open"), role = Role.Button, onClick = onClick)
            .semantics { onLongClick(tr("Select")) { onLong(); true } }
            .onGloballyPositioned { spot = it }
            .pointerInput(Unit) {
                var moved = 0f; var hand = Offset.Zero
                detectDragGesturesAfterLongPress(
                    onDragStart = { o -> moved = 0f; hand = spot?.localToWindow(o) ?: o; haptic.performHapticFeedback(HapticFeedbackType.LongPress) },
                    onDragCancel = { drag.keys = emptySet() },
                    onDragEnd = {
                        val to = drag.over; val carried = drag.keys.isNotEmpty()
                        // Held without going anywhere: pick it, as before.
                        if (!carried) longNow() else if (to != null) dropNow(to.ifEmpty { null })
                        drag.keys = emptySet()
                    },
                ) { change, d ->
                    change.consume(); hand += d; moved += d.getDistance()
                    if (moved > 10.dp.toPx() && drag.keys.isEmpty()) { drag.keys = carriesNow(); drag.label = titleNow }
                    drag.at = hand
                }
            }
            .alpha(if (drag.keys.isNotEmpty() && id in drag.keys) 0.35f else 1f).padding(4.dp)
    if (row) Row(base.fillMaxWidth().padding(horizontal = 6.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp, 42.dp)) { picture() }
        Text(title, Modifier.weight(1f).padding(horizontal = 16.dp), style = MaterialTheme.typography.bodyLarge)
        Text(info, color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        Spacer(Modifier.width(8.dp)); tick(); more(38.dp)
    } else Column(base, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.8f)) {
            picture()
            Box(Modifier.align(Alignment.TopEnd)) { tick() }
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f, fill = false), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium)
            more(24.dp)
        }
        Text(info, color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The first tile: a new notebook, a new folder, or something to import. */
@Composable
internal fun CreateTile(row: Boolean, canFolder: Boolean, onNotebook: () -> Unit, onFolder: () -> Unit, onImport: () -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    var open by remember { mutableStateOf(false) }
    @Composable fun choices() = PanelMenu(open, { open = false }) {
        PanelItem(tr("New notebook"), L.Notes) { open = false; onNotebook() }
        if (canFolder) PanelItem(tr("New folder"), L.FolderPlus) { open = false; onFolder() }
        PanelItem(tr("Import"), L.Import) { open = false; onImport() }
    }
    if (row) Row(Modifier.fillMaxWidth().padding(4.dp).clip(RoundedCornerShape(14.dp)).clickable { open = true }.semantics { contentDescription = tr("Create") }.padding(horizontal = 6.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp, 42.dp).clip(RoundedCornerShape(8.dp)).background(accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { Icon(L.Plus, null, Modifier.size(20.dp), tint = accent); choices() }
        Text(tr("Create"), Modifier.padding(start = 16.dp), color = accent, style = MaterialTheme.typography.bodyLarge)
    } else Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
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
            choices()
        }
        Text(tr("Create"), Modifier.padding(top = 10.dp), color = accent, style = MaterialTheme.typography.bodyMedium)
    }
}

/** A closed folder with its tab. */
@Composable
internal fun FolderPicture(color: Int, modifier: Modifier = Modifier) = Canvas(modifier) {
    val w = size.width; val h = size.height; val r = CornerRadius(w * 0.09f)
    val top = h * 0.16f; val face = top + h * 0.12f
    val back = shade(color, 0xFF000000, 0.22f)
    drawRoundRect(back, Offset(0f, top), Size(w * 0.46f, h * 0.3f), r)
    drawRoundRect(back, Offset(0f, top + h * 0.06f), Size(w, h * 0.5f), r)
    drawRoundRect(Brush.verticalGradient(listOf(shade(color, 0xFFFFFFFF, 0.20f), Color(color)), face, h), Offset(0f, face), Size(w, h - face), r)
    // Light catching the upper edge of the front.
    drawRoundRect(Color.White.copy(alpha = 0.28f), Offset(w * 0.05f, face + h * 0.018f), Size(w * 0.90f, h * 0.012f), CornerRadius(h))
}

/** A closed notebook: cloth cover with a darker spine, a stitched seam beside it and an elastic band. */
@Composable
internal fun NotebookCover(nb: NotebookSummary, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(topStart = 5.dp, bottomStart = 5.dp, topEnd = 13.dp, bottomEnd = 13.dp)
    Box(modifier.shadow(5.dp, shape).clip(shape).background(Brush.linearGradient(listOf(shade(nb.cover, 0xFFFFFFFF, 0.24f), Color(nb.cover), shade(nb.cover, 0xFF000000, 0.10f))))) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width; val h = size.height
            drawRect(Color.Black.copy(alpha = 0.20f), size = Size(w * 0.11f, h))
            drawRect(Color.White.copy(alpha = 0.14f), Offset(w * 0.11f, 0f), Size(1.dp.toPx(), h))
            drawLine(Color.White.copy(alpha = 0.30f), Offset(w * 0.16f, h * 0.03f), Offset(w * 0.16f, h * 0.97f), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
            drawRect(Color.Black.copy(alpha = 0.22f), Offset(w * 0.84f, 0f), Size(w * 0.045f, h))
            drawRect(Color.White.copy(alpha = 0.12f), Offset(w * 0.84f, 0f), Size(w * 0.012f, h))
        }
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
                FolderPicture(color, Modifier.size(96.dp, 112.dp))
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
                item { line(tr("Home (no folder)"), null, 0, MaterialTheme.colorScheme.primary) }
                items(all, key = { it.id }) { f -> line(f.name, f.id, tree.depth(f.id), MaterialTheme.colorScheme.onSurface) }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr("Cancel")) } },
    )
}
