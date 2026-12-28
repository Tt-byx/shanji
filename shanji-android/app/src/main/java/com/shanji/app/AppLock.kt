package com.shanji.app

import android.app.Activity
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.shanji.app.AppLockSession.Action
import com.shanji.app.AppLockSession.Attempt
import com.shanji.app.data.WidgetUpdater
import com.shanji.app.ui.common.IosAlert
import com.shanji.app.ui.common.IosRow
import com.shanji.app.ui.common.IosToggle
import com.shanji.app.ui.widget.MealWidgetProvider
import com.shanji.app.ui.widget.ShanjiWidgetProvider
import java.util.UUID

object AppLock {
    internal const val KEY = "enabled"
    internal fun prefs(context: Context) = context.getSharedPreferences("app_lock", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean(KEY, false)
}

private val LocalGate = staticCompositionLocalOf<AppLockGate?> { null }

/** A separate gate for each entry activity. Only the user's choice is persistent. */
internal class AppLockGate(private val activity: ComponentActivity) : DefaultLifecycleObserver {
    private val prefs = AppLock.prefs(activity)
    private var session: AppLockSession = AppLockSession(AppLock.enabled(activity))
    private var locked by mutableStateOf(session.locked)
    private var enabled: Boolean by mutableStateOf(AppLock.enabled(activity))
    private var deviceSecure by mutableStateOf(isSecure())
    private var busy by mutableStateOf(false)
    private var resumed = false
    private var autoPrompt = locked
    private var pending: (() -> Unit)? = null
    private var signal: CancellationSignal? = null
    private var legacyTicket: Attempt? = null
    private var justVerified: Pair<Attempt, Long>? = null
    private var ownedSecureFlag = false

    private fun isSecure() = activity.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    // Results from a destroyed window (e.g. rotation) must never unlock its replacement.
    private val legacy = activity.activityResultRegistry.register(
        "app-lock-" + UUID.randomUUID(), activity, ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val ticket = legacyTicket ?: return@register
        legacyTicket = null
        outcome(ticket, result.resultCode == Activity.RESULT_OK)
    }

