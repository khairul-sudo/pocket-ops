package dev.pocketops.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.pocketops.feature.hub.HubScreen
import dev.pocketops.feature.mission.MissionScreen

class MainActivity : ComponentActivity() {

    private val container by lazy { AppContainer() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PocketOpsTheme {
                var selectedDestination by rememberSaveable { mutableIntStateOf(0) }

                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            NavigationBarItem(
                                selected = selectedDestination == 0,
                                onClick = { selectedDestination = 0 },
                                icon = { Icon(Icons.Default.SmartToy, contentDescription = "Mission") },
                                label = { Text("Mission") },
                            )
                            NavigationBarItem(
                                selected = selectedDestination == 1,
                                onClick = { selectedDestination = 1 },
                                icon = { Icon(Icons.Default.Build, contentDescription = "Tool Hub") },
                                label = { Text("Tool Hub") },
                            )
                        }
                    }
                ) { innerPadding ->
                    when (selectedDestination) {
                        0 -> MissionScreen(
                            viewModel = container.missionViewModel,
                            modifier = Modifier.padding(innerPadding),
                        )
                        else -> HubScreen(
                            viewModel = container.hubViewModel,
                            modifier = Modifier.padding(innerPadding),
                        )
                    }
                }
            }
        }
    }
}
