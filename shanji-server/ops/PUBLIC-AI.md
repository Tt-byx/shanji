# 闪记公开 AI 服务联调

v1.51 提供独立 Spring profile 和 Android publicPreview。默认的本地商店包没有网络权限。自用版沿用原服务。公开服务未部署到自用服务器。

## 独立环境

在独立 MySQL 8 实例预建 shanji_public 库与仅有该库权限的同名用户。使用服务进程的安全环境变量注入配置，避免将凭据写入仓库、启动参数或日志。不要复用个人版数据库、JWT 签名秘密、AI 密钥或域名。使用 JDK 21，在 shanji-server 下执行 mvn package，检查测试结果后运行 java -jar target/shanji-server-1.0.0.jar。

| 环境变量 | 用途 |
| --- | --- |
| SPRING_PROFILES_ACTIVE | public |
| PUBLIC_MYSQL_HOST、PUBLIC_MYSQL_PORT、PUBLIC_MYSQL_PASSWORD | 独立数据库连接 |
| PUBLIC_MYSQL_SSL_MODE | 默认 REQUIRED。联网环境使用受信证书与 VERIFY_IDENTITY 验证数据库身份 |
| PUBLIC_JWT_SECRET | 单独生成、妥善保管的高熵随机签名秘密 |
| PUBLIC_GLM_API_KEY、PUBLIC_GLM_BASE_URL、PUBLIC_GLM_MODEL | 独立提供者凭据、HTTPS 地址和模型名 |
| PUBLIC_AI_DAILY_LIMIT | 北京时间每日每账号生成请求限额，默认 30 |
| PUBLIC_REGISTRATION_ENABLED | 默认 false，确认真实部署及注册政策后再开放 |

服务默认监听回环地址。对外服务需要独立的 HTTPS 入口，核对代理来源、请求体上限、流式响应和账号限制。仅允许身份验证、健康检查和指定 AI 接口，禁止同步和 MCP。注销需要输入原密码，账户关联数据由公开库外键级联删除。注销前按实际运营要求确认备份清除和投诉处理规则。服务端反馈接口仅接收与存储工单，尚不提供人工工单后台。

## 隔离测试

- 测试机使用临时数据库、随机 JWT 和模拟模型。运行 java src/test/LocalModel.java 后，服务同一网络命名空间内设置 PUBLIC_GLM_BASE_URL 为 http://127.0.0.1:18081/v4，PUBLIC_GLM_API_KEY 为无效测试值 local-fixture-only，注册开启，额度为 2。仅向本机映射 18469 端口。
- 仅对上述临时环境运行 python src/test/public_local.py。测试注册临时账号并注销，验证计量、并发、重复请求、生成失败返还、流恢复、反馈与服务隔离。
- Android 执行 gradle :app:assemblePublicPreview。默认只连回环测试服务，连接测试设备后执行 adb reverse tcp:18469 tcp:18469。进入“我的 → AI 体验”，仅用虚构数据。测试后撤销映射。指定独立 HTTPS 测试环境可使用 -PpublicAiOrigin=https://域名/ 重新构建。禁止提交联调包。

## 公开前

另行落实域名及适用备案、模型服务和应用登记核对、运营信息、内容安全与生成标识、投诉与响应时限、跨账号滥用防护、供应商数据处理、日志及备份保留策略、正式签名和隐私协议。测试通过不代表公网发布或商店审核通过。
