package com.pixellive.bridge.data

import android.content.Context
import com.pixellive.bridge.data.model.AppRuleConfig
import com.pixellive.bridge.data.model.BridgeRulesConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class RuleRepository(context: Context) {

    private val configFile = File(context.filesDir, CONFIG_FILE_NAME)

    val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val _config = MutableStateFlow(loadOrInit())
    val config: StateFlow<BridgeRulesConfig> = _config.asStateFlow()

    private fun loadOrInit(): BridgeRulesConfig {
        if (!configFile.exists()) {
            val defaults = DefaultRules.createDefaultConfig()
            persist(defaults)
            return defaults
        }
        return runCatching {
            val raw = configFile.readText(Charsets.UTF_8)
            val parsed = json.decodeFromString<BridgeRulesConfig>(raw)
            val migrated = migrateIfNeeded(ensureAllTargetAppsPresent(parsed))
            if (migrated != parsed) {
                persist(migrated)
            }
            migrated
        }.getOrElse {
            val defaults = DefaultRules.createDefaultConfig()
            persist(defaults)
            defaults
        }
    }

    private fun migrateIfNeeded(loaded: BridgeRulesConfig): BridgeRulesConfig {
        if (loaded.version >= CURRENT_SCHEMA_VERSION) return loaded
        val defaultsByPkg = DefaultRules.createDefaultConfig().apps.associateBy { it.packageName }
        val upgradedApps = loaded.apps.map { existing ->
            val def = defaultsByPkg[existing.packageName]
            if (def != null) {
                val upgradedColor = if (existing.packageName == TargetPackages.MEITUAN &&
                    existing.brandColorHex.equals("#FFC300", ignoreCase = true)
                ) {
                    def.brandColorHex
                } else {
                    existing.brandColorHex
                }
                // Upgrade stage keywords, 4-stage segments/points & bright Meituan yellow while preserving user toggles
                def.copy(
                    enabled = existing.enabled,
                    brandColorHex = upgradedColor,
                    autoHideOriginal = existing.autoHideOriginal,
                    hideStrategy = existing.hideStrategy,
                    snoozeDurationMinutes = existing.snoozeDurationMinutes
                )
            } else {
                existing
            }
        }
        return loaded.copy(version = CURRENT_SCHEMA_VERSION, apps = upgradedApps)
    }

    private fun ensureAllTargetAppsPresent(loaded: BridgeRulesConfig): BridgeRulesConfig {
        val defaults = DefaultRules.createDefaultConfig()
        val existingByPkg = loaded.apps.associateBy { it.packageName }
        val corePkgs = defaults.apps.map { it.packageName }.toSet()
        val mergedApps = defaults.apps.map { def -> existingByPkg[def.packageName] ?: def } +
            loaded.apps.filter { it.packageName !in corePkgs }
        return loaded.copy(apps = mergedApps)
    }

    private fun persist(newConfig: BridgeRulesConfig) {
        runCatching {
            configFile.writeText(json.encodeToString(newConfig), Charsets.UTF_8)
        }
    }

    fun getRuleForPackage(packageName: String): AppRuleConfig? {
        _config.value.apps.firstOrNull { it.packageName == packageName }?.let { return it }
        // Seamless alias for standalone Meituan Takeout app (美团外卖) & Didi Global
        return when (packageName) {
            TargetPackages.MEITUAN_TAKEOUT ->
                _config.value.apps.firstOrNull { it.packageName == TargetPackages.MEITUAN }
                    ?.copy(packageName = TargetPackages.MEITUAN_TAKEOUT, displayName = "美团外卖")
            TargetPackages.DIDI_GLOBAL ->
                _config.value.apps.firstOrNull { it.packageName == TargetPackages.DIDI }
                    ?.copy(packageName = TargetPackages.DIDI_GLOBAL, displayName = "滴滴出行")
            else -> null
        }
    }

    fun updateAppRule(updated: AppRuleConfig) {
        val current = _config.value
        val nextApps = current.apps.map { app ->
            if (app.packageName == updated.packageName) updated else app
        }
        val next = current.copy(apps = nextApps)
        _config.value = next
        persist(next)
    }

    fun setPhase2AccessibilityEnabled(enabled: Boolean) {
        val next = _config.value.copy(phase2AccessibilityEnabled = enabled)
        _config.value = next
        persist(next)
    }

    fun exportJson(): String = json.encodeToString(_config.value)

    fun importJson(rawJson: String): Result<BridgeRulesConfig> {
        return runCatching {
            val parsed = json.decodeFromString<BridgeRulesConfig>(rawJson)
            require(parsed.apps.isNotEmpty()) { "规则列表不能为空" }
            val merged = ensureAllTargetAppsPresent(parsed)
            _config.value = merged
            persist(merged)
            merged
        }
    }

    fun resetToDefaults() {
        val defaults = DefaultRules.createDefaultConfig()
        _config.value = defaults
        persist(defaults)
    }

    companion object {
        private const val CONFIG_FILE_NAME = "rules_config.json"
        private const val CURRENT_SCHEMA_VERSION = 6
    }
}
