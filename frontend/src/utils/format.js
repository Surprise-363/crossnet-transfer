export function formatBytes(bytes) {
  if (bytes === null || bytes === undefined || Number.isNaN(bytes)) return '-'
  if (bytes === 0) return '0 B'
  const units = ['B', 'KB', 'MB', 'GB', 'TB']
  const index = Math.min(Math.floor(Math.log(bytes) / Math.log(1024)), units.length - 1)
  const value = bytes / Math.pow(1024, index)
  return `${value.toFixed(index === 0 ? 0 : value >= 100 ? 0 : 1)} ${units[index]}`
}

export function formatTime(value) {
  if (!value) return '-'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  const pad = (n) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

export function formatInterval(ms) {
  if (!Number.isFinite(ms) || ms <= 0) return '-'
  if (ms % 3600000 === 0) return `${ms / 3600000} 小时`
  if (ms % 60000 === 0) return `${ms / 60000} 分钟`
  if (ms % 1000 === 0) return `${ms / 1000} 秒`
  return `${ms} 毫秒`
}

export function formatDuration(seconds) {
  if (!Number.isFinite(seconds) || seconds <= 0) return '-'
  if (seconds < 60) return `${Math.ceil(seconds)} 秒`
  const minutes = Math.floor(seconds / 60)
  const rest = Math.ceil(seconds % 60)
  return `${minutes} 分 ${rest} 秒`
}

export const STATUS_META = {
  DRAFT: { label: '草稿', type: 'info' },
  PENDING_APPROVAL: { label: '待审批', type: 'warning' },
  REJECTED: { label: '已驳回', type: 'danger' },
  TRANSFERRED: { label: '已摆渡', type: 'primary' },
  RECEIVED: { label: '已接收', type: 'success' },
  CANCELLED: { label: '已取消', type: 'info' }
}

export const UPLOAD_META = {
  NOT_STARTED: { label: '未上传', type: 'info' },
  UPLOADING: { label: '上传中', type: 'warning' },
  COMPLETED: { label: '上传完成', type: 'success' }
}

export function statusMeta(status) {
  return STATUS_META[status] || { label: status, type: 'info' }
}

export function isExpired(task) {
  if (!task?.expireAt) return false
  return new Date(task.expireAt).getTime() < Date.now()
}

export function isDownloadExhausted(task) {
  if (!task) return false
  return task.maxDownloads > 0 && task.downloadCount >= task.maxDownloads
}

export function canDownloadByPolicy(task) {
  if (!task) return false
  return !isExpired(task) && !isDownloadExhausted(task)
}

export function downloadQuotaLabel(task) {
  if (!task) return '-'
  if (isExpired(task)) return '已过期'
  if (task.maxDownloads > 0) return `${task.downloadCount}/${task.maxDownloads}`
  return '不限'
}

export function isApprovalOverdue(task) {
  if (!task || task.status !== 'PENDING_APPROVAL' || !task.approvalDueAt) return false
  return new Date(task.approvalDueAt).getTime() < Date.now()
}

export const EVENT_META = {
  CREATED: { label: '创建任务', type: 'info' },
  UPLOAD_COMPLETED: { label: '上传完成', type: 'success' },
  SUBMITTED: { label: '提交审批', type: 'warning' },
  DELEGATED: { label: '转审', type: 'warning' },
  APPROVED: { label: '审批通过', type: 'success' },
  REJECTED: { label: '审批驳回', type: 'danger' },
  TRANSFERRED: { label: '完成摆渡', type: 'primary' },
  RECEIVED: { label: '接收确认', type: 'success' },
  CANCELLED: { label: '取消任务', type: 'info' },
  TYPE_BLOCKED: { label: '类型拦截', type: 'danger' },
  DEDUP: { label: '秒传（同安全域去重）', type: 'success' },
  DOWNLOAD_STARTED: { label: '开始下载', type: 'primary' },
  RETENTION_PURGED: { label: '留存到期清理', type: 'danger' },
  REMINDER: { label: '超时提醒', type: 'warning' }
}

export function eventMeta(eventType) {
  return EVENT_META[eventType] || { label: eventType, type: 'info' }
}