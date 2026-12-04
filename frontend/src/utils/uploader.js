import { createSHA256 } from 'hash-wasm'
import { uploadApi } from '../api'

export async function computeFileSha256(file, onProgress) {
  const hasher = await createSHA256()
  hasher.init()
  const step = 4 * 1024 * 1024
  for (let offset = 0; offset < file.size; offset += step) {
    const slice = file.slice(offset, Math.min(offset + step, file.size))
    const buffer = await slice.arrayBuffer()
    hasher.update(new Uint8Array(buffer))
    if (onProgress) {
      onProgress(Math.min(offset + step, file.size) / file.size)
    }
  }
  return hasher.digest('hex')
}

export class ChunkUploader {
  constructor({ taskId, file, concurrency = 3, onProgress, onState }) {
    this.taskId = taskId
    this.file = file
    this.concurrency = concurrency
    this.onProgress = onProgress
    this.onState = onState
    this.cancelled = false
    this.running = false
    this.totalChunks = 0
    this.chunkSize = 0
    this.uploadedCount = 0
    this.loadedBytes = 0
    this.lastBytes = 0
    this.lastTime = 0
    this.speed = 0
  }

  cancel() {
    this.cancelled = true
  }

  emitProgress() {
    const now = Date.now()
    if (this.lastTime && now > this.lastTime) {
      const delta = this.loadedBytes - this.lastBytes
      const instant = (delta / (now - this.lastTime)) * 1000
      this.speed = this.speed ? this.speed * 0.6 + instant * 0.4 : instant
    }
    this.lastBytes = this.loadedBytes
    this.lastTime = now
    const percent = this.file.size ? Math.min(100, (this.loadedBytes / this.file.size) * 100) : 0
    if (this.onProgress) {
      this.onProgress({
        percent,
        uploadedChunks: this.uploadedCount,
        totalChunks: this.totalChunks,
        uploadedBytes: this.loadedBytes,
        speed: this.speed
      })
    }
  }

  async start() {
    if (this.running) return
    this.running = true
    this.cancelled = false
    try {
      if (this.onState) this.onState('preparing')
      const init = await uploadApi.init(this.taskId)
      if (init.uploadStatus === 'COMPLETED') {
        this.uploadedCount = init.totalChunks
        this.loadedBytes = init.fileSize
        this.totalChunks = init.totalChunks
        this.emitProgress()
        if (this.onState) this.onState('completed')
        return
      }
      if (this.file.size !== init.fileSize) {
        throw new Error(`所选文件大小与任务不一致，应为 ${init.fileSize} 字节`)
      }
      this.chunkSize = init.chunkSize
      this.totalChunks = init.totalChunks
      const uploaded = new Set(init.uploadedChunks || [])
      this.uploadedCount = uploaded.size
      this.loadedBytes = Array.from(uploaded).reduce((sum, index) => {
        const start = index * init.chunkSize
        return sum + Math.min(init.chunkSize, init.fileSize - start)
      }, 0)
      this.emitProgress()
      if (this.onState) this.onState('uploading')

      const queue = []
      for (let i = 0; i < init.totalChunks; i++) {
        if (!uploaded.has(i)) queue.push(i)
      }
      let cursor = 0
      const workers = Math.max(1, Math.min(this.concurrency, queue.length || 1))
      const worker = async () => {
        while (!this.cancelled) {
          const position = cursor
          if (position >= queue.length) return
          cursor += 1
          const index = queue[position]
          const start = index * init.chunkSize
          const end = Math.min(start + init.chunkSize, init.fileSize)
          const blob = this.file.slice(start, end)
          const formData = new FormData()
          formData.append('file', blob, `${this.taskId}-${index}.part`)
          await uploadApi.chunk(this.taskId, index, formData)
          this.uploadedCount += 1
          this.loadedBytes += blob.size
          this.emitProgress()
        }
      }
      await Promise.all(Array.from({ length: workers }, () => worker()))

      if (this.cancelled) {
        if (this.onState) this.onState('paused')
        return
      }
      if (this.uploadedCount < this.totalChunks) {
        throw new Error('仍有分片未上传完成，请重试')
      }
      if (this.onState) this.onState('merging')
      await uploadApi.complete(this.taskId)
      this.loadedBytes = this.file.size
      this.emitProgress()
      if (this.onState) this.onState('completed')
    } catch (error) {
      if (this.onState) this.onState('error', error)
      throw error
    } finally {
      this.running = false
    }
  }
}