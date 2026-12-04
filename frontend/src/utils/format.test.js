import { describe, expect, it } from 'vitest'
import {
  canDownloadByPolicy,
  downloadQuotaLabel,
  eventMeta,
  formatBytes,
  formatInterval,
  formatTime,
  isApprovalOverdue,
  isDownloadExhausted,
  isExpired,
  statusMeta
} from './format'

describe('formatBytes', () => {
  it('formats common sizes', () => {
    expect(formatBytes(0)).toBe('0 B')
    expect(formatBytes(512)).toBe('512 B')
    expect(formatBytes(1024)).toBe('1.0 KB')
    expect(formatBytes(1536)).toBe('1.5 KB')
    expect(formatBytes(10 * 1024 * 1024)).toBe('10.0 MB')
  })

  it('handles invalid input', () => {
    expect(formatBytes(null)).toBe('-')
    expect(formatBytes(undefined)).toBe('-')
    expect(formatBytes(Number.NaN)).toBe('-')
  })
})

describe('formatTime', () => {
  it('formats ISO time and empty values', () => {
    expect(formatTime(null)).toBe('-')
    expect(formatTime('2026-12-03T08:05:09Z')).toMatch(/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}$/)
  })
})

describe('formatInterval', () => {
  it('picks the largest whole unit', () => {
    expect(formatInterval(3600000)).toBe('1 小时')
    expect(formatInterval(7200000)).toBe('2 小时')
    expect(formatInterval(300000)).toBe('5 分钟')
    expect(formatInterval(90000)).toBe('90 秒')
    expect(formatInterval(1500)).toBe('1500 毫秒')
  })

  it('handles invalid input', () => {
    expect(formatInterval(null)).toBe('-')
    expect(formatInterval(undefined)).toBe('-')
    expect(formatInterval(0)).toBe('-')
    expect(formatInterval(-1000)).toBe('-')
    expect(formatInterval(Number.NaN)).toBe('-')
  })
})

describe('metadata maps', () => {
  it('returns Chinese labels and tag types', () => {
    expect(statusMeta('PENDING_APPROVAL')).toEqual({ label: '待审批', type: 'warning' })
    expect(statusMeta('RECEIVED')).toEqual({ label: '已接收', type: 'success' })
  })

  it('falls back for unknown values', () => {
    expect(statusMeta('UNKNOWN')).toEqual({ label: 'UNKNOWN', type: 'info' })
  })
})

describe('download policy helpers', () => {
  const future = new Date(Date.now() + 86400000).toISOString()
  const past = new Date(Date.now() - 86400000).toISOString()

  it('detects expiry and quota exhaustion', () => {
    expect(isExpired({ expireAt: past })).toBe(true)
    expect(isExpired({ expireAt: future })).toBe(false)
    expect(isExpired({})).toBe(false)
    expect(isDownloadExhausted({ maxDownloads: 2, downloadCount: 2 })).toBe(true)
    expect(isDownloadExhausted({ maxDownloads: 0, downloadCount: 99 })).toBe(false)
  })

  it('computes download availability and labels', () => {
    const available = { expireAt: future, maxDownloads: 3, downloadCount: 1 }
    expect(canDownloadByPolicy(available)).toBe(true)
    expect(downloadQuotaLabel(available)).toBe('1/3')
    expect(downloadQuotaLabel({ maxDownloads: 0, downloadCount: 5 })).toBe('不限')
    expect(downloadQuotaLabel({ expireAt: past, maxDownloads: 0 })).toBe('已过期')
    expect(canDownloadByPolicy({ expireAt: past, maxDownloads: 0 })).toBe(false)
    expect(canDownloadByPolicy({ maxDownloads: 1, downloadCount: 1 })).toBe(false)
  })
})

describe('approval portal helpers', () => {
  const past = new Date(Date.now() - 3600000).toISOString()
  const future = new Date(Date.now() + 3600000).toISOString()

  it('detects overdue pending approvals only', () => {
    expect(isApprovalOverdue({ status: 'PENDING_APPROVAL', approvalDueAt: past })).toBe(true)
    expect(isApprovalOverdue({ status: 'PENDING_APPROVAL', approvalDueAt: future })).toBe(false)
    expect(isApprovalOverdue({ status: 'TRANSFERRED', approvalDueAt: past })).toBe(false)
    expect(isApprovalOverdue(null)).toBe(false)
  })

  it('maps workflow event labels', () => {
    expect(eventMeta('DELEGATED')).toEqual({ label: '转审', type: 'warning' })
    expect(eventMeta('TRANSFERRED').label).toBe('完成摆渡')
    expect(eventMeta('UNKNOWN_EVENT').label).toBe('UNKNOWN_EVENT')
  })
})