import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'
import { createPinia, setActivePinia } from 'pinia'
import PreviewDialog from './PreviewDialog.vue'
import { previewApi } from '../api'

vi.mock('../api', () => ({
  previewApi: {
    meta: vi.fn(),
    preview: vi.fn()
  }
}))

function render(modelValue = true) {
  return mount(PreviewDialog, {
    props: {
      modelValue,
      task: { id: 77, fileName: '预览样例', fileSize: 24, detectedMimeType: 'text/plain' }
    },
    global: {
      plugins: [ElementPlus, createPinia()],
      components: { ...ElementPlusIconsVue }
    }
  })
}

beforeEach(() => {
  localStorage.setItem('crossnet_user', JSON.stringify({
    id: 2,
    username: 'alice',
    displayName: '张三',
    permissions: []
  }))
  setActivePinia(createPinia())
  globalThis.URL.createObjectURL = vi.fn(() => 'blob:preview-url')
  globalThis.URL.revokeObjectURL = vi.fn()
})

afterEach(() => {
  localStorage.clear()
  vi.clearAllMocks()
})

describe('PreviewDialog', () => {
  it('renders text preview with escaped pre content and dynamic watermark', async () => {
    previewApi.meta.mockResolvedValue({ supported: true, mime: 'text/plain', size: 24 })
    previewApi.preview.mockResolvedValue({
      data: { text: async () => '预览文本内容 <script>alert(1)</script>' },
      headers: { 'content-type': 'text/plain;charset=UTF-8' }
    })

    const wrapper = render()
    await flushPromises()

    expect(previewApi.meta).toHaveBeenCalledWith(77)
    expect(previewApi.preview).toHaveBeenCalledWith(77)
    const pre = wrapper.find('pre.preview-text')
    expect(pre.exists()).toBe(true)
    expect(pre.text()).toContain('预览文本内容')
    // <pre> 由 Vue 文本插值渲染，脚本标签被转义而不是执行
    expect(pre.html()).toContain('&lt;script&gt;')

    const watermark = wrapper.find('.preview-watermark')
    expect(watermark.exists()).toBe(true)
    expect(watermark.text()).toContain('张三')
    expect(watermark.text()).toContain('禁止外传')
    expect(wrapper.findAll('.preview-watermark span').length).toBeGreaterThan(1)
  })

  it('renders image preview through objectURL', async () => {
    previewApi.meta.mockResolvedValue({ supported: true, mime: 'image/png', size: 8 })
    previewApi.preview.mockResolvedValue({
      data: new Blob([new Uint8Array([1, 2, 3])], { type: 'image/png' }),
      headers: { 'content-type': 'image/png' }
    })

    const wrapper = render()
    await flushPromises()

    const image = wrapper.find('img.preview-image')
    expect(image.exists()).toBe(true)
    expect(image.attributes('src')).toBe('blob:preview-url')
    expect(globalThis.URL.createObjectURL).toHaveBeenCalledTimes(1)
    expect(wrapper.find('.preview-watermark').text()).toContain('禁止外传')
  })

  it('shows backend message when mime is unsupported and skips blob request', async () => {
    previewApi.meta.mockResolvedValue({ supported: false, mime: 'application/msword', size: 1024 })

    const wrapper = render()
    await flushPromises()

    expect(previewApi.preview).not.toHaveBeenCalled()
    expect(wrapper.text()).toContain('暂不支持在线预览，请下载后查看')
    expect(wrapper.find('.preview-watermark').exists()).toBe(false)
  })

  it('surfaces backend JSON error message for size limit (413)', async () => {
    previewApi.meta.mockResolvedValue({ supported: true, mime: 'application/pdf', size: 30 * 1024 * 1024 })
    previewApi.preview.mockRejectedValue({
      response: {
        data: new Blob([JSON.stringify({ code: 413, message: '文件大小超过在线预览上限（20MB），请下载后查看' })])
      }
    })

    const wrapper = render()
    await flushPromises()

    expect(wrapper.text()).toContain('文件大小超过在线预览上限')
    expect(wrapper.text()).toContain('下载文件')
  })

  it('revokes the object URL when the dialog closes', async () => {
    previewApi.meta.mockResolvedValue({ supported: true, mime: 'application/pdf', size: 8 })
    previewApi.preview.mockResolvedValue({
      data: new Blob([new Uint8Array([1])], { type: 'application/pdf' }),
      headers: { 'content-type': 'application/pdf' }
    })

    const wrapper = render()
    await flushPromises()
    expect(wrapper.find('iframe.preview-pdf').exists()).toBe(true)

    await wrapper.setProps({ modelValue: false })
    await flushPromises()
    expect(globalThis.URL.revokeObjectURL).toHaveBeenCalledWith('blob:preview-url')
  })
})