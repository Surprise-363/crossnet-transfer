import { describe, expect, it } from 'vitest'
import { mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import TaskStatusTag from './TaskStatusTag.vue'

function render(status) {
  return mount(TaskStatusTag, {
    props: { status },
    global: { plugins: [ElementPlus] }
  })
}

describe('TaskStatusTag', () => {
  it('renders the Chinese label for a known status', () => {
    const wrapper = render('PENDING_APPROVAL')
    expect(wrapper.text()).toContain('待审批')
    expect(wrapper.find('.el-tag').exists()).toBe(true)
  })

  it('renders rejected status with danger tag', () => {
    const wrapper = render('REJECTED')
    expect(wrapper.text()).toContain('已驳回')
    expect(wrapper.find('.el-tag--danger').exists()).toBe(true)
  })

  it('falls back to raw status text', () => {
    const wrapper = render('CUSTOM_STATE')
    expect(wrapper.text()).toContain('CUSTOM_STATE')
  })
})