# AI-Native 开发闭环

本文说明本仓库如何由 AI 代理与人类协作完成“需求 → 规格 → 实现 → 验证 → 交付”，以及工具链、人工介入点、产物与边界。与 `AGENTS.md` 冲突时以 `AGENTS.md` 为准。

## 1. 基本原则

1. **仓库是唯一事实源**：口头结论必须落成 `docs/spec`、ADR、任务板或验证记录，否则视为不存在。
2. **规格先行**：行为变化先改规格；不可逆决策先写 ADR；禁止“先写完再补文档”。
3. **可执行验收**：每个任务必须有命令或页面路径可复现；不接受“看起来正常”。
4. **最小改动**：只做任务范围内的事，不顺手重构；不修改与任务无关的格式化。
5. **证据优先**：报告里区分“已运行验证”“仅代码审阅”“待确认”，禁止编造测试数字。
6. **安全默认**：不读取、不提交、不回显密钥、口令、证书、生产数据。

## 2. 闭环（7 步）

| 步骤 | 输入 | 动作 | 产物 / 出口条件 |
|---|---|---|---|
| 1 领取 | 用户需求 / 缺陷 | 在 `docs/tasks/P0.md`（或 backlog）建条目，写验收方式 | 任务状态 `doing`，范围明确 |
| 2 规格 | 任务 | 改 `docs/spec/*`；跨模块/不可逆决策写 `docs/adr/NNNN-*.md` | 规格与 ADR 评审通过（人工确认点） |
| 3 测试先行 | 规格 | 后端 JUnit/MockMvc、前端 Vitest 先写失败用例 | 能复现问题或描述新行为 |
| 4 实现 | 测试 | 最小实现；遵守 `AGENTS.md` 不变量与编码规范 | 本地测试转绿 |
| 5 验证 | 实现 | 跑分层验证：单测 → 构建 → E2E → 部署探测 | `docs/verification.md` 记录命令与结果 |
| 6 文档回写 | 验证结果 | 更新任务状态、API/数据模型、已知坑 | 文档与代码一致 |
| 7 提交交付 | 全部产物 | 只暂存相关文件；提交信息写“为什么”；推送后观察 CI/Jenkins | commit + CI 结果 + 发布记录 |

### 验证门禁（由弱到强）

```powershell
# 1) 后端单元/集成（H2，无需 MySQL）
scripts\test-backend.cmd

# 2) 前端单元（Vitest）
npm --prefix frontend test

# 3) 构建
scripts\build-backend.cmd
npm --prefix frontend run build

# 4) 端到端（需本地后端 :8080 + MySQL）
node scripts/e2e-test.mjs

# 5) 一键（构建 + 单测 + E2E）
powershell -ExecutionPolicy Bypass -File scripts/verify-all.ps1
```

当前基线（2026-12-08 实测，详见 `docs/verification.md`）：后端 111 项、前端 49 项、E2E 94 项断言全绿。

## 3. 工具链

| 环节 | 工具 | 说明 |
|---|---|---|
| 编码代理 | Qoder / 支持仓库读写与终端的 AI 代理 | 通过 `AGENTS.md` 获取约束；不依赖聊天记忆 |
| 后端 | JDK 21（target 21）、Maven 3.9.9（`tools/`，已 gitignore） | `start-backend.cmd` 读取 `jdk-config.cmd` 与 `db-config.cmd` |
| 前端 | Node 18+（实测 24）、Vite 6、Vue 3、Element Plus、Vitest | 开发端口 5173，`/api` 代理到 8080 |
| 数据 | MySQL 8.4（VM `.101`）；测试用 H2 MySQL 模式 | 测试不依赖外部库；E2E 依赖真实库 |
| E2E | Node 原生 fetch（`scripts/e2e-test.mjs`） | 多账号、用 XFF 模拟区域 |
| CI | GitHub Actions（`.github/workflows/ci.yml`） | 后端测试、前端测试+构建、MySQL E2E |
| 发布 | Jenkins（SCM 轮询）+ `deploy/*.sh` + nginx/systemd | 见 `docs/spec/deployment.md` |
| 环境 | VMware CentOS7：FE1/2、BE1/2、MySQL、Jenkins | NFS 共享存储；详见部署规格 |

## 4. 人工介入点

以下事项 AI 不得自行决定或代替执行：

1. **范围与优先级**：是否做、做到哪一期、是否接受“已知限制”。
2. **不可逆决策**：数据模型破坏性变更、加密/密钥方案、协议与部署形态（需人类确认 ADR）。
3. **生产凭据**：数据库口令、`JWT_SECRET`、`CRYPTO_KEK`、证书、SSH 私钥——由人类注入环境变量或密钥系统，AI 不读取、不写入仓库。
4. **生产发布与回滚**：发布窗口、灰度/回滚判断；AI 可准备脚本与检查单，不代替审批。
5. **安全事件定性**：DLP/病毒命中如何处置、是否上报，需安全负责人确认。
6. **真实环境联调**：真实双节点/网闸、KMS/HSM、客户网段与区域命名（当前种子为 INNER/OUTER，A/B/C 命名属待确认）。
7. **视觉与交互验收**：关键页面需人类在浏览器确认（窄屏、水印、预览）。

## 5. 产物地图

| 产物 | 路径 | 作用 |
|---|---|---|
| 协作契约 | `AGENTS.md` | 入口、不变量、命令、坑、DoD |
| 产品/架构/接口/数据/测试/部署 | `docs/spec/*.md` | 行为与契约的权威描述 |
| P0 范围与验收 | `docs/spec/P0.md` | 本期范围、场景、验收索引 |
| 决策记录 | `docs/adr/*.md`、`docs/decisions/*.md` | 不可逆决策与取舍 |
| 任务板 | `docs/tasks/P0.md`、`docs/tasks/backlog.md` | 状态、验收、证据 |
| 验证记录 | `docs/verification.md` | 命令、结果、已知边界 |
| 自动化验收 | `scripts/e2e-test.mjs`、`scripts/verify-all.ps1` | 可重复门禁 |
| 发布 | `Jenkinsfile`、`deploy/` | 构建、部署、健康检查 |

## 6. 边界（明确不做）

- 不修改 `db-config.cmd`、`jdk-config.cmd`、`storage/`、日志与构建产物；不提交密钥/证书/生产数据。
- 不绕过测试或 CI；不删除失败用例来“变绿”；不把 `SKIPPED` 说成“已检测通过”。
- 不宣称未实现的能力：真实双节点中继、会签 ALL、物理安全擦除、服务端防截屏、Office 在线转换均为范围外或已知限制。
- 不在仓库内记录生产 IP 口令、KEK、数据库连接串中的敏感值；部署参数通过环境变量/凭据系统注入。
- 不自动推送/强制推送未经确认的分支；不修改远端历史。

## 7. 交接模板（给下一个代理/人）

```text
目标：<一句话>
当前状态：<已完成/未完成，关联任务 ID 与 commit>
已核实：<命令 + 结果，链接 docs/verification.md>
约束：<不可违反的不变量/ADR>
未决：<待确认项与需要谁决策>
下一步：<最小可执行动作>
```

## 8. 度量与体检

- 每次交付检查：后端/前端测试数、E2E 断言数、构建是否通过、部署健康检查是否 401/200。
- 文档一致性：`AGENTS.md` 不变量数量与实现同步；ADR 状态与代码一致；任务板无“done 但无验证证据”的条目。
- 债务可见：已知限制写入 README/规格，不隐藏在聊天记录里。