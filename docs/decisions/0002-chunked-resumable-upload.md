# ADR-0002：分片断点续传协议与幂等落盘

- 状态：已接受（2026-12-02）
- 影响范围：UploadService、StorageService、chunk_record、前端 ChunkUploader

## 背景

跨网场景文件较大、链路不稳定，必须支持中断续传；同时需要保证传输完整性，避免坏文件进入审批。

## 决策

1. 创建任务时即固定 `fileSize`、`fileSha256`、`chunkSize`（默认 5MB，可设 1-32MB）。
2. 协议：
   - `POST /upload/init` 返回服务端分片参数与已上传分片；
   - `POST /upload/chunks/{index}` multipart 上传单个分片；
   - `POST /upload/complete` 按序合并并计算 SHA-256。
3. 分片元数据落库 `chunk_record(task_id, chunk_index)`，唯一键保证幂等；写入使用原生 `INSERT IGNORE`，避免捕获完整性异常污染事务。
4. init 时对账：数据库有记录但文件缺失/尺寸不符的分片会被清除，客户端重传。
5. 分片接口使用 `POST`，规避 Tomcat 对 `PUT` multipart 的兼容性问题。
6. 合片先写临时文件，校验总大小后原子替换；哈希不一致删除合并产物并保留分片以便重试。

## 后果

- 优点：可续传、可重试、可校验；分片小，失败重传成本低。
- 代价：服务端需维护分片记录与临时目录；需要定期清理（见 T-102）。
- 安全：分片大小与序号强校验，文件名清洗，防止路径穿越。