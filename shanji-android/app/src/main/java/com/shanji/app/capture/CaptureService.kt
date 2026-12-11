package com.shanji.app.capture

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.shanji.app.MainActivity

/**
 * 自动记账的常驻前台服务：持有悬浮卡的窗口，并把「记一笔」拉回 App。
 *
 * 为什么必须常驻：悬浮窗要挂在一个活着的进程上；通知监听服务是系统绑定的，它自己被回收时
 * 不会通知我们，靠这个前台服务把进程权重抬起来（顺带向用户明示"正在监听"）。
 *
 * Android 14+ 的类型必须声明 specialUse（manifest 里有 property 说明用途），
 * 不能借用 dataSync——那个类型有 6 小时/天的上限，到点会被系统掐断。
 */
class CaptureService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private val autoHide = Runnable { hideCard() }
    private var wm: WindowManager? = null
    private var card: CaptureCardView? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        instance = this
        CaptureNotifier.ensureChannels(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else 0
        runCatching {
            ServiceCompat.startForeground(this, CaptureNotifier.ID_SERVICE, CaptureNotifier.service(this), type)
        }
        wm = getSystemService(WindowManager::class.java)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 兼容"服务被杀后重启"：pending 是 raiseCard 留下的那一笔
        val d = pending
        pending = null
        if (d != null) showCard(d)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        running = false
        instance = null
        hideCard()
        super.onDestroy()
    }

    /* ---------------- 悬浮卡 ---------------- */

    private fun showCard(d: CaptureDraft) {
        if (!CapturePrefs.overlayCard(this) || !CapturePrefs.overlayGranted(this)) {
            CaptureNotifier.alert(this, d)
            return
        }
        hideCard()
        val view = CaptureCardView(this).apply {
            bind(d)
            onRecord = { record(d) }
            onIgnore = { hideCard() }
        }
        // 宽度精确等于「屏幕 - 32dp」：不能给 MATCH_PARENT，否则透明区域会挡住下方 App 的点击
        val width = resources.displayMetrics.widthPixels - dp(32)
        val lp = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = statusBarHeight() + dp(8)
        }
        val added = runCatching { wm?.addView(view, lp) ?: error("WindowManager 不可用") }
        if (added.isFailure) {
            // 静默失败的浮层最难查：宁可退回通知，也不能让用户以为"识别到了但什么都没发生"
            Log.w(TAG, "悬浮卡 addView 失败：${added.exceptionOrNull()?.message}")
            CaptureNotifier.alert(this, d)
            return
        }
        card = view
        Log.i(TAG, "悬浮卡已显示")
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(160).start()
        handler.removeCallbacks(autoHide)
        // 9 秒后自动收起：提示卡不该等着人处理，付款页面上还压着别的事
        handler.postDelayed(autoHide, 9_000)
    }

    private fun hideCard() {
        handler.removeCallbacks(autoHide)
        val v = card ?: return
        card = null
        runCatching { wm?.removeView(v) }
    }

    private fun record(d: CaptureDraft) {
        hideCard()
        val i = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
            // nav 给 home：这次要的是「弹记账表单」，不是「跳设置页」
            putExtra("nav", "home")
            CaptureIntent.put(this, d)
        }
        // 有 SYSTEM_ALERT_WINDOW 且是点击自家窗口，Android 10+ 的后台启动限制对这一类放行
        runCatching { startActivity(i) }.onFailure { CaptureNotifier.alert(this, d) }
    }

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(24)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val TAG = "SHANJI"

        @Volatile
        var running = false
            private set

        /** 活着的服务实例：识别到支付时直接往它的主线程派发，不依赖 startService 的再入时序 */
        @Volatile
        private var instance: CaptureService? = null

        /** 待展示的识别结果：服务没起时先存值，onStartCommand 里取走 */
        @Volatile
        private var pending: CaptureDraft? = null

        /** 识别到支付 → 弹卡（服务活着就直接出卡；没起就拉起服务） */
        fun raiseCard(ctx: Context, d: CaptureDraft) {
            val live = instance
            if (live != null) {
                // 服务在跑：走它自己的主线程 handler。原来靠 startForegroundService 再入，
                // 实测在"通知监听回调 + 应用在后台"这一组合下 onStartCommand 不保证到达，卡就丢了。
                live.handler.post { live.showCard(d) }
                return
            }
            pending = d
            val started = runCatching {
                ContextCompat.startForegroundService(ctx, Intent(ctx, CaptureService::class.java))
                true
            }.getOrDefault(false)
            if (started) return
            // 后台起前台服务有豁免名单，被拒时退回普通 startService 再试
            val started2 = runCatching {
                ctx.startService(Intent(ctx, CaptureService::class.java))
                true
            }.getOrDefault(false)
            if (!started2) {
                Log.w(TAG, "自动记账服务起不来，退回通知提醒")
                pending = null
                CaptureNotifier.alert(ctx, d)
            }
        }

        /** App 启动 / 开机时补起服务（已在跑就什么也不做） */
        fun ensureRunning(ctx: Context) {
            if (!CapturePrefs.canListen(ctx)) return
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, CaptureService::class.java)) }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, CaptureService::class.java)) }
        }
    }
}