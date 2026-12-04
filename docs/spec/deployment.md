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
- **共享存储**：双活后端不能各用本地磁盘，否则跨节点下载找不到文件。BE1 export `/opt/crossnet/storage`(rw,sync,no_root_squash) 给 .106；BE2 fstab `_netdev` 挂载。
- 后端 systemd：`crossnet-backend.service`，Environment 注入 DB/端口/STORAGE_ROOT；`Restart=on-failure`。
- 防火墙：FE 80、BE 8080、BE1 nfs/mountd/rpc-bind。
- SSH 部署免密：root + 宿主机 id_ed25519；Jenkins 凭据 id `crossnet-ssh-key`。

## 自动化发布（Jenkins 轮询）
- Jenkinsfile：`triggers { pollSCM('*/1 * * * *') }`；stages = Build Backend(mvn package) → Build Frontend(npm ci/build) → Deploy Backend(scp jar + systemctl restart) → Deploy Frontend(scp dist + nginx reload) → Health Check。
- 因 Jenkins 位于 NAT 内网、GitHub webhook 无法直达，采用 **SCM 轮询（≤1 分钟延迟）** 替代 webhook；不暴露公网端口、不改云安全组/frp。
- **出站限制**：Jenkins 容器直连 github.com:443 被阻；SCM 源改用可达代理 `https://ghfast.top/https://github.com/<owner>/<repo>.git`（gitclone.com 实测 504 不可用）。Maven 中央仓库与 npmmirror 可达，无需额外镜像。
- 部署脚本：deploy/deploy-backend.sh、deploy-frontend.sh、healthcheck.sh（FE / 200、FE /api 401、BE 8080 401）。
- 首次/手动部署可直接跑上述脚本（宿主机或 Jenkins 均可）。

## 验证
- healthcheck.sh 全绿：FE1/FE2 / =200、/api/auth/me=401；BE1/BE2:8080=401。
- 共享存储验证：BE1 写入文件 BE2 可见（NFS）。