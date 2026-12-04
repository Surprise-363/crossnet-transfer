<script setup>
import { computed, onMounted, ref } from 'vue'
import { taskApi } from '../api'
import {
  formatBytes,
  formatTime,
  isApprovalOverdue
} from '../utils/format'
import { useZones } from '../composables/useZones'
import TaskStatusTag from '../components/TaskStatusTag.vue'
import TaskDetailDrawer from '../components/TaskDetailDrawer.vue'

const { label: zoneLabel, load: loadZones } = useZones()
const loading = ref(false)
const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = 10
const keyword = ref('')
const activeTab = ref('pending')
const counts = ref({ pending: 0, handled: 0, initiated: 0 })
const detailVisible = ref(false)
const detailTaskId = ref(null)

const tabs = [
  { name: 'pending', label: '待我审批' },
  { name: 'handled', label: '我已审批' },
  { name: 'mine', label: '我发起的' }
]

const scope = computed(() => (activeTab.value === 'mine' ? 'mine' : activeTab.value))

function tabLabel(tab) {
  const countMap = { pending: counts.value.pending, handled: counts.value.handled, mine: counts.value.initiated }
  return `${tab.label}（${countMap[tab.name] ?? 0}）`
}

async function load() {
  loading.value = true
  try {
    const data = await taskApi.list({
      scope: scope.value,
      keyword: keyword.value.trim(),
      page: page.value,
      size
    })
    rows.value = data.items
    total.value = data.total
  } finally {
    loading.value = false
  }
}

async function loadCounts() {
  counts.value = await taskApi.approvalCounts()
}

function reloadAll() {
  loadCounts()
  load()
}

function onTabChange() {
  page.value = 1
  load()
}

function search() {
  page.value = 1
  load()
}

function openDetail(row) {
  detailTaskId.value = row.id
  detailVisible.value = true
}

onMounted(() => {
  loadZones().catch(() => {})
  loadCounts()
  load()
})
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <div class="toolbar-left">
        <el-input
          v-model="keyword"
          placeholder="搜索标题或任务编号"
          clearable
          style="width: 260px"
          @keyup.enter="search"
          @clear="search"
        >
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
        <el-button @click="search">查询</el-button>
      </div>
      <el-tag type="warning" effect="light">待我审批 {{ counts.pending }} 个</el-tag>
    </div>

    <el-tabs v-model="activeTab" @tab-change="onTabChange">
      <el-tab-pane v-for="tab in tabs" :key="tab.name" :name="tab.name" :label="tabLabel(tab)" />
    </el-tabs>

    <el-table v-loading="loading" :data="rows">
      <el-table-column prop="taskNo" label="任务编号" width="172">
        <template #default="{ row }"><span class="mono" style="font-size: 12px">{{ row.taskNo }}</span></template>
      </el-table-column>
      <el-table-column label="标题" min-width="160" show-overflow-tooltip>
        <template #default="{ row }">
          <div>{{ row.title }}</div>
          <div v-if="row.remark" class="muted" style="font-size: 12px">{{ row.remark }}</div>
        </template>
      </el-table-column>
      <el-table-column label="发送方 / 接收方" width="170">
        <template #default="{ row }">
          <div style="font-size: 13px">{{ row.senderName }} → {{ row.receiverName }}</div>
          <div class="muted" style="font-size: 12px">
            {{ row.senderZoneName || zoneLabel(row.senderZone) }} → {{ row.receiverZoneName || zoneLabel(row.receiverZone) }}
          </div>
        </template>
      </el-table-column>
      <el-table-column label="文件" min-width="150">
        <template #default="{ row }">
          <div style="font-size: 13px">{{ row.fileName }}</div>
          <div class="muted" style="font-size: 12px">{{ formatBytes(row.fileSize) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="92">
        <template #default="{ row }"><TaskStatusTag :status="row.status" /></template>
      </el-table-column>
      <el-table-column label="审批信息" width="180">
        <template #default="{ row }">
          <div v-if="row.status === 'PENDING_APPROVAL'">
            <div style="font-size: 12px">
              当前：{{ row.assignedApproverName || '待认领' }}
              <el-tag v-if="isApprovalOverdue(row)" type="danger" size="small" effect="plain">超时</el-tag>
            </div>
            <div class="muted" style="font-size: 12px">截止 {{ formatTime(row.approvalDueAt) }}</div>
          </div>
          <div v-else>
            <div style="font-size: 12px">审批人：{{ row.reviewerName || '-' }}</div>
            <div class="muted" style="font-size: 12px">{{ formatTime(row.reviewedAt) }}</div>
          </div>
        </template>
      </el-table-column>
      <el-table-column label="提交/创建时间" width="158">
        <template #default="{ row }">
          <span class="muted" style="font-size: 12px">
            {{ formatTime(activeTab === 'mine' ? row.createdAt : row.submittedAt) }}
          </span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="140" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openDetail(row)">详情</el-button>
          <el-button v-if="activeTab === 'pending'" link type="warning" @click="openDetail(row)">审批</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pager">
      <el-pagination
        v-model:current-page="page"
        background
        layout="total, prev, pager, next"
        :total="total"
        :page-size="size"
        @current-change="load"
      />
    </div>

    <TaskDetailDrawer v-model="detailVisible" :task-id="detailTaskId" @refresh="reloadAll" />
  </div>
</template>