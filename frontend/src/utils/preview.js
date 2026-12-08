// 在线预览支持的类型（与后端 PreviewService 保持一致）：PDF / 常见位图 / 纯文本（含 text/*）。
const SUPPORTED_MIME_TYPES = [
  'application/pdf',
  'image/png',
  'image/jpeg',
  'image/gif',
  'image/webp',
  'image/bmp',
  'text/plain'
]

export function normalizeMime(mime) {
  return String(mime || '').split(';')[0].trim().toLowerCase()
}

/** 后端以 text/plain 渲染所有 text/*；此处仅用于列表按钮的乐观判断，权威判定走 preview/meta。 */
export function isPreviewableMime(mime) {
  const normalized = normalizeMime(mime)
  return Boolean(normalized) && (SUPPORTED_MIME_TYPES.includes(normalized) || normalized.startsWith('text/'))
}