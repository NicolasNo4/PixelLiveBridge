package com.pixellive.bridge

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pixellive.bridge.ui.MainViewModel
import com.pixellive.bridge.ui.UpdateUiState
import com.pixellive.bridge.ui.home.HomeScreen
import com.pixellive.bridge.ui.logs.LogsScreen
import com.pixellive.bridge.ui.rules.RulesScreen
import com.pixellive.bridge.ui.theme.PixelLiveBridgeTheme
import com.pixellive.bridge.update.AppUpdateChecker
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
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()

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

    if (updateState.showDialog && updateState.updateInfo != null) {
        AppUpdateDialog(
            state = updateState,
            onDownloadAndInstall = { viewModel.downloadAndInstallUpdate(onMessage = showMessage) },
            onOpenBrowser = {
                AppUpdateChecker.openInBrowser(context, updateState.updateInfo!!.apkDownloadUrl)
            },
            onDismiss = viewModel::dismissUpdateDialog
        )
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
                actions = {
                    val hasNew = updateState.updateInfo?.isUpdateAvailable == true
                    if (hasNew) {
                        FilledTonalButton(
                            onClick = viewModel::openUpdateDialog,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SystemUpdate,
                                contentDescription = "发现新版本",
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = updateState.updateInfo?.latestVersion ?: "更新",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    } else {
                        TextButton(
                            onClick = { viewModel.checkForUpdates(silent = false, onMessage = showMessage) },
                            enabled = !updateState.checking,
                            modifier = Modifier.padding(end = 4.dp)
                        ) {
                            if (updateState.checking) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("检查中", style = MaterialTheme.typography.labelMedium)
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.SystemUpdate,
                                    contentDescription = "检查更新",
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("检查更新", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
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

@Composable
private fun AppUpdateDialog(
    state: UpdateUiState,
    onDownloadAndInstall: () -> Unit,
    onOpenBrowser: () -> Unit,
    onDismiss: () -> Unit
) {
    val info = state.updateInfo ?: return
    val alreadyDownloaded = !state.downloadedApkPath.isNullOrBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Rounded.SystemUpdate,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = "发现新版本 ${info.latestVersion}",
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "当前版本：v${info.currentVersion}  →  最新版本：${info.latestVersion}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = info.releaseNotes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (state.downloading) {
                    Spacer(modifier = Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "正在下载安装包... ${state.downloadProgress}%",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { state.downloadProgress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(RoundedCornerShape(999.dp)),
                        strokeCap = StrokeCap.Round
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDownloadAndInstall,
                enabled = !state.downloading
            ) {
                Text(
                    when {
                        state.downloading -> "下载中..."
                        alreadyDownloaded -> "立即安装"
                        else -> "应用内更新"
                    }
                )
            }
        },
        dismissButton = {
            Row {
                TextButton(
                    onClick = onOpenBrowser,
                    enabled = !state.downloading
                ) {
                    Text("浏览器下载")
                }
                TextButton(
                    onClick = onDismiss,
                    enabled = !state.downloading
                ) {
                    Text("稍后")
                }
            }
        }
    )
}
