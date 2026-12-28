package com.shanji.app.data

import android.app.NotificationManager
import android.content.Context
import com.shanji.app.BuildConfig
import com.shanji.app.ui.widget.MealWidgetProvider
import com.shanji.app.ui.widget.ShanjiWidgetProvider

/** The offline edition has its own sandbox. A new policy revision reopens the choice
 * and stops optional background work until the user has made a decision. */
object PrivacyChoice {
    const val REVISION = "2026-12-28"
    private const val FILE = "privacy_choice"
    private fun prefs(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun decided(context: Context) = !BuildConfig.LOCAL_EDITION ||
        prefs(context).getString("revision", null) == REVISION

    fun optional(context: Context) = !BuildConfig.LOCAL_EDITION ||
        (decided(context) && prefs(context).getBoolean("accepted", false))

    fun choose(context: Context, accept: Boolean) {
        if (!BuildConfig.LOCAL_EDITION) return
        val before = optional(context)
        prefs(context).edit().putString("revision", REVISION)
            .putBoolean("accepted", accept).putLong("chosenAt", System.currentTimeMillis()).apply()
        if (!accept || !before) {
            // 同意本身不等于订阅提醒，重新同意也不恢复旧开关。
            ProactiveAi.setEnabled(context, false)
            context.getSystemService(NotificationManager::class.java)?.cancelAll()
        }
        if (!accept) {
            WidgetUpdater.hide(context)
            ShanjiWidgetProvider.refresh(context)
            MealWidgetProvider.refresh(context)
        } else if (!before) {
            WidgetUpdater.update(context.applicationContext)
        }
    }
}
