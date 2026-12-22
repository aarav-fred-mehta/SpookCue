package dev.spookcue.ui.screens.sync

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.spookcue.R
import dev.spookcue.data.model.JumpScare
import dev.spookcue.sync.SyncState
import dev.spookcue.ui.components.PulseOverlay
import dev.spookcue.ui.components.ScareTimeline
import dev.spookcue.ui.debug.DebugSyncConsole
import dev.spookcue.ui.debug.DebugSyncTopBarButton
import dev.spookcue.ui.theme.LunarBorder
import dev.spookcue.ui.theme.LunarSlate
import dev.spookcue.ui.theme.LunarSlateDim
import dev.spookcue.ui.theme.LunarSlateMuted
import dev.spookcue.ui.theme.LunarSurface
import dev.spookcue.ui.theme.LunarWhite
import dev.spookcue.ui.theme.PureBlack
import dev.spookcue.ui.theme.TheaterAmber
import dev.spookcue.util.formatCountdownMs
import dev.spookcue.util.formatTimeMs

@Composable
fun SyncScreen(
    tmdbId: Int,
    syncModeOverride: String? = null,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SyncViewModel = hiltViewModel()
) {
    val movie by viewModel.movie.collectAsState()
    val syncState by viewModel.syncState.collectAsState()
    val isPulsing by viewModel.isPulsing.collectAsState()
    val isScreenOff by viewModel.isScreenOff.collectAsState()
    val revealedScareIds by viewModel.revealedScareIds.collectAsState()

    // Acoustic Debug State Observers (no-op unless -PshowDebugMenu=true)
    val rmsDb by viewModel.rmsDb.collectAsState()
    val isListening by viewModel.isListening.collectAsState()
    val debugInfo by viewModel.debugInfo.collectAsState()
    val isDebugVisible by viewModel.isDebugVisible.collectAsState()
    val syncHistory by viewModel.syncHistory.collectAsState()
    val context = LocalContext.current

    LaunchedEffect(tmdbId, syncModeOverride) {
        viewModel.loadMovieAndStartSync(tmdbId, syncModeOverride)
    }

    // 1. OLED Screen Off (Stealth Mode)
    if (isScreenOff) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(PureBlack)
                .statusBarsPadding()
                .navigationBarsPadding()
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = {
                            viewModel.setScreenOff(false)
                        }
                    )
                },
            contentAlignment = Alignment.BottomCenter
        ) {
            Text(
                text = "Screen Off • Double-tap to wake",
                color = LunarSlateDim.copy(alpha = 0.5f),
                fontSize = 11.sp,
                modifier = Modifier.padding(bottom = 32.dp)
            )
        }
        return
    }

    val allScares = movie?.scares ?: emptyList()
    val totalDurationMs = (movie?.runtimeMinutes ?: 0).let { rt ->
        if (rt > 0) rt.toLong() * 60_000L
        else allScares.maxOfOrNull { it.resolvedTimeMs }?.plus(60_000L) ?: (120L * 60_000L)
    }
    val currentMovieTime = when (val s = syncState) {
        is SyncState.MoviePlaying -> s.currentMovieTimeMs
        is SyncState.MoviePaused -> s.pausedAtMovieTimeMs
        else -> 0L
    }

    val nextScare = allScares.firstOrNull { it.resolvedTimeMs > currentMovieTime } ?: allScares.firstOrNull()
    val remainingScares = if (nextScare != null) allScares.filter { it.id != nextScare.id } else allScares

    // 2. Active Theater Sync UI with systemBarsPadding
    PulseOverlay(isPulsing = isPulsing) {
        LazyColumn(
            modifier = modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Main Viewport (Above the fold): Takes full screen height
            item {
                Column(
                    modifier = Modifier
                        .fillParentMaxHeight()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // TOP ROW: Back + Top-Left Movie Details + optional DEBUG & SCREEN OFF buttons
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                IconButton(
                                    onClick = onNavigateBack,
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "Back",
                                        tint = LunarSlateMuted
                                    )
                                }

                                Spacer(modifier = Modifier.width(4.dp))

                                Column {
                                    Text(
                                        text = movie?.title?.uppercase() ?: "LOADING...",
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                        color = LunarSlateMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = movie?.let {
                                            val yr = if (it.releaseYear != null && it.releaseYear > 0) "${it.releaseYear} • " else ""
                                            "${yr}${it.runtimeMinutes} min • ${it.scares.size} scares"
                                        } ?: "",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LunarSlateDim
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.width(6.dp))

                            // Compiled out completely unless -PshowDebugMenu=true
                            DebugSyncTopBarButton(
                                isDebugVisible = isDebugVisible,
                                onToggle = { viewModel.toggleDebugVisible() }
                            )

                            // Boxed Screen Off button
                            OutlinedButton(
                                onClick = { viewModel.setScreenOff(true) },
                                border = BorderStroke(1.dp, LunarBorder),
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = LunarSurface,
                                    contentColor = LunarSlate
                                ),
                                contentPadding = PaddingValues(horizontal = 9.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_visibility_off),
                                    contentDescription = null,
                                    tint = LunarSlateMuted,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "SCREEN OFF",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 0.5.sp
                                )
                            }
                        }

                        // Real-Time Acoustic Debug Console (compiled out completely unless -PshowDebugMenu=true)
                        DebugSyncConsole(
                            isDebugVisible = isDebugVisible,
                            rmsDb = rmsDb,
                            isListening = isListening,
                            debugInfo = debugInfo,
                            syncHistory = syncHistory,
                            onSimulateHashLock = { viewModel.simulateAcousticLock() },
                            onSimulateDrift = { viewModel.simulateDrift(it) },
                            onTogglePause = { viewModel.togglePause() },
                            onExportHistory = { viewModel.exportSyncHistory(context) },
                            onClearHistory = { viewModel.clearSyncHistory() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp)
                        )
                    }

                    // CENTER: Next Scare Countdown & Subtle Controls
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        when (val state = syncState) {
                            is SyncState.Idle -> {
                                Text(
                                    text = "INITIALIZING",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LunarSlateDim,
                                    letterSpacing = 1.sp
                                )
                            }

                            is SyncState.FindingProgress -> {
                                CircularProgressIndicator(
                                    color = LunarSlateMuted,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(36.dp)
                                )
                                Spacer(modifier = Modifier.height(18.dp))
                                Text(
                                    text = "FINDING MOVIE PROGRESS...",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = LunarSlate,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                val statusText = if (state.candidatesFound == 0) {
                                    "Listening to the movie..."
                                } else {
                                    "Almost locked..."
                                }
                                Text(
                                    text = statusText,
                                    color = if (state.candidatesFound > 0) LunarSlate else LunarSlateDim,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center
                                )
                            }

                            is SyncState.MoviePlaying -> {
                                if (state.nextScareCountdownMs != null && state.nextScareCountdownMs > 0) {
                                    Text(
                                        text = "NEXT SCARE IN",
                                        fontSize = 12.sp,
                                        color = LunarSlateDim,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 1.5.sp
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = state.nextScareCountdownMs.formatCountdownMs(),
                                        style = MaterialTheme.typography.displayLarge.copy(
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 54.sp
                                        ),
                                        color = if (state.nextScareCountdownMs <= 10_000L) TheaterAmber else LunarWhite
                                    )
                                } else {
                                    Text(
                                        text = "NO MORE SCARES DETECTED",
                                        color = LunarSlateMuted,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }

                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Movie Clock: ${state.currentMovieTimeMs.formatTimeMs()}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LunarSlateDim
                                )
                            }

                            is SyncState.MoviePaused -> {
                                Text(
                                    text = "MOVIE PAUSED",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = TheaterAmber,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Paused at: ${state.pausedAtMovieTimeMs.formatTimeMs()} (Auto-detecting or tap Resume)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LunarSlateDim,
                                    textAlign = TextAlign.Center
                                )
                            }

                            is SyncState.Error -> {
                                Text(
                                    text = "SYNC ERROR",
                                    color = TheaterAmber,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = state.message,
                                    color = LunarSlateDim,
                                    fontSize = 12.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(18.dp))

                        // Compact Actions (Pause/Resume, Resync, Stop)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val isPaused = syncState is SyncState.MoviePaused
                            val canTogglePause = syncState is SyncState.MoviePlaying || isPaused
                            if (canTogglePause) {
                                OutlinedButton(
                                    onClick = { viewModel.togglePause() },
                                    border = BorderStroke(1.dp, if (isPaused) TheaterAmber else LunarBorder),
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        containerColor = LunarSurface,
                                        contentColor = if (isPaused) TheaterAmber else LunarSlate
                                    ),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    if (isPaused) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            tint = TheaterAmber,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    } else {
                                        Icon(
                                            painter = painterResource(id = R.drawable.ic_pause),
                                            contentDescription = null,
                                            tint = LunarSlateMuted,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (isPaused) "Resume" else "Pause",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = { viewModel.forceResync() },
                                border = BorderStroke(1.dp, LunarBorder),
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = LunarSurface,
                                    contentColor = LunarSlate
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    tint = LunarSlateMuted,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Resync", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }

                            OutlinedButton(
                                onClick = {
                                    viewModel.stop(tmdbId)
                                },
                                border = BorderStroke(1.dp, LunarBorder),
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = LunarSurface,
                                    contentColor = LunarSlateDim
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = null,
                                    tint = LunarSlateDim,
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Stop", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    // BOTTOM OF VIEWPORT: Progress Bar & Next Jump Scare Tab
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        ScareTimeline(
                            scares = allScares,
                            totalDurationMs = totalDurationMs,
                            currentTimeMs = currentMovieTime,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(text = "00:00", fontSize = 10.sp, color = LunarSlateDim)
                            Text(
                                text = "${movie?.runtimeMinutes ?: 120} min",
                                fontSize = 10.sp,
                                color = LunarSlateDim
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        if (nextScare != null) {
                            val isRevealed = revealedScareIds.contains(nextScare.id)
                            NextScareTab(
                                scare = nextScare,
                                isRevealed = isRevealed,
                                onToggleReveal = { viewModel.toggleScareRevealed(nextScare.id) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        if (remainingScares.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = "Scroll for all scares",
                                    fontSize = 10.sp,
                                    color = LunarSlateDim.copy(alpha = 0.7f)
                                )
                                Icon(
                                    imageVector = Icons.Default.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = LunarSlateDim.copy(alpha = 0.7f),
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Below the Fold: The rest of the scares
            if (remainingScares.isNotEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .padding(top = 8.dp, bottom = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "OTHER JUMP SCARES (${remainingScares.size})",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = LunarSlateMuted,
                                letterSpacing = 1.sp
                            )
                            Text(
                                text = "Tap row to reveal",
                                style = MaterialTheme.typography.labelSmall,
                                color = LunarSlateDim
                            )
                        }
                    }
                }

                items(remainingScares, key = { it.id }) { scare ->
                    val isRevealed = revealedScareIds.contains(scare.id)
                    SyncScareRow(
                        scare = scare,
                        isRevealed = isRevealed,
                        onToggleReveal = { viewModel.toggleScareRevealed(scare.id) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }

                item {
                    Spacer(modifier = Modifier.height(32.dp))
                }
            }
        }
    }
}

@Composable
private fun NextScareTab(
    scare: JumpScare,
    isRevealed: Boolean,
    onToggleReveal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isMajor = scare.type.equals("major", ignoreCase = true)

    Row(
        modifier = modifier
            .background(LunarSurface, RoundedCornerShape(10.dp))
            .border(1.dp, if (isMajor) TheaterAmber.copy(alpha = 0.5f) else LunarBorder, RoundedCornerShape(10.dp))
            .clickable(onClick = onToggleReveal)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            color = if (isMajor) LunarBorder else LunarBorder,
            shape = RoundedCornerShape(4.dp)
        ) {
            Text(
                text = scare.resolvedTimeMs.formatTimeMs(),
                color = if (isMajor) TheaterAmber else LunarSlate,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Surface(
            color = if (isMajor) TheaterAmber.copy(alpha = 0.15f) else PureBlack,
            shape = RoundedCornerShape(4.dp),
            border = BorderStroke(1.dp, if (isMajor) TheaterAmber.copy(alpha = 0.4f) else LunarBorder)
        ) {
            Text(
                text = if (isMajor) "MAJOR SCARE" else "MINOR SCARE",
                color = if (isMajor) TheaterAmber else LunarSlateDim,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Text(
            text = if (isRevealed) {
                if (scare.description.isNotBlank()) scare.description else "No description"
            } else {
                "Next scare (tap to reveal hint)"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (isRevealed) LunarWhite else LunarSlateMuted,
            maxLines = if (isRevealed) 3 else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        Spacer(modifier = Modifier.width(8.dp))

        Icon(
            painter = painterResource(
                id = if (isRevealed) R.drawable.ic_visibility_off else R.drawable.ic_visibility
            ),
            contentDescription = if (isRevealed) "Hide" else "Reveal",
            tint = if (isRevealed) LunarSlate else LunarSlateDim,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun SyncScareRow(
    scare: JumpScare,
    isRevealed: Boolean,
    onToggleReveal: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isMajor = scare.type.equals("major", ignoreCase = true)

    Row(
        modifier = modifier
            .background(LunarSurface, RoundedCornerShape(8.dp))
            .border(1.dp, LunarBorder, RoundedCornerShape(8.dp))
            .clickable(onClick = onToggleReveal)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Surface(
            color = LunarBorder,
            shape = RoundedCornerShape(4.dp)
        ) {
            Text(
                text = scare.resolvedTimeMs.formatTimeMs(),
                color = if (isMajor) TheaterAmber else LunarSlate,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Surface(
            color = if (isMajor) TheaterAmber.copy(alpha = 0.15f) else PureBlack,
            shape = RoundedCornerShape(3.dp),
            border = BorderStroke(1.dp, if (isMajor) TheaterAmber.copy(alpha = 0.4f) else LunarBorder)
        ) {
            Text(
                text = if (isMajor) "MAJOR" else "MINOR",
                color = if (isMajor) TheaterAmber else LunarSlateDim,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
            )
        }

        Spacer(modifier = Modifier.width(10.dp))

        Text(
            text = if (isRevealed) {
                if (scare.description.isNotBlank()) scare.description else "No description available"
            } else {
                "Hidden (tap to reveal)"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (isRevealed) LunarWhite else LunarSlateDim,
            maxLines = if (isRevealed) 3 else 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )

        Spacer(modifier = Modifier.width(6.dp))

        Icon(
            painter = painterResource(
                id = if (isRevealed) R.drawable.ic_visibility_off else R.drawable.ic_visibility
            ),
            contentDescription = if (isRevealed) "Hide" else "Reveal",
            tint = if (isRevealed) LunarSlate else LunarSlateDim,
            modifier = Modifier.size(16.dp)
        )
    }
}
