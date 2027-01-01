package com.pixellive.bridge.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.pixellive.bridge.BuildConfig
import com.pixellive.bridge.data.TargetPackages
import com.pixellive.bridge.service.LiveBridgeNotificationListenerService
import com.pixellive.bridge.service.OrderEtaAccessibilityService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

enum class ShizukuState {
    NOT_RUNNING,
    PERMISSION_REQUIRED,
    READY
}

class ShizukuManager(private val context: Context) {

    private val _state = MutableStateFlow(ShizukuState.NOT_RUNNING)
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    private val _lastActionMessage = MutableStateFlow<String?>(null)
    val lastActionMessage: StateFlow<String?> = _lastActionMessage.asStateFlow()

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener { refreshStatus() }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        _state.value = ShizukuState.NOT_RUNNING
    }
    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQUEST_CODE_SHIZUKU) {
                refreshStatus()
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    _lastActionMessage.value = "Shizuku 授权成功，可点击一键配置全部权限"
                }
            }
        }

    init {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
        }
        refreshStatus()
    }

    fun refreshStatus() {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        if (!alive) {
            _state.value = ShizukuState.NOT_RUNNING
            return
        }
        val granted = runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        _state.value = if (granted) ShizukuState.READY else ShizukuState.PERMISSION_REQUIRED
    }

    fun requestPermission() {
        runCatching {
            if (!Shizuku.pingBinder()) {
                _state.value = ShizukuState.NOT_RUNNING
                return
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                _state.value = ShizukuState.READY
            } else {
                Shizuku.requestPermission(REQUEST_CODE_SHIZUKU)
            }
        }
    }

    /**
     * Uses Shizuku UID 2000 (adb shell) to automatically configure all permissions & Pixel battery whitelists:
     * 1. Unlock Android 16 sideload Restricted Settings (ACCESS_RESTRICTED_SETTINGS)
     * 2. Grant NotificationListenerService
     * 3. Enable OrderEtaAccessibilityService (preserving existing accessibility services)
     * 4. Whitelist Pixel Live Bridge + Amap + Meituan + Ele.me + Didi from Doze / battery optimization
     */
    suspend fun autoConfigureAllPermissions(): Result<String> = withContext(Dispatchers.IO) {
        refreshStatus()
        if (_state.value != ShizukuState.READY) {
            return@withContext Result.failure(IllegalStateException("Shizuku 未运行或尚未授权"))
        }

        val pkg = context.packageName
        val listenerComponent = ComponentName(
            context,
            LiveBridgeNotificationListenerService::class.java
        ).flattenToString()
        val a11yComponent = ComponentName(
            context,
            OrderEtaAccessibilityService::class.java
        ).flattenToString()

        val packagesToWhitelist = (listOf(pkg, TargetPackages.AMAP_AUTO) + TargetPackages.ALL.toList() + listOf(
            TargetPackages.RAILWAY_12306,
            TargetPackages.CTRIP,
            TargetPackages.UMETRIP
        )).distinct()
        val whitelistCmds = packagesToWhitelist.joinToString("; ") { target ->
            "dumpsys deviceidle whitelist +$target >/dev/null 2>&1 || true; " +
                "appops set $target RUN_ANY_IN_BACKGROUND allow 2>/dev/null || true; " +
                "appops set $target RUN_IN_BACKGROUND allow 2>/dev/null || true"
        }

        val shellScript = buildString {
            append("appops set $pkg ACCESS_RESTRICTED_SETTINGS allow 2>/dev/null || true; ")
            append("appops set $pkg SCHEDULE_EXACT_ALARM allow 2>/dev/null || true; ")
            append("appops set $pkg REQUEST_INSTALL_PACKAGES allow 2>/dev/null || true; ")
            append("pm grant $pkg android.permission.POST_NOTIFICATIONS 2>/dev/null || true; ")
            append("pm grant $pkg android.permission.READ_SMS 2>/dev/null || true; ")
            append("pm grant $pkg android.permission.RECEIVE_SMS 2>/dev/null || true; ")
            append("pm grant $pkg android.permission.READ_CALENDAR 2>/dev/null || true; ")
            append("cmd notification allow_listener $listenerComponent 2>/dev/null || true; ")
            append("CURR=$(settings get secure enabled_accessibility_services); ")
            append("CLEAN=$(echo \"\$CURR\" | tr ':' '\\n' | grep -v \"^$a11yComponent\$\" | grep -v '^null\$' | grep -v '^\$' | paste -sd ':' -); ")
            append("settings put secure enabled_accessibility_services \"\$CLEAN\"; ")
            append("sleep 0.3; ")
            append("if [ -z \"\$CLEAN\" ]; then ")
            append("  settings put secure enabled_accessibility_services \"$a11yComponent\"; ")
            append("else ")
            append("  settings put secure enabled_accessibility_services \"\$CLEAN:$a11yComponent\"; ")
            append("fi; ")
            append("settings put secure accessibility_enabled 1; ")
            append("appops set com.autonavi.minimap SYSTEM_ALERT_WINDOW allow 2>/dev/null || true; ")
            append("appops set com.autonavi.minimap PICTURE_IN_PICTURE allow 2>/dev/null || true; ")
            append(whitelistCmds)
            append("; echo OK")
        }

        val execResult = runShellViaUserService(shellScript)
        execResult.fold(
            onSuccess = { out ->
                if (out.contains("OK")) {
                    Result.success("已通过 Shizuku 自动放行受限设置、通知读取、高德无障碍、12306/携程短信与日历识别、精确闹钟及电池白名单")
                } else {
                    Result.success("Shizuku 执行完成：$out")
                }
            },
            onFailure = { err -> Result.failure(err) }
        )
    }

    private suspend fun runShellViaUserService(command: String): Result<String> {
        val serviceArgs = Shizuku.UserServiceArgs(
            ComponentName(context.packageName, ShizukuShellService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("shizuku_shell")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

        val deferred = CompletableDeferred<IShizukuShellService?>()
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
                if (binder != null && binder.pingBinder()) {
                    deferred.complete(IShizukuShellService.Stub.asInterface(binder))
                } else {
                    deferred.complete(null)
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                if (!deferred.isCompleted) deferred.complete(null)
            }
        }

        return try {
            Shizuku.bindUserService(serviceArgs, connection)
            val service = withTimeoutOrNull(8_000L) { deferred.await() }
                ?: return Result.failure(IllegalStateException("连接 Shizuku Shell 服务超时"))
            val output = service.exec(command)
            Result.success(output)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { Shizuku.unbindUserService(serviceArgs, connection, true) }
        }
    }

    companion object {
        private const val REQUEST_CODE_SHIZUKU = 3601
    }
}
