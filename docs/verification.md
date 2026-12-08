# 验证记录

采集时间：2026-12-08 21:19–21:25（+08:00）
代码版本：`dddc714`（`feat: online preview with client watermark for pdf/images/text`）
远端：`origin/main = ddddc714`（`git ls-remote` 经本机 SOCKS 代理确认）
说明：本次只新增/修改文档，未改应用代码；以下为实际执行结果，未执行项标“待确认”。

## 1. 环境

| 项 | 值 |
|---|---|
| OS | Windows 10.0.26300 x64 |
| Shell | Git Bash |
| Node | v24.22.1（前端依赖已安装） |
| Java 运行时 | 25.0.2（Maven 编译 target 21） |
| Maven | 3.9.9（`tools/apache-maven-3.9.9`） |
| 后端 | 本机 `:8080` 运行中 |
| 前端 | 本机 `:5173` 运行中（Vite） |
| 数据库 | VMware `192.168.113.101:3306`（TCP 可连）；未读取任何口令 |
| 部署节点 | FE1 `.103`、FE2 `.104`、BE1 `.105`、BE2 `.106`、Jenkins `.102` |

## 2. 结果汇总

| 检查 | 命令 | 结果 |
|---|---|---|
| 后端单元/集成 | `scripts\test-backend.cmd`（`mvn test`，H2） | **111 项通过，0 失败/0 错误/0 跳过**（28 个测试类） |
| 前端单元 | `npm --prefix frontend test`（Vitest） | **13 个文件 / 49 项通过** |
| 后端构建 | `scripts\build-backend.cmd` | 成功；`backend/target/crossnet-transfer-1.0.0.jar`（107,253,761 字节） |
| 前端构建 | `npm --prefix frontend run build` | 成功，8.25s；有 chunk >500kB 警告（不影响产物） |
| 端到端 | `node scripts/e2e-test.mjs` | **94 通过，0 失败**（真实 MySQL + 多账号 + XFF 模拟区域） |
| 本机后端健康 | `curl -o /dev/null -w '%{http_code}' http://127.0.0.1:8080/api/auth/me` | 401（符合预期） |
| 本机前端 | `curl http://127.0.0.1:5173/` | 200 |
| FE1/FE2 页面 | `curl http://192.168.113.103/`、`.104` | 200 / 200 |
| FE1/FE2 反代 API | `curl http://192.168.113.103/api/auth/me`、`.104` | 401 / 401 |
| BE1/BE2 健康 | `curl http://192.168.113.105:8080/api/auth/me`、`.106` | 401 / 401 |
| MySQL 端口 | TCP `.101:3306` | 可连接 |
| Jenkins 端口 | `curl http://192.168.113.102:8080/` | 403（需登录）；最近构建状态**待确认** |

E2E 末尾输出：`===== RESULT: 94 passed, 0 failed =====`。

## 3. 可复现命令

```powershell
# 后端单元/集成（无需 MySQL；H2 MySQL 模式）
scripts\test-backend.cmd

# 前端单元
npm --prefix frontend test

# 构建
scripts\build-backend.cmd
npm --prefix frontend run build

# 端到端（前置：本机后端 :8080 已启动、MySQL 可用、演示账号存在）
node scripts/e2e-test.mjs

# 一键门禁（构建 + 单测 + E2E，需后端已启动）
powershell -ExecutionPolicy Bypass -File scripts/verify-all.ps1

# 部署健康检查（在可访问 VM 的机器执行）
bash deploy/healthcheck.sh
```

预期：后端 111、前端 49、E2E 94；健康检查 FE `/`=200、FE 与 BE `/api/auth/me`=401。

## 4. E2E 数据与清理

E2E 会在开发库创建 `E2E` 前缀任务、批次、密级与审计记录；脚本会提示清理。清理命令（口令从虚拟机环境读取，勿写入仓库）：

```bash
ssh root@192.168.113.101 'set -a; . /root/mysql-root.env; set +a; docker exec -i mysql84 mysql -uroot -p"$MYSQL_ROOT_PASSWORD" crossnet_transfer' < scripts/cleanup-e2e.sql
```

## 5. 本次验证覆盖的关键行为

- 登录与越权、创建/上传/提交/审批/驳回/重提/取消/接收/下载。
- IP 通道：内网/外网账号看到不同通道；下载者不在目标区域 403。
- Range 下载：start 计数一次、206 分段、令牌校验、分段不重复计数。
- 批量：创建/上传/提交/审批/接收、ZIP 中文名与内容哈希、秒传。
- 密级：默认 B、显式覆盖、CRUD 删除保护、到期清理后 403。
- 加密：`encrypted=true`、密文落盘、下载/预览解密、配置目录不含 KEK。
- 病毒/DLP：默认 SKIPPED、DLP 命中放行、规则库权限与正则测试不回显原文。
- 预览：文本 200 且内容一致、`inline/no-store/nosniff`、无关用户 403、不支持类型 415、审计“预览文件”。
- 审计与统计：关键动作覆盖、管理端聚合、普通用户 403。

## 6. 已知边界与未验证项

| 项 | 状态 / 说明 |
|---|---|
| Jenkins 最近构建 | 待确认：Jenkins 需登录，未核对构建号/结果/是否对应 `dddc714` |
| 部署产物版本 | 待确认：健康检查通过，但未比对 4 节点 jar/dist 与 HEAD 的哈希 |
| NFS 双活一致性 | 未验证：需在 BE1 写入、BE2 读取实测 |
| 真实 ClamAV | 未验证：默认关闭，E2E 断言 `SKIPPED`；需部署 clamd 后单独验证 INFECTED |
| KEK 生产配置 | 待确认：仓库内无法验证生产是否设置、是否双活一致、是否离线备份 |
| 浏览器视觉验收 | 未在本次执行：预览水印、窄屏、批量页需人工浏览器确认 |
| 测试库隔离 | 尚未实现（T-110）：E2E 写入开发库，需手工清理 |
| 前端构建警告 | chunk >500kB（Element Plus/ECharts），仅告警，未做代码分割 |
| 加密/扫描限制 | 单 KEK 无轮换；DLP 无 OCR/不扫压缩包；ZIP 不支持续传（详见 ADR 0009、README 已知限制） |

## 7. 结论

P0 基线在本地开发环境与现有 4 节点部署上可用：测试、构建、E2E、健康检查均通过。发布链路与生产密钥属于运维核对项，不影响本次文档交付；在上述“待确认”项闭环前，不应对外宣称“已完成生产验收”。