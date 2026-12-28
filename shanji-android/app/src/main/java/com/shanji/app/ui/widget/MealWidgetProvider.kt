package com.shanji.app.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.shanji.app.MainActivity
import com.shanji.app.R
import com.shanji.app.data.PersonalStore
import com.shanji.app.data.PrivacyChoice
import com.shanji.app.data.db.AppDatabase
import com.shanji.app.data.db.toDomain
import com.shanji.app.data.mealNow
import com.shanji.app.data.widgetMeal
import java.time.LocalDateTime
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Recalculate from Room when the system wakes us, even if the app has not run today.
 * Send only a navigation action: no dish or amount is persisted in the PendingIntent.
 */
class MealWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        refresh(context) { pending?.finish() }
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_DATE_CHANGED -> {
                val pending = goAsync()
                refresh(context) { pending?.finish() }
            }
            else -> super.onReceive(context, intent)
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val mutex = Mutex()

        fun refresh(context: Context, finish: () -> Unit = {}) {
            val app = context.applicationContext
            scope.launch {
                try {
                    withTimeoutOrNull(8_000) {
                        mutex.withLock {
                            val manager = AppWidgetManager.getInstance(app)
                            val ids = manager.getAppWidgetIds(ComponentName(app, MealWidgetProvider::class.java))
                            if (ids.isEmpty()) return@withLock
                            val now = LocalDateTime.now()
                            val bookId = com.shanji.app.data.Ledgers.id(app)
                            val owner = PersonalStore.scope(app)
                            val dish = if (!PrivacyChoice.optional(app) || com.shanji.app.AppLock.enabled(app)) null else try {
                                val db = AppDatabase.getInstance(app)
                                val budget = db.budgetDao().listAll()
                                    .firstOrNull { it.scope == "category" && it.category == "dining" }?.amount ?: 0.0
                                widgetMeal(db.txDao().listAll().map { it.toDomain() },
                                    PersonalStore.snapshot(db, owner), now, budget)
                            } catch (e: Exception) {
                                if (e is CancellationException) throw e
                                null
                            }
                            val current = dish?.takeIf { PrivacyChoice.optional(app) && !com.shanji.app.AppLock.enabled(app) &&
                                bookId == com.shanji.app.data.Ledgers.id(app) && owner == PersonalStore.scope(app) &&
                                mealNow(now.hour) == mealNow(LocalDateTime.now().hour) }
                            val view = RemoteViews(app.packageName, R.layout.widget_meal)
                            // Launchers can reapply a RemoteViews over the previous one.
                            view.setTextViewText(R.id.meal_title, if (current != null) "${mealNow(now.hour)}吃什么" else "今天吃什么")
                            view.setTextViewText(R.id.meal_name, current ?: "选一餐")
                            view.setTextViewText(R.id.meal_open, if (current != null) "选这道或换一个  ›" else "打开闪记  ›")
                            val intent = Intent(app, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                putExtra("nav", "meal")
                            }
                            view.setOnClickPendingIntent(R.id.meal_root, PendingIntent.getActivity(app, 7104, intent,
                                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
                            manager.updateAppWidget(ids, view)
                        }
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    android.util.Log.w("MealWidget", "未能刷新用餐推荐：${e.javaClass.simpleName}")
                } finally {
                    finish()
                }
            }
        }
    }
}
