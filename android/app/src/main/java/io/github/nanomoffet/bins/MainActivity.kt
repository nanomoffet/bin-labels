package io.github.nanomoffet.bins

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.lifecycleScope
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.NavType
import androidx.navigation.navArgument
import io.github.nanomoffet.bins.data.Repository
import io.github.nanomoffet.bins.ui.BinDetailScreen
import io.github.nanomoffet.bins.ui.BinListScreen
import io.github.nanomoffet.bins.ui.HistoryScreen
import io.github.nanomoffet.bins.ui.SettingsScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** Bin code from a label link that opened the app; consumed by the nav host. */
    private val linkedCode = MutableStateFlow<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIntent(intent)
        setContent { BinsTheme { BinsNav(linkedCode) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch { app.repo.sync() } // fresh data whenever the app comes forward
    }

    private fun handleIntent(intent: Intent?) {
        Repository.codeFromUrl(intent?.data?.toString())?.let { linkedCode.value = it }
    }
}

@Composable
private fun BinsNav(linkedCode: MutableStateFlow<String?>) {
    val nav = rememberNavController()
    val repo = LocalContext.current.app.repo
    val code by linkedCode.collectAsState()
    LaunchedEffect(code) {
        code?.let {
            nav.navigate("bin/$it") { launchSingleTop = true }
            linkedCode.value = null
        }
    }
    NavHost(nav, startDestination = "bins") {
        composable("bins") {
            BinListScreen(
                repo = repo,
                onOpen = { nav.navigate("bin/$it") },
                onScanned = { nav.navigate("bin/$it?scan=true") },
                onSettings = { nav.navigate("settings") },
            )
        }
        composable(
            "bin/{code}?scan={scan}",
            arguments = listOf(navArgument("scan") { type = NavType.BoolType; defaultValue = false }),
        ) { entry ->
            val binCode = entry.arguments?.getString("code").orEmpty()
            BinDetailScreen(
                repo = repo, code = binCode, scanMode = entry.arguments?.getBoolean("scan") == true,
                onBack = { nav.popBackStack() },
                onHistory = { nav.navigate("history/$binCode") },
                // Replace this bin with the next scanned one, so Back returns to the list, not through every bin.
                onScanNext = { next -> nav.navigate("bin/$next?scan=true") { popUpTo("bins") } },
            )
        }
        composable("history/{code}") { entry ->
            HistoryScreen(repo = repo, code = entry.arguments?.getString("code").orEmpty(), onBack = { nav.popBackStack() })
        }
        composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }) }
    }
}

@Composable
private fun BinsTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme(primary = Color(0xFF5FB38A))
        else -> lightColorScheme(primary = Color(0xFF2F6F4F))
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
