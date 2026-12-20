package com.advnotes.app.editor

import com.advnotes.app.ui.L
import android.Manifest
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.advnotes.app.AdvNotesApp
import com.advnotes.app.i18n.tr
import com.advnotes.app.ink.AudioCards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the audio sheet hands back: the asset's file name, the card's title and the clip's length. */
data class AudioAsset(val asset: String, val title: String, val durationMs: Long, val pageId: String? = null)

/**
 * The "record a class" sheet from the toolbar's microphone button: starts a microphone recording
 * (asking for the permission first), or picks an audio file from the device. Both end with the
 * file in the notebook's asset folder and its length, ready to be placed on the page.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordingSheet(
    notebookId: String,
    pageId: String?,
    defaultTitle: String,
    onDismiss: () -> Unit,
    onReady: (AudioAsset) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var recording by remember { mutableStateOf(ClassRecorder.recording) }
    var elapsed by remember { mutableStateOf(0L) }
    var title by remember { mutableStateOf(ClassRecorder.title.ifBlank { defaultTitle }) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // Hiding the sheet while recording keeps the recording going; the editor shows a
    // "recording" chip that reopens it, so you can keep writing (and change pages) meanwhile.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun startRecording() {
        ClassRecorder.title = title
        if (!ClassRecorder.start(ctx, notebookId, pageId)) { error = tr("Couldn't start the recording"); return }
        elapsed = 0
        error = null; recording = true
    }

    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else error = tr("The microphone permission is needed to record")
    }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; error = null
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                val name = displayName(ctx, uri)
                importAudioFile(ctx, notebookId, uri) to name
            }
            busy = false
            val (imported, name) = r
            if (imported == null) error = tr("Couldn't open that audio file")
            else onReady(AudioAsset(imported.first, name.ifBlank { defaultTitle }, imported.second))
        }
    }

    fun stopRecording() {
        busy = true
        val fell = elapsed
        scope.launch {
            // A recording started in another notebook is moved into this one.
            val from = ClassRecorder.notebookId
            val startPage = if (from == notebookId) ClassRecorder.pageId else null
            val f = withContext(Dispatchers.IO) {
                ClassRecorder.stop(ctx)?.let { src ->
                    if (from == notebookId) src else {
                        val to = AdvNotesApp.instance.repo.assetFile(notebookId, src.name)
                        to.parentFile?.mkdirs()
                        src.copyTo(to, overwrite = true)
                        src.delete()
                        to
                    }
                }
            }
            recording = false
            busy = false
            ClassRecorder.title = ""
            if (f == null) { error = tr("The recording came out empty"); return@launch }
            val dur = withContext(Dispatchers.IO) { probeDuration(f) }
            onReady(AudioAsset(f.name, title.trim().ifBlank { defaultTitle }, if (dur > 0) dur else fell, startPage))
        }
    }

    LaunchedEffect(recording) {
        while (recording) { elapsed = SystemClock.elapsedRealtime() - ClassRecorder.startedAt; delay(250) }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = sheetState,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp).navigationBarsPadding().padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!recording) {
                Text(tr("Class audio"), style = MaterialTheme.typography.headlineSmall)
                Text(
                    tr("Record the class with the microphone, or pick an audio file. It is placed on the page as a player you can tap to listen to, and it syncs with the notebook."),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(
                    onClick = {
                        error = null
                        if (androidx.core.content.ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
                            android.content.pm.PackageManager.PERMISSION_GRANTED
                        ) startRecording() else micLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    enabled = !busy, modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(L.Mic, null); Spacer(Modifier.width(8.dp)); Text(tr("Start recording"))
                }
                OutlinedButton(
                    onClick = { error = null; pickLauncher.launch(arrayOf("audio/*")) },
                    enabled = !busy, modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(L.Audiotrack, null); Spacer(Modifier.width(8.dp)); Text(tr("Pick an audio file…"))
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val transition = rememberInfiniteTransition(label = "rec")
                    val pulse by transition.animateFloat(
                        label = "pulse", initialValue = 1f, targetValue = 0.25f,
                        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
                    )
                    Box(
                        Modifier.size(16.dp).clip(CircleShape)
                            .background(Color(0xFFE03131).copy(alpha = pulse)),
                    )
                    Text(AudioCards.fmt(elapsed), style = MaterialTheme.typography.headlineMedium)
                    Spacer(Modifier.weight(1f))
                    Text(tr("Recording"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(
                    title, { title = it; ClassRecorder.title = it }, label = { Text(tr("Title")) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(onClick = { stopRecording() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Icon(L.Stop, null); Spacer(Modifier.width(8.dp)); Text(tr("Stop and place on page"))
                }
                OutlinedButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("Keep recording and take notes"))
                }
                TextButton(onClick = { ClassRecorder.cancel(ctx); ClassRecorder.title = ""; recording = false; onDismiss() }, enabled = !busy) {
                    Text(tr("Discard"))
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)))
            error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }
}

/** The file's display name without its extension, for titling an imported clip. */
private fun displayName(ctx: android.content.Context, uri: android.net.Uri): String {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: ""
    runCatching {
        ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (c.moveToFirst() && i >= 0) c.getString(i)?.let { name = it }
        }
    }
    return name.substringBeforeLast('.').ifBlank { "Audio" }
}

/** Floating "● 12:34" chip shown while a recording runs with its sheet hidden; tap to reopen it. */
@Composable
fun RecordingChip(onClick: () -> Unit) {
    var elapsed by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) { elapsed = SystemClock.elapsedRealtime() - ClassRecorder.startedAt; delay(500) }
    }
    val transition = rememberInfiniteTransition(label = "chip")
    val pulse by transition.animateFloat(
        label = "pulse", initialValue = 1f, targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
    )
    androidx.compose.material3.Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 6.dp,
    ) {
        Row(
            Modifier.height(56.dp).padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(Color(0xFFE03131).copy(alpha = pulse)))
            Text(tr("Recording") + " · " + AudioCards.fmt(elapsed), style = MaterialTheme.typography.labelLarge)
        }
    }
}
