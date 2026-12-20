package com.advnotes.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.navigation.NavBackStackEntry
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.advnotes.app.ui.AdvNotesTheme
import com.advnotes.app.ui.LibraryScreen
import com.advnotes.app.ui.SettingsScreen

/** Files another app shared with us: one (SEND) or several (SEND_MULTIPLE), from EXTRA_STREAM or the clip data. */
internal fun sharedUris(i: android.content.Intent): List<android.net.Uri> {
    if (i.action != android.content.Intent.ACTION_SEND && i.action != android.content.Intent.ACTION_SEND_MULTIPLE) return emptyList()
    val fromExtras: List<android.net.Uri> = if (i.action == android.content.Intent.ACTION_SEND_MULTIPLE)
        androidx.core.content.IntentCompat.getParcelableArrayListExtra(i, android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java).orEmpty()
    else listOfNotNull(androidx.core.content.IntentCompat.getParcelableExtra(i, android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java))
    if (fromExtras.isNotEmpty()) return fromExtras
    val clip = i.clipData ?: return emptyList()
    return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
}

class MainActivity : ComponentActivity() {
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean { PenGuard.see(this, ev); return super.dispatchTouchEvent(ev) }
    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean { PenGuard.see(this, ev); return super.dispatchGenericMotionEvent(ev) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AdvNotesTheme {
                Surface(Modifier.fillMaxSize()) {
                    val nav = rememberNavController()
                    // A screen keeps taking taps while it fades out. Only the one in front may go back or open something,
                    // or a second tap closes the library behind it too and leaves nothing on screen.
                    fun back(from: NavBackStackEntry) { if (nav.currentBackStackEntry == from && nav.previousBackStackEntry != null) nav.popBackStack() }
                    fun open(from: NavBackStackEntry, to: String) { if (nav.currentBackStackEntry == from) nav.navigate(to) }
                    NavHost(nav, startDestination = "library") {
                        composable("library") { here ->
                            LibraryScreen(
                                onOpen = { id -> open(here, "editor/$id") },
                                onSettings = { open(here, "settings") },
                                onTrash = { open(here, "trash") },
                                sharedFiles = sharedUris(intent),
                                onShareConsumed = { intent = android.content.Intent() },
                            )
                        }
                        composable("editor/{id}") { here ->
                            com.advnotes.app.editor.WorkspaceScreen(
                                openId = here.arguments?.getString("id").orEmpty(),
                                onLibrary = { back(here) },
                                onSettings = { open(here, "settings") },
                            )
                        }
                        composable("trash") { here -> com.advnotes.app.ui.TrashScreen(onBack = { back(here) }) }
                        composable("settings") { here -> SettingsScreen(onBack = { back(here) }, onOpen = { open(here, it) }) }
                        composable("dev/logs") { here -> com.advnotes.app.ui.DevLogsScreen(onBack = { back(here) }) }
                        composable("dev/python") { here -> com.advnotes.app.ui.PythonConsoleScreen(onBack = { back(here) }) }
                        composable("dev/mcp") { here -> com.advnotes.app.ui.McpInspectorScreen(onBack = { back(here) }) }
                    }
                }
            }
        }
    }
}
