import http from './http'

export const authApi = {
  login: (payload) => http.post('/auth/login', payload),
  me: () => http.get('/auth/me')
}

export const taskApi = {
  create: (payload) => http.post('/tasks', payload),
  list: (params) => http.get('/tasks', { params }),
  stats: () => http.get('/tasks/stats'),
  detail: (id) => http.get(`/tasks/${id}`),
  submit: (id) => http.post(`/tasks/${id}/submit`),
  cancel: (id) => http.post(`/tasks/${id}/cancel`),
  approve: (id, comment) => http.post(`/tasks/${id}/approve`, { comment }),
  reject: (id, comment) => http.post(`/tasks/${id}/reject`, { comment }),
  receive: (id) => http.post(`/tasks/${id}/receive`),
  delegate: (id, approverId, comment) => http.post(`/tasks/${id}/delegate-approval`, { approverId, comment }),
  approvalCounts: () => http.get('/tasks/approval-counts')
}

export const uploadApi = {
  init: (id) => http.post(`/tasks/${id}/upload/init`),
  status: (id) => http.get(`/tasks/${id}/upload/status`),
  chunk: (id, index, formData) => http.post(`/tasks/${id}/upload/chunks/${index}`, formData),
  complete: (id) => http.post(`/tasks/${id}/upload/complete`)
}

export const downloadApi = {
  // 断点续传起始：返回 {downloadToken,fileName,fileSize,fileSha256}，下载计数在此 +1
  start: (id) => http.post(`/tasks/${id}/download/start`)
}

export const previewApi = {
  // 预览能力探测：{supported,mime,size}，用于显示/隐藏“预览”按钮
  meta: (id) => http.get(`/tasks/${id}/preview/meta`),
  // 预览内容以 blob 拉取（带 Authorization），由组件生成 objectURL；错误体亦为 JSON Blob
  preview: (id) => http.get(`/tasks/${id}/preview`, { responseType: 'blob' })
}

export const batchApi = {
  // files: [{fileName,fileSize,fileSha256,chunkSize}]，1..50 个；每个文件生成一个子任务
  create: (payload) => http.post('/batches', payload),
  list: (params) => http.get('/batches', { params }),
  detail: (id) => http.get(`/batches/${id}`),
  submit: (id) => http.post(`/batches/${id}/submit`),
  cancel: (id) => http.post(`/batches/${id}/cancel`),
  approve: (id, comment) => http.post(`/batches/${id}/approve`, { comment }),
  receive: (id) => http.post(`/batches/${id}/receive`)
}

export const userApi = {
  // zone 可选：按区域 code 过滤接收人（新建传输选定通道目标区域后使用）
  options: (zone) => http.get('/users/options', { params: zone ? { zone } : {} }),
  approvers: () => http.get('/users/approvers'),
  list: () => http.get('/users'),
  // payload 使用 roleCode / zoneCode（字符串 code），由后端动态角色与区域驱动
  create: (payload) => http.post('/users', payload),
  update: (id, payload) => http.put(`/users/${id}`, payload)
}

export const channelApi = {
  // 当前登录 IP 解析出的源区域与可发起的传输通道 { zones:[{code,name}], channels:[{srcCode,srcName,dstCode,dstName}] }
  list: () => http.get('/channels')
}

export const roleApi = {
  list: () => http.get('/admin/roles'),
  create: (payload) => http.post('/admin/roles', payload),
  update: (id, payload) => http.put(`/admin/roles/${id}`, payload),
  remove: (id) => http.delete(`/admin/roles/${id}`)
}

export const zoneApi = {
  list: () => http.get('/zones'),
  adminList: () => http.get('/admin/zones'),
  create: (payload) => http.post('/admin/zones', payload),
  update: (id, payload) => http.put(`/admin/zones/${id}`, payload),
  remove: (id) => http.delete(`/admin/zones/${id}`)
}

export const permissionApi = {
  list: () => http.get('/admin/permissions')
}

export const flowApi = {
  adminList: () => http.get('/admin/flows'),
  create: (payload) => http.post('/admin/flows', payload),
  update: (id, payload) => http.put(`/admin/flows/${id}`, payload),
  remove: (id) => http.delete(`/admin/flows/${id}`),
  // 已登录用户可选的启用流程（新建传输时指定，留空走默认流程）
  options: () => http.get('/flows')
}

export const securityLevelApi = {
  // 已登录用户可选的启用密级 [{code,name,sortOrder,retentionDays}]
  options: () => http.get('/security-levels'),
  adminList: () => http.get('/admin/security-levels'),
  create: (payload) => http.post('/admin/security-levels', payload),
  update: (id, payload) => http.put(`/admin/security-levels/${id}`, payload),
  remove: (id) => http.delete(`/admin/security-levels/${id}`)
}

export const jobApi = {
  list: () => http.get('/admin/jobs'),
  update: (id, payload) => http.put(`/admin/jobs/${id}`, payload),
  run: (id) => http.post(`/admin/jobs/${id}/run`),
  logs: (code, params) => http.get(`/admin/jobs/${code}/logs`, { params })
}

export const mailApi = {
  templates: () => http.get('/mail/templates'),
  updateTemplate: (id, payload) => http.put(`/mail/templates/${id}`, payload),
  records: (params) => http.get('/mail/records', { params }),
  retry: (id) => http.post(`/mail/records/${id}/retry`)
}

export const auditApi = {
  list: (params) => http.get('/audit-logs', { params })
}

export const statsApi = {
  overview: (days = 14) => http.get('/stats/overview', { params: { days } })
}

export const adminApi = {
  systemInfo: () => http.get('/admin/system-info'),
  configCatalog: () => http.get('/admin/config'),
  updateConfig: (key, value) => http.put('/admin/config', { key, value })
}

export const dlpApi = {
  // DLP 规则库（admin:access）：规则 CRUD 与正则在线测试
  list: () => http.get('/admin/dlp-rules'),
  create: (payload) => http.post('/admin/dlp-rules', payload),
  update: (id, payload) => http.put(`/admin/dlp-rules/${id}`, payload),
  remove: (id) => http.delete(`/admin/dlp-rules/${id}`),
  // 只返回 {matched,matchCount}，不返回匹配原文
  test: (pattern, sample) => http.post('/admin/dlp-rules/test', { pattern, sample })
}