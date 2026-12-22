package dev.spookcue.ui.debug

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.spookcue.R
import dev.spookcue.sync.SyncDebugInfo
import dev.spookcue.sync.SyncHistoryRecord
import dev.spookcue.ui.theme.CrimsonLight
import dev.spookcue.ui.theme.LunarBorder
import dev.spookcue.ui.theme.LunarSlate
import dev.spookcue.ui.theme.LunarSlateDim
import dev.spookcue.ui.theme.LunarSlateMuted
import dev.spookcue.ui.theme.LunarSurface
import dev.spookcue.ui.theme.LunarWhite
import dev.spookcue.ui.theme.PureBlack
import dev.spookcue.ui.theme.TheaterAmber
import dev.spookcue.util.formatTimeMs
import java.io.File

/**
 * Real-time acoustic debug settings, console, and log export actions.
 * Compiled only when `-PshowDebugMenu=true` is passed; `src/noDebugMenu` provides no-op stubs
 * so release APKs omit all debug UI, file logging, and export logic completely.
 */
@Composable
fun DebugSettingsSection(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit
) {
    Spacer(modifier = Modifier.height(18.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Acoustic Sync Debug", color = LunarWhite, fontWeight = FontWeight.SemiBold)
            Text(
                "Live VU meter, landmark hash counts, voting ratios, and sync event log inspector",
                color = LunarSlateDim,
                fontSize = 12.sp
            )
        }
        Switch(
            checked = enabled,
            onCheckedChange = onToggle,
            colors = SwitchDefaults.colors(
                checkedThumbColor = TheaterAmber,
                checkedTrackColor = LunarSurface
            )
        )
    }
}

@Composable
fun DebugSyncTopBarButton(
    isDebugVisible: Boolean,
    onToggle: () -> Unit
) {
    OutlinedButton(
        onClick = onToggle,
        border = BorderStroke(1.dp, if (isDebugVisible) TheaterAmber else LunarBorder),
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = LunarSurface,
            contentColor = if (isDebugVisible) TheaterAmber else LunarSlateDim
        ),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 5.dp)
    ) {
        Icon(
            painter = painterResource(id = R.drawable.ic_graphic_eq),
            contentDescription = null,
            tint = if (isDebugVisible) TheaterAmber else LunarSlateDim,
            modifier = Modifier.size(13.dp)
        )
        Spacer(modifier = Modifier.width(4.dp))
        Text(
            text = "DEBUG",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
    }
    Spacer(modifier = Modifier.width(6.dp))
}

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
) {
    AnimatedVisibility(
        visible = isDebugVisible,
        enter = expandVertically(),
        exit = shrinkVertically()
    ) {
        AudioDebugConsole(
            rmsDb = rmsDb,
            isListening = isListening,
            debugInfo = debugInfo,
            onSimulateHashLock = onSimulateHashLock,
            onSimulateDrift = onSimulateDrift,
            onTogglePause = onTogglePause,
            syncHistory = syncHistory,
            onExportHistory = onExportHistory,
            onClearHistory = onClearHistory,
            modifier = modifier
        )
    }
}

object DebugSyncActions {
    fun exportSyncHistory(context: Context, json: String, movieTitle: String) {
        Log.i("SyncExport", "=== SPOOKCUE_SYNC_EXPORT_START ===")
        Log.i("SyncExport", json)
        Log.i("SyncExport", "=== SPOOKCUE_SYNC_EXPORT_END ===")

        try {
            val exportDir = context.getExternalFilesDir(null) ?: context.filesDir
            val exportFile = File(exportDir, "spookcue_sync_history.json")
            exportFile.writeText(json)
            Log.i("SyncExport", "Saved sync history to: ${exportFile.absolutePath}")
        } catch (e: Exception) {
            Log.e("SyncExport", "Failed to write sync history to file", e)
        }

        try {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "SpookCue Sync Log: $movieTitle")
                putExtra(Intent.EXTRA_TEXT, json)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooserIntent = Intent.createChooser(shareIntent, "Export SpookCue Sync Log").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooserIntent)
        } catch (e: Exception) {
            Log.e("SyncExport", "Failed to launch share chooser", e)
        }
    }
}

