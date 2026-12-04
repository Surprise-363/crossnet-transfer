import crypto from 'node:crypto'
import { beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('../api', () => ({
  uploadApi: {
    init: vi.fn(),
    chunk: vi.fn(),
    complete: vi.fn()
  }
}))

import { uploadApi } from '../api'
import { ChunkUploader, computeFileSha256 } from './uploader'

beforeEach(() => {
  vi.clearAllMocks()
})

function makeFile(size) {
  const bytes = crypto.randomBytes(size)
  return { file: new File([bytes], 'sample.bin'), bytes }
}

describe('computeFileSha256', () => {
  it('matches Node crypto digest', async () => {
    const { file, bytes } = makeFile(300 * 1024)
    const expected = crypto.createHash('sha256').update(bytes).digest('hex')
    const actual = await computeFileSha256(file)
    expect(actual).toBe(expected)
  })
})

describe('ChunkUploader', () => {
  it('resumes from server-side uploaded chunks and completes', async () => {
    const { file } = makeFile(2500)
    uploadApi.init.mockResolvedValue({
      taskId: 1,
      chunkSize: 1000,
      totalChunks: 3,
      fileSize: 2500,
      uploadStatus: 'UPLOADING',
      uploadedChunks: [0]
    })
    uploadApi.chunk.mockResolvedValue({})
    uploadApi.complete.mockResolvedValue({ sha256: 'stub', fileSize: 2500 })

    const states = []
    const progress = []
    const uploader = new ChunkUploader({
      taskId: 1,
      file,
      concurrency: 2,
      onState: (state) => states.push(state),
      onProgress: (item) => progress.push({ ...item })
    })
    await uploader.start()

    const uploadedIndexes = uploadApi.chunk.mock.calls.map((call) => call[1]).sort((a, b) => a - b)
    expect(uploadedIndexes).toEqual([1, 2])
    expect(uploadApi.complete).toHaveBeenCalledTimes(1)
    expect(states).toContain('uploading')
    expect(states).toContain('merging')
    expect(states[states.length - 1]).toBe('completed')
    expect(progress[progress.length - 1].percent).toBe(100)
    expect(progress[progress.length - 1].uploadedChunks).toBe(3)
  })

  it('skips upload when server reports COMPLETED', async () => {
    const { file } = makeFile(2500)
    uploadApi.init.mockResolvedValue({
      taskId: 2,
      chunkSize: 1000,
      totalChunks: 3,
      fileSize: 2500,
      uploadStatus: 'COMPLETED',
      uploadedChunks: []
    })

    const states = []
    const uploader = new ChunkUploader({
      taskId: 2,
      file,
      onState: (state) => states.push(state)
    })
    await uploader.start()

    expect(uploadApi.chunk).not.toHaveBeenCalled()
    expect(uploadApi.complete).not.toHaveBeenCalled()
    expect(states[states.length - 1]).toBe('completed')
  })

  it('rejects when selected file size does not match the task', async () => {
    const { file } = makeFile(1000)
    uploadApi.init.mockResolvedValue({
      taskId: 3,
      chunkSize: 1000,
      totalChunks: 2,
      fileSize: 2000,
      uploadStatus: 'NOT_STARTED',
      uploadedChunks: []
    })

    const states = []
    const uploader = new ChunkUploader({
      taskId: 3,
      file,
      onState: (state) => states.push(state)
    })

    await expect(uploader.start()).rejects.toThrow('文件大小与任务不一致')
    expect(states[states.length - 1]).toBe('error')
  })
})