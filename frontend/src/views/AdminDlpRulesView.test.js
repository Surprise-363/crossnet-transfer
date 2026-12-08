import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'
import AdminDlpRulesView from './AdminDlpRulesView.vue'
import { dlpApi } from '../api'

vi.mock('../api', () => ({
  dlpApi: {
    list: vi.fn(),
    create: vi.fn(),
    update: vi.fn(),
    remove: vi.fn(),
    test: vi.fn()
  }
}))

const seedRules = [
  {
    id: 1,
    name: '身份证号',
    pattern: '\\b\\d{17}[\\dXx]\\b',
    severity: 'HIGH',
    action: 'WARN',
    enabled: true,
    description: '18 位居民身份证号',
    createdAt: '2026-12-08T08:00:00Z',
    updatedAt: '2026-12-08T08:00:00Z'
  },
  {
    id: 3,
    name: '手机号',
    pattern: '\\b1[3-9]\\d{9}\\b',
    severity: 'LOW',
    action: 'WARN',
    enabled: false,
    description: '中国大陆手机号',
    createdAt: '2026-12-08T08:00:00Z',
    updatedAt: '2026-12-08T08:00:00Z'
  },
  {
    id: 4,
    name: '阻断示例',
    pattern: '\\b199\\d{8}\\b',
    severity: 'MEDIUM',
    action: 'BLOCK',
    enabled: true,
    description: null,
    createdAt: '2026-12-08T08:00:00Z',
    updatedAt: '2026-12-08T08:00:00Z'
  }
]

function render() {
  return mount(AdminDlpRulesView, {
    global: { plugins: [ElementPlus], components: { ...ElementPlusIconsVue } }
  })
}

describe('AdminDlpRulesView', () => {
  it('renders seeded rules with severity and actions', async () => {
    dlpApi.list.mockResolvedValue(seedRules)
    const wrapper = render()
    await flushPromises()

    expect(dlpApi.list).toHaveBeenCalledTimes(1)
    const text = wrapper.text()
    expect(text).toContain('身份证号')
    expect(text).toContain('手机号')
    expect(text).toContain('HIGH')
    expect(text).toContain('告警')
    expect(text).toContain('阻断')
    expect(text).toContain('启用')
    expect(text).toContain('停用')
    expect(text).toContain('正则在线测试')
  })

  it('creates a rule through the dialog', async () => {
    dlpApi.list.mockResolvedValue([])
    dlpApi.create.mockResolvedValue({})
    const wrapper = render()
    await flushPromises()

    const createButton = wrapper.findAll('button').find((button) => button.text().includes('新建规则'))
    await createButton.trigger('click')
    await flushPromises()
    expect(wrapper.find('.el-dialog').exists()).toBe(true)

    Object.assign(wrapper.vm.form, {
      name: '客户手机号',
      pattern: '\\b1[3-9]\\d{9}\\b',
      severity: 'LOW',
      action: 'WARN',
      enabled: true,
      description: '测试规则'
    })
    await wrapper.vm.save()
    await flushPromises()

    expect(dlpApi.create).toHaveBeenCalledWith({
      name: '客户手机号',
      pattern: '\\b1[3-9]\\d{9}\\b',
      severity: 'LOW',
      action: 'WARN',
      enabled: true,
      description: '测试规则'
    })
  })

  it('runs the regex tester and shows the match count', async () => {
    dlpApi.list.mockResolvedValue(seedRules)
    dlpApi.test.mockResolvedValue({ matched: true, matchCount: 2 })
    const wrapper = render()
    await flushPromises()

    wrapper.vm.tester.pattern = '\\b1[3-9]\\d{9}\\b'
    wrapper.vm.tester.sample = '联系 13800138000 或 13900139000'
    await wrapper.vm.runTest()
    await flushPromises()

    expect(dlpApi.test).toHaveBeenCalledWith('\\b1[3-9]\\d{9}\\b', '联系 13800138000 或 13900139000')
    expect(wrapper.text()).toContain('命中 2 次')
  })

  it('shows zero match result as not matched', async () => {
    dlpApi.list.mockResolvedValue([])
    dlpApi.test.mockResolvedValue({ matched: false, matchCount: 0 })
    const wrapper = render()
    await flushPromises()

    wrapper.vm.tester.pattern = '\\babc\\b'
    wrapper.vm.tester.sample = '没有英文'
    await wrapper.vm.runTest()
    await flushPromises()

    expect(wrapper.text()).toContain('未匹配')
  })
})