import { describe, expect, it } from 'vitest'
import { isPreviewableMime, normalizeMime } from './preview'

describe('preview mime helpers', () => {
  it('accepts pdf, bitmaps and text types', () => {
    expect(isPreviewableMime('application/pdf')).toBe(true)
    expect(isPreviewableMime('image/png')).toBe(true)
    expect(isPreviewableMime('image/jpeg')).toBe(true)
    expect(isPreviewableMime('IMAGE/WEBP')).toBe(true)
    expect(isPreviewableMime('text/plain; charset=UTF-8')).toBe(true)
    expect(isPreviewableMime('text/csv')).toBe(true)
  })

  it('rejects office, archives, svg and empty mime', () => {
    expect(isPreviewableMime('application/msword')).toBe(false)
    expect(isPreviewableMime('application/vnd.openxmlformats-officedocument.wordprocessingml.document')).toBe(false)
    expect(isPreviewableMime('application/zip')).toBe(false)
    expect(isPreviewableMime('image/svg+xml')).toBe(false)
    expect(isPreviewableMime('')).toBe(false)
    expect(isPreviewableMime(null)).toBe(false)
  })

  it('normalizes parameters and case', () => {
    expect(normalizeMime('Text/Plain; charset=UTF-8')).toBe('text/plain')
    expect(normalizeMime('Application/PDF')).toBe('application/pdf')
  })
})