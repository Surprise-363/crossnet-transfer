# 部署拓扑与自动化发布

## 拓扑（双活 + upstream）
```
用户 → nginx FE1(192.168.113.103:80) / FE2(.104:80)
         ├─ 静态资源 /opt/crossnet/web (Vue dist)
         └─ /api/ → upstream crossnet_backend
                      ├─ BE1 192.168.113.105:8080 (JDK21, systemd crossnet-backend)
                      └─ BE2 192.168.113.106:8080
BE1/BE2 → MySQL 192.168.113.101:3306 (crossnet_transfer)
BE1 /opt/crossnet/storage  --NFS-->  BE2 /opt/crossnet/storage (共享隔离区/接收区)
Jenkins 192.168.113.102:8080  --轮询 GitHub--> 构建 --> ssh/scp 部署 FE1/FE2/BE1/BE2
```

## 虚拟机
| 名称 | IP | 角色 | 端口 | 关键软件 |
|---|---|---|---|---|
| crossnet-fe1 | .103 | nginx 静态+反代 | 80 | nginx 1.20 (epel-aliyun) |
| crossnet-fe2 | .104 | nginx 静态+反代 | 80 | nginx 1.20 |
| crossnet-be1 | .105 | 后端 + NFS server | 8080 | Temurin JDK21 |
| crossnet-be2 | .106 | 后端 + NFS client | 8080 | Temurin JDK21 |
| CentOS7_Jenkins | .102 | CI | 8080 | Jenkins 容器 |
| CentOS7_MySQL | .101 | DB | 3306 | MySQL 8.4 容器 |

## 关键配置与坑
- nginx：`/etc/nginx/conf.d/crossnet.conf`(server) + `crossnet-upstream.conf`(upstream)；删除默认 server 块独占 80。
- **SELinux**：CentOS7 Enforcing 会拒绝 nginx 连 upstream（502/Permission denied）。必须 `setsebool -P httpd_can_network_connect 1`（已固化进 deploy-frontend.sh）。
- **XFF 防伪造**：nginx 边缘必须用 `proxy_set_header X-Forwarded-For $remote_addr;`（覆盖而非追加），否则客户端自带 XFF 可伪造 IP 绕过区域判定；配置见 deploy/nginx/crossnet.conf。
- **共享存储**：双活后端不能各用本地磁盘，否则跨节点下载找不到文件。BE1 export `/opt/crossnet/storage`(rw,sync,no_root_squash) 给 .106；BE2 fstab `_netdev` 挂载。同安全域秒传依赖 released 文件在共享存储上可读，跨节点复制走同一 NFS 路径。
- **流式下载**：断点续传（`/api/tasks/{id}/download/content` 206 分段）与批量 ZIP 为流式响应，`Range/Content-Range/Accept-Ranges` 由 nginx 默认透传；如大文件下载希望减少 nginx 磁盘缓冲，可在 `/api/` 反代处加 `proxy_buffering off;`（只影响吞吐体验，不改变行为）。下载令牌 10 分钟有效，与后端时钟需保持同步（NTP）。
- 后端 systemd：`crossnet-backend.service`，Environment 注入 DB/端口/STORAGE_ROOT；`Restart=on-failure`。
- **静态加密 KEK（B1b）**：生产必须在 BE1/BE2 的 systemd Environment（或 EnvironmentFile）设置 `CRYPTO_KEK=<Base64 32 字节>`（application 属性 `app.crypto.kek`）。KEK 不落库、不进管理端配置目录；两台后端必须配置**同一 KEK**，否则 A 节点加密的文件 B 节点无法解密（共享存储 + 双活）。
  - KEK 生成示例：`openssl rand -base64 32`。
  - **备份警告**：KEK 是解密历史文件的唯一凭据。丢失/覆盖 KEK 将导致全部加密文件永久不可恢复；请离线备份并与数据库备份分离保管。
  - **轮换警告**：当前仅支持单 KEK；`app.crypto.key-version` 只随文件记录，不支持用旧 KEK 解密历史文件。轮换前必须先离线解密/迁移历史文件（或等待后续多版本 KEK 支持），否则历史文件不可读。
  - 未设置 KEK 时后端使用 `SHA-256(JWT secret + ":crypto-kek")` 派生的开发默认 KEK 并打印 WARN；生产禁止依赖该模式，因为更换 JWT secret 会使历史文件不可解密。
