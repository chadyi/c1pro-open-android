package com.chadyi.c1pro

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.chadyi.c1pro.ui.AppViewModel
import com.chadyi.c1pro.ui.screens.DeviceScreen
import com.chadyi.c1pro.ui.screens.RecordScreen
import com.chadyi.c1pro.ui.screens.RecordingDetailScreen
import com.chadyi.c1pro.ui.screens.RecordingsScreen
import com.chadyi.c1pro.ui.screens.SettingsScreen
import com.chadyi.c1pro.ui.theme.AppColors
import com.chadyi.c1pro.ui.theme.C1ProTheme

class MainActivity : ComponentActivity() {

    private val viewModel: AppViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* Permissions checked lazily when actions run */ }

    private fun requestRequiredPermissions() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    /**
     * Intercepts physical Volume Up / Volume Down keys while the app is in foreground during recording,
     * providing instant one-press highlight bookmarking without changing system volume.
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val isVolKey = keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (isVolKey &&
            viewModel.liveState.value.isRecording &&
            viewModel.settings.value.highlightSettings.volumeKeyEnabled
        ) {
            viewModel.markLiveHighlight(label = "重点", triggerSource = "VOLUME_KEY")
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestRequiredPermissions()

        setContent {
            C1ProTheme {
                var selectedTab by rememberSaveable { mutableIntStateOf(0) }
                var openDetailId by rememberSaveable { mutableStateOf<Long?>(null) }
                val snackbarHostState = remember { SnackbarHostState() }
                val toast by viewModel.toastMessage.collectAsStateWithLifecycle()

                LaunchedEffect(toast) {
                    val msg = toast ?: return@LaunchedEffect
                    snackbarHostState.showSnackbar(msg)
                    viewModel.consumeToast()
                }

                if (openDetailId != null) {
                    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
                        androidx.compose.foundation.layout.Box(modifier = Modifier.padding(padding)) {
                            RecordingDetailScreen(
                                recordingId = openDetailId!!,
                                viewModel = viewModel,
                                onBack = { openDetailId = null }
                            )
                        }
                    }
                } else {
                    Scaffold(
                        containerColor = AppColors.Background,
                        snackbarHost = { SnackbarHost(snackbarHostState) },
                        bottomBar = {
                            NavigationBar(containerColor = AppColors.Surface) {
                                NavigationBarItem(
                                    selected = selectedTab == 0,
                                    onClick = { selectedTab = 0 },
                                    icon = { Icon(Icons.Outlined.Mic, contentDescription = null) },
                                    label = { Text("录音") }
                                )
                                NavigationBarItem(
                                    selected = selectedTab == 1,
                                    onClick = { selectedTab = 1 },
                                    icon = { Icon(Icons.Outlined.Description, contentDescription = null) },
                                    label = { Text("记录") }
                                )
                                NavigationBarItem(
                                    selected = selectedTab == 2,
                                    onClick = { selectedTab = 2 },
                                    icon = { Icon(Icons.Outlined.Bluetooth, contentDescription = null) },
                                    label = { Text("设备") }
                                )
                                NavigationBarItem(
                                    selected = selectedTab == 3,
                                    onClick = { selectedTab = 3 },
                                    icon = { Icon(Icons.Outlined.Settings, contentDescription = null) },
                                    label = { Text("设置") }
                                )
                            }
                        }
                    ) { innerPadding ->
                        androidx.compose.foundation.layout.Box(modifier = Modifier.padding(innerPadding)) {
                            when (selectedTab) {
                                0 -> RecordScreen(
                                    viewModel = viewModel,
                                    onOpenRecordingDetail = { id -> openDetailId = id },
                                    onGoToDeviceTab = { selectedTab = 2 },
                                    onRequestPermissions = { requestRequiredPermissions() }
                                )
                                1 -> RecordingsScreen(
                                    viewModel = viewModel,
                                    onOpenDetail = { id -> openDetailId = id }
                                )
                                2 -> DeviceScreen(
                                    viewModel = viewModel,
                                    onRequestPermissions = { requestRequiredPermissions() }
                                )
                                3 -> SettingsScreen(viewModel = viewModel)
                            }
                        }
                    }
                }
            }
        }
    }
}
