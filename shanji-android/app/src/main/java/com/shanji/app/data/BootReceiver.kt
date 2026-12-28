package com.shanji.app.data

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * v1.39：系统时间类广播 → 重排全部闹钟 + 补记周期账单。
 *
 * 为什么必须有：主动式 AI（周报 / 超支预警 / 订阅到期）与技能定时用的都是 AlarmManager 的
 * **绝对时刻**。手机重启后闹钟全部丢失；用户改时区或手工改时间后，原有时刻会整体偏移
 * （跨夏令时偏一小时）。这些闹钟原来只在 MainActivity 启动时重排，
 * 用户不打开 App 就等于「定时功能静默失效」——没有报错、也没有提示。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val app = context.applicationContext
                if (com.shanji.app.data.Ledgers.offline) {
                    // 本地版仅在用户明确开启提醒后恢复闹钟。账单补记留给用户打开应用时处理。
                    if (ProactiveAi.enabled(app)) runCatching { ProactiveAi.schedule(app) }
                    return
                }
                // AppStore.init 内部已经包含：补记周期账单 + 重排主动式 AI 闹钟（ProactiveAi.schedule）
                runCatching { AppStore.init(app) }
                    .onFailure { android.util.Log.w(TAG, "开机初始化失败：${it.javaClass.simpleName}") }
                // 技能定时不在 AppStore.init 里，单独重排
                runCatching { SkillScheduler.reschedule(app) }
                    .onFailure { android.util.Log.w(TAG, "技能闹钟重排失败：${it.javaClass.simpleName}") }
                // v1.41：自动记账已不再依赖前台服务（改由系统绑定的通知监听 + 系统横幅），
                // 开机不需要拉起任何常驻服务；监听服务由系统在你勾选通知使用权后就一直握着。
            }
        }
    }

    private companion object {
        const val TAG = "SHANJI"
    }
}