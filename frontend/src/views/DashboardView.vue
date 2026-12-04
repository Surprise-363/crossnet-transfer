<script setup>
import { onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { taskApi } from '../api'
import { useAuthStore } from '../store/auth'
import { formatBytes, formatTime } from '../utils/format'
import TaskStatusTag from '../components/TaskStatusTag.vue'

const router = useRouter()
const auth = useAuthStore()
const stats = ref({ sentTotal: 0, inboxTotal: 0, pendingApproval: 0 })
const recent = ref([])
const loading = ref(false)

async function load() {
  loading.value = true
  try {
    const [statsData, listData] = await Promise.all([
      taskApi.stats(),
      taskApi.list({ scope: 'mine', page: 1, size: 5 })
    ])
    stats.value = statsData
    recent.value = listData.items
  } finally {
    loading.value = false
  }
}

function goTransfers(create) {
  router.push({ path: '/transfers', query: create ? { create: '1' } : {} })
}

onMounted(load)
</script>

<template>
  <div v-loading="loading">
    <div class="stat-grid">
      <div class="stat-card">
        <div class="stat-icon" style="background: linear-gradient(135deg, #3b82f6, #1d4ed8)">
          <el-icon><UploadFilled /></el-icon>
        </div>
        <div>
          <div class="stat-value">{{ stats.sentTotal }}</div>
          <div class="stat-label">我发起的传输</div>
        </div>
      </div>
      <div class="stat-card">
        <div class="stat-icon" style="background: linear-gradient(135deg, #10b981, #059669)">
          <el-icon><Download /></el-icon>
        </div>
        <div>
          <div class="stat-value">{{ stats.inboxTotal }}</div>
          <div class="stat-label">待接收 / 已接收</div>
        </div>
      </div>
      <div v-if="auth.isApprover" class="stat-card">
        <div class="stat-icon" style="background: linear-gradient(135deg, #f59e0b, #d97706)">
          <el-icon><Checked /></el-icon>
        </div>
        <div>
          <div class="stat-value">{{ stats.pendingApproval }}</div>
          <div class="stat-label">待我审批</div>
        </div>
      </div>
      <div class="stat-card" style="cursor: pointer" @click="goTransfers(true)">
        <div class="stat-icon" style="background: linear-gradient(135deg, #6366f1, #4f46e5)">
          <el-icon><Plus /></el-icon>
        </div>
        <div>
          <div class="stat-value" style="font-size: 18px">新建传输</div>
          <div class="stat-label">上传文件并提交审批</div>
        </div>
      </div>
    </div>

    <div style="display: grid; grid-template-columns: 1.6fr 1fr; gap: 16px; margin-top: 16px" class="dashboard-body">
      <div class="panel">
        <div class="toolbar" style="margin-bottom: 8px">
          <div class="section-title" style="margin-bottom: 0">我的最近传输</div>
          <el-button link type="primary" @click="goTransfers(false)">查看全部</el-button>
        </div>
        <el-table :data="recent" size="small">
          <el-table-column prop="title" label="标题" min-width="140" show-overflow-tooltip />
          <el-table-column label="接收人" width="120">
            <template #default="{ row }">{{ row.receiverName }}</template>
          </el-table-column>
          <el-table-column label="文件" min-width="130">
            <template #default="{ row }">
              <div style="font-size: 12px">{{ row.fileName }}</div>
              <div class="muted">{{ formatBytes(row.fileSize) }}</div>
            </template>
          </el-table-column>
          <el-table-column label="状态" width="90">
            <template #default="{ row }"><TaskStatusTag :status="row.status" /></template>
          </el-table-column>
          <el-table-column label="创建时间" width="150">
            <template #default="{ row }"><span class="muted">{{ formatTime(row.createdAt) }}</span></template>
          </el-table-column>
        </el-table>
      </div>

      <div class="panel">
        <div class="section-title">当前账号</div>
        <div style="display: flex; align-items: center; gap: 12px; margin-bottom: 14px">
          <el-avatar :size="46" style="background: #1f6feb">{{ auth.user?.displayName?.slice(0, 1) }}</el-avatar>
          <div>
            <div style="font-weight: 600">{{ auth.user?.displayName }}</div>
            <div class="muted">{{ auth.user?.username }}</div>
          </div>
        </div>
        <div style="display: flex; gap: 8px; margin-bottom: 18px">
          <el-tag :type="auth.user?.roleCode === 'ADMIN' ? 'danger' : auth.user?.roleCode === 'APPROVER' ? 'warning' : 'info'" size="small">
            {{ auth.user?.roleName || auth.user?.roleCode || '-' }}
          </el-tag>
          <el-tag :type="auth.user?.zoneCode === 'OUTER' ? 'success' : 'primary'" size="small">{{ auth.zoneLabel }}</el-tag>
        </div>
        <div class="section-title">跨网传输流程</div>
        <el-steps direction="vertical" :active="4" style="height: 220px">
          <el-step title="分片上传" description="大文件切片上传，支持断点续传" />
          <el-step title="提交审批" description="审批员在内网审核传输申请" />
          <el-step title="安全摆渡" description="审批通过后文件摆渡到接收侧" />
          <el-step title="接收下载" description="接收人确认接收并下载文件" />
        </el-steps>
      </div>
    </div>
  </div>
</template>

<style scoped>
@media (max-width: 1100px) {
  .dashboard-body {
    grid-template-columns: 1fr !important;
  }
}
</style>