# 0009 B1b 静态加密：实现结论与遗留待办

状态：已接受，主体已实现（T-113，提交 `3a0af4a`）；下列“遗留待办”为未完成项，不是已交付能力
关联：`docs/decisions/0005`；`AGENTS.md` 不变量 25；代码 `CryptoService`、`UploadService`、`StorageService`

## 背景

B1a 的 `secure_delete` 只是标志位，到期仍为普通删除，磁盘/快照/备份可能残留明文。B1b 目标：文件落盘即加密、下载透明解密、到期以销毁密钥实现不可恢复，同时不破坏 Range 下载、批量 ZIP、秒传、预览与留存清理。

## 决策（已实现）

1. **AES-256-GCM，每文件随机 DEK + KEK 包裹**。DEK 32 字节、文件 IV 12 字节；`wrapped_key=Base64(wrapIv||wrappedDek)` 存库，`encryption_iv` 存文件 IV，`key_version` 记录版本。KEK 仅来自环境变量 `app.crypto.kek`（Base64 32 字节），不落库、不进配置目录、不进 DTO/日志。
2. **1MiB 分帧容器**。格式为 header（magic `CNF1`、帧大小、明文长度）+ 若干 `ctLen||ciphertext+tag` 帧；帧 nonce 由文件 IV 与帧序号推导，AAD 绑定 header 与帧序号。原因：GCM 单帧解密必须整体缓冲，分帧让内存有界。
3. **上传即加密，摆渡不重加密，下载透明解密**。管线顺序 SHA-256 → Tika → 病毒扫描 → DLP → 加密；明文 `payload.bin` 删除，隔离区/接收区只留密文。旧 `GET /download`、令牌 Range、批量 ZIP、预览均经解密流，`fileSize`/`Content-Length`/SHA-256 按明文。
4. **Range 从头解密并丢弃 skip 字节**。不做密文随机访问，避免帧边界与 tag 校验被绕过；代价是 CPU 随分段数增长。
5. **清理即 crypto-erase**。到期删除密文并清空 `wrapped_key/encryptionIv`；`encrypted=true` 且 `wrapped_key` 为空表示已销毁，禁止解密。
6. **配置只暴露开关与版本**。`app.crypto.enabled`（默认 true）、`app.crypto.key-version`（默认 1）可经管理端修改；KEK 不可读、不可写。关闭开关只影响新上传，历史密文仍按任务 `encrypted` 解密。

## 备选方案

- 单文件整体 GCM：大文件堆内存不可控，否决。
- 每块独立密钥：密钥数量与元数据膨胀，否决。
- 用数据库/KMS 存 KEK：当前部署无 KMS，且引入新的高可用依赖；留作后续（见待办）。
- 依赖磁盘加密（LUKS）：无法覆盖备份/快照与按文件 crypto-erase，否决。

## 后果与边界

- 密文体积略大于明文（header + 帧长度 + tag），但 API 暴露的大小仍是明文。
- 容器为自定义格式，外部工具不能直接解密，必须经本服务。
- crypto-erase 只保证本服务存储的密文不可解；**备份、快照、NFS 历史副本是否仍含密文/旧密钥不在本实现保证内**。
- 测试 profile 默认关闭加密，加密路径由 `CryptoServiceTest`（7 项）与 `CryptoStorageIntegrationTest` 显式开启覆盖；开发未配置 KEK 时用 `SHA-256(JWT secret + ":crypto-kek")` 派生并 WARN，生产禁止依赖。
- 解密行为沿用下载/预览审计，没有独立的“密钥使用”审计流。

## 遗留待办（未实现）

| 项 | 说明 | 优先级 | 状态 |
|---|---|---|---|
| KEK 轮换 / 多版本 | 当前 `key_version` 只记录，不支持用旧 KEK 解密历史文件；轮换前只能离线迁移 | P1 | todo |
| KEK 备份与恢复演练 | 丢失 KEK 即历史文件永久不可解；备份是否已落地、是否演练过恢复，仓库内无法验证 | P1 | 待确认（运维） |
| KMS/HSM 托管 | KEK 目前仅环境变量，无双人控制、无自动轮换 | P2 | todo |
| 历史文件重加密任务 | 从单 KEK 迁移到多版本/新 KEK 需要批量重加密作业 | P2 | todo |
| 双活 KEK 一致性检查 | BE1/BE2 必须同一 KEK，当前靠部署约定，无启动自检或健康检查项 | P2 | todo |
| 密钥使用审计 | 按文件记录解密主体/时间/用途（下载/预览/扫描） | P3 | todo |
| 大文件 Range 性能 | 每次分段从文件头解密，可考虑按帧索引或分块缓存 | P3 | todo |

> 结论：B1b 的加密、透明解密与 crypto-erase 已完成并有自动化验证；上表是运维与密钥生命周期层面的剩余工作。任何“已安全擦除”的对外表述都必须限定为“crypto-erase（销毁本服务密钥）”，不得延伸为物理介质擦除。