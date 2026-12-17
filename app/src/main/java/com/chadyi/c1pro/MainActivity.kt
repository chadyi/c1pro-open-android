package com.chadyi.c1pro

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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

    companion object {
        const val EXTRA_OPEN_RECORD_TAB = "extra_open_record_tab"
    }

    private val viewModel: AppViewModel by viewModels()
    private val openRecordIntentSeq = MutableStateFlow(0L)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { /* Permissions requested dynamically */ }

    private fun requestRequiredPermissions(includeOptionalNotifications: Boolean = false) {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_SCAN)
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            perms.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.NEARBY_WIFI_DEVICES)
            if (includeOptionalNotifications) {
                perms.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_RECORD_TAB, false)) {
            openRecordIntentSeq.value = System.currentTimeMillis()
        }
    }

    /**
     * Intercepts physical Volume Up / Down keys BEFORE Compose or system volume UI consumes them.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val isVolKey = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (isVolKey &&
            viewModel.liveState.value.isRecording &&
            viewModel.settings.value.highlightSettings.volumeKeyEnabled
        ) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                viewModel.markLiveHighlight(label = "重点", triggerSource = "VOLUME_KEY")
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestRequiredPermissions(includeOptionalNotifications = true)
        if (intent?.getBooleanExtra(EXTRA_OPEN_RECORD_TAB, false) == true) {
            openRecordIntentSeq.value = System.currentTimeMillis()
        }

        setContent {
            C1ProTheme {
                var selectedTab by rememberSaveable { mutableIntStateOf(0) }
                var openDetailId by rememberSaveable { mutableStateOf<Long?>(null) }
                val snackbarHostState = remember { SnackbarHostState() }
                val toast by viewModel.toastMessage.collectAsStateWithLifecycle()
                val intentOpenSeq by openRecordIntentSeq.collectAsStateWithLifecycle()

                LaunchedEffect(intentOpenSeq) {
                    if (intentOpenSeq > 0L) {
                        openDetailId = null
                        selectedTab = 0
                    }
                }

                LaunchedEffect(Unit) {
                    viewModel.openRecordScreenEvents.collect {
                        openDetailId = null
                        selectedTab = 0
                    }
                }

                LaunchedEffect(toast) {
                    val msg = toast ?: return@LaunchedEffect
                    snackbarHostState.showSnackbar(msg)
                    viewModel.consumeToast()
                }

                if (openDetailId != null) {
                    Scaffold(
                        containerColor = AppColors.Background,
                        snackbarHost = { SnackbarHost(snackbarHostState) }
                    ) { padding ->
                        Box(modifier = Modifier.padding(padding)) {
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
                            MinimalBottomBar(
                                selectedIndex = selectedTab,
                                onSelect = { selectedTab = it }
                            )
                        }
                    ) { innerPadding ->
                        Box(modifier = Modifier.padding(innerPadding)) {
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

private data class NavTab(val label: String, val icon: ImageVector)

@androidx.compose.runtime.Composable
private fun MinimalBottomBar(
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    val tabs = listOf(
        NavTab("录音", Icons.Outlined.Mic),
        NavTab("记录", Icons.Outlined.Description),
        NavTab("设备", Icons.Outlined.Bluetooth),
        NavTab("设置", Icons.Outlined.Settings)
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppColors.Surface)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(thickness = 0.5.dp, color = AppColors.Hairline)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceAround,
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { idx, tab ->
                val active = idx == selectedIndex
                val tint = if (active) AppColors.Ink else AppColors.TextTertiary
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { onSelect(idx) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = tab.icon,
                        contentDescription = tab.label,
                        modifier = Modifier.size(22.dp),
                        tint = tint
                    )
                    Text(
                        text = tab.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = tint
                    )
                }
            }
        }
    }
}
