import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'
import AdminSecurityLevelsView from './AdminSecurityLevelsView.vue'
import { flowApi, securityLevelApi } from '../api'

vi.mock('../api', () => ({
  securityLevelApi: {
    options: vi.fn(),
    adminList: vi.fn(),
    create: vi.fn(),
    update: vi.fn(),
    remove: vi.fn()
  },
  flowApi: { options: vi.fn() }
}))

const builtinLevels = [
  {
    id: 1,
    code: 'A',
    name: '公开',
    sortOrder: 10,
    description: '可对外公开的资料',
    retentionDays: 30,
    secureDelete: false,
    defaultFlowCode: null,
    enabled: true,
    builtin: true
  },
  {
    id: 2,
    code: 'B',
    name: '内部',
    sortOrder: 20,
    description: null,
    retentionDays: 90,
    secureDelete: false,
    defaultFlowCode: null,
    enabled: true,
    builtin: true
  },
  {
    id: 9,
    code: 'SECRET_X',
    name: '自定义秘密',
    sortOrder: 99,
    description: '自定义',
    retentionDays: 0,
    secureDelete: true,
    defaultFlowCode: 'DEFAULT',
    enabled: false,
    builtin: false
  }
]

function render() {
  return mount(AdminSecurityLevelsView, {
    global: { plugins: [ElementPlus], components: { ...ElementPlusIconsVue } }
  })
}

describe('AdminSecurityLevelsView', () => {
  it('renders security levels with retention and disables delete for builtin levels', async () => {
    securityLevelApi.adminList.mockResolvedValue(builtinLevels)
    flowApi.options.mockResolvedValue([])

    const wrapper = render()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('公开')
    expect(text).toContain('内部')
    expect(text).toContain('30 天')
    expect(text).toContain('90 天')
    expect(text).toContain('永久')
    expect(text).toContain('SECRET_X')
    expect(text).toContain('要求')
    expect(text).toContain('停用')
    expect(text).toContain('DEFAULT')

    const deleteButtons = wrapper.findAll('button').filter((button) => button.text() === '删除')
    expect(deleteButtons).toHaveLength(3)
    expect(deleteButtons[0].attributes('disabled')).toBeDefined()
    expect(deleteButtons[1].attributes('disabled')).toBeDefined()
    expect(deleteButtons[2].attributes('disabled')).toBeUndefined()
  })

  it('opens the create dialog with default retention and loads flow options', async () => {
    securityLevelApi.adminList.mockResolvedValue([])
    flowApi.options.mockResolvedValue([{ id: 1, code: 'DEFAULT', name: '默认审批' }])

    const wrapper = render()
    await flushPromises()

    const createButton = wrapper.findAll('button').find((button) => button.text().includes('新建密级'))
    expect(createButton).toBeTruthy()
    await createButton.trigger('click')
    await flushPromises()

    expect(wrapper.find('.el-dialog').exists()).toBe(true)
    expect(wrapper.find('.el-dialog').text()).toContain('密级编码')
    expect(flowApi.options).toHaveBeenCalled()
  })
})