<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { jobApi } from '../api'
import { formatInterval, formatTime } from '../utils/format'
import { useWideScreen } from '../composables/useWideScreen'

const isWide = useWideScreen()
const loading = ref(false)
const jobs = ref([])
const runningId = ref(null)

const intervalVisible = ref(false)
const intervalSaving = ref(false)
const intervalJob = ref(null)
const intervalForm = reactive({ intervalMs: 60000 })

const logsVisible = ref(false)
const logsJob = ref(null)
const logsLoading = ref(false)
const logItems = ref([])
const logTotal = ref(0)
const logPage = ref(1)
const logSize = 10

async function load() {
  loading.value = true
  try {
    jobs.value = await jobApi.list()
  } finally {
    loading.value = false
  }
}

async function toggleEnabled(row, value) {
  try {
    await jobApi.update(row.id, { enabled: value, intervalMs: row.intervalMs })
    row.enabled = value
    ElMessage.success(value ? '任务已启用' : '任务已停用')
  } catch {
    // 错误已提示，开关保持原状态
  }
}

function openInterval(row) {
  intervalJob.value = row
  intervalForm.intervalMs = row.intervalMs
  intervalVisible.value = true
}

async function saveInterval() {
  if (!Number.isFinite(intervalForm.intervalMs) || intervalForm.intervalMs < 1000) {
    ElMessage.warning('执行周期不能小于 1000 毫秒')
    return
  }
  intervalSaving.value = true
  try {
    await jobApi.update(intervalJob.value.id, {
      enabled: intervalJob.value.enabled,
      intervalMs: intervalForm.intervalMs
    })
    ElMessage.success('执行周期已更新')
    intervalVisible.value = false
    await load()
  } finally {
    intervalSaving.value = false
  }
}

async function runNow(row) {
  try {
    await ElMessageBox.confirm(`确定立即执行「${row.name}」吗？`, '立即执行', {
      type: 'info', confirmButtonText: '执行', cancelButtonText: '取消'
    })
  } catch {
    return
  }
  runningId.value = row.id
  try {
    await jobApi.run(row.id)
    ElMessage.success('已触发执行')
    await load()
  } finally {
    runningId.value = null
  }
}

function openLogs(row) {
  logsJob.value = row
  logPage.value = 1
  logsVisible.value = true
  loadLogs()
}

async function loadLogs() {
  if (!logsJob.value) return
  logsLoading.value = true
  try {
    const data = await jobApi.logs(logsJob.value.code, { page: logPage.value, size: logSize })
    logItems.value = data.items || []
    logTotal.value = data.total || 0
  } finally {
    logsLoading.value = false
  }
}

function statusType(value) {
  if (value === 'SUCCESS') return 'success'
  if (value === 'FAILED') return 'danger'
  if (value === 'RUNNING') return 'warning'
  return 'info'
}

function statusLabel(value) {
  if (value === 'SUCCESS') return '成功'
  if (value === 'FAILED') return '失败'
  if (value === 'RUNNING') return '运行中'
  if (value === 'SKIPPED') return '已跳过'
  return value || '-'
}

function triggerLabel(value) {
  if (value === 'SCHEDULED') return '定时'
  if (value === 'MANUAL') return '手动'
  return value || '-'
}

onMounted(load)
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <div>
        <div class="section-title" style="margin-bottom: 4px">定时任务</div>
        <div class="muted">系统后台任务的启停、执行周期与执行日志</div>
      </div>
      <el-button @click="load">
        <el-icon style="margin-right: 4px"><Refresh /></el-icon> 刷新
      </el-button>
    </div>

    <el-table v-loading="loading" :data="jobs">
      <el-table-column label="任务编码" width="180">
        <template #default="{ row }"><span class="mono" style="font-size: 12px">{{ row.code }}</span></template>
      </el-table-column>
      <el-table-column label="任务名称" min-width="160">
        <template #default="{ row }">
          <div>{{ row.name }}</div>
          <div v-if="row.description" class="muted" style="font-size: 12px">{{ row.description }}</div>
        </template>
      </el-table-column>
      <el-table-column label="执行周期" width="110">
        <template #default="{ row }">{{ formatInterval(row.intervalMs) }}</template>
      </el-table-column>
      <el-table-column label="启用" width="80">
        <template #default="{ row }">
          <el-switch :model-value="row.enabled" @change="(value) => toggleEnabled(row, value)" />
        </template>
      </el-table-column>
      <el-table-column label="上次运行" width="160">
        <template #default="{ row }"><span class="muted" style="font-size: 12px">{{ formatTime(row.lastRunAt) }}</span></template>
      </el-table-column>
      <el-table-column label="上次状态" width="100">
        <template #default="{ row }">
          <el-tag v-if="row.lastStatus" :type="statusType(row.lastStatus)" size="small" effect="light">
            {{ statusLabel(row.lastStatus) }}
          </el-tag>
          <span v-else class="muted" style="font-size: 12px">-</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="210" :fixed="isWide ? 'right' : false">
        <template #default="{ row }">
          <el-button link type="primary" :loading="runningId === row.id" @click="runNow(row)">立即执行</el-button>
          <el-button link type="primary" @click="openInterval(row)">周期</el-button>
          <el-button link type="primary" @click="openLogs(row)">日志</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog v-model="intervalVisible" title="编辑执行周期" width="480px" :close-on-click-modal="false">
      <el-form label-width="90px">
        <el-form-item label="任务">
          <span>{{ intervalJob?.name }}（<span class="mono">{{ intervalJob?.code }}</span>）</span>
        </el-form-item>
        <el-form-item label="执行周期">
          <el-input-number v-model="intervalForm.intervalMs" :min="1000" :step="1000" style="width: 180px" />
          <span class="muted" style="margin-left: 10px">毫秒，约 {{ formatInterval(intervalForm.intervalMs) }}</span>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="intervalVisible = false">取消</el-button>
        <el-button type="primary" :loading="intervalSaving" @click="saveInterval">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="logsVisible" :title="`执行日志：${logsJob?.name || ''}`" width="860px">
      <el-table v-loading="logsLoading" :data="logItems" size="small">
        <el-table-column label="开始时间" width="160">
          <template #default="{ row }"><span class="muted" style="font-size: 12px">{{ formatTime(row.startedAt) }}</span></template>
        </el-table-column>
        <el-table-column label="结束时间" width="160">
          <template #default="{ row }"><span class="muted" style="font-size: 12px">{{ formatTime(row.finishedAt) }}</span></template>
        </el-table-column>
        <el-table-column label="状态" width="90">
          <template #default="{ row }">
            <el-tag :type="statusType(row.status)" size="small" effect="light">{{ statusLabel(row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="触发方式" width="90">
          <template #default="{ row }">{{ triggerLabel(row.triggerType) }}</template>
        </el-table-column>
        <el-table-column prop="message" label="信息" min-width="200" show-overflow-tooltip />
      </el-table>
      <div class="pager">
        <el-pagination
          v-model:current-page="logPage"
          background
          layout="total, prev, pager, next"
          :total="logTotal"
          :page-size="logSize"
          @current-change="loadLogs"
        />
      </div>
    </el-dialog>
  </div>
</template>