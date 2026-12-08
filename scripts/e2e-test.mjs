/**
 * 端到端验收测试（开发/测试库）
 * 前置：后端已启动、演示账号已由 DataSeeder 创建、库中无同名测试数据亦可重复运行。
 * 运行：node scripts/e2e-test.mjs
 * 清理：scripts/cleanup-e2e.sql（会在库中留下 E2E 前缀任务与审计）
 */
import crypto from 'node:crypto'
import zlib from 'node:zlib'

const BASE = process.env.API_BASE || 'http://127.0.0.1:8080/api'
let passed = 0
let failed = 0

// 直连后端时 remoteAddr=127.0.0.1 在可信代理内，故 X-Forwarded-For 生效。
// 内网账号 alice/approver/admin 用 192.168.113.5x，外网账号 bob/carol 用 192.168.3.5x。
const IP_BY_USERNAME = {
  alice: '192.168.113.50',
  approver: '192.168.113.51',
  admin: '192.168.113.52',
  bob: '192.168.3.50',
  carol: '192.168.3.51'
}
const tokenIp = new Map()

function check(name, cond, extra = '') {
  if (cond) {
    passed++
    console.log(`PASS  ${name}`)
  } else {
    failed++
    console.log(`FAIL  ${name} ${extra}`)
  }
}

async function api(path, { method = 'GET', token, body, form, ip } = {}) {
  const headers = {}
  if (token) {
    headers.Authorization = `Bearer ${token}`
    const clientIp = ip || tokenIp.get(token)
    if (clientIp) headers['X-Forwarded-For'] = clientIp
  }
  let payload
  if (form) {
    payload = form
  } else if (body !== undefined) {
    headers['Content-Type'] = 'application/json'
    payload = JSON.stringify(body)
  }
  const res = await fetch(`${BASE}${path}`, { method, headers, body: payload })
  const type = res.headers.get('content-type') || ''
  const data = type.includes('application/json') ? await res.json() : Buffer.from(await res.arrayBuffer())
  if (!res.ok) {
    throw new Error(`${method} ${path} -> HTTP ${res.status}: ${JSON.stringify(data)}`)
  }
  if (data && typeof data === 'object' && 'code' in data) {
    if (data.code !== 0) throw new Error(`${path}: ${data.message}`)
    return data.data
  }
  return data
}

async function login(username, password) {
  const result = await api('/auth/login', { method: 'POST', body: { username, password } })
  if (result?.token) tokenIp.set(result.token, IP_BY_USERNAME[username] || '192.168.113.50')
  return result
}

function sha256(buf) {
  return crypto.createHash('sha256').update(buf).digest('hex')
}

async function uploadChunk(taskId, token, buffer, index, chunkSize) {
  const start = index * chunkSize
  const end = Math.min(start + chunkSize, buffer.length)
  const form = new FormData()
  form.append('file', new Blob([buffer.subarray(start, end)]), `${index}.part`)
  return api(`/tasks/${taskId}/upload/chunks/${index}`, { method: 'POST', token, form })
}

async function fullUpload(taskId, token, buffer, chunkSize, { stopAfter } = {}) {
  const total = Math.ceil(buffer.length / chunkSize)
  for (let i = 0; i < total; i++) {
    if (stopAfter !== undefined && i >= stopAfter) break
    await uploadChunk(taskId, token, buffer, i, chunkSize)
  }
  return total
}

/** 原始请求（二进制 / 自定义头），用于 Range 下载与 ZIP 下载。 */
async function rawFetch(path, { token, ip, headers = {} } = {}) {
  const requestHeaders = { ...headers }
  if (token) {
    requestHeaders.Authorization = `Bearer ${token}`
    const clientIp = ip || tokenIp.get(token)
    if (clientIp) requestHeaders['X-Forwarded-For'] = clientIp
  }
  return fetch(`${BASE}${path}`, { headers: requestHeaders })
}

/**
 * 最小 ZIP 解析（兼容 deflate/store）：返回 { 文件名: Buffer }。
 * 仅用于验收断言，避免引入第三方依赖。
 */
function unzip(buffer) {
  const eocdSignature = 0x06054b50
  let eocd = -1
  for (let i = buffer.length - 22; i >= Math.max(0, buffer.length - 65557); i--) {
    if (buffer.readUInt32LE(i) === eocdSignature) {
      eocd = i
      break
    }
  }
  if (eocd < 0) throw new Error('ZIP 缺少中央目录结尾记录')
  const entryCount = buffer.readUInt16LE(eocd + 10)
  let offset = buffer.readUInt32LE(eocd + 16)
  const files = {}
  for (let i = 0; i < entryCount; i++) {
    if (buffer.readUInt32LE(offset) !== 0x02014b50) throw new Error('ZIP 中央目录损坏')
    const method = buffer.readUInt16LE(offset + 10)
    const compressedSize = buffer.readUInt32LE(offset + 20)
    const nameLength = buffer.readUInt16LE(offset + 28)
    const extraLength = buffer.readUInt16LE(offset + 30)
    const commentLength = buffer.readUInt16LE(offset + 32)
    const localOffset = buffer.readUInt32LE(offset + 42)
    const name = buffer.subarray(offset + 46, offset + 46 + nameLength).toString('utf8')
    const localNameLength = buffer.readUInt16LE(localOffset + 26)
    const localExtraLength = buffer.readUInt16LE(localOffset + 28)
    const dataStart = localOffset + 30 + localNameLength + localExtraLength
    const raw = buffer.subarray(dataStart, dataStart + compressedSize)
    files[name] = method === 0 ? Buffer.from(raw) : zlib.inflateRawSync(raw)
    offset += 46 + nameLength + extraLength + commentLength
  }
  return files
}

