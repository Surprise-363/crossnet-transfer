import { describe, expect, it, vi } from 'vitest'

vi.mock('../api', () => ({
  securityLevelApi: { options: vi.fn() }
}))

async function freshSetup() {
  vi.resetModules()
  const { securityLevelApi } = await import('../api')
  const { useSecurityLevels } = await import('./useSecurityLevels')
  return { securityLevelApi, useSecurityLevels }
}

const OPTIONS = [
  { code: 'A', name: '公开', sortOrder: 10, retentionDays: 30 },
  { code: 'B', name: '内部', sortOrder: 20, retentionDays: 90 },
  { code: 'C', name: '秘密', sortOrder: 30, retentionDays: 0 }
]

describe('useSecurityLevels', () => {
  it('loads options, defaults to B and labels codes with retention hints', async () => {
    const { securityLevelApi, useSecurityLevels } = await freshSetup()
    securityLevelApi.options.mockResolvedValue(OPTIONS)
    const { levels, load, label, optionLabel, defaultCode, find } = useSecurityLevels()

    expect(defaultCode()).toBe('')
    await load()
    expect(levels.value).toHaveLength(3)
    expect(defaultCode()).toBe('B')
    expect(label('A')).toBe('公开')
    expect(label('UNKNOWN')).toBe('UNKNOWN')
    expect(label(null)).toBe('-')
    expect(optionLabel(find('B'))).toBe('内部（留存 90 天）')
    expect(optionLabel(find('C'))).toBe('秘密（永久留存）')
  })

  it('caches requests and refreshes on demand', async () => {
    const { securityLevelApi, useSecurityLevels } = await freshSetup()
    securityLevelApi.options.mockResolvedValue(OPTIONS)
    const { load, refresh, label } = useSecurityLevels()

    await load()
    await load()
    expect(securityLevelApi.options).toHaveBeenCalledTimes(1)

    securityLevelApi.options.mockResolvedValue([
      { code: 'B', name: '内部资料', sortOrder: 20, retentionDays: 90 }
    ])
    await refresh()
    expect(securityLevelApi.options).toHaveBeenCalledTimes(2)
    expect(label('B')).toBe('内部资料')
  })

  it('allows retry after a failed load', async () => {
    const { securityLevelApi, useSecurityLevels } = await freshSetup()
    securityLevelApi.options.mockRejectedValueOnce(new Error('network'))
    const { load, label } = useSecurityLevels()

    await expect(load()).rejects.toThrow('network')
    securityLevelApi.options.mockResolvedValue(OPTIONS)
    await load()
    expect(label('C')).toBe('秘密')
  })
})