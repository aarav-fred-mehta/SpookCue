package dev.spookcue.ui.screens.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import dev.spookcue.R
import dev.spookcue.service.ActiveSyncSession
import dev.spookcue.service.SpookCueService
import dev.spookcue.sync.SyncState
import dev.spookcue.ui.components.FeaturedMovieCard
import dev.spookcue.ui.components.GhostLoadingIndicator
import dev.spookcue.ui.components.MovieCard
import dev.spookcue.ui.components.MovieDetailBottomSheet
import dev.spookcue.ui.theme.CrimsonLight
import dev.spookcue.ui.theme.LunarBorder
import dev.spookcue.ui.theme.LunarSlate
import dev.spookcue.ui.theme.LunarSlateDim
import dev.spookcue.ui.theme.LunarSlateMuted
import dev.spookcue.ui.theme.LunarSurface
import dev.spookcue.ui.theme.LunarWhite
import dev.spookcue.ui.theme.PureBlack
import dev.spookcue.util.formatCountdownMs
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, FlowPreview::class)
@Composable
fun HomeScreen(
    onMovieSelected: (tmdbId: Int) -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val rawMovies by viewModel.movies.collectAsState()
    val activeSession by SpookCueService.activeSession.collectAsState()
    val stoppedEvent by SpookCueService.lastStoppedEvent.collectAsState()
    val movies = remember(rawMovies) { rawMovies.filter { it.hasAcousticSync } }
    val snackbarHostState = remember { SnackbarHostState() }
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    LaunchedEffect(stoppedEvent) {
        val event = stoppedEvent ?: return@LaunchedEffect
        viewModel.openMovieById(event.tmdbId)
        SpookCueService.consumeStoppedEvent(event.token)
    }

    val showScrollToTop by remember {
        derivedStateOf { listState.firstVisibleItemIndex >= 2 }
    }

    // Anchor to top whenever initial loading completes or carousels are populated
    LaunchedEffect(uiState.isInitialLoading) {
        if (!uiState.isInitialLoading) {
            listState.scrollToItem(0, 0)
        }
    }

    LaunchedEffect(uiState.theaterMovies.isNotEmpty()) {
        if (uiState.theaterMovies.isNotEmpty() && listState.firstVisibleItemIndex <= 2 && !listState.isScrollInProgress) {
            listState.scrollToItem(0, 0)
        }
    }

    // 1. Optimized scroll lookahead prefetching (pauses during active flings, runs when settled)
    LaunchedEffect(listState, movies) {
        snapshotFlow { listState.isScrollInProgress to listState.firstVisibleItemIndex }
            .debounce(250L)
            .collect { (isScrolling, firstIndex) ->
                if (!isScrolling && movies.isNotEmpty()) {
                    val lookAheadIndex = firstIndex + 2
                    val slice = movies.drop(lookAheadIndex).take(8)
                    viewModel.prefetchMovies(slice)
                }
            }
    }

    LaunchedEffect(uiState.error) {
        uiState.error?.let {
            snackbarHostState.showSnackbar("Catalog sync: $it")
        }
    }

    // 2. GPU-Accelerated Cinematic Transition (pre-composed Scaffold beneath overlay)
    val loadingAlpha by animateFloatAsState(
        targetValue = if (uiState.isInitialLoading) 1f else 0f,
        animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing),
        label = "LoadingAlpha"
    )
    val loadingScale by animateFloatAsState(
        targetValue = if (uiState.isInitialLoading) 1f else 1.06f,
        animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing),
        label = "LoadingScale"
    )

    Box(modifier = modifier.fillMaxSize()) {
        // Base: Main Catalog Screen (always composed, rendered underneath with zero layout freeze)
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = PureBlack,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = "SPOOKCUE",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 2.sp
                            ),
                            color = LunarWhite
                        )
                    },
                    actions = {
                        if (uiState.isSyncing) {
                            CircularProgressIndicator(
                                color = LunarWhite,
                                modifier = Modifier
                                    .size(22.dp)
                                    .padding(end = 6.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            IconButton(onClick = { viewModel.syncCatalog() }) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Sync Catalog",
                                    tint = LunarSlateMuted
                                )
                            }
                        }

                        IconButton(onClick = onOpenSettings) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = "Settings",
                                tint = LunarSlateMuted
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = PureBlack
                    )
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding())
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Active Alerting Movie Tab (return directly to SyncScreen without resetting)
                    activeSession?.let { session ->
                        ActiveAlertingMovieTab(
                            session = session,
                            onClick = { onMovieSelected(session.tmdbId) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }

                    // Dynamic Search Input Field
                    val searchCount = if (uiState.totalMovieCount > 0) uiState.totalMovieCount else movies.size
                    val placeholderText = if (searchCount > 0) {
                        "Search $searchCount horror movies..."
                    } else {
                        "Search horror movies..."
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        OutlinedTextField(
                            value = uiState.searchQuery,
                            onValueChange = { viewModel.onSearchQueryChanged(it) },
                            modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text(placeholderText, color = LunarSlateMuted) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = "Search",
                                    tint = LunarSlateDim
                                )
                            },
                            trailingIcon = {
                                if (uiState.searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { viewModel.onSearchQueryChanged("") }) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Clear",
                                            tint = LunarSlateMuted
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = LunarWhite,
                                unfocusedBorderColor = LunarBorder,
                                focusedTextColor = LunarWhite,
                                unfocusedTextColor = LunarWhite,
                                focusedContainerColor = LunarSurface,
                                unfocusedContainerColor = LunarSurface
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    // Main Content: Two Stacked Featured Carousels + Catalog List
                    if (movies.isEmpty() && uiState.searchQuery.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "No matching movies found for \"${uiState.searchQuery}\"",
                                color = LunarSlateMuted,
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 16.dp,
                                end = 16.dp,
                                top = 6.dp,
                                bottom = innerPadding.calculateBottomPadding() + 72.dp
                            )
                        ) {
                            // Two Stacked Featured Carousels (Visible when not actively searching)
                            if (uiState.searchQuery.isBlank()) {
                                // Shelf 1: NEW
                                if (uiState.theaterMovies.isNotEmpty()) {
                                    item(key = "header_theater") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 4.dp, bottom = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                painter = painterResource(id = R.drawable.ic_auto_awesome),
                                                contentDescription = null,
                                                tint = LunarSlateMuted,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "NEW",
                                                style = MaterialTheme.typography.labelLarge.copy(
                                                    fontWeight = FontWeight.Bold,
                                                    letterSpacing = 1.sp
                                                ),
                                                color = LunarWhite
                                            )
                                        }

                                        LazyRow(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(bottom = 16.dp),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            items(uiState.theaterMovies, key = { "theater_${it.tmdbId}" }) { featuredMovie ->
                                                FeaturedMovieCard(
                                                    movie = featuredMovie,
                                                    isNew = true,
                                                    onClick = { viewModel.onMovieClicked(featuredMovie) }
                                                )
                                            }
                                        }
                                    }
                                }

                                // Shelf 2: POPULAR
                                if (uiState.popularHomeMovies.isNotEmpty()) {
                                    item(key = "header_home") {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(top = 2.dp, bottom = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                painter = painterResource(id = R.drawable.ic_trending_up),
                                                contentDescription = null,
                                                tint = LunarSlateMuted,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "POPULAR",
                                                style = MaterialTheme.typography.labelLarge.copy(
                                                    fontWeight = FontWeight.Bold,
                                                    letterSpacing = 1.sp
                                                ),
                                                color = LunarWhite
                                            )
                                        }

                                        LazyRow(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(bottom = 18.dp),
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            items(uiState.popularHomeMovies, key = { "home_${it.tmdbId}" }) { featuredMovie ->
                                                FeaturedMovieCard(
                                                    movie = featuredMovie,
                                                    isNew = false,
                                                    onClick = { viewModel.onMovieClicked(featuredMovie) }
                                                )
                                            }
                                        }
                                    }
                                }

                                // Catalog Section Header
                                item(key = "header_all") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp, bottom = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "ALL MOVIES (${movies.size})",
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                fontWeight = FontWeight.Bold,
                                                letterSpacing = 1.sp
                                            ),
                                            color = LunarSlateMuted
                                        )
                                    }
                                }
                            }

                            // Vertical List of All Acoustic-Sync Movies
                            items(movies, key = { it.tmdbId }) { movie ->
                                MovieCard(
                                    movie = movie,
                                    onClick = { viewModel.onMovieClicked(movie) },
                                    modifier = Modifier.padding(vertical = 5.dp)
                                )
                            }
                        }
                    }
                }

                // Floating Go-to-Top button
                AnimatedVisibility(
                    visible = showScrollToTop,
                    enter = fadeIn() + scaleIn(initialScale = 0.85f),
                    exit = fadeOut() + scaleOut(targetScale = 0.85f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 18.dp, bottom = 18.dp)
                ) {
                    Surface(
                        onClick = {
                            coroutineScope.launch {
                                listState.animateScrollToItem(0)
                            }
                        },
                        color = LunarSurface,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, LunarBorder),
                        shadowElevation = 6.dp
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_arrow_up),
                                contentDescription = "Go to top",
                                tint = LunarWhite,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Top",
                                color = LunarSlate,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }

        // Overlay: Loading Screen with GPU-Accelerated Fade & Scale Out
        if (loadingAlpha > 0.005f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = loadingAlpha
                        scaleX = loadingScale
                        scaleY = loadingScale
                    }
                    .background(PureBlack)
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                GhostLoadingIndicator(
                    modifier = Modifier.fillMaxSize(),
                    statusText = "Summoning Horror Catalog...",
                    subText = "Caching posters & jump scare timestamps"
                )
            }
        }
    }

    // Movie Detail Bottom Sheet
    if (uiState.selectedMovie != null) {
        val selected = uiState.selectedMovie!!
        MovieDetailBottomSheet(
            movie = selected,
            movieDetails = uiState.selectedMovieDetails,
            isLoadingDetails = uiState.isLoadingDetails,
            onStartSync = {
                viewModel.onStartSync(selected, onMovieSelected)
            },
            onDismiss = {
                viewModel.onDismissBottomSheet()
            }
        )
    }
}

@Composable
private fun ActiveAlertingMovieTab(
    session: ActiveSyncSession,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pulseTransition = rememberInfiniteTransition(label = "ActiveSessionPulse")
    val dotAlpha by pulseTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ActiveDotAlpha"
    )

    val statusText = when (val state = session.state) {
        is SyncState.FindingProgress -> if (state.candidatesFound > 0) "Almost locked" else "Listening..."
        is SyncState.MoviePlaying -> state.nextScareCountdownMs?.takeIf { it > 0 }?.let {
            "Next scare in ${it.formatCountdownMs()}"
        } ?: "Watching — no more scares"
        is SyncState.MoviePaused -> "Paused"
        is SyncState.Error -> "Sync error"
        is SyncState.Idle -> "Starting alerts..."
    }

    Surface(
        modifier = modifier.clickable(onClick = onClick),
        color = LunarSurface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, CrimsonLight.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .graphicsLayer { alpha = dotAlpha }
                    .background(CrimsonLight, CircleShape)
            )

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = session.title,
                    color = LunarWhite,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$statusText • Tap to open",
                    color = LunarSlateMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Text(
                text = "ACTIVE",
                color = LunarSlate,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
        }
    }
}
