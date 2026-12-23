package com.ezhou.rotblock.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle

private enum class Tab(val label: String, val icon: ImageVector) {
    Blocks("Blocks", Icons.Filled.Lock),
    Insights("Insights", Icons.AutoMirrored.Filled.List),
    Setup("Setup", Icons.Filled.Settings),
}

class MainActivity : ComponentActivity() {
    private val viewModel: RotblockViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            RotblockTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    RotblockApp(viewModel)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }
}

@Composable
private fun RotblockApp(viewModel: RotblockViewModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.Blocks) }
    val stored by viewModel.settings.collectAsStateWithLifecycle()
    val policies by viewModel.policies.collectAsStateWithLifecycle()

    val settings = stored ?: return

    // Before anything else, once. The tabs are useless to someone who has not granted anything:
    // rules save fine and then sit there doing nothing, which is the impression this app can least
    // afford to make.
    if (settings.onboardedAtMs == 0L) {
        OnboardingScreen(
            settings = settings,
            policies = policies,
            onDone = viewModel::completeOnboarding,
        )
        return
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = tab == entry,
                        onClick = { tab = entry },
                        icon = { Icon(entry.icon, contentDescription = entry.label) },
                        label = { Text(entry.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            when (tab) {
                Tab.Blocks -> BlocksScreen(viewModel, settings, onOpenSetup = { tab = Tab.Setup })
                Tab.Insights -> InsightsScreen(viewModel)
                Tab.Setup -> SetupScreen(viewModel, settings)
            }
        }
    }
}
