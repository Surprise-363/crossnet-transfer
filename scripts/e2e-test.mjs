/**
 * 端到端验收测试（开发/测试库）
 * 前置：后端已启动、演示账号已由 DataSeeder 创建、库中无同名测试数据亦可重复运行。
 * 运行：node scripts/e2e-test.mjs
 * 清理：scripts/cleanup-e2e.sql（会在库中留下 E2E 前缀任务与审计）
 */
import crypto from 'node:crypto'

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
  check('真实文件类型已识别', Boolean(detailAfterUpload.task.detectedMimeType),
    `mime=${detailAfterUpload.task.detectedMimeType}`)
  check('下载次数限制已生效', detailAfterUpload.task.maxDownloads === 1)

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

  // 6. 审计与统计
  const audits = await api('/audit-logs?keyword=&page=1&size=100', { token: admin.token })
  const actions = audits.items.map((a) => a.action)
  const expectedActions = ['登录系统', '创建传输', '上传完成', '提交审批', '审批通过', '审批驳回', '接收文件', '下载文件']
  check('审计日志覆盖关键动作', expectedActions.every((a) => actions.includes(a)),
    `missing=${expectedActions.filter((a) => !actions.includes(a)).join(',')}`)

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