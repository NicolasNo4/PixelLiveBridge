package com.pixellive.bridge.ui.rules

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeliveryDining
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Navigation
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pixellive.bridge.data.DefaultRules
import com.pixellive.bridge.data.TargetPackages
import com.pixellive.bridge.data.model.AppCategory
import com.pixellive.bridge.data.model.AppRuleConfig
import com.pixellive.bridge.data.model.BridgeRulesConfig
import com.pixellive.bridge.data.model.HideStrategy
import com.pixellive.bridge.ui.theme.parseHexColor
import com.pixellive.bridge.util.PermissionHelper

@Composable
fun RulesScreen(
    config: BridgeRulesConfig,
    accessibilityServiceEnabled: Boolean,
    onUpdateAppRule: (AppRuleConfig) -> Unit,
    onTogglePhase2Accessibility: (Boolean) -> Unit,
    onExportJson: () -> String,
    onImportJson: (String) -> Result<Unit>,
    onResetDefaults: () -> Unit,
    onShowMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var editingApp by remember { mutableStateOf<AppRuleConfig?>(null) }
    var showJsonEditor by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "json_toolbar") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FilledTonalButton(
                    onClick = { showJsonEditor = true },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Code,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("编辑本地 JSON 规则")
                }
                OutlinedButton(
                    onClick = {
                        onResetDefaults()
                        onShowMessage("已恢复 4 款应用的默认解析规则")
                    }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("重置默认")
                }
            }
        }

        items(config.apps, key = { it.packageName }) { appRule ->
            AppRuleCard(
                rule = appRule,
                onUpdate = onUpdateAppRule,
                onEditDetails = { editingApp = appRule }
            )
        }

        // Phase 2 optional AccessibilityService enhancement card
        item(key = "phase2_accessibility_card") {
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
                        Icon(
                            imageVector = Icons.Rounded.AccessibilityNew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Phase 2 可选增强：高德转向/距离 & 订单精准 ETA",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "高德原通知仅显示“正在导航”时，开启后可在高德导航前台抓取转向箭头、距离与剩余时间；美团/饿了么/滴滴仅进入订单页单次补全 ETA，离开即停。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = config.phase2AccessibilityEnabled,
                            onCheckedChange = { enabled ->
                                onTogglePhase2Accessibility(enabled)
                                if (enabled && !accessibilityServiceEnabled) {
                                    onShowMessage("已开启应用开关，请在系统无障碍设置中启用服务")
                                }
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (accessibilityServiceEnabled) {
                                "系统无障碍服务：已授权"
                            } else {
                                "系统无障碍服务：未启用（默认关闭）"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (accessibilityServiceEnabled) {
                                Color(0xFF1E8E3E)
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        TextButton(
                            onClick = { PermissionHelper.openAccessibilitySettings(context) }
                        ) {
                            Text("前往无障碍设置")
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(12.dp)) }
    }

    editingApp?.let { ruleToEdit ->
        AppRuleDetailDialog(
            rule = ruleToEdit,
            onDismiss = { editingApp = null },
            onSave = { updated ->
                onUpdateAppRule(updated)
                editingApp = null
                onShowMessage("已保存 ${updated.displayName} 解析规则")
            }
        )
    }

    if (showJsonEditor) {
        JsonRulesEditorDialog(
            initialJson = onExportJson(),
            onDismiss = { showJsonEditor = false },
            onSave = { rawJson ->
                val result = onImportJson(rawJson)
                if (result.isSuccess) {
                    showJsonEditor = false
                    onShowMessage("JSON 规则已校验并保存到本地")
                }
                result.exceptionOrNull()?.message
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppRuleCard(
    rule: AppRuleConfig,
    onUpdate: (AppRuleConfig) -> Unit,
    onEditDetails: () -> Unit
) {
    val brandColor = parseHexColor(rule.brandColorHex)
    val icon = when (rule.category) {
        AppCategory.NAVIGATION -> Icons.Rounded.Navigation
        AppCategory.DELIVERY -> Icons.Rounded.DeliveryDining
        AppCategory.RIDE_HAILING -> Icons.Rounded.DirectionsCar
        AppCategory.TRAIN -> Icons.Rounded.Navigation
        AppCategory.FLIGHT -> Icons.Rounded.Navigation
    }

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(brandColor.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = brandColor,
                        modifier = Modifier.size(22.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = rule.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = rule.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = rule.enabled,
                    onCheckedChange = { onUpdate(rule.copy(enabled = it)) }
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Brand color swatch picker
            Text(
                text = "品牌主题色（ProgressStyle 进度条颜色：${rule.brandColorHex}）",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DefaultRules.BRAND_COLOR_SWATCHES.forEach { (hex, _) ->
                    val swatchColor = parseHexColor(hex)
                    val selected = rule.brandColorHex.equals(hex, ignoreCase = true)
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(swatchColor)
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.onSurface else Color.Transparent,
                                shape = CircleShape
                            )
                            .clickable { onUpdate(rule.copy(brandColorHex = hex)) },
                        contentAlignment = Alignment.Center
                    ) {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "已选颜色",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            )

            // Deduplication switch: auto hide original notification
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "转译后自动隐藏原通知",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = if (rule.packageName == TargetPackages.AMAP) {
                            "默认关闭，防止误杀高德导航前台服务；如开启建议使用暂缓模式"
                        } else {
                            "减少通知栏重复卡片，可按需选择暂缓(Snooze)或清除(Cancel)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = rule.autoHideOriginal,
                    onCheckedChange = { onUpdate(rule.copy(autoHideOriginal = it)) }
                )
            }

            if (rule.autoHideOriginal) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = rule.hideStrategy == HideStrategy.SNOOZE,
                        onClick = { onUpdate(rule.copy(hideStrategy = HideStrategy.SNOOZE)) },
                        label = { Text("暂缓通知 (Snooze · 推荐)") }
                    )
                    FilterChip(
                        selected = rule.hideStrategy == HideStrategy.CANCEL,
                        onClick = { onUpdate(rule.copy(hideStrategy = HideStrategy.CANCEL)) },
                        label = { Text("直接清除 (Cancel)") }
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Quick summary of stage mapping
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "阶段映射 (${rule.stages.size} 阶段)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = rule.stages.joinToString(" → ") { "${it.label}(${it.progress}%)" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (rule.licensePlateRegex.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "车牌提取置顶：已启用",
                            style = MaterialTheme.typography.labelSmall,
                            color = brandColor
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                FilledTonalButton(onClick = onEditDetails) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("查看 / 微调关键词与正则")
                }
            }
        }
    }
}

@Composable
private fun AppRuleDetailDialog(
    rule: AppRuleConfig,
    onDismiss: () -> Unit,
    onSave: (AppRuleConfig) -> Unit
) {
    var etaTimeRegex by remember(rule) { mutableStateOf(rule.etaTimeRegex) }
    var etaMinutesRegex by remember(rule) { mutableStateOf(rule.etaMinutesRegex) }
    var distanceRegex by remember(rule) { mutableStateOf(rule.distanceRegex) }
    var licensePlateRegex by remember(rule) { mutableStateOf(rule.licensePlateRegex) }
    var turnRegex by remember(rule) { mutableStateOf(rule.turnInstructionRegex) }
    val stageKeywordInputs = remember(rule) {
        mutableStateListOf<String>().apply {
            addAll(rule.stages.map { it.keywords.joinToString("，") })
        }
    }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "${rule.displayName} · 解析规则微调",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "阶段关键词（中文或英文逗号分隔）",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                rule.stages.forEachIndexed { index, stage ->
                    OutlinedTextField(
                        value = stageKeywordInputs[index],
                        onValueChange = { stageKeywordInputs[index] = it },
                        label = {
                            val cancelHint = if (stage.autoCancelDelaySeconds > 0) {
                                " · ${stage.autoCancelDelaySeconds}s自动清除"
                            } else ""
                            Text("${stage.label} (${stage.progress}%$cancelHint)")
                        },
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                Text(
                    text = "正则提取规则",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )

                OutlinedTextField(
                    value = etaTimeRegex,
                    onValueChange = { etaTimeRegex = it },
                    label = { Text("预计时刻正则 (HH:mm)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = etaMinutesRegex,
                    onValueChange = { etaMinutesRegex = it },
                    label = { Text("剩余分钟正则") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = distanceRegex,
                    onValueChange = { distanceRegex = it },
                    label = { Text("距离提取正则") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (rule.category == AppCategory.RIDE_HAILING) {
                    OutlinedTextField(
                        value = licensePlateRegex,
                        onValueChange = { licensePlateRegex = it },
                        label = { Text("车牌号提取正则（置顶标题）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (rule.category == AppCategory.NAVIGATION) {
                    OutlinedTextField(
                        value = turnRegex,
                        onValueChange = { turnRegex = it },
                        label = { Text("转向指令提取正则") },
                        singleLine = false,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                if (validationError != null) {
                    Text(
                        text = validationError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val regexToCheck = listOf(
                        "预计时刻正则" to etaTimeRegex,
                        "剩余分钟正则" to etaMinutesRegex,
                        "距离正则" to distanceRegex,
                        "车牌正则" to licensePlateRegex,
                        "转向正则" to turnRegex
                    )
                    for ((label, pattern) in regexToCheck) {
                        if (pattern.isNotBlank()) {
                            val ok = runCatching { Regex(pattern) }.isSuccess
                            if (!ok) {
                                validationError = "$label 语法无效，请检查正则表达式"
                                return@TextButton
                            }
                        }
                    }

                    val updatedStages = rule.stages.mapIndexed { idx, stage ->
                        val keywords = stageKeywordInputs[idx]
                            .split(",", "，", "\n")
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                        stage.copy(keywords = keywords.ifEmpty { stage.keywords })
                    }

                    onSave(
                        rule.copy(
                            stages = updatedStages,
                            etaTimeRegex = etaTimeRegex.trim(),
                            etaMinutesRegex = etaMinutesRegex.trim(),
                            distanceRegex = distanceRegex.trim(),
                            licensePlateRegex = licensePlateRegex.trim(),
                            turnInstructionRegex = turnRegex.trim()
                        )
                    )
                }
            ) {
                Text("保存规则")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}

@Composable
private fun JsonRulesEditorDialog(
    initialJson: String,
    onDismiss: () -> Unit,
    onSave: (String) -> String?
) {
    var jsonText by remember { mutableStateOf(initialJson) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "本地 JSON 规则编辑 (rules_config.json)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = jsonText,
                    onValueChange = {
                        jsonText = it
                        errorMessage = null
                    },
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp)
                )
                if (errorMessage != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "JSON 解析失败：$errorMessage",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val err = onSave(jsonText)
                    if (err != null) {
                        errorMessage = err
                    }
                }
            ) {
                Text("校验并保存")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