try {
  // 1. 登录与基础信息
  const alice = await login('alice', 'alice123')
  const approver = await login('approver', 'approver123')
  const bob = await login('bob', 'bob123')
  const carol = await login('carol', 'carol123')
  const admin = await login('admin', 'admin123')
  check('四类账号登录成功', alice.token && approver.token && bob.token && carol.token && admin.token)
  check('alice 属于内网', alice.user.zoneCode === 'INNER')
  check('bob 属于外网', bob.user.zoneCode === 'OUTER')

  // 密级种子：A 公开 30 / B 内部 90 / C 秘密 180 / D 机密 365
  const levels = await api('/security-levels', { token: alice.token })
  check('密级列表包含内置 A-D 与留存天数', levels.length >= 4
    && levels.some((l) => l.code === 'A' && l.retentionDays === 30)
    && levels.some((l) => l.code === 'B' && l.retentionDays === 90)
    && levels.some((l) => l.code === 'D' && l.retentionDays === 365),
  JSON.stringify(levels))

  const options = await api('/users/options', { token: alice.token })
  const bobOption = options.find((u) => u.username === 'bob')
  check('接收人列表包含 bob', Boolean(bobOption))

  // IP 驱动通道：alice（内网 IP）只看到 INNER→OUTER；bob（外网 IP）只看到 OUTER→INNER
  const aliceChannels = await api('/channels', { token: alice.token })
  check('alice 通道为 INNER→OUTER', aliceChannels.zones.some((z) => z.code === 'INNER')
    && aliceChannels.channels.length === 1
    && aliceChannels.channels[0].srcCode === 'INNER'
    && aliceChannels.channels[0].dstCode === 'OUTER',
  JSON.stringify(aliceChannels))
  const bobChannels = await api('/channels', { token: bob.token })
  check('bob 通道为 OUTER→INNER', bobChannels.channels.length === 1
    && bobChannels.channels[0].srcCode === 'OUTER'
    && bobChannels.channels[0].dstCode === 'INNER',
  JSON.stringify(bobChannels))
  const dstReceivers = await api('/users/options?zone=OUTER', { token: alice.token })
  check('按目标区域过滤接收人仅含外网用户', dstReceivers.length > 0
    && dstReceivers.every((u) => u.zone === 'OUTER'))

  // 2. 12MB 测试文件 + 分片中断/续传
  const fileBuffer = crypto.randomBytes(12 * 1024 * 1024 + 12345)
  const fileSha = sha256(fileBuffer)
  const chunkSize = 5 * 1024 * 1024
  const totalChunks = Math.ceil(fileBuffer.length / chunkSize)

  const task = await api('/tasks', {
    method: 'POST',
    token: alice.token,
    body: {
      title: 'E2E 断点续传测试',
      receiverId: bobOption.id,
      srcZoneCode: 'INNER',
      dstZoneCode: 'OUTER',
      remark: '自动化端到端测试',
      fileName: 'e2e-transfer-test.bin',
      fileSize: fileBuffer.length,
      fileSha256: fileSha,
      chunkSize,
      expireDays: 1,
      maxDownloads: 1
    }
  })
  check('创建传输任务成功', task.id > 0 && task.status === 'DRAFT')
  check('未传密级时使用默认密级 B（内部）',
    task.securityLevelCode === 'B' && task.securityLevelName === '内部',
    JSON.stringify({ code: task.securityLevelCode, name: task.securityLevelName }))
  check('任务源区域来自 IP 解析（INNER）', task.senderZone === 'INNER' && task.receiverZone === 'OUTER')
  check('分片数量正确', task.totalChunks === totalChunks, `total=${task.totalChunks}, expected=${totalChunks}`)

  const init1 = await api(`/tasks/${task.id}/upload/init`, { method: 'POST', token: alice.token })
  check('初始化上传返回服务端分片参数', init1.chunkSize === chunkSize && init1.uploadedChunks.length === 0)
  await fullUpload(task.id, alice.token, fileBuffer, chunkSize, { stopAfter: 2 })

  const status1 = await api(`/tasks/${task.id}/upload/status`, { token: alice.token })
  check('中断后服务端记录 2 个分片', status1.uploadedChunkCount === 2, `got ${status1.uploadedChunkCount}`)
  check('中断后上传字节数正确', status1.uploadedBytes === chunkSize * 2, `got ${status1.uploadedBytes}`)

  const init2 = await api(`/tasks/${task.id}/upload/init`, { method: 'POST', token: alice.token })
  check('断点续传可识别已上传分片', init2.uploadedChunks.length === 2
    && init2.uploadedChunks[0] === 0 && init2.uploadedChunks[1] === 1)

  for (let i = 2; i < totalChunks; i++) {
    await uploadChunk(task.id, alice.token, fileBuffer, i, chunkSize)
  }
  const complete = await api(`/tasks/${task.id}/upload/complete`, { method: 'POST', token: alice.token })
  check('合并后 SHA-256 校验一致', complete.sha256 === fileSha)

  const detailAfterUpload = await api(`/tasks/${task.id}`, { token: alice.token })
  check('上传完成后状态为 COMPLETED', detailAfterUpload.task.uploadStatus === 'COMPLETED')
  check('任务详情返回密级编码与名称',
    detailAfterUpload.task.securityLevelCode === 'B' && detailAfterUpload.task.securityLevelName === '内部',
    JSON.stringify({ code: detailAfterUpload.task.securityLevelCode, name: detailAfterUpload.task.securityLevelName }))
  check('真实文件类型已识别', Boolean(detailAfterUpload.task.detectedMimeType),
    `mime=${detailAfterUpload.task.detectedMimeType}`)
  check('新上传默认加密存储（AES-256-GCM）', detailAfterUpload.task.encrypted === true,
    `encrypted=${detailAfterUpload.task.encrypted}`)
  check('下载次数限制已生效', detailAfterUpload.task.maxDownloads === 1)
  check('未部署 ClamAV 时病毒扫描记录为 SKIPPED', detailAfterUpload.task.virusScanStatus === 'SKIPPED',
    `virusScanStatus=${detailAfterUpload.task.virusScanStatus}`)

  // 3. 提交与审批
  await api(`/tasks/${task.id}/submit`, { method: 'POST', token: alice.token })
  const submitted = await api(`/tasks/${task.id}`, { token: alice.token })
  check('提交后进入待审批', submitted.task.status === 'PENDING_APPROVAL')

  let aliceApproveBlocked = false
  try {
    await api(`/tasks/${task.id}/approve`, { method: 'POST', token: alice.token, body: { comment: 'x' } })
  } catch {
    aliceApproveBlocked = true
  }
  check('普通用户无法审批', aliceApproveBlocked)

  await api(`/tasks/${task.id}/delegate-approval`, {
    method: 'POST',
    token: approver.token,
    body: { approverId: admin.user.id, comment: '转管理员复核' }
  })
  const delegated = await api(`/tasks/${task.id}`, { token: approver.token })
  check('转审后指定了当前审批人', delegated.task.assignedApproverName === '系统管理员')
  check('时间轴记录转审事件', delegated.events.some((event) => event.eventType === 'DELEGATED'))

  let approverBlockedAfterDelegate = false
  try {
    await api(`/tasks/${task.id}/approve`, { method: 'POST', token: approver.token, body: { comment: 'x' } })
  } catch {
    approverBlockedAfterDelegate = true
  }
  check('转审后原审批人不能再处理', approverBlockedAfterDelegate)

  await api(`/tasks/${task.id}/approve`, {
    method: 'POST',
    token: admin.token,
    body: { comment: '同意传输，已核验用途' }
  })
  const transferred = await api(`/tasks/${task.id}`, { token: bob.token })
  check('审批通过后状态为已摆渡', transferred.task.status === 'TRANSFERRED')
  check('审批记录包含转审和通过', transferred.approvals.length === 2
    && transferred.approvals[0].action === 'DELEGATE'
    && transferred.approvals[1].action === 'APPROVE')
  check('接收人具备下载权限', transferred.permissions.canDownload === true)
  check('摆渡后仍标记为加密存储', transferred.task.encrypted === true,
    `encrypted=${transferred.task.encrypted}`)

  const approvalCounts = await api('/tasks/approval-counts', { token: approver.token })
  check('审批工作台已办计数正确', approvalCounts.handled >= 1)

  let carolDownloadBlocked = false
  try {
    await api(`/tasks/${task.id}/download`, { token: carol.token })
  } catch {
    carolDownloadBlocked = true
  }
  check('非接收人无法下载文件', carolDownloadBlocked)

  // 4. 接收与下载比对
  const inbox = await api('/tasks?scope=inbox&page=1&size=20', { token: bob.token })
  check('接收箱可见该任务', inbox.items.some((t) => t.id === task.id && t.status === 'TRANSFERRED'))
  await api(`/tasks/${task.id}/receive`, { method: 'POST', token: bob.token })
  const received = await api(`/tasks/${task.id}`, { token: bob.token })
  check('接收确认后状态为已接收', received.task.status === 'RECEIVED')
  const eventTypes = received.events.map((event) => event.eventType)
  check('时间轴覆盖关键节点', ['CREATED', 'UPLOAD_COMPLETED', 'SUBMITTED', 'DELEGATED',
    'APPROVED', 'TRANSFERRED', 'RECEIVED'].every((type) => eventTypes.includes(type)))

  // 下载 IP 校验：bob 改用内网 IP（不属目标区域 OUTER）应被拒（此时下载次数仍为 0）
  let bobWrongIpBlocked = false
  try {
    await api(`/tasks/${task.id}/download`, { token: bob.token, ip: '192.168.113.50' })
  } catch {
    bobWrongIpBlocked = true
  }
  check('下载者 IP 不属目标区域时被拒', bobWrongIpBlocked)

  const downloaded = await api(`/tasks/${task.id}/download`, { token: bob.token })
  check('下载文件大小一致', downloaded.length === fileBuffer.length,
    `got ${downloaded.length}, expected ${fileBuffer.length}`)
  check('下载文件内容 SHA-256 一致', sha256(downloaded) === fileSha)

  let secondDownloadBlocked = false
  try {
    await api(`/tasks/${task.id}/download`, { token: bob.token })
  } catch {
    secondDownloadBlocked = true
  }
  check('下载次数达到上限后禁止再次下载', secondDownloadBlocked)

  // 5. 驳回 → 重提 → 再审批
  const task2 = await api('/tasks', {
    method: 'POST',
    token: alice.token,
    body: {
      title: 'E2E 驳回重提测试',
      receiverId: bobOption.id,
      srcZoneCode: 'INNER',
      dstZoneCode: 'OUTER',
      remark: '测试驳回与重新提交',
      fileName: 'e2e-reject-test.bin',
      fileSize: fileBuffer.length,
      fileSha256: fileSha,
      chunkSize: 6 * 1024 * 1024
    }
  })
  await fullUpload(task2.id, alice.token, fileBuffer, 6 * 1024 * 1024)
  await api(`/tasks/${task2.id}/upload/complete`, { method: 'POST', token: alice.token })
  await api(`/tasks/${task2.id}/submit`, { method: 'POST', token: alice.token })

  await api(`/tasks/${task2.id}/reject`, {
    method: 'POST',
    token: approver.token,
    body: { comment: '用途说明不充分，请补充后重新提交' }
  })
  const rejected = await api(`/tasks/${task2.id}`, { token: alice.token })
  check('驳回后状态为已驳回', rejected.task.status === 'REJECTED')
  check('驳回原因可见', rejected.task.reviewComment.includes('用途说明'))

  await api(`/tasks/${task2.id}/submit`, { method: 'POST', token: alice.token })
  const resubmitted = await api(`/tasks/${task2.id}`, { token: alice.token })
  check('驳回后可重新提交', resubmitted.task.status === 'PENDING_APPROVAL')

  await api(`/tasks/${task2.id}/approve`, { method: 'POST', token: approver.token, body: { comment: '补充完整，同意' } })
  await api(`/tasks/${task2.id}/receive`, { method: 'POST', token: bob.token })
  const task2Final = await api(`/tasks/${task2.id}`, { token: bob.token })
  check('驳回重提后可完成全流程', task2Final.task.status === 'RECEIVED' && task2Final.approvals.length === 2)

  // 5.1 断点续传 Range 下载（start 计数 + 令牌 + 206 分段）
  const rangeBuffer = crypto.randomBytes(3 * 1024 * 1024 + 17)
  const rangeSha = sha256(rangeBuffer)
  const rangeChunkSize = 1024 * 1024
  const rangeTask = await api('/tasks', {
    method: 'POST',
    token: alice.token,
    body: {
      title: 'E2E Range 下载测试',
      receiverId: bobOption.id,
      srcZoneCode: 'INNER',
      dstZoneCode: 'OUTER',
      fileName: 'e2e-range.bin',
      fileSize: rangeBuffer.length,
      fileSha256: rangeSha,
      chunkSize: rangeChunkSize,
      maxDownloads: 0
    }
  })
  await fullUpload(rangeTask.id, alice.token, rangeBuffer, rangeChunkSize)
  await api(`/tasks/${rangeTask.id}/upload/complete`, { method: 'POST', token: alice.token })
  await api(`/tasks/${rangeTask.id}/submit`, { method: 'POST', token: alice.token })
  await api(`/tasks/${rangeTask.id}/approve`, { method: 'POST', token: approver.token, body: { comment: '同意' } })

  const started = await api(`/tasks/${rangeTask.id}/download/start`, { method: 'POST', token: bob.token })
  check('下载起始返回令牌与文件元数据',
    Boolean(started.downloadToken) && started.fileSize === rangeBuffer.length && started.fileSha256 === rangeSha,
    JSON.stringify(started))

  const rangedRes = await rawFetch(
    `/tasks/${rangeTask.id}/download/content?token=${encodeURIComponent(started.downloadToken)}`,
    { token: bob.token, headers: { Range: 'bytes=0-1048575' } }
  )
  const rangedBuf = Buffer.from(await rangedRes.arrayBuffer())
  check('Range 下载返回 206 与 Content-Range',
    rangedRes.status === 206
    && rangedRes.headers.get('content-range') === `bytes 0-1048575/${rangeBuffer.length}`
    && rangedRes.headers.get('accept-ranges') === 'bytes'
    && rangedBuf.length === 1048576,
  `status=${rangedRes.status}, range=${rangedRes.headers.get('content-range')}, len=${rangedBuf.length}`)
  check('Range 前 1MB 内容 SHA 一致',
    sha256(rangedBuf) === sha256(rangeBuffer.subarray(0, 1024 * 1024)))

  const fullRes = await rawFetch(
    `/tasks/${rangeTask.id}/download/content?token=${encodeURIComponent(started.downloadToken)}`,
    { token: bob.token }
  )
  const fullBuf = Buffer.from(await fullRes.arrayBuffer())
  check('无 Range 返回 200 整文件且 SHA 一致',
    fullRes.status === 200 && fullBuf.length === rangeBuffer.length && sha256(fullBuf) === rangeSha)
  const rangeDetail = await api(`/tasks/${rangeTask.id}`, { token: bob.token })
  check('Range 分段下载只在 start 计数一次', rangeDetail.task.downloadCount === 1,
    `downloadCount=${rangeDetail.task.downloadCount}`)

  const badTokenRes = await rawFetch(
    `/tasks/${rangeTask.id}/download/content?token=${encodeURIComponent(started.downloadToken)}x`,
    { token: bob.token }
  )
  check('下载令牌校验失败返回 403', badTokenRes.status === 403)

  // 5.2 批量父任务 + 子任务 + ZIP 打包下载
  const batchFileA = crypto.randomBytes(1_500_000)
  const batchFileB = crypto.randomBytes(1_000_000)
  const batchShaA = sha256(batchFileA)
  const batchShaB = sha256(batchFileB)
  const batchNameA = '批量-A-中文.bin'
  const batchNameB = '批量-B-中文.bin'
  const batch = await api('/batches', {
    method: 'POST',
    token: alice.token,
    body: {
      title: 'E2E 批量传输测试',
      remark: '批量 ZIP 验收',
      receiverId: bobOption.id,
      srcZoneCode: 'INNER',
      dstZoneCode: 'OUTER',
      files: [
        { fileName: batchNameA, fileSize: batchFileA.length, fileSha256: batchShaA, chunkSize: rangeChunkSize },
        { fileName: batchNameB, fileSize: batchFileB.length, fileSha256: batchShaB, chunkSize: rangeChunkSize }
      ]
    }
  })
  check('批量创建返回父任务与 2 个子任务',
    batch.totalFiles === 2 && batch.children.length === 2 && batch.status === 'DRAFT')
  check('批次未传密级默认 B 且子任务继承',
    batch.securityLevelCode === 'B'
    && batch.children.every((child) => child.securityLevelCode === 'B' && child.securityLevelName === '内部'),
    JSON.stringify({ code: batch.securityLevelCode, children: batch.children.map((c) => c.securityLevelCode) }))
  const batchChildA = batch.children[0]
  const batchChildB = batch.children[1]

  for (const [child, buffer] of [[batchChildA, batchFileA], [batchChildB, batchFileB]]) {
    await api(`/tasks/${child.id}/upload/init`, { method: 'POST', token: alice.token })
    await fullUpload(child.id, alice.token, buffer, rangeChunkSize)
    await api(`/tasks/${child.id}/upload/complete`, { method: 'POST', token: alice.token })
  }
  const batchUploaded = await api(`/batches/${batch.id}`, { token: alice.token })
  check('批量上传完成后可提交审批',
    batchUploaded.completedUploads === 2 && batchUploaded.permissions.canSubmit === true,
    JSON.stringify(batchUploaded.permissions))

  await api(`/batches/${batch.id}/submit`, { method: 'POST', token: alice.token })
  const batchSubmitted = await api(`/batches/${batch.id}`, { token: alice.token })
  check('批量提交后聚合状态为待审批', batchSubmitted.status === 'PENDING_APPROVAL')

  await api(`/batches/${batch.id}/approve`, { method: 'POST', token: approver.token, body: { comment: '批量同意' } })
  const batchApproved = await api(`/batches/${batch.id}`, { token: bob.token })
  check('批量审批后子任务全部摆渡', batchApproved.status === 'TRANSFERRED'
    && batchApproved.children.every((child) => child.status === 'TRANSFERRED'))

  await api(`/batches/${batch.id}/receive`, { method: 'POST', token: bob.token })
  const batchReceived = await api(`/batches/${batch.id}`, { token: bob.token })
  check('批量接收后聚合状态为已接收', batchReceived.status === 'RECEIVED')

  const carolZipRes = await rawFetch(`/batches/${batch.id}/download`, { token: carol.token })
  check('非接收人批量下载返回 403', carolZipRes.status === 403)

  const zipRes = await rawFetch(`/batches/${batch.id}/download`, { token: bob.token })
  const zipBuffer = Buffer.from(await zipRes.arrayBuffer())
  check('批量 ZIP 下载返回 200 且类型为 zip',
    zipRes.status === 200 && (zipRes.headers.get('content-type') || '').includes('zip'),
    `status=${zipRes.status}, type=${zipRes.headers.get('content-type')}`)
  const zipFiles = unzip(zipBuffer)
  check('ZIP 含 2 个中文文件名条目',
    Object.keys(zipFiles).length === 2 && zipFiles[batchNameA] && zipFiles[batchNameB],
    Object.keys(zipFiles).join(','))
  check('ZIP 内文件内容 SHA 一致',
    sha256(zipFiles[batchNameA]) === batchShaA && sha256(zipFiles[batchNameB]) === batchShaB)
  const batchAfterZip = await api(`/batches/${batch.id}`, { token: bob.token })
  check('批量下载对每个子任务计数 +1',
    batchAfterZip.children.every((child) => child.downloadCount === 1))

  // 5.3 同安全域秒传：同哈希第二批直接 COMPLETED、无分片，摆渡后内容一致
  const dedupBatch = await api('/batches', {
    method: 'POST',
    token: alice.token,
    body: {
      title: 'E2E 秒传测试',
      receiverId: bobOption.id,
      srcZoneCode: 'INNER',
      dstZoneCode: 'OUTER',
      files: [
        { fileName: '批量-A-副本.bin', fileSize: batchFileA.length, fileSha256: batchShaA, chunkSize: rangeChunkSize }
      ]
    }
  })
  const dedupChild = dedupBatch.children[0]
  check('秒传子任务跳过上传直接完成',
    dedupChild.uploadStatus === 'COMPLETED' && dedupChild.dedup === true
    && dedupChild.dedupSourceTaskId === batchChildA.id,
  JSON.stringify({ uploadStatus: dedupChild.uploadStatus, dedup: dedupChild.dedup, source: dedupChild.dedupSourceTaskId }))
  const dedupStatus = await api(`/tasks/${dedupChild.id}/upload/status`, { token: alice.token })
  check('秒传任务没有分片记录', dedupStatus.uploadedChunkCount === 0)

  await api(`/batches/${dedupBatch.id}/submit`, { method: 'POST', token: alice.token })
  await api(`/batches/${dedupBatch.id}/approve`, { method: 'POST', token: approver.token, body: { comment: '秒传同意' } })
  const dedupZipRes = await rawFetch(`/batches/${dedupBatch.id}/download`, { token: bob.token })
  const dedupZipFiles = unzip(Buffer.from(await dedupZipRes.arrayBuffer()))
  check('秒传任务摆渡后下载内容 SHA 一致',
    dedupZipFiles['批量-A-副本.bin'] && sha256(dedupZipFiles['批量-A-副本.bin']) === batchShaA)

  // 5.4 密级：显式密级 + 留存天数生成到期时间 + 详情字段
  const levelPayload = Buffer.alloc(1024, 7)
  const levelTask = await api('/tasks', {
    method: 'POST',
    token: alice.token,
    body: {
      title: 'E2E 密级测试',
      receiverId: bobOption.id,
      srcZoneCode: 'INNER',
      dstZoneCode: 'OUTER',
      fileName: 'e2e-level.bin',
      fileSize: levelPayload.length,
      fileSha256: sha256(levelPayload),
      chunkSize: 1024 * 1024,
      securityLevelCode: 'A'
    }
  })
  check('显式密级 A 写入任务',
    levelTask.securityLevelCode === 'A' && levelTask.securityLevelName === '公开',
    JSON.stringify({ code: levelTask.securityLevelCode, name: levelTask.securityLevelName }))
  const levelExpireMs = new Date(levelTask.expireAt).getTime() - Date.now()
  check('密级留存天数生成到期时间（约 30 天）',
    levelExpireMs > 29 * 86400000 && levelExpireMs < 31 * 86400000,
    `expireAt=${levelTask.expireAt}`)
  const levelDetail = await api(`/tasks/${levelTask.id}`, { token: alice.token })
  check('任务详情返回显式密级编码与名称',
    levelDetail.task.securityLevelCode === 'A' && levelDetail.task.securityLevelName === '公开')
  await api(`/tasks/${levelTask.id}/cancel`, { method: 'POST', token: alice.token })

  // 5.5 DLP 敏感内容检测：含手机号的文本文件命中规则但默认 WARN 放行
  const dlpText = Buffer.from('内部通知：联系手机 13800138000，请知悉并妥善处理。\n', 'utf8')
  const dlpTask = await api('/tasks', {
    method: 'POST',
    token: alice.token,
    body: {
      title: 'E2E DLP 检测测试',
      receiverId: bobOption.id,
      srcZoneCode: 'INNER',
      dstZoneCode: 'OUTER',
      fileName: 'e2e-dlp-notice.txt',
      fileSize: dlpText.length,
      fileSha256: sha256(dlpText),
      chunkSize: 1024 * 1024,
      maxDownloads: 0
    }
  })
  await api(`/tasks/${dlpTask.id}/upload/init`, { method: 'POST', token: alice.token })
  await fullUpload(dlpTask.id, alice.token, dlpText, 1024 * 1024)
  await api(`/tasks/${dlpTask.id}/upload/complete`, { method: 'POST', token: alice.token })
  const dlpDetail = await api(`/tasks/${dlpTask.id}`, { token: alice.token })
  check('含手机号文本 DLP 命中且默认 WARN 放行',
    dlpDetail.task.dlpStatus === 'HIT' && dlpDetail.task.uploadStatus === 'COMPLETED',
    JSON.stringify({ dlpStatus: dlpDetail.task.dlpStatus, uploadStatus: dlpDetail.task.uploadStatus }))
  check('DLP 摘要含规则名且不含匹配原文',
    String(dlpDetail.task.dlpDetail || '').includes('手机号')
      && !String(dlpDetail.task.dlpDetail || '').includes('13800138000'),
    `dlpDetail=${dlpDetail.task.dlpDetail}`)
  await api(`/tasks/${dlpTask.id}/cancel`, { method: 'POST', token: alice.token })

  // 5.6 在线预览（C）：文本 200 + 内容一致、meta supported、无关用户 403、不支持类型 415
  const previewMarker = `PREVIEW-OK-${Date.now()}`
  const previewText = Buffer.from(
    `跨网在线预览验收文本 ${previewMarker}\n第二行：仅用于预览，不含敏感信息。\n`, 'utf8')
  const previewTask = await api('/tasks', {
    method: 'POST',
    token: alice.token,
    body: {
      title: 'E2E 在线预览测试',
      receiverId: bobOption.id,
      srcZoneCode: 'INNER',
      dstZoneCode: 'OUTER',
      fileName: 'e2e-preview-note.txt',
      fileSize: previewText.length,
      fileSha256: sha256(previewText),
      chunkSize: 1024 * 1024,
      maxDownloads: 0
    }
  })
  await api(`/tasks/${previewTask.id}/upload/init`, { method: 'POST', token: alice.token })
  await fullUpload(previewTask.id, alice.token, previewText, 1024 * 1024)
  await api(`/tasks/${previewTask.id}/upload/complete`, { method: 'POST', token: alice.token })

  const previewMeta = await api(`/tasks/${previewTask.id}/preview/meta`, { token: alice.token })
  check('文本任务 meta 支持预览且类型/大小正确',
    previewMeta.supported === true && previewMeta.mime === 'text/plain' && previewMeta.size === previewText.length,
    JSON.stringify(previewMeta))

  const previewRes = await rawFetch(`/tasks/${previewTask.id}/preview`, { token: alice.token })
  const previewBuf = Buffer.from(await previewRes.arrayBuffer())
  check('发送人预览文本返回 200 且内容一致（服务端解密）',
    previewRes.status === 200
      && (previewRes.headers.get('content-type') || '').startsWith('text/plain')
      && previewBuf.toString('utf8').includes(previewMarker),
    `status=${previewRes.status}, type=${previewRes.headers.get('content-type')}`)
  check('预览响应为 inline 且禁用缓存并加 nosniff',
    (previewRes.headers.get('content-disposition') || '').startsWith('inline')
      && previewRes.headers.get('cache-control') === 'no-store'
      && previewRes.headers.get('x-content-type-options') === 'nosniff',
    JSON.stringify({
      disposition: previewRes.headers.get('content-disposition'),
      cache: previewRes.headers.get('cache-control')
    }))

  const carolPreviewRes = await rawFetch(`/tasks/${previewTask.id}/preview`, { token: carol.token })
  check('无关用户预览返回 403', carolPreviewRes.status === 403, `status=${carolPreviewRes.status}`)

  const binaryPayload = crypto.randomBytes(1024)
  const binaryTask = await api('/tasks', {
    method: 'POST',
    token: alice.token,
    body: {
      title: 'E2E 预览不支持类型',
      receiverId: bobOption.id,
      srcZoneCode: 'INNER',
      dstZoneCode: 'OUTER',
      fileName: 'e2e-preview-binary.bin',
      fileSize: binaryPayload.length,
      fileSha256: sha256(binaryPayload),
      chunkSize: 1024 * 1024,
      maxDownloads: 0
    }
  })
  await api(`/tasks/${binaryTask.id}/upload/init`, { method: 'POST', token: alice.token })
  await fullUpload(binaryTask.id, alice.token, binaryPayload, 1024 * 1024)
  await api(`/tasks/${binaryTask.id}/upload/complete`, { method: 'POST', token: alice.token })
  const unsupportedRes = await rawFetch(`/tasks/${binaryTask.id}/preview`, { token: alice.token })
  check('不支持类型预览返回 415', unsupportedRes.status === 415, `status=${unsupportedRes.status}`)

  await api(`/tasks/${previewTask.id}/cancel`, { method: 'POST', token: alice.token })
  await api(`/tasks/${binaryTask.id}/cancel`, { method: 'POST', token: alice.token })

  // 6. 审计与统计
  const audits = await api('/audit-logs?keyword=&page=1&size=100', { token: admin.token })
  const actions = audits.items.map((a) => a.action)
  const expectedActions = ['登录系统', '创建传输', '上传完成', '提交审批', '审批通过', '审批驳回', '接收文件', '下载文件']
  check('审计日志覆盖关键动作', expectedActions.every((a) => actions.includes(a)),
    `missing=${expectedActions.filter((a) => !actions.includes(a)).join(',')}`)

  // 6.1 密级管理（admin:access）与留存清理任务注册
  const cryptoConfigs = await api('/admin/config', { token: admin.token })
  check('管理端配置含加密开关与密钥版本且不暴露 KEK',
    cryptoConfigs.some((c) => c.key === 'app.crypto.enabled')
      && cryptoConfigs.some((c) => c.key === 'app.crypto.key-version')
      && !cryptoConfigs.some((c) => c.key.toLowerCase().includes('kek')),
    JSON.stringify(cryptoConfigs.map((c) => c.key)))
  const adminLevels = await api('/admin/security-levels', { token: admin.token })
  check('管理端密级列表包含内置密级',
    adminLevels.some((l) => l.code === 'A' && l.builtin === true),
    JSON.stringify(adminLevels))
  const customLevelCode = `E2E_LEVEL_${Date.now().toString().slice(-6)}`
  const customLevel = await api('/admin/security-levels', {
    method: 'POST',
    token: admin.token,
    body: { code: customLevelCode, name: 'E2E 密级', retentionDays: 15, secureDelete: false, enabled: true }
  })
  check('管理员创建自定义密级', customLevel.code === customLevelCode && customLevel.retentionDays === 15,
    JSON.stringify(customLevel))
  await api(`/admin/security-levels/${customLevel.id}`, { method: 'DELETE', token: admin.token })
  const levelsAfterDelete = await api('/admin/security-levels', { token: admin.token })
  check('自定义密级可删除', !levelsAfterDelete.some((l) => l.code === customLevelCode))

  let builtinLevelDeleteBlocked = false
  try {
    await api(`/admin/security-levels/${adminLevels.find((l) => l.code === 'A').id}`,
      { method: 'DELETE', token: admin.token })
  } catch {
    builtinLevelDeleteBlocked = true
  }
  check('内置密级不可删除', builtinLevelDeleteBlocked)

  let aliceManageLevelBlocked = false
  try {
    await api('/admin/security-levels', {
      method: 'POST',
      token: alice.token,
      body: { code: `NOPE_${Date.now().toString().slice(-6)}`, name: '越权密级' }
    })
  } catch {
    aliceManageLevelBlocked = true
  }
  check('普通用户不可管理密级', aliceManageLevelBlocked)

  const jobs = await api('/admin/jobs', { token: admin.token })
  check('留存到期清理任务已注册并启用',
    jobs.some((job) => job.code === 'retention-cleanup' && job.enabled === true),
    JSON.stringify(jobs.map((job) => job.code)))

  // 6.2 DLP 规则库管理（admin:access）
  const dlpRules = await api('/admin/dlp-rules', { token: admin.token })
  check('DLP 规则列表包含内置种子（身份证/银行卡/手机号）',
    dlpRules.some((rule) => rule.name === '身份证号' && rule.severity === 'HIGH')
      && dlpRules.some((rule) => rule.name === '银行卡号')
      && dlpRules.some((rule) => rule.name === '手机号' && rule.action === 'WARN'),
    JSON.stringify(dlpRules.map((rule) => rule.name)))
  const dlpTest = await api('/admin/dlp-rules/test', {
    method: 'POST',
    token: admin.token,
    body: { pattern: '\\b1[3-9]\\d{9}\\b', sample: '13800138000 / 13900139000' }
  })
  check('DLP 正则在线测试返回匹配次数且不回显原文',
    dlpTest.matched === true && dlpTest.matchCount === 2 && !JSON.stringify(dlpTest).includes('13800138000'),
    JSON.stringify(dlpTest))
  let aliceManageDlpBlocked = false
  try {
    await api('/admin/dlp-rules', { token: alice.token })
  } catch {
    aliceManageDlpBlocked = true
  }
  check('普通用户不可访问 DLP 规则管理（403）', aliceManageDlpBlocked)

  const stats = await api('/tasks/stats', { token: alice.token })
  check('统计接口返回发件数量', stats.sentTotal >= 2)

  const overview = await api('/stats/overview?days=7', { token: admin.token })
  check('管理端统计看板返回聚合数据', overview.totalTasks >= 2
    && Array.isArray(overview.daily) && overview.daily.length >= 1
    && Array.isArray(overview.statusCounts) && overview.statusCounts.length >= 1)

  let aliceStatsBlocked = false
  try {
    await api('/stats/overview', { token: alice.token })
  } catch {
    aliceStatsBlocked = true
  }
  check('普通用户无法查看全局统计', aliceStatsBlocked)

  const templates = await api('/mail/templates', { token: admin.token })
  check('邮件模板已初始化', templates.length >= 6)
  const mailRecords = await api('/mail/records?page=1&size=20', { token: admin.token })
  check('邮件关闭时不产生发送记录', mailRecords.total === 0)

  let dangerousExtensionBlocked = false
  try {
    await api('/tasks', {
      method: 'POST',
      token: alice.token,
      body: {
        title: 'E2E 类型拦截测试',
        receiverId: bobOption.id,
        srcZoneCode: 'INNER',
        dstZoneCode: 'OUTER',
        fileName: 'malware.exe',
        fileSize: 128,
        fileSha256: 'a'.repeat(64),
        chunkSize: 1048576
      }
    })
  } catch {
    dangerousExtensionBlocked = true
  }
  check('危险扩展名创建时被拦截', dangerousExtensionBlocked)

  // 7. 取消与清理
  const task3 = await api('/tasks', {
    method: 'POST',
    token: alice.token,
    body: {
      title: 'E2E 取消测试',
      receiverId: bobOption.id,
      srcZoneCode: 'INNER',
      dstZoneCode: 'OUTER',
      fileName: 'e2e-cancel.bin',
      fileSize: fileBuffer.length,
      fileSha256: fileSha,
      chunkSize: 5 * 1024 * 1024
    }
  })
  await uploadChunk(task3.id, alice.token, fileBuffer, 0, 5 * 1024 * 1024)
  await api(`/tasks/${task3.id}/cancel`, { method: 'POST', token: alice.token })
  const cancelled = await api(`/tasks/${task3.id}`, { token: alice.token })
  check('任务可取消', cancelled.task.status === 'CANCELLED')
  const cancelStatus = await api(`/tasks/${task3.id}/upload/status`, { token: alice.token })
  check('取消后分片已清理', cancelStatus.uploadedChunkCount === 0)
} catch (error) {
  failed++
  console.error('E2E ERROR:', error.message)
}

console.log(`\n===== RESULT: ${passed} passed, ${failed} failed =====`)
if (failed) {
  console.log('提示：测试数据可用 scripts/cleanup-e2e.sql 清理。')
  process.exit(1)
}
console.log('提示：本次验证创建了 E2E 前缀任务与审计，可用 scripts/cleanup-e2e.sql 清理。')