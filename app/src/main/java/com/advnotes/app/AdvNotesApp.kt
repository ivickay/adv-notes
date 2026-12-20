package com.advnotes.app

import android.app.Application
import androidx.work.Configuration
import com.advnotes.app.ai.ChatGptAuth
import com.advnotes.app.ai.ClaudeCodeAuth
import com.advnotes.app.ai.LocalLlama
import com.advnotes.app.ai.ModelDownloads
import com.advnotes.app.data.NotebookRepository
import com.advnotes.app.data.SettingsStore
import com.advnotes.app.sync.DriveSync
import com.advnotes.app.sync.SyncWorker

class AdvNotesApp : Application(), Configuration.Provider {
    lateinit var repo: NotebookRepository
        private set
    lateinit var settings: SettingsStore
        private set
    lateinit var drive: DriveSync
        private set
    val chatGpt by lazy { ChatGptAuth(settings) }
    val claudeCode by lazy { ClaudeCodeAuth(settings) }
    val local by lazy { LocalLlama(this, settings) }
    val downloads by lazy { ModelDownloads(local) }
    val tools by lazy { com.advnotes.app.tools.ToolRegistry(this, com.advnotes.app.tools.BuiltinTools.all()) }
    /** Client for the AI provider chosen in Settings (a no-op client while AI is off). */
    fun ai(): com.advnotes.app.ai.AiClient =
        com.advnotes.app.ai.AiClients.forProvider(settings.state.value.provider, settings, chatGpt, claudeCode, local)
    /** The tool in hand: one for all open notebooks, so it stays the same across tabs and panes. */
    /** What was in hand when the AI lasso was picked up. */
    var toolBeforeAi = com.advnotes.app.ink.Tool.PEN
    var sharedTool: kotlinx.coroutines.flow.MutableStateFlow<com.advnotes.app.ink.ToolState>? = null
    /** Open notebook tabs and the split view. */
    val workspace by lazy { com.advnotes.app.editor.Workspace(this) }
    val importer by lazy { com.advnotes.app.importer.Importer(this, repo) }

    override fun onCreate() {
        super.onCreate()
        instance = this
        installCrashLog()
        // Lets chrome://inspect (or adb) attach to web tools in debug builds.
        if (BuildConfig.DEBUG) android.webkit.WebView.setWebContentsDebuggingEnabled(true)
        com.advnotes.app.i18n.I18n.init(this)
        repo = NotebookRepository(this)
        settings = SettingsStore(this)
        drive = DriveSync(this, repo, settings)
        SyncWorker.schedule(this, settings.state.value.autoSync)
        com.advnotes.app.timetable.Reminders.schedule(this)
        com.advnotes.app.tools.ToolStorage.onAnyChange = { tool, _ ->
            if (tool == com.advnotes.app.timetable.Timetable.TOOL_ID) com.advnotes.app.timetable.TimetableWidget.refresh(this)
        }
    }

    /** The last crash's stack trace, kept so it can be read in Settings → Developer → Logs. */
    val crashFile get() = java.io.File(filesDir, "last_crash.txt")

    private fun installCrashLog() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val rt = Runtime.getRuntime()
                crashFile.writeText(buildString {
                    append(java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date()))
                    append("  version ").append(BuildConfig.VERSION_NAME)
                    append("  ").append(android.os.Build.MANUFACTURER).append(' ').append(android.os.Build.MODEL)
                    append("  Android ").append(android.os.Build.VERSION.RELEASE).append('\n')
                    append("thread: ").append(t.name)
                    append("  memory: ").append((rt.totalMemory() - rt.freeMemory()) shr 20).append(" / ").append(rt.maxMemory() shr 20).append(" MB\n\n")
                    append(android.util.Log.getStackTraceString(e))
                })
            }
            previous?.uncaughtException(t, e)
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()

    companion object {
        lateinit var instance: AdvNotesApp
            private set
    }
}
