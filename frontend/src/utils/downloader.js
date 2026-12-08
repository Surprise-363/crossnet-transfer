import { createSHA256 } from 'hash-wasm'

const DEFAULT_CHUNK_SIZE = 8 * 1024 * 1024
const DEFAULT_MAX_MEMORY = 1024 * 1024 * 1024

export function downloadProgressKey(taskId) {
  return `crossnet_download_${taskId}`
}

function formatError(fallback) {
  return new Error(fallback)
}

/**
 * 断点续传下载器：
 * 1. POST /api/tasks/{id}/download/start 获取短时令牌（下载计数仅在此 +1，重试复用令牌不重复计数）；
 * 2. 用 HTTP Range 按 8MB 分块拉取，内存保留分块并增量计算 SHA-256，与 fileSha256 比对；
 * 3. localStorage 按 taskId 记录已下载字节，支持同一会话内中断续传（页面刷新后分块不在内存，会重新开始）；
 * 4. 完成后合并 Blob 触发浏览器保存，文件过大时提示内存限制。
 */
export class ResumableDownloader {
  constructor({
    taskId,
    chunkSize = DEFAULT_CHUNK_SIZE,
    onProgress,
    onState,
    fetchImpl = (...args) => fetch(...args),
    storage = typeof window !== 'undefined' ? window.localStorage : null,
    getAuthToken = () => (typeof window !== 'undefined' ? window.localStorage.getItem('crossnet_token') : null),
    maxMemoryBytes = DEFAULT_MAX_MEMORY,
    baseUrl = '/api'
  } = {}) {
    this.taskId = taskId
    this.chunkSize = chunkSize
    this.onProgress = onProgress
    this.onState = onState
    this.fetchImpl = fetchImpl
    this.storage = storage
    this.getAuthToken = getAuthToken
    this.maxMemoryBytes = maxMemoryBytes
    this.baseUrl = baseUrl
    this.info = null
    this.chunks = []
    this.received = 0
    this.fileName = ''
    this.totalBytes = 0
    this.cancelled = false
    this.running = false
    this.speed = 0
    this.lastBytes = 0
    this.lastTime = 0
  }

  cancel() {
    this.cancelled = true
    if (this.controller) {
      try {
        this.controller.abort()
      } catch {
        // ignore
      }
    }
  }

  storedBytes() {
    try {
      const raw = this.storage ? this.storage.getItem(downloadProgressKey(this.taskId)) : null
      return raw ? Number(raw) || 0 : 0
    } catch {
      return 0
    }
  }

  saveProgress(bytes) {
    try {
      this.storage?.setItem(downloadProgressKey(this.taskId), String(bytes))
    } catch {
      // localStorage 不可用时忽略
    }
  }

  clearProgress() {
    try {
      this.storage?.removeItem(downloadProgressKey(this.taskId))
    } catch {
      // ignore
    }
  }

  resetChunks() {
    this.chunks = []
    this.received = 0
    this.saveProgress(0)
  }

  authHeaders(extra = {}) {
    const token = this.getAuthToken()
    return token ? { Authorization: `Bearer ${token}`, ...extra } : { ...extra }
  }

  emitProgress() {
    const now = Date.now()
    if (this.lastTime && now > this.lastTime) {
      const instant = ((this.received - this.lastBytes) / (now - this.lastTime)) * 1000
      this.speed = this.speed ? this.speed * 0.6 + instant * 0.4 : instant
    }
    this.lastBytes = this.received
    this.lastTime = now
    const percent = this.totalBytes ? Math.min(100, (this.received / this.totalBytes) * 100) : 0
    if (this.onProgress) {
      this.onProgress({
        percent,
        receivedBytes: this.received,
        totalBytes: this.totalBytes,
        speed: this.speed
      })
    }
  }

  async requestStart() {
    const response = await this.fetchImpl(`${this.baseUrl}/tasks/${this.taskId}/download/start`, {
      method: 'POST',
      headers: this.authHeaders()
    })
    const body = await response.json().catch(() => null)
    if (!response.ok || !body || body.code !== 0) {
      throw formatError(body?.message || `获取下载令牌失败：HTTP ${response.status}`)
    }
    return body.data
  }

  async readErrorMessage(response) {
    try {
      const body = await response.json()
      return body?.message || `下载失败：HTTP ${response.status}`
    } catch {
      return `下载失败：HTTP ${response.status}`
    }
  }

