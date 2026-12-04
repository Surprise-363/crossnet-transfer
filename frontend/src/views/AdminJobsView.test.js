import { describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import ElementPlus from 'element-plus'
import * as ElementPlusIconsVue from '@element-plus/icons-vue'
import AdminJobsView from './AdminJobsView.vue'
import { jobApi } from '../api'

vi.mock('../api', () => ({
  jobApi: {
    list: vi.fn(),
    update: vi.fn(),
    run: vi.fn(),
    logs: vi.fn()
  }
}))

const job = {
  id: 1,
  code: 'APPROVAL_TIMEOUT_SCAN',
  name: '审批超时扫描',
  description: '扫描超时未审批的任务并提醒',
  intervalMs: 300000,
  enabled: true,
  lastRunAt: '2026-12-03T08:00:00Z',
  lastStatus: 'SUCCESS'
}

function render() {
  return mount(AdminJobsView, {
    global: { plugins: [ElementPlus], components: { ...ElementPlusIconsVue } }
  })
}

describe('AdminJobsView', () => {
  it('renders job list with formatted interval and last status', async () => {
    jobApi.list.mockResolvedValue([job])
    const wrapper = render()
    await flushPromises()

    expect(jobApi.list).toHaveBeenCalledTimes(1)
    const text = wrapper.text()
    expect(text).toContain('APPROVAL_TIMEOUT_SCAN')
    expect(text).toContain('审批超时扫描')
    expect(text).toContain('5 分钟')
    expect(text).toContain('成功')
  })

  it('toggles enabled through PUT keeping the current interval', async () => {
    jobApi.list.mockResolvedValue([{ ...job }])
    jobApi.update.mockResolvedValue(undefined)
    const wrapper = render()
    await flushPromises()

    await wrapper.find('.el-switch').trigger('click')
    await flushPromises()

    expect(jobApi.update).toHaveBeenCalledWith(1, { enabled: false, intervalMs: 300000 })
  })

  it('loads paged execution logs when opening the log dialog', async () => {
    jobApi.list.mockResolvedValue([job])
    jobApi.logs.mockResolvedValue({
      items: [
        {
          id: 9,
          jobCode: job.code,
          startedAt: '2026-12-03T08:00:00Z',
          finishedAt: '2026-12-03T08:00:01Z',
          status: 'FAILED',
          triggerType: 'MANUAL',
          message: '连接超时'
        }
      ],
      total: 1,
      page: 1,
      size: 10
    })
    const wrapper = render()
    await flushPromises()

    const logsButton = wrapper.findAll('button').find((button) => button.text() === '日志')
    await logsButton.trigger('click')
    await flushPromises()

    expect(jobApi.logs).toHaveBeenCalledWith(job.code, { page: 1, size: 10 })
    const text = wrapper.text()
    expect(text).toContain('失败')
    expect(text).toContain('手动')
    expect(text).toContain('连接超时')
  })
})