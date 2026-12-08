# 0006 网络区域、IP 通道与可信代理

状态：已接受（已实现，T-021）
关联：`AGENTS.md` 不变量 3/18/19；`docs/spec/product.md` FR-3/FR-30/FR-31；代码 `ZoneService`、`ClientIpResolver`、`IpUtil`、`ChannelController`

## 背景

跨网系统必须按“来源网络”限制可发起方向，否则内网用户可冒充外网提交。早期实现把区域绑定在账号上，同一账号换网段后权限错乱。反向代理（nginx）引入 `X-Forwarded-For`，若直接采信可伪造来源 IP 绕过区域与下载限制。区域网段也可能重叠（多网卡、迁移期并存），不能假设一对一。

## 决策

1. **区域数据化，CIDR 可重叠**。`sys_zone` 保存 `ip_ranges` / `exclude_ranges`（逗号或换行分隔，支持 CIDR），按“命中 include 且不命中 exclude 且启用”解析，允许一个 IP 同时属于多个区域。内置种子为 `INNER=192.168.113.0/24`、`OUTER=192.168.3.0/24`；代码不写死任何区域 code。若部署需要“A/B/C 区”命名，应在管理端创建区域并配置网段，而不是改代码。
2. **通道 = 有序区域对（src→dst，src≠dst）**。`GET /api/channels` 返回当前 IP 所属区域与可发起通道；创建任务、批量创建与下载校验共用 `ZoneService.resolveZonesByIp`，禁止另写一套解析。
3. **源区域取自登录 IP，不取账号区域**。创建时若 IP 不在任何区域→400；命中单区域可自动采用，命中多区域且未传 `srcZoneCode`→400「请选择传输通道」；传入值必须属于解析结果。目标区域必须启用、≠源，且等于接收人账号区域。
4. **登录不受 IP 限制，下载受目标区域限制**。仅“发起/下载”按 IP 判定：下载者当前 IP 解析结果必须包含任务 `receiverZone`，否则 403「当前 IP 不属于目标区域」；`permissions.canDownload` 与 `DownloadPolicy` 必须同源。
5. **XFF 只在可信代理后采信第一跳**。`ClientIpResolver` 仅当 `remoteAddr` 命中 `app.security.trusted-proxies`（默认 `127.0.0.1/32,192.168.113.103/32,192.168.113.104/32`）才读取 `X-Forwarded-For` 第一个值；否则用 `remoteAddr`。nginx 边缘必须用 `proxy_set_header X-Forwarded-For $remote_addr;` 覆盖而非追加。
6. **重叠区域返回多通道**。前端展示“当前 IP 所属区域 + 通道下拉”，由用户显式选择；无通道时禁用创建并提示。

## 备选方案

- 账号绑定区域：实现简单，但账号换网段即失效，且无法表达“同一人从不同区发起”，否决。
- 只信 `X-Real-IP` 或直接读 XFF：可被客户端伪造，否决。
- 固定 A/B/C 三个区域枚举：不可配置、无法适配客户网段，否决。
- 区域不允许重叠：迁移期/多网卡场景不可用，否决；代价是创建时必须显式选通道。

## 后果

- 区域/通道配置错误会直接导致“看不到通道”或“下载 403”，排障先查 `GET /api/channels` 与区域 CIDR。
- E2E 直连后端（`remoteAddr=127.0.0.1` 属可信代理）用 per-user `X-Forwarded-For` 模拟内/外网；生产必须保证 nginx 覆盖 XFF，否则所有用户被解析成同一区域。
- 可信代理列表本身是安全边界：新增反代/LB 必须同步 `app.security.trusted-proxies`，否则真实客户端 IP 全部变成代理 IP。
- 部署若使用 A/B/C 三区，属于配置数据，不改代码；仓库内种子只有 INNER/OUTER（待确认客户的最终区域命名与网段）。