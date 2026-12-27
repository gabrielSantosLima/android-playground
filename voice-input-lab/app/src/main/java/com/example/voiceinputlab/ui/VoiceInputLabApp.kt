package com.example.voiceinputlab.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.voiceinputlab.ui.screens.BenchmarkScreen
import com.example.voiceinputlab.ui.screens.DictateScreen
import com.example.voiceinputlab.ui.screens.SettingsScreen

enum class AppTab(val label: String, val icon: ImageVector) {
    DICTATE("Dictate", Icons.Filled.Mic),
    BENCHMARK("Benchmark", Icons.Filled.Assessment),
    SETTINGS("Settings", Icons.Filled.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceInputLabApp(viewModel: AppViewModel = viewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(AppTab.DICTATE) }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        topBar = { TopAppBar(title = { Text("VoiceInputLab") }) },
        bottomBar = {
            NavigationBar {
                AppTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = selectedTab == tab,
                        onClick = { selectedTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                    )
                }
            }
        },
    ) { innerPadding ->
        val modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)
        when (selectedTab) {
            AppTab.DICTATE -> DictateScreen(
                state = state,
                viewModel = viewModel,
                onOpenSettings = { selectedTab = AppTab.SETTINGS },
                modifier = modifier,
            )

            AppTab.BENCHMARK -> BenchmarkScreen(
                state = state,
                viewModel = viewModel,
                onOpenSettings = { selectedTab = AppTab.SETTINGS },
                modifier = modifier,
            )

            AppTab.SETTINGS -> SettingsScreen(
                state = state,
                viewModel = viewModel,
                modifier = modifier,
            )
        }
    }
}
