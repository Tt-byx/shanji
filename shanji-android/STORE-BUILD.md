# 闪记本地版构建与验包

在 `shanji-android` 目录运行命令，使用项目 Docker 镜像的同版工具链（JDK 17、Gradle 8.11.1、Android SDK 36 和 Build Tools 36.0.0）。验包脚本另需 Python 3.9+。所有版本共用应用源代码，本地版没有网络、语音、支付通知读取和系统分享入口。用户可以按需开启本地提醒。

| 任务 | 包名 | 用途 |
| --- | --- | --- |
| `gradle :app:assembleStorePreview` | `com.shanji.app.local.preview` | 本地测试，调试签名 |
| `gradle :app:assembleStore` | `com.shanji.app.local` | 默认未签名，用于检查压缩优化后的成品 |
| `gradle :app:assembleDebug` | `com.shanji.app.preview` | 联网个人版预览 |
| `gradle :app:assembleRelease` | `com.shanji.app` | 保持个人版历史签名，禁止当作商店包提交 |

各包独立安装，已有个人版及其数据库不会被覆盖。商店版在没有 `server-url.properties` 和 `server-ca.pem` 的环境也能构建。既有 `build.sh` 仅用于个人版。

## 先检查无签名包和预览包

```sh
gradle :app:assembleStore :app:assembleStorePreview :app:testStoreUnitTest :app:testStorePreviewUnitTest
python verify_store.py --mode unsigned app/build/outputs/apk/store/app-store-unsigned.apk
python verify_store.py --mode preview app/build/outputs/apk/storePreview/app-storePreview.apk
```

脚本通过 `ANDROID_HOME`、`ANDROID_SDK_ROOT` 或用户目录下的 `development/android-sdk` 定位 SDK，也可传 `--sdk`。它检查 APK 包名、签名状态、导出组件、权限清单、调试与备份设置，并在个人配置可用时检查服务器地址和公开 CA 是否意外打包。权限清单限定为生物识别、发送通知、开机恢复提醒及 AndroidX 动态接收器的本包签名权限。静态检查之外，仍需在真机上试用首次启动、拒绝权限、手动记账、导出和恢复。

## 隐私政策与用户协议网页

执行 `gradle :app:storeDocuments` 生成 `app/build/store-documents/privacy.html` 和 `terms.html`。网页及应用共用 `app/src/main/res/raw/store_*.txt` 和本地运营资料。资料缺失时页面顶部显示内部预览警告。核对主体、邮箱、日期与实际处理方式后再公开托管。没有自动发布步骤。

如修改实质条款，同时更新两份文档的生效日期与 `PrivacyChoice.REVISION`，确保老用户可重新选择。

## 首次商店签名

1. 确认商店包名和运营者主体，使用正式密钥库，独立备份密钥和证书 SHA-256 指纹。今后更新沿用同一签名，升级 `versionCode`。
2. 在本目录创建 UTF-8 无 BOM 的 `store.properties`。这三项会公开展示，请使用与提交材料一致的真实内容。构建检查只校验格式，无法核实主体、邮箱或备案状态。

```properties
operatorName=
contactEmail=
filingNumber=
```

3. 在可信构建环境中，通过秘密管理工具临时注入以下变量。密钥库放在仓库外，若使用容器则只读挂载并填写容器内路径。请勿把密码写进命令、配置文件、仓库或镜像。

| 环境变量 | 内容 |
| --- | --- |
| `SHANJI_STORE_FILE` | 正式密钥库完整路径 |
| `SHANJI_STORE_ALIAS` | 签名密钥别名 |
| `SHANJI_STORE_PASSWORD` | 密钥库密码 |
| `SHANJI_KEY_PASSWORD` | 私钥密码 |

4. 在有权使用该密钥的环境执行正式构建，并将命令里的证书指纹替换为独立保存的记录。仅在已核实不适用备案且目标渠道接受的情况下，才可留空备案号并额外传 `-PstoreFilingExempt=true`。该开关仅调整本项目的本地检查。

```sh
gradle --no-daemon --no-configuration-cache -PsignStore=true :app:assembleStore
python verify_store.py app/build/outputs/apk/store/app-store.apk --signer-sha256 "<正式签名证书的 SHA-256>"
```

正式构建会检查资料、证书有效期、口令和私钥，并拒绝常见调试密钥。验包时请使用证书指纹，脚本最后输出的 APK 文件摘要用于核对上传的文件。保管 `app/build/outputs/mapping/store/mapping.txt` 以便排查该版本的崩溃。只有正式签名、验包通过并核对渠道要求后，才可提交 `app-store.apk`。
