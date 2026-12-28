# 闪记 FlashNote · Android 客户端

Kotlin + Jetpack Compose 编写的原生安卓记账 App，目标 Android 16（API 36），最低支持 Android 8.0（API 26）。
账本落本机 Room，离线可用；登录后可同步到自建后端（见 `../shanji-server`），并启用 AI / 技能 / 沙盘。
**完整介绍（亮点、架构、AI 能力、隐私）见根目录 [README](../README.md)。**

当前版本为 **v1.51.0**（versionCode 73）。自用版沿用历史签名。商店本地版使用独立包名和正式签名流程，没有联网权限。参阅[本地版构建与验包](STORE-BUILD.md)和[上架检查清单](STORE-CHECKLIST.md)。

## 自用版构建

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
2. 正式包从空账本开始，调试包使用独立包名和演示账本。更新正式版时请直接覆盖安装，以保留本地数据。

## 连自己的服务器

构建前在 `server-url.properties` 填写 `serverUrl=https://你的服务器地址/`，包含端口时也要保留结尾的斜杠。私有证书模式另加 `privateCa=true` 并在此目录放置 `server-ca.pem` 公开 CA 证书。详细配置见 [部署说明](../shanji-server/ops/README.md)。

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
├─ capture/               v1.41 自动记账：通知监听 → 解析 → 去重 → 系统横幅
│  ├─ PaymentNotifyListener.kt  NotificationListenerService（系统绑定，不靠保活）
│  ├─ CaptureCenter.kt          唯一入口：开关→权限→白名单→解析→去重→发提示
│  ├─ CaptureParse.kt           纯函数解析（金额打分 / 方向 / 商户），有单测
│  ├─ CapturePrefs.kt           开关、权限状态、金额指纹与计数
│  ├─ CaptureNotifier.kt        系统横幅通知（HIGH + 震动 + 两个动作），不常驻
│  └─ PaymentApps.kt            包名 → 通道白名单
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

自用版如需识别支付通知，请在“我的 → 自动记账”开启并选择来源，按需授予通知使用权和发送通知权限。商店本地版不含此组件。

## 说明

- 发布版 `allowBackup=false`，系统备份导不出数据库；卸载即清数据，重要账本请用「数据管理 → 导出」留档。
- 自用版客户端仅连接 HTTPS，部署反向代理及证书可参考[服务端运维说明](../shanji-server/ops/README.md)。
- 仓库暂未附 `LICENSE` 文件。