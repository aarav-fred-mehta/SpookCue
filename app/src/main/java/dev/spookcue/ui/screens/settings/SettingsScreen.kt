package dev.spookcue.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.spookcue.R
import dev.spookcue.data.local.UserPreferencesManager
import dev.spookcue.ui.debug.DebugSettingsSection
import dev.spookcue.ui.theme.LunarBorder
import dev.spookcue.ui.theme.LunarSlate
import dev.spookcue.ui.theme.LunarSlateDim
import dev.spookcue.ui.theme.LunarSlateMuted
import dev.spookcue.ui.theme.LunarSurface
import dev.spookcue.ui.theme.LunarWhite
import dev.spookcue.ui.theme.PureBlack
import dev.spookcue.ui.theme.TheaterAmber

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val scrollState = rememberScrollState()
    val uriHandler = LocalUriHandler.current

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding(),
        containerColor = PureBlack,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "SETTINGS",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = LunarWhite
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = LunarSlateMuted
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = PureBlack)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scrollState)
                .padding(16.dp)
        ) {
            Text(
                text = "ALERTS & SCARE SENSITIVITY",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = LunarSlateMuted,
                letterSpacing = 1.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            // Major Scares Only Filter
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Major Scares Only", color = LunarWhite, fontWeight = FontWeight.SemiBold)
                    Text("Ignore minor scares and only alert for major heart-stoppers", color = LunarSlateDim, fontSize = 12.sp)
                }
                Switch(
                    checked = uiState.majorScaresOnly,
                    onCheckedChange = { viewModel.toggleMajorScaresOnly(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = TheaterAmber,
                        checkedTrackColor = LunarSurface
                    )
                )
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Alert Lead Time
            Column(modifier = Modifier.fillMaxWidth()) {
                Text("Alert Lead Time", color = LunarWhite, fontWeight = FontWeight.SemiBold)
                Text("How many seconds in advance to be warned", color = LunarSlateDim, fontSize = 12.sp)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val leadTimes = listOf(5, 10, 15, 20)
                    for (seconds in leadTimes) {
                        val isSelected = uiState.alertLeadTimeSeconds == seconds
                        FilterChip(
                            selected = isSelected,
                            onClick = { viewModel.setAlertLeadTime(seconds) },
                            label = { Text("${seconds}s", fontSize = 12.sp) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = LunarSurface,
                                selectedLabelColor = TheaterAmber,
                                containerColor = PureBlack,
                                labelColor = LunarSlateMuted
                            ),
                            border = BorderStroke(1.dp, if (isSelected) TheaterAmber else LunarBorder)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Haptic Vibrations Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Haptic Vibrations", color = LunarWhite, fontWeight = FontWeight.SemiBold)
                    Text("Vibrate phone during pocket & screen-off mode", color = LunarSlateDim, fontSize = 12.sp)
                }
                Switch(
                    checked = uiState.hapticsEnabled,
                    onCheckedChange = { viewModel.toggleHaptics(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = LunarWhite,
                        checkedTrackColor = LunarSurface
                    )
                )
            }

            if (uiState.hapticsEnabled) {
                Spacer(modifier = Modifier.height(14.dp))
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text("Haptic Vibration Style", color = LunarWhite, fontWeight = FontWeight.SemiBold)
                    Text("Tap a style to select and feel it", color = LunarSlateDim, fontSize = 12.sp)
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        HapticStyleCard(
                            title = UserPreferencesManager.PATTERN_STANDARD,
                            subtitle = "Single buzz",
                            iconRes = R.drawable.ic_vibration,
                            isSelected = uiState.hapticPattern == UserPreferencesManager.PATTERN_STANDARD,
                            onClick = { viewModel.setHapticPattern(UserPreferencesManager.PATTERN_STANDARD) },
                            modifier = Modifier.weight(1f)
                        )
                        HapticStyleCard(
                            title = UserPreferencesManager.PATTERN_HEARTBEAT,
                            subtitle = "Twin buzz",
                            iconRes = R.drawable.ic_heartbeat,
                            isSelected = uiState.hapticPattern == UserPreferencesManager.PATTERN_HEARTBEAT,
                            onClick = { viewModel.setHapticPattern(UserPreferencesManager.PATTERN_HEARTBEAT) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // Peripheral Screen Pulse
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Peripheral Screen Pulse", color = LunarWhite, fontWeight = FontWeight.SemiBold)
                    Text("Subtle ambient glow on screen before major scares", color = LunarSlateDim, fontSize = 12.sp)
                }
                Switch(
                    checked = uiState.pulseEnabled,
                    onCheckedChange = { viewModel.togglePulse(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = LunarWhite,
                        checkedTrackColor = LunarSurface
                    )
                )
            }

            // Debug section is compiled out completely unless -PshowDebugMenu=true
            DebugSettingsSection(
                enabled = uiState.audioDebugEnabled,
                onToggle = { viewModel.toggleAudioDebug(it) }
            )

            Spacer(modifier = Modifier.height(24.dp))
            HorizontalDivider(color = LunarBorder)
            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "DATABASE & UPDATES",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = LunarSlateMuted,
                letterSpacing = 1.sp
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "Local catalog version: ${if (uiState.localVersion > 0) "v${uiState.localVersion}" else "Bundled (v1)"}",
                color = LunarSlateDim,
                fontSize = 13.sp
            )

            Spacer(modifier = Modifier.height(14.dp))

            Button(
                onClick = { viewModel.syncCatalogNow() },
                enabled = !uiState.isSyncing,
                border = BorderStroke(1.dp, LunarBorder),
                colors = ButtonDefaults.buttonColors(
                    containerColor = LunarSurface,
                    contentColor = LunarWhite
                )
            ) {
                if (uiState.isSyncing) {
                    CircularProgressIndicator(
                        color = LunarWhite,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Text("Sync Catalog Now", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }

            uiState.syncMessage?.let { msg ->
                Spacer(modifier = Modifier.height(10.dp))
                Text(text = msg, color = LunarSlate, fontSize = 12.sp)
            }

            Spacer(modifier = Modifier.height(24.dp))
            HorizontalDivider(color = LunarBorder)
            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = "DATA SOURCES & ATTRIBUTION",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = LunarSlateMuted,
                letterSpacing = 1.sp
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Official TMDB logo (less prominent than SpookCue branding) + mandatory disclaimer text.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { uriHandler.openUri("https://www.themoviedb.org/") },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_tmdb_logo),
                    contentDescription = "TMDB logo",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(width = 52.dp, height = 38.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "TMDB",
                        color = LunarWhite,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        textDecoration = TextDecoration.Underline
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "This product uses the TMDB API but is not endorsed or certified by TMDB.",
                        color = LunarSlateDim,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Jump Scare Timelines",
                color = LunarWhite,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Jump scare timestamps and descriptions are sourced from WhenJumpScare (whenjumpscare.com).",
                color = LunarSlateDim,
                fontSize = 12.sp,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier.clickable { uriHandler.openUri("https://www.whenjumpscare.com/") }
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Open-Source & Algorithm Credits",
                color = LunarWhite,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Acoustic landmark hashing is based on Wang (2003) / Shazam & Dejavu. Built with Jetpack Compose, Material 3, Room, Hilt, Coil, OkHttp, Kotlinx Serialization, and a Python pipeline using httpx, BeautifulSoup 4, and orjson.",
                color = LunarSlateDim,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "MIT License • Full NOTICE on GitHub",
                color = LunarSlateMuted,
                fontSize = 12.sp,
                textDecoration = TextDecoration.Underline,
                modifier = Modifier.clickable {
                    uriHandler.openUri("https://github.com/aarav-fred-mehta/SpookCue/blob/main/NOTICE")
                }
            )

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "Privacy",
                color = LunarWhite,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Audio is processed strictly on-device in memory to compute acoustic fingerprints — no microphone audio is recorded, saved, or uploaded.",
                color = LunarSlateDim,
                fontSize = 12.sp
            )

            Spacer(modifier = Modifier.height(20.dp))
            HorizontalDivider(color = LunarBorder)
            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Merry Christmas! -Fred",
                color = LunarSlateMuted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun HapticStyleCard(
    title: String,
    subtitle: String,
    iconRes: Int,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .heightIn(min = 104.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) LunarSurface else PureBlack,
        border = BorderStroke(
            width = if (isSelected) 1.5.dp else 1.dp,
            color = if (isSelected) LunarWhite else LunarBorder
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    painter = painterResource(id = iconRes),
                    contentDescription = title,
                    tint = if (isSelected) LunarWhite else LunarSlateMuted,
                    modifier = Modifier.size(22.dp)
                )
                if (isSelected) {
                    Text(
                        text = "ACTIVE",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = LunarSlate,
                        letterSpacing = 0.6.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = title,
                color = if (isSelected) LunarWhite else LunarSlate,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = LunarSlateDim,
                fontSize = 11.sp
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Tap to feel",
                color = if (isSelected) LunarSlateMuted else LunarSlateDim,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