- 加密开启（`app.crypto.enabled=true`，默认）时新上传立即加密，指纹/下载 SHA-256 仍以明文计算；`storage/quarantine` 与 `released` 中只保留密文（秒传复制密文）。
- 防火墙：FE 80、BE 8080、BE1 nfs/mountd/rpc-bind。
- **病毒扫描（B2，可选）**：默认关闭（`app.scan.clamav.enabled=false`），未部署 clamd 不影响上传（任务记录 `virusScanStatus=SKIPPED`）。启用步骤（每台 BE，双活需各自安装或指向统一的 clamd）：
  ```bash
  yum install -y epel-release && yum install -y clamav clamav-update clamd
  # 首次更新病毒库（virgin 库下载慢时可换镜像或离线 freshclam --datadir）
  freshclam && systemctl enable --now clamd@scan
  # clamd.conf：TCPSocket 3310 / TCPAddr 127.0.0.1（仅本机）或内网地址；StreamMaxLength 按最大文件调整（默认 25M，跨网大文件需调大）
  ss -lntp | grep 3310
  ```
  配置（`/admin/config` 或环境变量，除 KEK 外均可运行时修改）：`app.scan.clamav.enabled=true`、`host`/`port`（默认 127.0.0.1:3310）、`timeout-ms=30000`、`app.scan.action=WARN|BLOCK`（默认 WARN 告警放行）。防火墙只需对 BE 本机或内网放行 3310/TCP，禁止对用户网段暴露。
  注意：clamd 的 `StreamMaxLength` 小于文件大小时会返回 ERROR（记为 `virusScanStatus=ERROR` 并放行）；大文件场景建议调大或保持“告警放行”。
- **DLP**：默认开启（`app.dlp.enabled=true`），种子规则（身份证/银行卡/手机号）全部 WARN；在 `/admin/dlp` 调整规则或动作。文本抽取上限 `app.dlp.extract-limit-bytes`（默认 5MB），不解析图片/扫描件（无 OCR），压缩包内的嵌套文件不扫描。
- **在线预览（C）**：`GET /api/tasks/{id}/preview` 返回 `Content-Disposition: inline` 的 PDF/位图/文本，默认上限 `app.preview.max-bytes=20MB`（可经 `/admin/config` 调整），文本只返回前 200KB 并注明截断；Office 文档不支持在线预览，需下载后查看。预览读取同一 NFS 共享存储的接收区/隔离区文件，加密文件需各节点同一 `CRYPTO_KEK`；nginx 无需额外配置（`Content-Type/Content-Disposition/Cache-Control/X-Content-Type-Options` 透传），大文件预览可沿用 `/api/` 的 `proxy_buffering off;`。前端水印（显示名 + 预览时间 + 禁止外传）为浏览器 DOM 叠加，不写入文件、不防篡改。预览不消耗下载次数，写“预览文件”审计。
- 删除/清理运行时文件时注意双活：隔离区/接收区在 NFS 共享路径，扫描只读取文件，不产生额外本地副本；`payload.bin` 仍是加密前唯一明文形态（扫描后立即加密/删除）。
- SSH 部署免密：root + 宿主机 id_ed25519；Jenkins 凭据 id `crossnet-ssh-key`。

## 自动化发布（Jenkins 轮询）
- Jenkinsfile：`triggers { pollSCM('*/1 * * * *') }`；stages = Build Backend(mvn package) → Build Frontend(npm ci/build) → Deploy Backend(scp jar + systemctl restart) → Deploy Frontend(scp dist + nginx reload) → Health Check。
- 因 Jenkins 位于 NAT 内网、GitHub webhook 无法直达，采用 **SCM 轮询（≤1 分钟延迟）** 替代 webhook；不暴露公网端口、不改云安全组/frp。
- **出站限制**：Jenkins 容器直连 github.com:443 被阻；SCM 源改用可达代理 `https://ghfast.top/https://github.com/<owner>/<repo>.git`（gitclone.com 实测 504 不可用）。Maven 中央仓库与 npmmirror 可达，无需额外镜像。
- 部署脚本：deploy/deploy-backend.sh、deploy-frontend.sh、healthcheck.sh（FE / 200、FE /api 401、BE 8080 401）。
- 首次/手动部署可直接跑上述脚本（宿主机或 Jenkins 均可）。

## IP 区域与可信代理（XFF）
- 区域按 CIDR 划分，种子网段：INNER=`192.168.113.0/24`、OUTER=`192.168.3.0/24`（启动时 RbacInitializer 对 ip_ranges 为空的内置区域补齐）。区域允许重叠；登录不限制 IP 段。
- 后端 `app.security.trusted-proxies` 默认 `127.0.0.1/32,192.168.113.103/32,192.168.113.104/32`（即两台 nginx FE）。仅当 `remoteAddr` 命中可信代理时才采信 `X-Forwarded-For` 第一个值，否则用 `remoteAddr`，防止客户端伪造 XFF 绕过区域/下载限制。可经 `/admin/config` 或环境变量 `TRUSTED_PROXIES` 覆盖。
- **nginx 必须透传真实客户端 IP**：`/api/` 反代处设置 `proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;`（并保留 `X-Real-IP`）。否则后端看到的仍是 nginx IP，所有用户会被解析到同一区域。
- 直连后端（开发/验收，remoteAddr=127.0.0.1）在可信代理内，故 `scripts/e2e-test.mjs` 用 per-user `X-Forwarded-For`（内网账号 192.168.113.5x、外网账号 192.168.3.5x）模拟不同区域客户端。
- 下载校验：下载者当前 IP 解析区域必须包含任务目标区域，否则 403；跨节点下载仍依赖 NFS 共享存储。

## 验证
- healthcheck.sh 全绿：FE1/FE2 / =200、/api/auth/me=401；BE1/BE2:8080=401。
- 共享存储验证：BE1 写入文件 BE2 可见（NFS）。