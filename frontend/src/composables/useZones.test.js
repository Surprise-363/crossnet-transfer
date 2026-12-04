import { describe, expect, it, vi } from 'vitest'

vi.mock('../api', () => ({
  zoneApi: { list: vi.fn() }
}))

async function freshSetup() {
  vi.resetModules()
  const { zoneApi } = await import('../api')
  const { useZones } = await import('./useZones')
  return { zoneApi, useZones }
}

describe('useZones', () => {
  it('labels codes from backend zones and falls back to the raw code', async () => {
    const { zoneApi, useZones } = await freshSetup()
    zoneApi.list.mockResolvedValue([
      { id: 1, code: 'INNER', name: '内网', builtin: true, enabled: true },
      { id: 3, code: 'DMZ', name: '隔离区', builtin: false, enabled: true }
    ])
    const { zones, label, load } = useZones()

    expect(label('INNER')).toBe('INNER')
    await load()
    expect(zones.value).toHaveLength(2)
    expect(label('INNER')).toBe('内网')
    expect(label('DMZ')).toBe('隔离区')
    expect(label('UNKNOWN')).toBe('UNKNOWN')
    expect(label(null)).toBe('-')
  })

  it('caches the request and refreshes on demand', async () => {
    const { zoneApi, useZones } = await freshSetup()
    zoneApi.list.mockResolvedValue([{ id: 1, code: 'INNER', name: '内网' }])
    const { label, load, refresh } = useZones()

    await load()
    await load()
    expect(zoneApi.list).toHaveBeenCalledTimes(1)

    zoneApi.list.mockResolvedValue([{ id: 1, code: 'INNER', name: '办公内网' }])
    await refresh()
    expect(zoneApi.list).toHaveBeenCalledTimes(2)
    expect(label('INNER')).toBe('办公内网')
  })

  it('allows retry after a failed load', async () => {
    const { zoneApi, useZones } = await freshSetup()
    zoneApi.list.mockRejectedValueOnce(new Error('network'))
    const { label, load } = useZones()

    await expect(load()).rejects.toThrow('network')
    zoneApi.list.mockResolvedValue([{ id: 2, code: 'OUTER', name: '外网' }])
    await load()
    expect(label('OUTER')).toBe('外网')
  })
})