@Composable
private fun AudioDebugConsole(
    rmsDb: Float,
    isListening: Boolean,
    debugInfo: SyncDebugInfo,
    onSimulateHashLock: () -> Unit,
    onSimulateDrift: (Long) -> Unit,
    onTogglePause: () -> Unit,
    syncHistory: List<SyncHistoryRecord>,
    onExportHistory: () -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .background(LunarSurface, RoundedCornerShape(10.dp))
            .border(1.dp, LunarBorder, RoundedCornerShape(10.dp))
            .padding(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "MODE: ACOUSTIC LANDMARK",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = CrimsonLight
            )
            Text(
                text = debugInfo.stageName.uppercase(),
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = TheaterAmber
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "AUDIO INPUT: ${rmsDb.toInt()} dB",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = if (rmsDb > 35f) TheaterAmber else LunarSlateMuted
            )
            Text(
                text = if (rmsDb > 38f) "SOUNDSCAPE ACTIVE" else if (isListening) "LISTENING" else "MIC READY",
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = if (rmsDb > 38f) TheaterAmber else LunarSlateDim
            )
        }

        Spacer(modifier = Modifier.height(4.dp))

        val progress = (rmsDb / 90f).coerceIn(0f, 1f)
        LinearProgressIndicator(
            progress = { progress },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp),
            color = if (rmsDb > 38f) TheaterAmber else LunarSlateMuted,
            trackColor = PureBlack
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "LANDMARKS: ${debugInfo.statusSummary}",
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = LunarWhite,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        Spacer(modifier = Modifier.height(4.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val ratio = if (debugInfo.hashRunnerUpVotes > 0) {
                "%.1f".format(debugInfo.hashVotes.toFloat() / debugInfo.hashRunnerUpVotes)
            } else if (debugInfo.hashVotes > 0) {
                "∞"
            } else {
                "0.0"
            }
            Text(
                text = "VOTES: ${debugInfo.hashVotes} (Runner-up: ${debugInfo.hashRunnerUpVotes}, Ratio: $ratio)",
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                color = if (debugInfo.hashVotes >= 5) TheaterAmber else LunarSlateDim,
                fontWeight = FontWeight.Bold
            )
            val timeLabel = debugInfo.matchedTimeMs?.let { "at " + it.formatTimeMs() } ?: "Scanning..."
            Text(
                text = "CANDIDATE: $timeLabel",
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                color = LunarSlateDim
            )
        }

        Spacer(modifier = Modifier.height(2.dp))

        val offsetNote = if (debugInfo.audioOffsetMs != 0L) {
            " | Offset: ${"%+.1fs".format(debugInfo.audioOffsetMs / 1000.0)}"
        } else {
            ""
        }
        Text(
            text = "Energy Dropped: ${debugInfo.isEnergyDropped} | Misses: ${debugInfo.consecutiveMisses}$offsetNote",
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
            color = LunarSlateDim
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = "ACOUSTIC TEST SIMULATION:",
            fontSize = 9.sp,
            fontFamily = FontFamily.Monospace,
            color = LunarSlateMuted,
            fontWeight = FontWeight.Bold
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedButton(
                onClick = onSimulateHashLock,
                border = BorderStroke(1.dp, TheaterAmber.copy(alpha = 0.5f)),
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text("Lock 10m", fontSize = 9.sp, color = TheaterAmber)
            }

            OutlinedButton(
                onClick = { onSimulateDrift(1500L) },
                border = BorderStroke(1.dp, LunarBorder),
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text("Drift +1.5s", fontSize = 9.sp, color = LunarSlate)
            }

            OutlinedButton(
                onClick = onTogglePause,
                border = BorderStroke(1.dp, LunarBorder),
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text("Toggle Pause", fontSize = 9.sp, color = LunarSlate)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(LunarBorder)
        )
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "PREVIOUS SYNCS (${syncHistory.size})",
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = LunarWhite
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (syncHistory.isNotEmpty()) {
                    OutlinedButton(
                        onClick = onClearHistory,
                        border = BorderStroke(1.dp, LunarBorder),
                        shape = RoundedCornerShape(6.dp),
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("Clear", fontSize = 9.sp, color = LunarSlateDim)
                    }
                }
                OutlinedButton(
                    onClick = onExportHistory,
                    border = BorderStroke(1.dp, TheaterAmber),
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = TheaterAmber.copy(alpha = 0.12f)
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = "Export Sync Log",
                        tint = TheaterAmber,
                        modifier = Modifier.size(11.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Export", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = TheaterAmber)
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        if (syncHistory.isEmpty()) {
            Text(
                text = "No sync events recorded yet.",
                fontSize = 9.sp,
                fontFamily = FontFamily.Monospace,
                color = LunarSlateDim
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 140.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                syncHistory.reversed().forEach { event ->
                    val badgeColor = when (event.eventType) {
                        "LOCK" -> TheaterAmber
                        "DRIFT" -> CrimsonLight
                        "RESUME" -> TheaterAmber
                        "PAUSE" -> LunarSlate
                        else -> LunarSlateDim
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(PureBlack.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = badgeColor.copy(alpha = 0.2f),
                            shape = RoundedCornerShape(3.dp),
                            border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = event.eventType,
                                color = badgeColor,
                                fontSize = 8.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (event.movieTimeMs > 0) event.movieTimeMs.formatTimeMs() else "--:--",
                            fontSize = 9.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            color = LunarWhite
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = event.details,
                            fontSize = 8.sp,
                            fontFamily = FontFamily.Monospace,
                            color = LunarSlateDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}
