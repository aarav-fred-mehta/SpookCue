package dev.spookcue.ui.debug

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.spookcue.sync.SyncDebugInfo
import dev.spookcue.sync.SyncHistoryRecord

/**
 * Empty debug feature stubs compiled when `-PshowDebugMenu=true` is not passed.
 * Completely removes all debug UI, console code, and log export logic from the build.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun DebugSettingsSection(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit
) = Unit

@Suppress("UNUSED_PARAMETER")
@Composable
fun DebugSyncTopBarButton(
    isDebugVisible: Boolean,
    onToggle: () -> Unit
) = Unit

@Suppress("UNUSED_PARAMETER")
@Composable
fun DebugSyncConsole(
    isDebugVisible: Boolean,
    rmsDb: Float,
    isListening: Boolean,
    debugInfo: SyncDebugInfo,
    syncHistory: List<SyncHistoryRecord>,
    onSimulateHashLock: () -> Unit,
    onSimulateDrift: (Long) -> Unit,
    onTogglePause: () -> Unit,
    onExportHistory: () -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) = Unit

@Suppress("UNUSED_PARAMETER")
object DebugSyncActions {
    fun exportSyncHistory(context: Context, json: String, movieTitle: String) = Unit
}
