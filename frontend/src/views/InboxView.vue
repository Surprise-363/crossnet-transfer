<script setup>
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { taskApi } from '../api'
import {
  canDownloadByPolicy,
  downloadQuotaLabel,
  formatBytes,
  formatTime,
  isDownloadExhausted,
  isExpired
} from '../utils/format'
import { useWideScreen } from '../composables/useWideScreen'
import { useZones } from '../composables/useZones'
import { isPreviewableMime } from '../utils/preview'
import TaskStatusTag from '../components/TaskStatusTag.vue'
import TaskDetailDrawer from '../components/TaskDetailDrawer.vue'
import DownloadDialog from '../components/DownloadDialog.vue'
import PreviewDialog from '../components/PreviewDialog.vue'

const isWide = useWideScreen()
const { label: zoneLabel, load: loadZones } = useZones()
const loading = ref(false)
const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = 10
const keyword = ref('')
const detailVisible = ref(false)
const detailTaskId = ref(null)
const downloadVisible = ref(false)
const downloadTask = ref(null)
const previewVisible = ref(false)
const previewTask = ref(null)

async function load() {
  loading.value = true
  try {
    const data = await taskApi.list({
      scope: 'inbox',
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

function search() {
  page.value = 1
  load()
}

function openDetail(row) {
  detailTaskId.value = row.id
  detailVisible.value = true
}

async function receive(row) {
  try {
    await ElMessageBox.confirm(`确认接收「${row.title}」吗？`, '接收确认', {
      type: 'info', confirmButtonText: '确认接收', cancelButtonText: '取消'
    })
  } catch {
    return
  }
  await taskApi.receive(row.id)
  ElMessage.success('已确认接收')
  load()
}

function download(row) {
  downloadTask.value = row
  downloadVisible.value = true
}

function preview(row) {
  previewTask.value = row
  previewVisible.value = true
}

onMounted(() => {
  loadZones().catch(() => {})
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
      <el-tag type="success" effect="light">发给我文件 {{ total }} 个</el-tag>
    </div>

    <el-table v-loading="loading" :data="rows">
      <el-table-column prop="taskNo" label="任务编号" width="172">
        <template #default="{ row }"><span class="mono" style="font-size: 12px">{{ row.taskNo }}</span></template>
      </el-table-column>
      <el-table-column label="标题" min-width="150" show-overflow-tooltip>
        <template #default="{ row }">{{ row.title }}</template>
      </el-table-column>
      <el-table-column label="发送方" width="160">
        <template #default="{ row }">
          <div>{{ row.senderName }}</div>
          <div class="muted" style="font-size: 12px">
            {{ row.senderZoneName || zoneLabel(row.senderZone) }} → {{ row.receiverZoneName || zoneLabel(row.receiverZone) }}
          </div>
        </template>
      </el-table-column>
      <el-table-column label="文件" min-width="170">
        <template #default="{ row }">
          <div style="font-size: 13px">{{ row.fileName }}</div>
          <div class="muted" style="font-size: 12px">{{ formatBytes(row.fileSize) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="92">
        <template #default="{ row }"><TaskStatusTag :status="row.status" /></template>
      </el-table-column>
      <el-table-column label="有效期 / 下载" width="155">
        <template #default="{ row }">
          <div style="font-size: 12px">{{ row.expireAt ? formatTime(row.expireAt) : '长期有效' }}</div>
          <div class="muted" style="font-size: 12px">下载 {{ downloadQuotaLabel(row) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="摆渡时间" width="158">
        <template #default="{ row }"><span class="muted" style="font-size: 12px">{{ formatTime(row.transferredAt) }}</span></template>
      </el-table-column>
      <el-table-column label="操作" width="240" :fixed="isWide ? 'right' : false">
        <template #default="{ row }">
          <el-button link type="primary" @click="openDetail(row)">详情</el-button>
          <el-button
            v-if="isPreviewableMime(row.detectedMimeType)"
            link
            type="primary"
            @click="preview(row)"
          >预览</el-button>
          <el-button v-if="row.status === 'TRANSFERRED'" link type="success" @click="receive(row)">确认接收</el-button>
          <el-button
            v-if="row.status === 'TRANSFERRED' || row.status === 'RECEIVED'"
            link
            type="primary"
            :disabled="!canDownloadByPolicy(row)"
            @click="download(row)"
          >
            {{ isExpired(row) ? '已过期' : isDownloadExhausted(row) ? '次数用尽' : '下载' }}
          </el-button>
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

    <TaskDetailDrawer v-model="detailVisible" :task-id="detailTaskId" @refresh="load" />
    <DownloadDialog v-model="downloadVisible" :task="downloadTask" @finished="load" />
    <PreviewDialog v-model="previewVisible" :task="previewTask" />
  </div>
</template>