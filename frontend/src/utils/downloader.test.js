import crypto from 'node:crypto'
import { describe, expect, it, vi } from 'vitest'
import { ResumableDownloader, downloadProgressKey } from './downloader'

function memoryStorage() {
  const map = new Map()
  return {
    getItem: (key) => (map.has(key) ? map.get(key) : null),
    setItem: (key, value) => map.set(key, String(value)),
    removeItem: (key) => map.delete(key)
  }
}

function jsonResponse(data, status = 200) {
  return {
    ok: status >= 200 && status < 300,
    status,
    json: async () => data
  }
}

function sliceResponse(bytes, status, rangeHeader) {
  const match = /bytes=(\d+)-(\d+)/.exec(rangeHeader || '')
  const start = Number(match[1])
  const end = Math.min(Number(match[2]), bytes.length - 1)
  const chunk = bytes.slice(start, end + 1)
  return {
    ok: true,
    status,
    arrayBuffer: async () => chunk.buffer.slice(chunk.byteOffset, chunk.byteOffset + chunk.byteLength)
  }
}

describe('ResumableDownloader', () => {
  it('downloads in ranges, records progress and resumes after interruption', async () => {
    const bytes = crypto.randomBytes(2500)
    const sha = crypto.createHash('sha256').update(bytes).digest('hex')
    const storage = memoryStorage()
    const ranges = []
    let startCalls = 0
    let shouldPause = true

    const fetchImpl = vi.fn(async (url, options = {}) => {
      if (url.endsWith('/download/start')) {
        startCalls += 1
        return jsonResponse({
          code: 0,
          message: 'ok',
          data: { downloadToken: 'token-1', fileName: 'sample.bin', fileSize: bytes.length, fileSha256: sha }
        })
      }
      ranges.push(options.headers.Range)
      return sliceResponse(bytes, 206, options.headers.Range)
    })

    const downloader = new ResumableDownloader({
      taskId: 7,
      chunkSize: 1000,
      fetchImpl,
      storage,
      getAuthToken: () => 'auth-token',
      onProgress: ({ receivedBytes }) => {
        if (shouldPause && receivedBytes === 1000) {
          shouldPause = false
          downloader.cancel()
        }
      }
    })

    const paused = await downloader.start()
    expect(paused).toBeNull()
    expect(ranges).toEqual(['bytes=0-999'])
    expect(storage.getItem(downloadProgressKey(7))).toBe('1000')

    const result = await downloader.start()
    expect(startCalls).toBe(1) // 续传复用令牌，不重复计数
    expect(ranges).toEqual(['bytes=0-999', 'bytes=1000-1999', 'bytes=2000-2499'])
    expect(result.fileSize).toBe(2500)
    const downloaded = Buffer.from(await result.blob.arrayBuffer())
    expect(downloaded.length).toBe(bytes.length)
    expect(crypto.createHash('sha256').update(downloaded).digest('hex')).toBe(sha)
    expect(storage.getItem(downloadProgressKey(7))).toBeNull()
  })

  it('rejects when the merged content hash differs from the declared sha256', async () => {
    const bytes = crypto.randomBytes(1500)
    const storage = memoryStorage()
    const fetchImpl = vi.fn(async (url, options = {}) => {
      if (url.endsWith('/download/start')) {
        return jsonResponse({
          code: 0,
          message: 'ok',
          data: { downloadToken: 't', fileName: 'bad.bin', fileSize: bytes.length, fileSha256: 'f'.repeat(64) }
        })
      }
      return sliceResponse(bytes, 206, options.headers.Range)
    })
    const states = []
    const downloader = new ResumableDownloader({
      taskId: 8,
      chunkSize: 1000,
      fetchImpl,
      storage,
      getAuthToken: () => 'auth-token',
      onState: (state) => states.push(state)
    })

    await expect(downloader.start()).rejects.toThrow('SHA-256')
    expect(states).toContain('hash-mismatch')
  })

  it('surfaces start failures such as exhausted download quota', async () => {
    const fetchImpl = vi.fn(async () => jsonResponse({ code: 403, message: '下载次数已达上限，无法下载', data: null }, 403))
    const downloader = new ResumableDownloader({
      taskId: 9,
      fetchImpl,
      storage: memoryStorage(),
      getAuthToken: () => 'auth-token'
    })
    await expect(downloader.start()).rejects.toThrow('下载次数已达上限')
  })

  it('rejects oversized files before buffering in memory', async () => {
    const fetchImpl = vi.fn(async () =>
      jsonResponse({
        code: 0,
        message: 'ok',
        data: { downloadToken: 't', fileName: 'huge.bin', fileSize: 4096, fileSha256: 'a'.repeat(64) }
      })
    )
    const downloader = new ResumableDownloader({
      taskId: 10,
      fetchImpl,
      storage: memoryStorage(),
      getAuthToken: () => 'auth-token',
      maxMemoryBytes: 1024
    })
    await expect(downloader.start()).rejects.toThrow('浏览器内存')
  })
})