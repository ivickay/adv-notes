package com.advnotes.app.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.advnotes.app.i18n.tr
import com.advnotes.app.model.ImageBox
import com.advnotes.app.model.Notebook
import com.advnotes.app.model.Stroke
import com.advnotes.app.model.TextBox

/** A lasso selection copied or cut: ink, text, pictures and audio cards, with where it came from. */
data class Clip(
    val strokes: List<Stroke>,
    val texts: List<TextBox>,
    val images: List<ImageBox>,
    val notebookId: String,
    val pageId: String,
    val audios: List<com.advnotes.app.model.AudioBox> = emptyList(),
) {
    val isEmpty get() = strokes.isEmpty() && texts.isEmpty() && images.isEmpty() && audios.isEmpty()
    val count get() = strokes.size + texts.size + images.size + audios.size

    fun bounds(): android.graphics.RectF {
        val all = strokes.map { com.advnotes.app.ink.Geometry.bounds(it) } + texts.map { android.graphics.RectF(it.x, it.y, it.x + it.width, it.y + it.size) } +
            images.map { android.graphics.RectF(it.x, it.y, it.x + it.w, it.y + it.h) } + audios.map { android.graphics.RectF(it.x, it.y, it.x + it.w, it.y + it.h) }
        return all.firstOrNull()?.let { f -> android.graphics.RectF(f).apply { all.forEach { union(it) } } } ?: android.graphics.RectF()
    }
}

/** The app's own clipboard for page items; it lasts until the app closes and works across notebooks. */
object InkClipboard {
    var clip by mutableStateOf<Clip?>(null)
}

/** Lasso → "Move to page…": pick a page of this notebook (or a new one at the end). */
@Composable
fun MovePageDialog(nb: Notebook, current: Int, onPick: (Int) -> Unit, onNewPage: (() -> Unit)?, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Move to page")) },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                itemsIndexed(nb.pages, key = { _, p -> p.id }) { i, p ->
                    if (i == current) return@itemsIndexed
                    Row(Modifier.fillMaxWidth().clickable { onPick(i) }.padding(vertical = 12.dp)) {
                        Text("${i + 1}", Modifier.padding(end = 14.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(pageTitle(p, i), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr("Cancel")) } },
        dismissButton = { if (onNewPage != null) TextButton(onNewPage) { Text(tr("New page at the end")) } },
    )
}
