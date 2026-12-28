# 闪记独立 HTTPS 服务

适用于一台专用 Linux 主机。公网只需开放 TCP 8080 给闪记客户端，管理用 SSH 单独保留。Nginx 使用非特权用户 nginx，只允许 TLS 1.2 / 1.3。Spring Boot 使用 shanji 用户，仅监听 127.0.0.1:18080。MySQL 只监听回环地址。服务端的代理配置不会记录请求访问日志。

## 新装与更新

- 全新 Alibaba Cloud Linux 4 实例可在服务器的 shanji-server 目录执行 `bash bootstrap-server.sh <公网IPv4>`。不要对已有实例执行初始化。确保 MySQL 管理员可在本机通过 socket 连接。
- 服务端需要 `/etc/shanji/env`，属主 root，权限 600。保留 MYSQL_PASSWORD、JWT_SECRET 等运行配置。使用 AI 时配置 GLM_API_KEY 和 HTTPS 形式的 GLM_BASE_URL。不要将密钥放在命令行、Git 或 systemd 单元正文。
- 更新从可信工作站运行 `bash deploy.sh /path/to/key.pem root@host`。首次操作前核对 SSH 主机指纹。脚本校验包、保留数据库快照和旧 JAR，失败时回退 JAR。若未来包含不兼容迁移，另行准备数据库恢复方案。
- 自用实例建立首个账户后，设置 `REGISTRATION_ENABLED=false`。按需改成 true 可重新允许注册。修改 `/etc/shanji/env` 后执行 `systemctl restart shanji`。现有用户登录不受此开关影响。生产服务开启 AI_REQUIRE_LOGIN，登录和注册均有来源频率限制。

## 证书与客户端

本方案为固定 IPv4 的自用服务器签发私有证书。将服务器上的 `/etc/shanji-tls/issuer.pem` 通过已验证的 SSH 连接复制为 `shanji-android/server-ca.pem`。它只含公开证书。用 `openssl x509 -in issuer.pem -noout -fingerprint -sha256` 核对指纹。勿分发或提交私钥。建议离线加密备份签发密钥和配置，严格限制读取权限。

`shanji-android/server-url.properties` 的内容如下。将示例 IP 替换为实际地址。

```properties
serverUrl=https://192.0.2.1:8080/
privateCa=true
```

这两个文件均只保留在本机。重新构建并覆盖安装。若使用外部 MCP 客户端，需要把公开 CA 仅配置给对应客户端，禁止跳过证书校验。若改用受公共 CA 信任的域名，可改为 `privateCa=false` 并更新 serverUrl，重建客户端。

## 检查和轮换

```bash
systemctl is-active shanji shanji-edge shanji-renew.timer
systemctl list-timers shanji-renew.timer
systemctl start shanji-renew.service
openssl x509 -in /etc/shanji-tls/server.pem -noout -dates
openssl x509 -in /etc/shanji-tls/issuer.pem -noout -dates
ip=$(cat /etc/shanji-tls/address)
curl -fsS --cacert /etc/shanji-tls/issuer.pem --connect-to "$ip:8080:127.0.0.1:8080" "https://$ip:8080/api/health"
```

定时任务每日检查。服务证书一年有效，剩余不满 60 天时生成新密钥和证书，检查配置并平滑重载。需立即轮换服务证书时执行 `/usr/local/sbin/shanji-renew force`。根证书有效期约十年，剩余不足 400 天时续签任务会报错提醒。应在此前规划新根证书和客户端更新，切勿直接在服务器上替换信任根。切换 IP 也需要重新签发和客户端升级。

备份使用普通 SQL 压缩文件，服务端权限控制无法代替离线加密。迁移时同时保管 `/etc/shanji/env`、证书及数据库。手动导出的 Android JSON / CSV 同样需要用户妥善保管。
