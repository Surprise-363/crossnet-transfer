# 跨网文件传输系统（Crossnet Transfer）

面向双网隔离场景的企业文件交换平台：分片断点续传、可配置审批流、IP 区域通道、安全检测、双门户管理与自动化发布。

- 后端：Spring Boot 3.5.3 / Java 21（本机开发可用 JDK 21，构建 target 21）
- 前端：Vue 3 + Element Plus + Vite + ECharts
- 数据库：MySQL 8.4
- CI/CD：Jenkins（SCM 轮询）+ nginx 双前端 + 双后端

## 功能概览

**用户端（`/`）**
- 工作台、我的传输、审批工作台（待办/已办/我发起）、接收箱
- 分片上传 + 断点续传 + SHA-256 完整性校验
- 文件静态加密（AES-256-GCM，每文件随机密钥）与下载透明解密
- 下载有效期、次数限制、目标区域 IP 校验
- 批量传输（父/子任务、ZIP 打包）、同安全域秒传、数据密级与到期留存清理
- 在线预览（PDF/图片/文本）+ 动态水印（显示名 + 预览时间 + 禁止外传）
- 审批转审、超时提醒、任务事件时间轴、安全证据卡（含加密状态）

**管理端（`/admin`，ADMIN）**
- 系统信息、系统配置（运行时生效）
- 用户、角色（权限点）、区域（CIDR）、密级、审批流、定时任务
- DLP 规则库（正则 + 在线测试）、病毒扫描结论查看
- 邮件模板与发送记录（失败自动重试/人工重发）
- 统计看板、审计日志

**安全与管控**
- 高危扩展名拦截 + Tika 真实类型识别
- ClamAV 病毒扫描（默认关闭 → SKIPPED，可配置告警/阻断）
- DLP 正则规则库（默认告警、可配置阻断；摘要不回显原文）
- 密级体系（A/B/C/D）贯穿任务、审批流选择与留存期限
- IP 驱动区域：区域配置 CIDR（可重叠），通道为有序区域对（src→dst）
- 下载必须满足：当前 IP 解析到任务目标区域
- 反代 XFF 防伪造（nginx 边缘覆盖 + 后端可信代理解析）
- 文件静态加密（AES-256-GCM + KEK 包裹 DEK）；到期清理销毁密钥（crypto-erase）
- 在线预览按任务权限控制（不消耗下载次数、写“预览文件”审计），加密文件仅解密到内存/响应流
- 全链路审计与任务事件

## 快速开始（本地开发）

前置：JDK 21、Node 18+、Maven、MySQL（可用虚拟机）。

```powershell
# 1) 本地 JDK 配置（项目级，不改系统全局）
copy jdk-config.sample.cmd jdk-config.cmd
# 编辑 jdk-config.cmd 填写 JDK21 路径

# 2) 数据库配置
copy db-config.sample.cmd db-config.cmd
# 填写 MySQL 地址/账号/密码；首次执行 sql/init.sql 建库

# 3) 启动
start-backend.cmd
start-frontend.cmd
```

访问 http://localhost:5173 。

演示账号（首次启动自动创建）：

| 角色 | 账号 | 密码 |
|---|---|---|
| 管理员 | admin | admin123 |
| 审批员 | approver | approver123 |
| 内网用户 | alice | alice123 |
| 外网用户 | bob / carol | bob123 / carol123 |

## 测试

```powershell
npm test                                   # 后端 111 + 前端 49 单测/集成测试
node scripts/e2e-test.mjs                  # 端到端 94 项断言（需后端运行）
powershell -File scripts/verify-all.ps1    # 单测 + 构建 + E2E 全量门禁
```

后端测试使用 H2（MySQL 兼容模式），无需外部数据库。

## 部署拓扑

```
用户 → nginx FE1(.103) / FE2(.104) 静态资源 + /api 反代
                └─ upstream → BE1(.105):8080 / BE2(.106):8080
BE1/BE2 → MySQL(.101)；BE1 通过 NFS 共享存储给 BE2
Jenkins(.102) → 构建并 ssh/scp 发布到 FE1/FE2 + BE1/BE2
```

关键点：双活后端必须共享存储（NFS）；nginx 需 `httpd_can_network_connect` 且覆盖 `X-Forwarded-For` 防伪造。详见 [部署文档](docs/spec/deployment.md)。

## 自动化发布

- 代码托管：GitHub
- Jenkins Job `crossnet-transfer`：每分钟轮询 SCM，发现新提交自动构建
- 流水线：构建后端/前端 → 部署到 4 台 VM → 健康检查（见 [Jenkinsfile](Jenkinsfile) 与 `deploy/`）
- Jenkins 容器直连 GitHub 受限时，SCM 使用 ghfast 代理源（见部署文档）

```text
git push origin main  →  ≤1 分钟 → Jenkins 构建 → 自动发布 4 台节点
```

## 目录结构

```
backend/        Spring Boot 后端（controller/service/entity/repository/security/dto）
frontend/       Vue3 前端（用户端 + 管理端双门户）
deploy/         部署脚本与 nginx 配置
scripts/        E2E、验证、清理、后端构建/测试包装
docs/spec/      产品/架构/API/数据模型/测试/部署规格
docs/decisions/ 架构决策记录（ADR）
docs/tasks/     任务板
sql/            建库脚本
tools/          本地 Maven（gitignore）
```

## 文档索引

- [产品规格](docs/spec/product.md)
- [P0 范围与验收](docs/spec/P0.md)
- [架构设计](docs/spec/architecture.md)
- [API 契约](docs/spec/api.md)
- [数据模型与状态机](docs/spec/data-model.md)
- [测试策略](docs/spec/testing.md)
- [部署与发布](docs/spec/deployment.md)
- [AI 开发契约（AGENTS）](AGENTS.md)
- [AI-native 开发闭环](docs/AI_NATIVE.md)
- [架构决策记录（ADR）](docs/adr/README.md)
- [任务表](docs/tasks/P0.md)
- [验证记录](docs/verification.md)

## 配置要点

- `JWT_SECRET`：生产必须替换默认值
- `MAIL_ENABLED=true` + SMTP 配置后才会发信/自动重试
- 区域 `ip_ranges` 使用 CIDR，可配置 `exclude_ranges`；`app.security.trusted-proxies` 控制可信 XFF 来源
- 运行时配置可在管理端「系统配置」修改，无需重启

## 已知限制

- 单服务双端模拟跨网摆渡；真实双节点中继待实现
- 会签 `signType=ALL` 暂按或签（ANY）处理
- ClamAV 默认关闭，需在 BE 节点部署 clamd 并开启；DLP 无 OCR、不扫描压缩包内嵌套文件，二进制类型为 SKIPPED
- 在线预览仅支持 PDF/常见图片/纯文本，Office 文档不做转换（需下载后查看）；单文件上限 20MB（`app.preview.max-bytes`），文本只显示前 200KB；水印为客户端 DOM 叠加（显示名 + 预览时间 + 禁止外传），可被开发者工具移除，不是防篡改/防截屏
- 加密仅支持单 KEK：生产必须设置并备份 `app.crypto.kek`，丢失将无法解密历史文件；Range 解密需从文件头开始（有性能损耗）
- 历史明文文件到期清理为随机覆写（legacy overwrite），不等同物理安全擦除

## License

Internal use only.