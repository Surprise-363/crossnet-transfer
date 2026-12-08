import axios from 'axios'
import { ElMessage } from 'element-plus'

const http = axios.create({
  baseURL: '/api',
  timeout: 180000
})

http.interceptors.request.use((config) => {
  const token = localStorage.getItem('crossnet_token')
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

http.interceptors.response.use(
  (response) => {
    if (response.config.responseType === 'blob') {
      return response
    }
    const body = response.data
    if (body && typeof body === 'object' && 'code' in body) {
      if (body.code === 0) {
        return body.data
      }
      ElMessage.error(body.message || '请求失败')
      return Promise.reject(new Error(body.message || '请求失败'))
    }
    return body
  },
  async (error) => {
    const status = error.response?.status
    let message = error.response?.data?.message
    if (!message && error.response?.data instanceof Blob) {
      // 下载等 blob 请求的错误体是 JSON Blob，解析出后端 message（如“当前 IP 不属于目标区域”）
      try {
        const parsed = JSON.parse(await error.response.data.text())
        message = parsed?.message
      } catch {
        message = ''
      }
      if (!message) message = '文件下载失败'
    }
    if (status === 401) {
      localStorage.removeItem('crossnet_token')
      localStorage.removeItem('crossnet_user')
      if (!window.location.pathname.endsWith('/login')) {
        window.location.href = '/login'
      }
    } else {
      ElMessage.error(message || error.message || '网络请求失败')
    }
    return Promise.reject(error)
  }
)

function resolveFileName(disposition, fallback) {
  let fileName = fallback || 'download.bin'
  const header = disposition || ''
  const utf8Match = /filename\*=UTF-8''([^;]+)/i.exec(header)
  const plainMatch = /filename="?([^";]+)"?/i.exec(header)
  if (utf8Match) {
    fileName = decodeURIComponent(utf8Match[1])
  } else if (plainMatch) {
    fileName = plainMatch[1]
  }
  return fileName
}

function saveResponseBlob(response, fallbackName) {
  const fileName = resolveFileName(response.headers['content-disposition'], fallbackName)
  const blob = new Blob([response.data])
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = fileName
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  URL.revokeObjectURL(url)
  return fileName
}

export async function downloadFile(taskId, fallbackName) {
  const response = await http.get(`/tasks/${taskId}/download`, { responseType: 'blob' })
  return saveResponseBlob(response, fallbackName)
}

export async function downloadBatchZip(batchId, fallbackName) {
  // ZIP 不支持续传，可能较大：关闭超时，整体缓冲后触发保存
  const response = await http.get(`/batches/${batchId}/download`, { responseType: 'blob', timeout: 0 })
  return saveResponseBlob(response, fallbackName || `batch-${batchId}.zip`)
}

export default http