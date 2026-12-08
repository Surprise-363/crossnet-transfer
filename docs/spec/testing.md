# 测试策略

目标：任何 AI 代理或开发者用一条命令可判断改动是否破坏系统；测试分层、可重复、无手工步骤。

## 1. 测试金字塔

| 层级 | 范围 | 技术 | 命令 | 数量基线 |
|---|---|---|---|---|
| 后端单元 | 存储/JWT（含下载令牌）/下载策略/类型检测/邮件模板记录/通知/超时/邮件重试/任务调度/加密（往返/篡改/错误 KEK/skip）/DLP 规则匹配/ClamAV 协议与响应/处置决策/预览类型白名单与 MIME 规范化 | JUnit 5 + 临时目录 + Mockito + 本地 ServerSocket | `mvn test` | 约 66 |
| 后端集成 | 全流程 + 转审/事件/统计/限制/RBAC/区域/审批流多级/定时任务/旧库迁移 + 批量/ZIP/秒传 + Range 断点续传下载 + 密级/留存清理 + 加密存储/解密下载/crypto-erase/明文兼容 + 病毒扫描/DLP（mock ClamAV、DLP 阻断与放行、正则测试接口）+ 在线预览（加密文本解密、收发双方、403/415/purge/meta/审计） | Spring Boot + MockMvc + H2(MySQL 模式，独立库隔离) | `mvn test` | 约 45 |
| 前端单元 | 格式化/下载策略/事件映射/上传器/下载器（Range 续传）/状态标签/useZones/useSecurityLevels/审批流页/定时任务页/批量页/密级管理页/DLP 规则页（CRUD+正则测试）/预览 MIME 判断/PreviewDialog（文本/图片/水印/错误/revoke） | Vitest + jsdom + Vue Test Utils | `npm test` | 49 |
| 端到端 | 真实 MySQL + 真实 HTTP 多账号全流程 + 转审/事件/统计/类型/限制/邮件模板 + Range 下载/批量 ZIP/秒传 + 密级/留存 + 加密标记/配置目录 + 病毒扫描 SKIPPED/DLP 命中与规则库 + 在线预览（文本 200/内容一致、meta supported、无关用户 403、不支持类型 415） | Node 原生 fetch | `node scripts/e2e-test.mjs` | 94 断言 |

后端合计 111 项测试全绿；前端 49 项全绿；E2E 94 项断言全绿。

## 2. 一键命令

```powershell
# 仅单元/集成（无需 MySQL，H2 内存库）
npm run test

# 构建 + 单测 + E2E（需后端 8080 已启动、MySQL 可用）
powershell -ExecutionPolicy Bypass -File scripts/verify-all.ps1

# 跳过构建 / 跳过测试
powershell -ExecutionPolicy Bypass -File scripts/verify-all.ps1 -SkipBuild
powershell -ExecutionPolicy Bypass -File scripts/verify-all.ps1 -SkipTests
```

E2E 会在开发库创建 `E2E` 前缀任务/批次与审计，清理：

```bash
ssh root@192.168.113.101 'set -a; . /root/mysql-root.env; set +a; docker exec -i mysql84 mysql -uroot -p"$MYSQL_ROOT_PASSWORD" crossnet_transfer' < scripts/cleanup-e2e.sql
```

## 3. H2 测试配置

`backend/src/test/resources/application-test.yml`：
- URL：`jdbc:h2:mem:crossnet_test;MODE=MySQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=USER,SIZE,ACTION,ROLE,PASSWORD`
- Hibernate `create-drop`，DataSeeder 自动创建演示账号。
- 存储目录由测试用临时目录注入，不污染 `storage/`。
- 已验证 MySQL 专有 `INSERT IGNORE` 与 `NOW(6)` 在 MySQL 模式下可运行。

## 4. 新增测试约定

