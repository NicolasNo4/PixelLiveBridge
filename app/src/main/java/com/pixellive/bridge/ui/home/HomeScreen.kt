package com.pixellive.bridge.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeliveryDining
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TipsAndUpdates
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pixellive.bridge.data.TargetPackages
import com.pixellive.bridge.data.model.ActiveLiveTask
import com.pixellive.bridge.data.model.AppCategory
import com.pixellive.bridge.engine.EtaTimeParser
import com.pixellive.bridge.liveupdate.SimulationScenario
import com.pixellive.bridge.liveupdate.SimulationStatus
import com.pixellive.bridge.shizuku.ShizukuState
import com.pixellive.bridge.ui.theme.parseHexColor
import com.pixellive.bridge.util.PermissionHelper
import com.pixellive.bridge.util.PermissionSnapshot

@Composable
fun HomeScreen(
    permissions: PermissionSnapshot,
    listenerConnected: Boolean,
    promotionWarning: Boolean,
    shizukuState: ShizukuState,
    shizukuBusy: Boolean,
    activeTasks: List<ActiveLiveTask>,
    scheduledTrips: List<com.pixellive.bridge.data.model.ScheduledTrip>,
    simulationStatus: SimulationStatus,
    onRequestPostNotificationPermission: () -> Unit,
    onRequestShizukuPermission: () -> Unit,
    onRunShizukuAutoConfigure: () -> Unit,
    onScanDeviceTrips: () -> Unit,
    onImportTripText: (String) -> Unit,
    onDeleteTrip: (com.pixellive.bridge.data.model.ScheduledTrip) -> Unit,
    onPreviewTrip: (com.pixellive.bridge.data.model.ScheduledTrip, Boolean) -> Unit,
    onStartSimulation: (SimulationScenario) -> Unit,
    onStopSimulation: () -> Unit,
    onCancelTask: (orderKey: String, packageName: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showPasteTripDialog by rememberSaveable { mutableStateOf(false) }

    if (showPasteTripDialog) {
        PasteTripImportDialog(
            onDismiss = { showPasteTripDialog = false },
            onConfirm = { raw ->
                showPasteTripDialog = false
                onImportTripText(raw)
            }
        )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (promotionWarning && !permissions.promotedNotificationsGranted) {
            item(key = "promotion_warning") {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "未开启 Android 16 实时更新权限",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = "系统已拦截实况胶囊推送，请先在系统设置中开启“实时更新”权限。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = { PermissionHelper.openPromotedNotificationSettings(context) }
                        ) {
                            Text("去开启")
                        }
                    }
                }
            }
        }

        // 0. Shizuku ADB 一键全自动授权卡片
        item(key = "shizuku_card") {
            ShizukuAutoSetupCard(
                shizukuState = shizukuState,
                busy = shizukuBusy,
                onRequestPermission = onRequestShizukuPermission,
                onRunAutoConfigure = onRunShizukuAutoConfigure
            )
        }

        // 1. 顶部权限自检卡片（4项基础 + 高德无障碍转向读取）
        item(key = "permission_card") {
            PermissionChecklistCard(
                permissions = permissions,
                listenerConnected = listenerConnected,
                onRequestNotifications = onRequestPostNotificationPermission,
                onOpenPromotionSettings = { PermissionHelper.openPromotedNotificationSettings(context) },
                onOpenListenerSettings = { PermissionHelper.openNotificationListenerSettings(context) },
                onOpenBatterySettings = { PermissionHelper.openBatteryOptimizationSettings(context) },
                onOpenAccessibilitySettings = { PermissionHelper.openAccessibilitySettings(context) }
            )
        }

        // 2. 一键模拟测试区（含 12306 高铁 & 携程航班两阶段模拟）
        item(key = "simulator_card") {
            SimulatorCard(
                simulationStatus = simulationStatus,
                onStartSimulation = onStartSimulation,
                onStopSimulation = onStopSimulation
            )
        }

        // 2.5 12306 火车票 · 携程/航司航班定时实况卡片（T-5h 静默显示详细，T-1h 切换高醒目提醒）
        item(key = "travel_schedule_card") {
            TravelScheduleCard(
                trips = scheduledTrips,
                smsGranted = permissions.smsPermissionGranted,
                calendarGranted = permissions.calendarPermissionGranted,
                onScanDeviceTrips = onScanDeviceTrips,
                onOpenPasteDialog = { showPasteTripDialog = true },
                onDeleteTrip = onDeleteTrip,
                onPreviewTrip = onPreviewTrip
            )
        }

        // 3. 当前活跃的实况任务列表
        item(key = "active_tasks_header") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "当前活跃实况任务",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        text = "${activeTasks.size} 个进行中",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }

        if (activeTasks.isEmpty()) {
            item(key = "active_tasks_empty") {
                OutlinedCard(
                    shape = RoundedCornerShape(24.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                            modifier = Modifier.size(32.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "暂无活跃实况卡片",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "当高德导航、美团/饿了么外卖或滴滴行程通知到达时，会自动转译为 Pixel 原生实况卡片；也可点击上方模拟按钮立即验收。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(activeTasks, key = { it.orderKey }) { task ->
                ActiveLiveTaskCard(
                    task = task,
                    onCancel = { onCancelTask(task.orderKey, task.packageName) }
                )
            }
        }

        // 4. Pixel 必配的 2 个系统设置指南
        item(key = "pixel_tips_card") {
            PixelSystemTipsCard()
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }
}

@Composable
private fun ShizukuAutoSetupCard(
    shizukuState: ShizukuState,
    busy: Boolean,
    onRequestPermission: () -> Unit,
    onRunAutoConfigure: () -> Unit
) {
    val statusText = when (shizukuState) {
        ShizukuState.READY -> "Shizuku 已授权就绪"
        ShizukuState.PERMISSION_REQUIRED -> "检测到 Shizuku，点击授权"
        ShizukuState.NOT_RUNNING -> "未检测到 Shizuku 运行（可选）"
    }

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (shizukuState == ShizukuState.READY) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Rounded.AutoFixHigh,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Shizuku ADB 一键配置",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "$statusText · 自动放行受限设置、开启高德转向无障碍同步、通知监听及 5 款应用电池白名单",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                when (shizukuState) {
                    ShizukuState.READY -> {
                        Button(
                            onClick = onRunAutoConfigure,
                            enabled = !busy
                        ) {
                            if (busy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("正在配置...")
                            } else {
                                Text("一键配置全部权限")
                            }
                        }
                    }
                    ShizukuState.PERMISSION_REQUIRED -> {
                        FilledTonalButton(onClick = onRequestPermission) {
                            Text("授权 Shizuku")
                        }
                    }
                    ShizukuState.NOT_RUNNING -> {
                        Text(
                            text = "启动 Shizuku 后返回本页即可一键配置",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionChecklistCard(
    permissions: PermissionSnapshot,
    listenerConnected: Boolean,
    onRequestNotifications: () -> Unit,
    onOpenPromotionSettings: () -> Unit,
    onOpenListenerSettings: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit
) {
    val grantedCount = listOf(
        permissions.postNotificationsGranted,
        permissions.promotedNotificationsGranted,
        permissions.notificationListenerEnabled,
        permissions.batteryUnrestricted,
        permissions.accessibilityServiceEnabled
    ).count { it }

    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "权限与系统状态自检",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (listenerConnected) "监听服务已连接运行中" else "等待通知读取权限或系统绑定",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (grantedCount == 5) {
                        Color(0xFF1E8E3E).copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.tertiaryContainer
                    }
                ) {
                    Text(
                        text = "$grantedCount / 5 就绪",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (grantedCount == 5) {
                            Color(0xFF1E8E3E)
                        } else {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            PermissionRow(
                icon = Icons.Rounded.NotificationsActive,
                title = "通知权限 (POST_NOTIFICATIONS)",
                subtitle = "用于发送实况进度卡片",
                granted = permissions.postNotificationsGranted,
                onAction = onRequestNotifications
            )
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            PermissionRow(
                icon = Icons.Rounded.TipsAndUpdates,
                title = "实时更新权限 (Live Updates)",
                subtitle = "允许状态栏胶囊、锁屏与通知栏置顶",
                granted = permissions.promotedNotificationsGranted,
                onAction = onOpenPromotionSettings
            )
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            PermissionRow(
                icon = Icons.Rounded.Sensors,
                title = "通知读取权限 (Notification Listener)",
                subtitle = "监听高德、美团、饿了么、滴滴系统通知",
                granted = permissions.notificationListenerEnabled,
                onAction = onOpenListenerSettings
            )
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            PermissionRow(
                icon = Icons.Rounded.AccessibilityNew,
                title = "高德转向/距离同步（无障碍）",
                subtitle = "读取高德导航转向箭头、距离与剩余时间（支持 Shizuku 一键开启）",
                granted = permissions.accessibilityServiceEnabled,
                onAction = onOpenAccessibilitySettings
            )
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )
            PermissionRow(
                icon = Icons.Rounded.BatteryChargingFull,
                title = "电池不受限制 (Unrestricted)",
                subtitle = "防止 Pixel 省电机制杀掉后台桥接服务",
                granted = permissions.batteryUnrestricted,
                onAction = onOpenBatterySettings
            )
        }
    }
}

@Composable
private fun PermissionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (granted) Color(0xFF1E8E3E) else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (granted) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "已开启",
                    tint = Color(0xFF1E8E3E),
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "已开启",
                    style = MaterialTheme.typography.labelMedium,
                    color = Color(0xFF1E8E3E),
                    fontWeight = FontWeight.SemiBold
                )
            }
        } else {
            FilledTonalButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
            ) {
                Text("去开启", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun SimulatorCard(
    simulationStatus: SimulationStatus,
    onStartSimulation: (SimulationScenario) -> Unit,
    onStopSimulation: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "一键模拟测试（真机胶囊验收）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "每 3 秒推进一个阶段，真实走完解析引擎与 ProgressStyle 渲染链路",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (simulationStatus.activeScenario != null) {
                    FilledTonalButton(
                        onClick = onStopSimulation,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("停止")
                    }
                }
            }

            if (simulationStatus.activeScenario != null) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "正在模拟 ${simulationStatus.activeScenario.displayName}（步骤 ${simulationStatus.currentStep}/${simulationStatus.totalSteps}）：${simulationStatus.stepLabel}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = {
                                if (simulationStatus.totalSteps > 0) {
                                    simulationStatus.currentStep.toFloat() / simulationStatus.totalSteps.toFloat()
                                } else 0f
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(999.dp)),
                            strokeCap = StrokeCap.Round
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SimScenarioButton(
                    label = "美团外卖",
                    icon = Icons.Rounded.DeliveryDining,
                    accent = Color(0xFFFFB300),
                    onClick = { onStartSimulation(SimulationScenario.MEITUAN) },
                    modifier = Modifier.weight(1f)
                )
                SimScenarioButton(
                    label = "滴滴打车",
                    icon = Icons.Rounded.DirectionsCar,
                    accent = Color(0xFFFF7D00),
                    onClick = { onStartSimulation(SimulationScenario.DIDI) },
                    modifier = Modifier.weight(1f)
                )
                SimScenarioButton(
                    label = "高德导航",
                    icon = Icons.Rounded.Navigation,
                    accent = Color(0xFF1E88E5),
                    onClick = { onStartSimulation(SimulationScenario.AMAP) },
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SimScenarioButton(
                    label = "高德车机",
                    icon = Icons.Rounded.DirectionsCar,
                    accent = Color(0xFF00A86B),
                    onClick = { onStartSimulation(SimulationScenario.AMAP_AUTO) },
                    modifier = Modifier.weight(1f)
                )
                SimScenarioButton(
                    label = "12306高铁",
                    icon = Icons.Rounded.Navigation,
                    accent = Color(0xFF1D63DC),
                    onClick = { onStartSimulation(SimulationScenario.TRAIN_12306) },
                    modifier = Modifier.weight(1f)
                )
                SimScenarioButton(
                    label = "携程航班",
                    icon = Icons.Rounded.Navigation,
                    accent = Color(0xFF0284C7),
                    onClick = { onStartSimulation(SimulationScenario.FLIGHT_CTRIP) },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun SimScenarioButton(
    label: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 1.dp),
        modifier = modifier
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ActiveLiveTaskCard(
    task: ActiveLiveTask,
    onCancel: () -> Unit
) {
    val brandColor = parseHexColor(task.brandColorHex)
    val icon = when (task.category) {
        AppCategory.NAVIGATION -> Icons.Rounded.Navigation
        AppCategory.DELIVERY -> Icons.Rounded.DeliveryDining
        AppCategory.RIDE_HAILING -> Icons.Rounded.DirectionsCar
        AppCategory.TRAIN -> Icons.Rounded.Navigation
        AppCategory.FLIGHT -> Icons.Rounded.Navigation
    }
    val hasCountdown = EtaTimeParser.shouldShowPillCountdown(task.etaMillis, System.currentTimeMillis())

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (task.category == AppCategory.NAVIGATION) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF188038)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = task.maneuver.symbol,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            val dist = (task.maneuverDistanceText ?: task.distanceText)
                                ?.replace("公里", "km")
                                ?.replace("米", "m")
                                ?: "${task.progress}%"
                            Text(
                                text = dist.take(6),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                        }
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(brandColor.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = brandColor,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = task.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (task.isSimulation) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = MaterialTheme.colorScheme.tertiaryContainer
                            ) {
                                Text(
                                    text = "模拟",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = task.contentText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = onCancel) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "关闭实况卡片"
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            LinearProgressIndicator(
                progress = { (task.progress / 100f).coerceIn(0f, 1f) },
                color = brandColor,
                trackColor = brandColor.copy(alpha = 0.18f),
                strokeCap = StrokeCap.Round,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(999.dp))
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = buildString {
                        append("${task.stageLabel} · ${task.progress}%")
                        if (!task.etaDisplay.isNullOrBlank()) append(" · ${task.etaDisplay}")
                        if (hasCountdown) append(" (胶囊倒计时中)")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (task.promotedEligible) {
                        Color(0xFF1E8E3E).copy(alpha = 0.14f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Text(
                        text = if (task.promotedEligible) "Live Update 已置顶" else "标准进度",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (task.promotedEligible) Color(0xFF1E8E3E) else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PixelSystemTipsCard() {
    val context = LocalContext.current
    var expanded by rememberSaveable { mutableStateOf(false) }

    val targetApps = listOf(
        "高德地图" to TargetPackages.AMAP,
        "美团" to TargetPackages.MEITUAN,
        "饿了么" to TargetPackages.ELEME,
        "滴滴出行" to TargetPackages.DIDI
    )

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Pixel 必配设置 & 锁屏导航说明",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起" else "展开快捷入口")
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Text(
                text = "1. 放行后台保活：将本 App 及高德/高德车机版/美团/饿了么/滴滴电池用量均设为「不受限制」。\n2. 开全订单通知通道：开启外卖/打车「订单进度」「行程提醒」子通道（仅关闭营销推广）。\n3. 锁屏真·实时导航：在 Pixel 安装高德地图车机版（AMap Auto，可与手机版共存），本 App 已自动监听官方广播，后台与锁屏均可实时刷新转向、精确米数、车道线与路况。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            AnimatedVisibility(visible = expanded) {
                Column(modifier = Modifier.padding(top = 12.dp)) {
                    Text(
                        text = "快速打开目标 App 电池/详情设置：",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        targetApps.forEach { (name, pkg) ->
                            AssistChip(
                                onClick = { PermissionHelper.openAppDetailsSettings(context, pkg) },
                                label = { Text("$name · 电池") }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "快速打开目标 App 通知通道设置：",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        targetApps.forEach { (name, pkg) ->
                            AssistChip(
                                onClick = { PermissionHelper.openAppNotificationSettings(context, pkg) },
                                label = { Text("$name · 通知通道") }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TravelScheduleCard(
    trips: List<com.pixellive.bridge.data.model.ScheduledTrip>,
    smsGranted: Boolean,
    calendarGranted: Boolean,
    onScanDeviceTrips: () -> Unit,
    onOpenPasteDialog: () -> Unit,
    onDeleteTrip: (com.pixellive.bridge.data.model.ScheduledTrip) -> Unit,
    onPreviewTrip: (com.pixellive.bridge.data.model.ScheduledTrip, Boolean) -> Unit
) {
    val dateFmt = java.text.SimpleDateFormat("MM月dd日 HH:mm", java.util.Locale.getDefault())

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "12306 车票 · 航班出行（含携程）",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "自动捕获短信/日历/App通知：出发前 5h 显示详情，最后 1h 切换高醒目检票/登机强提醒",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onScanDeviceTrips,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (smsGranted || calendarGranted) "扫描短信/日历" else "授权并扫描短信",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                androidx.compose.material3.OutlinedButton(
                    onClick = onOpenPasteDialog,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "粘贴短信导入",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (trips.isEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = "暂无待出行行程。买票收到 12306/携程/航司短信后会自动入库，平时不打扰，发车/起飞前 5 小时自动亮起。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Spacer(modifier = Modifier.height(12.dp))
                trips.forEachIndexed { index, trip ->
                    if (index > 0) {
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                    }
                    val phase = com.pixellive.bridge.travel.TripScheduler.computePhase(
                        trip.departureTimeMillis,
                        System.currentTimeMillis()
                    )
                    val phaseLabel = when (phase) {
                        com.pixellive.bridge.data.model.TripUrgencyPhase.DORMANT -> "待唤醒 (T-5h)"
                        com.pixellive.bridge.data.model.TripUrgencyPhase.PRE_DEPARTURE -> "备行详情中"
                        com.pixellive.bridge.data.model.TripUrgencyPhase.FINAL_HOUR -> "最后1h强提醒"
                        com.pixellive.bridge.data.model.TripUrgencyPhase.LAST_CALL -> "紧急登车/登机"
                        com.pixellive.bridge.data.model.TripUrgencyPhase.DEPARTED -> "已出发"
                    }
                    val phaseColor = when (phase) {
                        com.pixellive.bridge.data.model.TripUrgencyPhase.FINAL_HOUR -> Color(0xFFEA580C)
                        com.pixellive.bridge.data.model.TripUrgencyPhase.LAST_CALL -> Color(0xFFDC2626)
                        com.pixellive.bridge.data.model.TripUrgencyPhase.PRE_DEPARTURE -> Color(0xFF1D63DC)
                        else -> MaterialTheme.colorScheme.secondary
                    }

                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "${if (trip.type == com.pixellive.bridge.data.model.TripType.TRAIN) "🚄" else "✈️"} ${trip.code}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = phaseColor.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = phaseLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = phaseColor,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                val route = if (!trip.destination.isNullOrBlank()) {
                                    "${trip.origin} → ${trip.destination}"
                                } else {
                                    trip.origin
                                }
                                val details = buildList {
                                    add(dateFmt.format(java.util.Date(trip.departureTimeMillis)))
                                    add(route)
                                    if (!trip.gate.isNullOrBlank()) {
                                        add(if (trip.type == com.pixellive.bridge.data.model.TripType.TRAIN) "检票口${trip.gate}" else "登机口${trip.gate}")
                                    }
                                    if (!trip.seat.isNullOrBlank()) add(trip.seat)
                                }.joinToString(" · ")
                                Text(
                                    text = details,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { onDeleteTrip(trip) }) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "删除行程",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 4.dp)
                        ) {
                            AssistChip(
                                onClick = { onPreviewTrip(trip, false) },
                                label = { Text("预览 5h 详情卡") }
                            )
                            AssistChip(
                                onClick = { onPreviewTrip(trip, true) },
                                label = { Text("预览 1h 强提醒") }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PasteTripImportDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("粘贴 12306 / 携程短信识别") },
        text = {
            Column {
                Text(
                    text = "粘贴 12306 火车票或携程/航司出票短信，自动提取车次/航班、时间、座位和检票/登机口：",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
                androidx.compose.material3.OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = { Text("例：【铁路12306】您已购12月31日G123次05车08F号北京南站14:30开，检票口B12") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                TextButton(
                    onClick = {
                        val cm = context.getSystemService(android.content.ClipboardManager::class.java)
                        val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                        if (clip.isNotBlank()) text = clip
                    }
                ) {
                    Text("一键读取剪贴板")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (text.isNotBlank()) onConfirm(text) },
                enabled = text.isNotBlank()
            ) {
                Text("识别并加入定时")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

