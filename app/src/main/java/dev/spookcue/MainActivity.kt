package dev.spookcue

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation.compose.rememberNavController
import dagger.hilt.android.AndroidEntryPoint
import dev.spookcue.ui.navigation.NavGraph
import dev.spookcue.ui.theme.PureBlack
import dev.spookcue.ui.theme.SpookCueTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val recordAudioGranted = permissions[Manifest.permission.RECORD_AUDIO] ?: false
        Log.i("MainActivity", "RECORD_AUDIO permission granted: $recordAudioGranted")
    }

    private var initialTmdbId by mutableStateOf<Int?>(null)
    private var initialSyncMode by mutableStateOf<String?>(null)
    private var pendingSyncNav by mutableStateOf<Pair<Int, Long>?>(null)
    private var navTokenCounter by mutableLongStateOf(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        handleIntent(intent, isNewIntent = false)
        requestRequiredPermissions()

        setContent {
            SpookCueTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = PureBlack
                ) {
                    val navController = rememberNavController()
                    NavGraph(
                        navController = navController,
                        initialTmdbId = initialTmdbId,
                        initialSyncMode = initialSyncMode,
                        pendingSyncNav = pendingSyncNav,
                        onSyncNavHandled = { pendingSyncNav = null }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent, isNewIntent = true)
    }

    private fun handleIntent(intent: Intent?, isNewIntent: Boolean) {
        val tmdbExtra = intent?.getIntExtra("tmdb_id", -1)?.takeIf { it > 0 }
            ?: intent?.data?.lastPathSegment?.toIntOrNull()
        val modeExtra = intent?.getStringExtra("sync_mode") ?: intent?.data?.getQueryParameter("mode")
        if (modeExtra != null) {
            initialSyncMode = modeExtra
        }
        if (tmdbExtra != null) {
            if (isNewIntent) {
                navTokenCounter += 1L
                pendingSyncNav = tmdbExtra to navTokenCounter
            } else {
                initialTmdbId = tmdbExtra
            }
        }
    }

    private fun requestRequiredPermissions() {
        val permissions = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(permissions.toTypedArray())
    }
}