- 修 bug 必须先有能复现的最小测试（红），再修复（绿）。
- 后端业务流程改动：更新 `TransferFlowIntegrationTest` 或新增断言；纯算法/文件操作进 `StorageServiceTest`。
- 前端断点续传逻辑改动：必须覆盖 `uploader.test.js` 的续传/完成/大小不符三种路径。
- 下载器改动：必须覆盖 `downloader.test.js` 的 Range 分块/断点续传/SHA 不符/令牌失败/内存上限路径。
- 批量与秒传改动：`BatchFlowIntegrationTest` 覆盖创建→上传→提交→审批→接收→ZIP 与秒传；Range 下载由 `DownloadResumeIntegrationTest` 覆盖；E2E 另做真实 MySQL 校验。
- 密级与留存改动：`SecurityLevelRetentionIntegrationTest` 覆盖密级 CRUD/删除保护、默认密级与按密级选流程、显式 expireDays 覆盖留存、`retention-cleanup` 清理（直接置 expireAt 为过去并调用 `RetentionCleanupService.purgeDue()`）、清理后下载 403、事件/审计、批量子任务继承；前端 `useSecurityLevels.test.js` 与 `AdminSecurityLevelsView.test.js` 覆盖默认密级、标签与 CRUD 页。
- 加密改动：`CryptoServiceTest` 覆盖加解密往返、篡改密文 GCM 失败、错误 KEK、skip 读取、空文件、decryptTo/decryptToTemp；`CryptoStorageIntegrationTest`（显式 `app.crypto.enabled=true` + 固定 KEK）覆盖落盘密文、详情 `encrypted=true`、旧下载/令牌 Range/批量 ZIP 解密、秒传复制密文、purge 后 iv/wrappedKey 清空且下载 403、配置目录不含 KEK；`PlaintextLegacyIntegrationTest`（`app.crypto.enabled=false`）覆盖关闭加密的明文路径与 `secureDelete` 历史明文覆写审计。
- 病毒扫描/DLP 改动：`DlpServiceTest` 覆盖单规则命中、多规则汇总、非法正则跳过、摘要不含原文、二进制类型跳过、关闭时 SKIPPED；`ClamAvScannerTest` 用本地 `ServerSocket` 模拟 clamd 返回 `stream: OK` / `<签名> FOUND`，并覆盖禁用、连接失败与响应解析；`ScanPolicyTest` 覆盖 WARN/BLOCK 处置决策；`ScanDlpIntegrationTest`（`@TestConfiguration @Primary` mock VirusScanner + 独立 H2 库 + 临时存储）覆盖默认 SKIPPED、DLP HIT 放行且加密仍生效、DLP BLOCK 400+清理+事件/审计、mock INFECTED 的 WARN/BLOCK、正则测试接口与 403。前端 `AdminDlpRulesView.test.js` 覆盖列表渲染、新建调用与测试接口。
- 病毒扫描默认关闭，e2e 断言 `virusScanStatus=SKIPPED`；不要在 e2e 依赖真实 clamd。扫描在加密前执行，断言密文不含明文特征即可验证顺序。
- 在线预览改动：`PreviewServiceTest` 覆盖类型白名单（PDF/位图/text/*）与 MIME 规范化；`PreviewIntegrationTest`（显式开启加密 + 独立 H2 库）覆盖加密文本经解密预览、发送人/接收人、无关用户 403、purge 后 403、不支持类型 415、meta supported 与“预览文件”审计；前端 `PreviewDialog.test.js` 覆盖文本/图片/PDF、水印文案、415/413 错误消息与关闭 revoke，`preview.test.js` 覆盖 MIME 判断。e2e 覆盖文本预览 200/内容一致、meta、403、415。
- API 行为变化：同步 `docs/spec/api.md` 与 `scripts/e2e-test.mjs`。
- 测试不得依赖执行顺序；不得写入真实 `storage/`；不得依赖手工数据。

## 5. CI

`.github/workflows/ci.yml` 三作业：
1. `backend-test`：JDK 21，`mvn test`（H2）。
2. `frontend-test`：Node 22，`npm ci`、`npm test`、`npm run build`。
3. `e2e`：GitHub Actions MySQL 8.4 服务 + 打包后端 jar + 启动 + `node scripts/e2e-test.mjs`。

## 6. 已知测试相关坑

- Windows 下 `StorageService.safeFileName` 不得先调用 `Paths.get` 再清洗：含 `:` 会抛 `InvalidPathException`（单测已覆盖，运行时改为先按分隔符截取再清洗）。
- 集成测试使用 H2，保留 `NON_KEYWORDS` 以兼容 MySQL 表字段名（size/action/role/password）。
- 前端测试模拟 `uploadApi` / `batchApi`；不要发真实请求。
- 测试 profile 默认 `app.transfer.default-max-downloads=1`，用于覆盖下载次数限制；前端 E2E 通过创建参数显式设置。
- Tika 检测基于内容，测试文件用文本内容即可得到具体 MIME（不依赖扩展名）。
- 邮件默认关闭：集成测试断言模板已初始化且发送记录为 0；发送/失败/重发逻辑用 Mockito 单测覆盖。
- 超时提醒通过 `ApprovalTimeoutService.scanOverdue()` 直接调用测试，避免依赖定时器。
- E2E 依赖演示账号，仅在 `sys_user` 为空时由 DataSeeder 创建，重装库后自动恢复。
- E2E 依赖 INNER/OUTER 的区域网段不重叠（INNER=`192.168.113.0/24`、OUTER=`192.168.3.0/24`）；若在演示环境手工加过重叠网段，需先恢复否则通道断言失败。
- MockMvc 测流式响应（`StreamingResponseBody`）需 `asyncDispatch`；异步派发会重走过滤器链，`JwtAuthFilter` 已对 async 派发重新认证（`shouldNotFilterAsyncDispatch=false`）。
- E2E 的 ZIP 断言用内置最小解析器（deflate/store），不引入第三方依赖。
- 断点续传下载计数只在 start +1：断言 `downloadCount` 时不要按 Range 请求次数计算。
- 密级/留存测试依赖内置密级种子（SecurityLevelInitializer，@Order(15)）先于 DataSeeder 执行；测试库中 B 的默认留存 90 天，显式 expireDays 会覆盖它。
- 留存清理集成测试使用独立 H2 库 `crossnet_level_test` 与临时存储目录，直接调用 `RetentionCleanupService.purgeDue()`，不依赖调度器定时触发。
- E2E 中密级管理会创建并删除 `E2E_LEVEL_*` 自定义密级；内置密级删除被拒，普通用户访问 `/admin/security-levels` 被拒。
- 测试 profile 默认 `app.crypto.enabled=false`，既有集成测试保持明文兼容路径；加密相关测试通过 `@DynamicPropertySource` 显式开启并注入固定 KEK，避免依赖开发默认 KEK。
- 加密测试断言密文不含明文特征字节、Range 前 1MB 与整文件一致；不要断言密文大小等于明文大小（密文含 header/帧长度/tag 开销）。
- DLP 只抽取文本/文档类型：集成测试上传文本内容（如含手机号）才能得到 HIT；随机二进制为 `application/octet-stream` → SKIPPED，不要据此断言 CLEAN。
- 扫描拦截路径依赖 `UploadService.complete` 的 TransactionTemplate 提交后抛错：若把 400 改为事务内抛出，`uploadStatus/扫描结论/事件/审计` 会被回滚，集成测试会失败。
- DLP 阻断测试使用专属号码段（如 `199XXXXXXXX`）与唯一规则名，避免污染其它用例；`app.scan.action` 测试后必须恢复 WARN。
- 预览接口直接同步写 `HttpServletResponse`（不返回 `StreamingResponseBody`）：MockMvc 无需 `asyncDispatch`；所有拒绝（403/413/415）必须在写响应头之前抛出，否则状态码已提交无法改为 JSON。
- 预览文本断言按 UTF-8 解码；e2e 预览文本不要包含身份证/银行卡/手机号模式，否则 DLP 可能命中（虽默认 WARN 放行，但会改变证据断言）。
- 预览 `Content-Length` 对文本是截断后的字节数（>200KB 时小于 `fileSize`），对图片/PDF 才等于明文 `fileSize`；加密任务不要用密文大小断言。
- `TaskDetailDrawer` 现已挂载 `PreviewDialog`（内部使用 Pinia `useAuthStore`）：任何直接 mount 该抽屉的组件测试（如 `BatchesView.test.js`）必须安装 `createPinia()`，否则报 no active Pinia。