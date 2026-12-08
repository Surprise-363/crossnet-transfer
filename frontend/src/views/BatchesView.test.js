import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'
import { createPinia } from 'pinia'
import BatchesView from './BatchesView.vue'
import { batchApi, channelApi, securityLevelApi, userApi, zoneApi } from '../api'

vi.mock('../api', () => ({
  batchApi: {
    create: vi.fn(),
    list: vi.fn(),
    detail: vi.fn(),
    submit: vi.fn(),
    cancel: vi.fn(),
    approve: vi.fn(),
    receive: vi.fn()
  },
  channelApi: { list: vi.fn() },
  userApi: { options: vi.fn() },
  zoneApi: { list: vi.fn() },
  securityLevelApi: { options: vi.fn() }
}))

vi.mock('../api/http', () => ({
  downloadBatchZip: vi.fn()
}))

const batch = {
  id: 21,
  batchNo: 'PB20261208-ABCDEF12',
  title: '季度资料归档',
  remark: '批量测试',
  senderName: '张三',
  receiverName: '李四',
  senderZone: 'INNER',
  senderZoneName: '内网',
  receiverZone: 'OUTER',
  receiverZoneName: '外网',
  status: 'PENDING_APPROVAL',
  totalFiles: 2,
  totalSize: 2 * 1024 * 1024,
  completedUploads: 2,
  createdAt: '2026-12-08T08:00:00Z',
  securityLevelCode: 'C',
  securityLevelName: '秘密',
  permissions: { canUpload: false, canSubmit: false, canCancel: true, canApprove: false, canReceive: false, canDownload: false },
  children: []
}

function render() {
  return mount(BatchesView, {
    global: { plugins: [ElementPlus, createPinia()], components: { ...ElementPlusIconsVue } }
  })
}

describe('BatchesView', () => {
  it('renders batch list with derived status and file summary', async () => {
    zoneApi.list.mockResolvedValue([])
    channelApi.list.mockResolvedValue({ zones: [], channels: [] })
    userApi.options.mockResolvedValue([])
    securityLevelApi.options.mockResolvedValue([
      { code: 'B', name: '内部', sortOrder: 20, retentionDays: 90 },
      { code: 'C', name: '秘密', sortOrder: 30, retentionDays: 180 }
    ])
    batchApi.list.mockResolvedValue({ items: [batch], total: 1, page: 1, size: 10 })

    const wrapper = render()
    await flushPromises()

    expect(batchApi.list).toHaveBeenCalledTimes(1)
    const text = wrapper.text()
    expect(text).toContain('PB20261208-ABCDEF12')
    expect(text).toContain('季度资料归档')
    expect(text).toContain('2 个文件')
    expect(text).toContain('待审批')
    expect(text).toContain('C · 秘密')
    expect(text).toContain('取消')
  })

  it('opens the create dialog and shows channel warning without channels', async () => {
    zoneApi.list.mockResolvedValue([])
    channelApi.list.mockResolvedValue({ zones: [], channels: [] })
    userApi.options.mockResolvedValue([])
    securityLevelApi.options.mockResolvedValue([
      { code: 'B', name: '内部', sortOrder: 20, retentionDays: 90 }
    ])
    batchApi.list.mockResolvedValue({ items: [], total: 0, page: 1, size: 10 })

    const wrapper = render()
    await flushPromises()
    const createButton = wrapper.findAll('button').find((button) => button.text().includes('新建批量传输'))
    expect(createButton).toBeTruthy()
    await createButton.trigger('click')
    await flushPromises()

    expect(channelApi.list).toHaveBeenCalled()
    expect(wrapper.text()).toContain('当前 IP 不在任何配置区域')
  })
})