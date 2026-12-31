package com.pixellive.bridge

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pixellive.bridge.ui.MainViewModel
import com.pixellive.bridge.ui.home.HomeScreen
import com.pixellive.bridge.ui.logs.LogsScreen
import com.pixellive.bridge.ui.rules.RulesScreen
import com.pixellive.bridge.ui.theme.PixelLiveBridgeTheme
import com.pixellive.bridge.util.PermissionHelper
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PixelLiveBridgeTheme {
                PixelLiveBridgeRoot()
            }
        }
    }
}

private enum class BridgeTab(
    val title: String,
    val navLabel: String,
    val icon: ImageVector
) {
    HOME("Pixel Live Bridge", "首页", Icons.Rounded.Home),
    RULES("适配规则", "规则", Icons.Rounded.Tune),
    LOGS("通知抓包日志", "抓包日志", Icons.Rounded.Terminal)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PixelLiveBridgeRoot(
    viewModel: MainViewModel = viewModel()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val rulesConfig by viewModel.rulesConfig.collectAsStateWithLifecycle()
    val activeTasks by viewModel.activeTasks.collectAsStateWithLifecycle()
    val captureLogs by viewModel.captureLogs.collectAsStateWithLifecycle()
    val listenerConnected by viewModel.listenerConnected.collectAsStateWithLifecycle()
    val promotionWarning by viewModel.promotionPermissionWarning.collectAsStateWithLifecycle()
    val simulationStatus by viewModel.simulationStatus.collectAsStateWithLifecycle()
    val shizukuState by viewModel.shizukuState.collectAsStateWithLifecycle()
    val shizukuBusy by viewModel.shizukuBusy.collectAsStateWithLifecycle()
    val scheduledTrips by viewModel.scheduledTrips.collectAsStateWithLifecycle()

    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
    val currentTab = BridgeTab.entries[selectedTabIndex]

    // Auto-refresh permission checklist every time user returns from system settings
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshPermissions()
    }

    val showMessage: (String) -> Unit = { msg ->
        scope.launch {
            snackbarHostState.showSnackbar(msg)
        }
    }

    val travelPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissions()
        viewModel.scanTripsFromDevice(onResult = showMessage)
    }

    val postNotificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshPermissions()
        if (!granted) {
            scope.launch {
                val res = snackbarHostState.showSnackbar(
                    message = "需要通知权限才能发送实况卡片",
                    actionLabel = "去设置",
                    duration = SnackbarDuration.Long
                )
                if (res == SnackbarResult.ActionPerformed) {
                    PermissionHelper.openAppNotificationSettings(context, context.packageName)
                }
            }
        }
    }

    val promptPromotionSettings: () -> Unit = {
        scope.launch {
            val res = snackbarHostState.showSnackbar(
                message = "未开启 Android 16 实时更新权限，请前往系统设置开启",
                actionLabel = "去开启",
                duration = SnackbarDuration.Long
            )
            if (res == SnackbarResult.ActionPerformed) {
                PermissionHelper.openPromotedNotificationSettings(context)
            }
        }
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = currentTab.title,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors()
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            NavigationBar {
                BridgeTab.entries.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTabIndex == index,
                        onClick = { selectedTabIndex = index },
                        icon = {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.navLabel
                            )
                        },
                        label = { Text(tab.navLabel) }
                    )
                }
            }
        }
    ) { innerPadding ->
        when (currentTab) {
            BridgeTab.HOME -> HomeScreen(
                permissions = permissions,
                listenerConnected = listenerConnected,
                promotionWarning = promotionWarning,
                shizukuState = shizukuState,
                shizukuBusy = shizukuBusy,
                activeTasks = activeTasks,
                scheduledTrips = scheduledTrips,
                simulationStatus = simulationStatus,
                onRequestPostNotificationPermission = {
                    postNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                },
                onRequestShizukuPermission = viewModel::requestShizukuPermission,
                onRunShizukuAutoConfigure = {
                    viewModel.runShizukuAutoConfigure(onResult = showMessage)
                },
                onScanDeviceTrips = {
                    if (!permissions.smsPermissionGranted || !permissions.calendarPermissionGranted) {
                        travelPermissionsLauncher.launch(
                            arrayOf(
                                Manifest.permission.READ_SMS,
                                Manifest.permission.RECEIVE_SMS,
                                Manifest.permission.READ_CALENDAR
                            )
                        )
                    } else {
                        viewModel.scanTripsFromDevice(onResult = showMessage)
                    }
                },
                onImportTripText = { text ->
                    viewModel.importTripFromText(text, onResult = showMessage)
                },
                onDeleteTrip = viewModel::deleteScheduledTrip,
                onPreviewTrip = { trip, urgent ->
                    if (!permissions.promotedNotificationsGranted) {
                        promptPromotionSettings()
                    } else {
                        viewModel.previewScheduledTrip(trip, urgent)
                        showMessage(
                            if (urgent) "已推送「最后1小时强提醒」预览到状态栏与锁屏"
                            else "已推送「出发前5小时详情」预览到状态栏与锁屏"
                        )
                    }
                },
                onStartSimulation = { scenario ->
                    if (!permissions.postNotificationsGranted) {
                        postNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else if (!permissions.promotedNotificationsGranted) {
                        promptPromotionSettings()
                    } else {
                        viewModel.startSimulation(
                            scenario = scenario,
                            onPromotionPermissionMissing = promptPromotionSettings
                        )
                    }
                },
                onStopSimulation = viewModel::stopSimulation,
                onCancelTask = viewModel::cancelActiveTask,
                modifier = Modifier.padding(innerPadding)
            )

            BridgeTab.RULES -> RulesScreen(
                config = rulesConfig,
                accessibilityServiceEnabled = permissions.accessibilityServiceEnabled,
                onUpdateAppRule = viewModel::updateAppRule,
                onTogglePhase2Accessibility = viewModel::setPhase2AccessibilityEnabled,
                onExportJson = viewModel::exportRulesJson,
                onImportJson = viewModel::importRulesJson,
                onResetDefaults = viewModel::resetRulesToDefaults,
                onShowMessage = showMessage,
                modifier = Modifier.padding(innerPadding)
            )

            BridgeTab.LOGS -> LogsScreen(
                logs = captureLogs,
                onClearLogs = viewModel::clearLogs,
                onShowMessage = showMessage,
                modifier = Modifier.padding(innerPadding)
            )
        }
    }
}