  /** 执行下载；成功返回 {blob, fileName, sha256, fileSize}，用户取消返回 null。 */
  async start() {
    if (this.running) return null
    this.running = true
    this.cancelled = false
    try {
      if (!this.info) {
        this.onState?.('starting')
        this.info = await this.requestStart()
      }
      this.fileName = this.info.fileName || 'download.bin'
      this.totalBytes = Number(this.info.fileSize) || 0
      if (this.totalBytes > this.maxMemoryBytes) {
        throw formatError('文件过大，浏览器内存可能不足，请改用其他方式下载')
      }

      // 同一实例内保留分块与哈希状态才可续传；仅刷新页面后 localStorage 有记录时从 0 重新开始
      if (this.chunks.length === 0) {
        this.received = 0
      } else if (this.storedBytes() > this.received) {
        this.received = this.chunks.reduce((sum, chunk) => sum + chunk.length, 0)
      }
      let offset = this.received
      if (offset === 0) {
        this.chunks = []
        this.saveProgress(0)
        this.hasher = await createSHA256()
        this.hasher.init()
      } else if (!this.hasher) {
        // 没有对应哈希状态时无法增量校验，重新开始
        this.resetChunks()
        offset = 0
        this.hasher = await createSHA256()
        this.hasher.init()
      }
      this.lastBytes = this.received
      this.lastTime = Date.now()
      this.onState?.(offset > 0 ? 'resuming' : 'downloading', { offset })
      this.emitProgress()

      let tokenRefreshed = false
      while (offset < this.totalBytes) {
        if (this.cancelled) {
          this.onState?.('paused', { receivedBytes: this.received })
          return null
        }
        const end = Math.min(offset + this.chunkSize, this.totalBytes) - 1
        this.controller = typeof AbortController !== 'undefined' ? new AbortController() : null
        const response = await this.fetchImpl(
          `${this.baseUrl}/tasks/${this.taskId}/download/content?token=${encodeURIComponent(this.info.downloadToken)}`,
          {
            headers: this.authHeaders({ Range: `bytes=${offset}-${end}` }),
            signal: this.controller?.signal
          }
        )
        if (response.status === 403 && !tokenRefreshed) {
          // 令牌过期：重新 start（会重新计数），再试一次
          tokenRefreshed = true
          this.info = await this.requestStart()
          continue
        }
        if (!response.ok) {
          throw formatError(await this.readErrorMessage(response))
        }
        const buffer = new Uint8Array(await response.arrayBuffer())
        if (response.status === 200) {
          // 服务端忽略 Range：按整文件处理
          this.chunks = [buffer]
          this.received = buffer.length
          this.hasher = await createSHA256()
          this.hasher.init()
          this.hasher.update(buffer)
          this.saveProgress(this.received)
          offset = this.received
          this.lastBytes = 0
          this.lastTime = Date.now()
          this.emitProgress()
          continue
        }
        if (!buffer.length) {
          break
        }
        this.chunks.push(buffer)
        this.hasher.update(buffer)
        this.received += buffer.length
        this.saveProgress(this.received)
        offset = this.received
        this.emitProgress()
      }

      if (this.cancelled) {
        this.onState?.('paused', { receivedBytes: this.received })
        return null
      }
      if (this.received !== this.totalBytes) {
        throw formatError(`下载不完整：已接收 ${this.received}/${this.totalBytes} 字节`)
      }
      this.onState?.('verifying')
      const sha256 = this.hasher.digest('hex')
      if (this.info.fileSha256 && sha256 !== String(this.info.fileSha256).toLowerCase()) {
        this.clearProgress()
        this.resetChunks()
        this.hasher = null
        this.info = null
        this.onState?.('hash-mismatch')
        throw formatError('文件 SHA-256 校验失败，下载内容可能已损坏，请重新下载')
      }
      const blob = new Blob(this.chunks, { type: 'application/octet-stream' })
      this.clearProgress()
      this.onState?.('completed', { sha256 })
      return { blob, fileName: this.fileName, sha256, fileSize: this.received }
    } catch (error) {
      if (this.cancelled) {
        this.onState?.('paused', { receivedBytes: this.received })
        return null
      }
      this.onState?.('error', error)
      throw error
    } finally {
      this.running = false
      this.controller = null
    }
  }
}

/** 触发浏览器保存（合并后的 Blob 或服务端返回的文件流）。 */
export function saveBlob(blob, fileName) {
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = fileName || 'download.bin'
  document.body.appendChild(link)
  link.click()
  document.body.removeChild(link)
  URL.revokeObjectURL(url)
}

export function clearDownloadProgress(taskId) {
  try {
    window.localStorage.removeItem(downloadProgressKey(taskId))
  } catch {
    // ignore
  }
}