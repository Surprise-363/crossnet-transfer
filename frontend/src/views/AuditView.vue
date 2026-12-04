<script setup>
import { onMounted, ref } from 'vue'
import { auditApi } from '../api'
import { formatTime } from '../utils/format'

const loading = ref(false)
const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = 20
const keyword = ref('')

async function load() {
  loading.value = true
  try {
    const data = await auditApi.list({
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

function actionType(action) {
  if (!action) return 'info'
  if (action.includes('驳回') || action.includes('取消')) return 'danger'
  if (action.includes('登录')) return 'info'
  if (action.includes('审批通过') || action.includes('接收') || action.includes('上传完成')) return 'success'
  if (action.includes('提交') || action.includes('下载')) return 'warning'
  return 'primary'
}

onMounted(load)
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <div class="toolbar-left">
        <el-input
          v-model="keyword"
          placeholder="搜索用户、动作或详情"
          clearable
          style="width: 280px"
          @keyup.enter="search"
          @clear="search"
        >
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
        <el-button @click="search">查询</el-button>
      </div>
      <el-tag effect="plain">审计记录 {{ total }} 条</el-tag>
    </div>

    <el-table v-loading="loading" :data="rows">
      <el-table-column label="时间" width="168">
        <template #default="{ row }"><span class="muted" style="font-size: 12px">{{ formatTime(row.createdAt) }}</span></template>
      </el-table-column>
      <el-table-column prop="username" label="操作用户" width="130" />
      <el-table-column label="动作" width="120">
        <template #default="{ row }">
          <el-tag :type="actionType(row.action)" size="small" effect="light">{{ row.action }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="对象" width="130">
        <template #default="{ row }">
          <span class="muted" style="font-size: 12px">{{ row.targetType || '-' }}{{ row.targetId ? ` #${row.targetId}` : '' }}</span>
        </template>
      </el-table-column>
      <el-table-column prop="detail" label="详情" min-width="260" show-overflow-tooltip />
      <el-table-column prop="ip" label="IP" width="140">
        <template #default="{ row }"><span class="mono" style="font-size: 12px">{{ row.ip || '-' }}</span></template>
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
  </div>
</template>