    private val observer = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == AppLock.KEY) {
            val now = AppLock.enabled(activity)
            if (now != session.enabled) {
                // A second window changed the setting. Never share its authentication.
                invalidate()
                session = AppLockSession(now)
                autoPrompt = now
                sync()
            }
        }
    }

    init {
        if (enabled) protect(true)
        prefs.registerOnSharedPreferenceChangeListener(observer)
        activity.lifecycle.addObserver(this)
    }

    fun onUnlocked(block: () -> Unit) {
        if (session.locked) pending = block else block()
    }

    override fun onResume(owner: LifecycleOwner) {
        resumed = true
        deviceSecure = isSecure()
        // Credential UI may finish just before our activity resumes. Do not carry an
        // old successful callback across an unrelated trip to the background.
        justVerified?.let { (ticket, time) ->
            justVerified = null
            outcome(ticket, SystemClock.elapsedRealtime() - time in 0..5_000L)
        }
        if (locked && autoPrompt && deviceSecure && !busy) {
            autoPrompt = false
            activity.window.decorView.post {
                if (resumed && locked && !busy) verify(Action.UNLOCK)
            }
        }
    }

    override fun onPause(owner: LifecycleOwner) { resumed = false }

    override fun onStop(owner: LifecycleOwner) {
        session.background()
        locked = session.locked
        autoPrompt = locked && !busy
    }

    override fun onDestroy(owner: LifecycleOwner) {
        prefs.unregisterOnSharedPreferenceChangeListener(observer)
        pending = null
        invalidate()
    }

    private fun invalidate() {
        session.cancel()
        legacyTicket = null
        justVerified = null
        signal?.cancel()
        signal = null
        busy = false
    }

    private fun protect(on: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        if (on) {
            if (activity.window.attributes.flags and flag == 0) {
                activity.window.addFlags(flag)
                ownedSecureFlag = true
            }
        } else if (ownedSecureFlag) {
            activity.window.clearFlags(flag)
            ownedSecureFlag = false
        }
        if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(!on)
    }

    private fun sync() {
        protect(session.enabled)
        enabled = session.enabled
        locked = session.locked
        if (!locked) {
            val next = pending
            pending = null
            next?.invoke()
        }
    }

    private fun outcome(ticket: Attempt, ok: Boolean) {
        if (session.current !== ticket || activity.isDestroyed || activity.isFinishing) return
        signal = null
        if (ok && !resumed) {
            justVerified = ticket to SystemClock.elapsedRealtime()
            return
        }
        busy = false
        deviceSecure = isSecure()
        if (!session.complete(ticket, ok, deviceSecure)) return
        if (ticket.action != Action.UNLOCK) {
            prefs.edit().putBoolean(AppLock.KEY, session.enabled).apply()
            val app = activity.applicationContext
            if (session.enabled) {
                // Previously posted notifications and launcher snapshots are not redacted automatically.
                app.getSystemService(NotificationManager::class.java)?.cancelAll()
                WidgetUpdater.hide(app)
                ShanjiWidgetProvider.refresh(app)
                MealWidgetProvider.refresh(app)
            } else {
                WidgetUpdater.update(app)
            }
        }
        sync()
    }

    private fun verify(action: Action, credentialOnly: Boolean = false) {
        deviceSecure = isSecure()
        if (!resumed || !deviceSecure) return
        val ticket = session.begin(action) ?: return
        busy = true
        val title = when (action) {
            Action.UNLOCK -> "解锁闪记"
            Action.ENABLE -> "开启闪记应用锁"
            Action.DISABLE -> "关闭闪记应用锁"
        }
        if (Build.VERSION.SDK_INT >= 28 && (!credentialOnly || Build.VERSION.SDK_INT >= 30)) {
            runCatching { showPrompt(ticket, title, credentialOnly) }
                .onFailure { launchCredential(ticket, title) }
        } else launchCredential(ticket, title)
    }

    @RequiresApi(28)
    private fun showPrompt(ticket: Attempt, title: String, credentialOnly: Boolean) {
        val executor = activity.mainExecutor
        val builder = BiometricPrompt.Builder(activity).setTitle(title)
        if (Build.VERSION.SDK_INT >= 30) {
            val methods = if (credentialOnly) Authenticators.DEVICE_CREDENTIAL
                else Authenticators.BIOMETRIC_STRONG or Authenticators.DEVICE_CREDENTIAL
            builder.setAllowedAuthenticators(methods)
        } else {
            builder.setNegativeButton("使用锁屏密码", executor) { _, _ -> launchCredential(ticket, title) }
        }
        val current = CancellationSignal()
        signal = current
        builder.build().authenticate(current, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (signal === current) outcome(ticket, true)
            }

            override fun onAuthenticationError(code: Int, message: CharSequence) {
                if (signal !== current) return
                when (code) {
                    BiometricPrompt.BIOMETRIC_ERROR_CANCELED,
                    BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED -> outcome(ticket, false)
                    else -> launchCredential(ticket, title)
                }
            }
        })
    }

    @Suppress("DEPRECATION")
    private fun launchCredential(ticket: Attempt, title: String) {
        if (session.current !== ticket || legacyTicket != null) return
        signal = null
        runCatching {
            val intent = activity.getSystemService(KeyguardManager::class.java)
                ?.createConfirmDeviceCredentialIntent(title, "请验证本机锁屏密码、图案或 PIN 码")
            legacyTicket = ticket
            legacy.launch(checkNotNull(intent))
        }.onFailure {
            legacyTicket = null
            outcome(ticket, false)
            Toast.makeText(activity, "未能打开系统验证，请检查锁屏设置", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openSecurity() {
        runCatching { activity.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) }
            .onFailure { Toast.makeText(activity, "请在系统设置中添加锁屏密码", Toast.LENGTH_LONG).show() }
    }

    @Composable
    fun Content(content: @Composable () -> Unit) {
        // Dropping the whole subtree dismisses sheets and dialogs as well as the ledger.
        // The state holder retains saveable form fields and file picker registration keys.
        val holder = rememberSaveableStateHolder()
        if (locked) LockedScreen() else {
            CompositionLocalProvider(LocalGate provides this) {
                holder.SaveableStateProvider("unlocked", content)
            }
        }
    }

    @Composable
    fun Setting() {
        var explain by remember { mutableStateOf(false) }
        val toggle: (Boolean) -> Unit = { on ->
            when {
                !isSecure() -> explain = true
                on -> verify(Action.ENABLE)
                else -> verify(Action.DISABLE)
            }
        }
        IosRow("应用锁", subtitle = if (enabled) "离开应用即锁定，隐藏通知和组件详情"
            else "使用系统指纹、人脸或锁屏密码",
            trailing = { IosToggle(enabled, toggle, enabled = !busy) },
            onClick = { if (!busy) toggle(!enabled) })
        if (explain) IosAlert("先设置锁屏密码", "去设置",
            onConfirm = { explain = false; openSecurity() }, onDismiss = { explain = false },
            message = "请先在系统设置中添加 PIN 码、图案或密码，再回来开启应用锁。")
    }

    @Composable
    private fun LockedScreen() {
        val colors = MaterialTheme.colorScheme
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box(Modifier.size(62.dp).background(colors.primary, RoundedCornerShape(20.dp)),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Lock, null, Modifier.size(30.dp), tint = colors.onPrimary)
                }
                Spacer(Modifier.height(22.dp))
                Text("闪记已锁定", fontSize = 25.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(if (deviceSecure) "验证身份后继续查看账本" else "请先为设备设置锁屏密码，再回来验证身份",
                    fontSize = 15.sp, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
                Spacer(Modifier.height(30.dp))
                Button(onClick = { if (deviceSecure) verify(Action.UNLOCK) else openSecurity() },
                    enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    shape = RoundedCornerShape(16.dp)) {
                    Text(if (busy) "正在验证" else if (deviceSecure) "解锁" else "去设置", fontSize = 16.sp)
                }
                if (Build.VERSION.SDK_INT >= 28 && deviceSecure) {
                    TextButton(onClick = { verify(Action.UNLOCK, true) }, enabled = !busy) { Text("使用锁屏密码") }
                }
            }
        }
    }
}

@Composable
internal fun AppLockSetting() {
    LocalGate.current?.Setting()
}
