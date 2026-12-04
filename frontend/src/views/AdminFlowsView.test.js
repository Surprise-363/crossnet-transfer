import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'
import AdminFlowsView from './AdminFlowsView.vue'
import { flowApi, userApi } from '../api'

vi.mock('../api', () => ({
  flowApi: {
    adminList: vi.fn(),
    create: vi.fn(),
    update: vi.fn(),
    remove: vi.fn()
  },
  userApi: { list: vi.fn() }
}))

const builtinFlow = {
  id: 1,
  code: 'DEFAULT',
  name: '默认审批',
  description: null,
  enabled: true,
  builtin: true,
  nodes: [
    { id: 11, nodeOrder: 1, name: '审批', approverType: 'PERMISSION', approverValue: 'task:approve', signType: 'ANY' }
  ]
}

const customFlow = {
  id: 2,
  code: 'TWO_LEVEL',
  name: '两级审批',
  description: '部门加安全两级审批',
  enabled: false,
  builtin: false,
  nodes: [
    { id: 21, nodeOrder: 1, name: '部门审批', approverType: 'PERMISSION', approverValue: 'task:approve', signType: 'ANY' },
    { id: 22, nodeOrder: 2, name: '安全审批', approverType: 'USER', approverValue: '5', signType: 'ALL' }
  ]
}

function render() {
  return mount(AdminFlowsView, {
    global: { plugins: [ElementPlus], components: { ...ElementPlusIconsVue } }
  })
}

describe('AdminFlowsView', () => {
  it('renders flows and disables delete for builtin flows', async () => {
    flowApi.adminList.mockResolvedValue([builtinFlow, customFlow])
    userApi.list.mockResolvedValue([])
    const wrapper = render()
    await flushPromises()

    const text = wrapper.text()
    expect(text).toContain('DEFAULT')
    expect(text).toContain('默认审批')
    expect(text).toContain('TWO_LEVEL')
    expect(text).toContain('两级审批')
    expect(text).toContain('内置')
    expect(text).toContain('停用')

    const deleteButtons = wrapper.findAll('button').filter((button) => button.text() === '删除')
    expect(deleteButtons).toHaveLength(2)
    expect(deleteButtons[0].attributes('disabled')).toBeDefined()
    expect(deleteButtons[1].attributes('disabled')).toBeUndefined()
  })

  it('opens the create dialog with one node row and supports adding nodes', async () => {
    flowApi.adminList.mockResolvedValue([])
    userApi.list.mockResolvedValue([])
    const wrapper = render()
    await flushPromises()

    const createButton = wrapper.findAll('button').find((button) => button.text().includes('新建审批流'))
    await createButton.trigger('click')
    await flushPromises()

    expect(wrapper.find('.el-dialog').exists()).toBe(true)
    expect(wrapper.findAll('.el-dialog .el-table__row')).toHaveLength(1)

    const addButton = wrapper.findAll('.el-dialog button').find((button) => button.text().includes('添加节点'))
    await addButton.trigger('click')
    await flushPromises()

    expect(wrapper.findAll('.el-dialog .el-table__row')).toHaveLength(2)
  })
})