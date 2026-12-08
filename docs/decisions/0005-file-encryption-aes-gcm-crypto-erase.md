# 0005 文件静态加密（AES-256-GCM + KEK 包裹 DEK）与 crypto-erase

状态：已接受（B1b）

## 背景

B1a 的 `secure_delete` 只是密级标志，到期清理仍是普通 `unlink`：磁盘/快照/备份上的明文可能残留，无法声称“安全擦除”。需求要求实现文件静态加密，并以销毁密钥作为到期清理的不可恢复手段（crypto-erase），同时不破坏 A 期（Range 下载、批量 ZIP、秒传）与 B1a（密级/留存清理）。

## 决策

1. **每文件 DEK + KEK 包裹**。每个文件生成随机 32 字节 DEK 与随机 12 字节文件 IV；DEK 由 KEK 以 AES-GCM 包裹（随机 wrapIv），`wrapped_key=Base64(wrapIv||wrappedDek)` 存 `transfer_task`，`encryption_iv` 存文件 IV，`key_version` 记录版本。KEK 只来自环境变量 `app.crypto.kek`（Base64 32 字节），不落库、不出现在系统配置目录、不写日志；未配置时使用 `SHA-256(JWT secret + ":crypto-kek")` 派生开发默认 KEK 并 WARN。
   原因：KEK 单点保管便于轮换与一致解密；每文件 DEK 让 crypto-erase 只需清空 `wrapped_key`，且同一文件在多任务间的密文副本互不影响。

2. **密文容器采用 1MiB 分帧 GCM**。文件格式：`header(magic CNF1, frameSize, plainSize)` + 若干 `ctLen + ciphertext+tag` 帧；帧 nonce = 文件 IV 与帧序号异或，AAD = header + 帧序号。原因：SunJCE 的 GCM 解密必须整体缓冲才能校验 tag，单帧文件会随文件大小线性占用堆内存；分帧后加解密内存有界（每帧 1MiB），保持流式下载/ZIP/预览可用。代价是自定义容器格式，且截断/重排由帧 AAD 与帧数校验防护（非标准 GCM 文件）。

3. **上传即加密、摆渡不重加密、下载透明解密**。`UploadService.complete` 在 SHA-256/Tika 通过后加密 `payload.bin → payload.enc` 并删除明文；审批通过直接复制密文到 released；旧 `GET /download`（加密任务）、令牌 `download/content`（含 Range）、批量 ZIP 均由 `CryptoService.openDecryptedStream` 解密，`Content-Length/fileSize/SHA-256` 仍按明文。Range 需从文件头逐帧解密并丢弃 skip 字节（接受性能损耗）。秒传复制密文并复制 `encrypted/encryptionIv/wrappedKey/keyVersion`。
   原因：只在合片后加密一次，避免重复 CPU 开销；以明文元数据保持既有 API/前端语义不变；秒传不重新加密保证同一内容解密密钥一致。

4. **清理语义：加密任务 crypto-erase，历史明文尽力覆写**。到期清理对加密任务删除密文并清空 `encryptionIv/wrappedKey`（`encrypted` 保留为历史标记），此后密文不可解；历史明文任务仅当密级 `secure_delete=true` 时用随机字节覆写后删除，审计标注 `legacy overwrite`（明确不是物理安全擦除）。清理后所有下载入口 403。
   原因：密钥销毁是加密存储下可比拟安全擦除的确定手段；对历史明文不做超出能力的承诺。

5. **配置只暴露开关与版本**。`app.crypto.enabled`（默认 true）与 `app.crypto.key-version`（默认 1）经 `ConfigService` 管理；KEK 不注册进配置目录。关闭开关后新上传走明文兼容路径，历史密文仍可解密下载（解密只看任务 `encrypted`，不看开关）。

## 后果

- 生产必须在双活后端配置同一 `CRYPTO_KEK` 并离线备份；丢失 KEK 将导致全部加密文件永久不可恢复，当前不支持多版本 KEK 轮换（轮换前须离线迁移历史文件）。
- 密文体积略大于明文（header + 每帧 4 字节长度与 16 字节 tag），但 API 暴露的 `fileSize`/`Content-Length` 仍是明文大小。
- Range 下载每个分段都要从文件头解密到 skip 位置，CPU 随分段数线性增长；大文件多段续传比明文慢。
- 测试 profile 默认 `app.crypto.enabled=false` 以保持既有集成测试的明文兼容断言；加密路径由 `CryptoStorageIntegrationTest` 显式开启覆盖。
- `CryptoService.decryptToTemp` 为 B2 扫描与 C 预览预留了解密到临时文件的入口。