<script setup>
import { onMounted, ref } from 'vue'
import { adminApi } from '../api'
import { formatBytes, formatDuration, formatTime } from '../utils/format'

const loading = ref(false)
const info = ref(null)

async function load() {
  loading.value = true
  try {
    info.value = await adminApi.systemInfo()
  } finally {
    loading.value = false
  }
}

onMounted(load)
</script>

<template>
  <div v-loading="loading">
    <div class="stat-grid">
      <div class="stat-card">
        <div class="stat-icon" style="background: linear-gradient(135deg, #6366f1, #4338ca)">
          <el-icon><Box /></el-icon>
        </div>
        <div>
          <div class="stat-value" style="font-size: 20px">{{ info?.appName || 'crossnet-transfer' }}</div>
          <div class="stat-label">版本 {{ info?.version || '-' }}</div>
        </div>
      </div>
      <div class="stat-card">
        <div class="stat-icon" style="background: linear-gradient(135deg, #10b981, #059669)">
          <el-icon><Clock /></el-icon>
        </div>
        <div>
          <div class="stat-value" style="font-size: 20px">{{ formatDuration(info?.uptimeSeconds) }}</div>
          <div class="stat-label">运行时长</div>
        </div>
      </div>
      <div class="stat-card">
        <div class="stat-icon" style="background: linear-gradient(135deg, #f59e0b, #d97706)">
          <el-icon><Cpu /></el-icon>
        </div>
        <div>
          <div class="stat-value" style="font-size: 20px">{{ info?.javaVersion || '-' }}</div>
          <div class="stat-label">JVM 版本</div>
        </div>
      </div>
      <div class="stat-card">
        <div class="stat-icon" style="background: linear-gradient(135deg, #3b82f6, #1d4ed8)">
          <el-icon><Coin /></el-icon>
        </div>
        <div>
          <div class="stat-value" style="font-size: 20px">{{ info?.dbProduct || '-' }}</div>
          <div class="stat-label">数据库 {{ info?.dbVersion || '' }}</div>
        </div>
      </div>
    </div>

    <div class="chart-grid">
      <div class="panel">
        <div class="section-title">运行环境</div>
        <div class="detail-grid">
          <div class="detail-item"><span class="label">启动时间</span><span class="value">{{ formatTime(info?.startTime) }}</span></div>
          <div class="detail-item"><span class="label">操作系统</span><span class="value">{{ info?.os || '-' }}</span></div>
          <div class="detail-item"><span class="label">堆内存</span><span class="value">{{ formatBytes(info?.heapUsed) }} / {{ formatBytes(info?.heapMax) }}</span></div>
          <div class="detail-item"><span class="label">存储根目录</span><span class="value mono" style="font-size: 12px">{{ info?.storageRoot || '-' }}</span></div>
        </div>
      </div>
      <div class="panel">
        <div class="section-title">数据与开关</div>
        <div class="detail-grid">
          <div class="detail-item"><span class="label">用户数</span><span class="value">{{ info?.userCount ?? '-' }}</span></div>
          <div class="detail-item"><span class="label">传输任务数</span><span class="value">{{ info?.taskCount ?? '-' }}</span></div>
          <div class="detail-item"><span class="label">邮件模板数</span><span class="value">{{ info?.templateCount ?? '-' }}</span></div>
          <div class="detail-item"><span class="label">配置覆盖数</span><span class="value">{{ info?.configOverrideCount ?? 0 }}</span></div>
          <div class="detail-item">
            <span class="label">邮件通知</span>
            <span class="value">
              <el-tag :type="info?.mailEnabled ? 'success' : 'info'" size="small" effect="light">
                {{ info?.mailEnabled ? '已开启' : '已关闭' }}
              </el-tag>
            </span>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.chart-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
  margin-top: 16px;
}
@media (max-width: 1100px) {
  .chart-grid { grid-template-columns: 1fr; }
}
</style>