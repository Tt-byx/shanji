# 闪记 FlashNote · Android 客户端

Kotlin + Jetpack Compose 编写的原生安卓记账 App，目标 Android 16（API 36），最低支持 Android 8.0（API 26）。
账本落本机 Room，离线可用；登录后可同步到自建后端（见 `../shanji-server`），并启用 AI / 技能 / 沙盘。
**完整介绍（亮点、架构、AI 能力、隐私）见根目录 [README](../README.md)。**

当前版本：**v1.39.0**（versionCode 59），Release APK ≈ 2.0 MB（R8 + 资源收缩）。

## 构建

本机只需 Docker + Git Bash，不需要安装 Android SDK / Android Studio：

```bash
bash build.sh
# 首次构建镜像（JDK17 + SDK 36 + Gradle 8.11.1，约 5–15 分钟）
# 二次构建走 shanji_gradle_cache 卷，通常 1–3 分钟
```

产物：`apk/ShanJi-v<versionName>-release.apk`（版本号从 `app/build.gradle.kts` 自动读取）。
签名复用构建镜像内的固定 keystore（`/root/.android/debug.keystore`），因此新包可直接覆盖安装旧包。

也可以只编一次（镜像已存在时）：

```bash
MSYS_NO_PATHCONV=1 docker run --rm \
  -v "$(cygpath -w "$(pwd)"):/work" \
  -v shanji_gradle_cache:/root/.gradle \
  shanji-builder:1.0 \
  sh -c "cd /work && gradle --no-daemon assembleRelease"
```

## 安装与试用

1. 把 APK 传到手机（数据线 / 微信文件传输助手 / 网盘均可），点开安装，允许未知来源；
2. 首次启动自带**演示数据**，可直接体验统计、复盘、沙盘与 AI；
3. 变成全新账本：「我的 → 数据管理 → 清空全部数据」。

## 连自己的服务器

在 `server-url.properties`（已 gitignore，不会入库）写一行，构建时注入 `BuildConfig.SERVER_URL`：

```properties
serverUrl=http://10.0.2.2:8080/
```

模拟器里 `10.0.2.2` 就是宿主机；真机填电脑局域网 IP。不写则回落到占位地址 `http://192.168.1.100:8080/`。登录页有「测试连接」。

## 测试

```bash
gradle :app:testDebugUnitTest
```

`app/src/test/` 下是纯 Kotlin 单测（19 例：AI 财务沙盘引擎 11 + 支付通知解析 8），不依赖 Android 环境。

## 目录（主要文件）

```
app/src/main/java/com/shanji/app/
├─ MainActivity.kt        导航脚手架（5 Tab + 14 子页，类型化路由）
├─ ShareCaptureActivity   分享截图/文本 → 填单页
├─ capture/               v1.40 自动记账：通知监听 → 解析 → 去重 → 悬浮卡
│  ├─ PaymentNotifyListener.kt  NotificationListenerService（系统绑定，不靠保活）
│  ├─ CaptureCenter.kt          唯一入口：开关→权限→白名单→解析→去重→弹卡
│  ├─ CaptureParse.kt           纯函数解析（金额打分 / 方向 / 商户），有单测
│  ├─ CapturePrefs.kt           开关、权限状态、金额指纹与计数
│  ├─ CaptureService.kt         前台服务（specialUse）+ 悬浮窗
│  ├─ CaptureCardView.kt        悬浮确认卡（纯 View，浮层要独立于 Activity 生命周期）
│  └─ CaptureNotifier.kt        常驻通知与"无悬浮窗权限"时的通知兜底
├─ data/
│  ├─ Model.kt            Tx/Account 领域模型 + TxStore（Room 唯一数据源）
│  ├─ db/                 Entity / Dao / Migrations（Room 2.6.1）
│  ├─ Ledger.kt           summary / monthSummary / accountBalance 纯函数
│  ├─ SimulationEngine.kt L1 沙盘推演引擎（纯 Kotlin，可单测）
│  ├─ SyncManager.kt      push → pull，LWW（updatedAt，客户端时基对齐服务端）
│  ├─ AiTools.kt          7 个工具的 schema 与 tool_calls 解析
│  ├─ PendingConfirm.kt   改账/删账待确认（落盘）
│  ├─ UndoStore.kt        撤销快照（5 分钟 TTL）
│  ├─ SkillStore/SkillRunner/SkillScheduler.kt  技能与定时
│  ├─ ProactiveAi.kt      周报、超支、待归类、订阅到期
│  ├─ BackupManager.kt    JSON/CSV 导入导出（含支付宝/微信账单）
│  └─ net/                Retrofit + kotlinx-serialization
├─ ui/                    各页面 + common/（AppleUI 组件库）+ theme/
└─ ui/widget/             桌面小组件
```

**自动记账的权限要手动给**（系统设置，无法自授）：
`设置 → 通知 → 通知使用权` 勾选闪记；`设置 → 应用 → 闪记 → 显示在其他应用上层`（不给也能用，只是提示改成通知）；HyperOS 另需自启动 + 省电策略「无限制」。

```bash
# 开发时用 adb 一次开好，省得点
adb shell cmd notification allow_listener com.shanji.app/com.shanji.app.capture.PaymentNotifyListener
adb shell appops set com.shanji.app SYSTEM_ALERT_WINDOW allow
adb shell dumpsys deviceidle whitelist +com.shanji.app
```

## 说明

- 发布版 `allowBackup=false`，系统备份导不出数据库；卸载即清数据，重要账本请用「数据管理 → 导出」留档。
- 自托管后端默认 HTTP，仅适合局域网/自有服务器；公网请自行加 TLS 反代。
- 仓库暂未附 `LICENSE` 文件。