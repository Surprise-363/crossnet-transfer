<script setup>
import { nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import * as echarts from 'echarts'
import { statsApi } from '../api'
import { formatBytes, statusMeta } from '../utils/format'

const loading = ref(false)
const days = ref(14)
const data = ref(null)
const lineRef = ref(null)
const statusRef = ref(null)
const directionRef = ref(null)
const typeRef = ref(null)
let charts = []

async function load() {
  loading.value = true
  try {
    data.value = await statsApi.overview(days.value)
    await nextTick()
    renderCharts()
  } finally {
    loading.value = false
  }
}

function destroyCharts() {
  charts.forEach((chart) => chart.dispose())
  charts = []
}

function renderCharts() {
  destroyCharts()
  if (!data.value) return
  const overview = data.value

  const line = echarts.init(lineRef.value)
  charts.push(line)
  line.setOption({
    tooltip: { trigger: 'axis' },
    legend: { data: ['新建', '摆渡', '接收'], right: 12 },
    grid: { left: 44, right: 24, top: 44, bottom: 32 },
    xAxis: { type: 'category', boundaryGap: false, data: overview.daily.map((p) => p.date.slice(5)) },
    yAxis: { type: 'value', minInterval: 1 },
    series: [
      {
        name: '新建',
        type: 'line',
        smooth: true,
        areaStyle: { opacity: 0.08 },
        data: overview.daily.map((p) => p.created)
      },
      {
        name: '摆渡',
        type: 'line',
        smooth: true,
        data: overview.daily.map((p) => p.transferred)
      },
      {
        name: '接收',
        type: 'line',
        smooth: true,
        data: overview.daily.map((p) => p.received)
      }
    ]
  })

  const status = echarts.init(statusRef.value)
  charts.push(status)
  const statusData = overview.statusCounts
    .filter((item) => item.count > 0)
    .map((item) => ({ name: statusMeta(item.status).label, value: item.count }))
  status.setOption({
    tooltip: { trigger: 'item' },
    legend: { bottom: 0, itemWidth: 10, itemHeight: 10 },
    title: statusData.length ? undefined : {
      text: '暂无数据',
      left: 'center',
      top: 'middle',
      textStyle: { color: '#9aa7b8', fontSize: 13 }
    },
    series: [{
      type: 'pie',
      radius: ['42%', '66%'],
      center: ['50%', '46%'],
      itemStyle: { borderRadius: 6, borderColor: '#fff', borderWidth: 2 },
      label: { show: false },
      data: statusData
    }]
  })

  const direction = echarts.init(directionRef.value)
  charts.push(direction)
  direction.setOption({
    tooltip: { trigger: 'axis' },
    grid: { left: 44, right: 24, top: 32, bottom: 40 },
    xAxis: { type: 'category', data: overview.directions.map((item) => item.direction) },
    yAxis: { type: 'value', minInterval: 1 },
    series: [{
      type: 'bar',
      barWidth: '45%',
      itemStyle: { color: '#3b82f6', borderRadius: [6, 6, 0, 0] },
      data: overview.directions.map((item) => item.count)
    }]
  })

  const types = echarts.init(typeRef.value)
  charts.push(types)
  const typeData = [...overview.fileTypes].reverse()
  types.setOption({
    tooltip: {
      trigger: 'axis',
      formatter: (params) => {
        const item = params[0]
        const row = typeData[item.dataIndex]
        return `${row.type}<br/>数据量：${formatBytes(row.bytes)}<br/>任务数：${row.count}`
      }
    },
    grid: { left: 70, right: 30, top: 20, bottom: 28 },
    xAxis: { type: 'value', axisLabel: { formatter: (value) => formatBytes(value) } },
    yAxis: { type: 'category', data: typeData.map((item) => item.type) },
    series: [{
      type: 'bar',
      barWidth: '45%',
      itemStyle: { color: '#22c1c3', borderRadius: [0, 6, 6, 0] },
      data: typeData.map((item) => item.bytes)
    }]
  })
}

function resize() {
  charts.forEach((chart) => chart.resize())
}

onMounted(() => {
  load()
  window.addEventListener('resize', resize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', resize)
  destroyCharts()
})
</script>

<template>
  <div v-loading="loading">
    <div class="panel">
      <div class="toolbar" style="margin-bottom: 0">
        <div>
          <div class="section-title" style="margin-bottom: 4px">跨网传输统计</div>
          <div class="muted">仅管理员可见，数据来自传输任务与审计记录</div>
        </div>
        <div class="toolbar-left">
          <el-radio-group v-model="days" @change="load">
            <el-radio-button :value="7">近 7 天</el-radio-button>
            <el-radio-button :value="14">近 14 天</el-radio-button>
            <el-radio-button :value="30">近 30 天</el-radio-button>
          </el-radio-group>
          <el-button @click="load">
            <el-icon style="margin-right: 4px"><Refresh /></el-icon> 刷新
          </el-button>
        </div>
      </div>
    </div>

    <div class="stat-grid" style="margin-top: 16px">
      <div class="stat-card">
        <div class="stat-icon" style="background: linear-gradient(135deg, #3b82f6, #1d4ed8)">
          <el-icon><Files /></el-icon>
        </div>
        <div>
          <div class="stat-value">{{ data?.totalTasks ?? 0 }}</div>
          <div class="stat-label">累计传输任务</div>
        </div>
      </div>
      <div class="stat-card">
        <div class="stat-icon" style="background: linear-gradient(135deg, #6366f1, #4338ca)">
          <el-icon><Coin /></el-icon>
        </div>
        <div>
          <div class="stat-value" style="font-size: 22px">{{ formatBytes(data?.totalBytes ?? 0) }}</div>
          <div class="stat-label">累计数据量</div>
        </div>
      </div>
      <div class="stat-card">
        <div class="stat-icon" style="background: linear-gradient(135deg, #f59e0b, #d97706)">
          <el-icon><Clock /></el-icon>
        </div>
        <div>
          <div class="stat-value">{{ data?.pendingApproval ?? 0 }}</div>
          <div class="stat-label">当前待审批</div>
        </div>
      </div>
      <div class="stat-card">
        <div class="stat-icon" style="background: linear-gradient(135deg, #10b981, #059669)">
          <el-icon><CircleCheck /></el-icon>
        </div>
        <div>
          <div class="stat-value">{{ data?.received ?? 0 }}</div>
          <div class="stat-label">已接收任务</div>
        </div>
      </div>
    </div>

    <div class="chart-grid">
      <div class="panel">
        <div class="section-title">每日传输趋势</div>
        <div ref="lineRef" class="chart"></div>
      </div>
      <div class="panel">
        <div class="section-title">任务状态分布</div>
        <div ref="statusRef" class="chart"></div>
      </div>
    </div>

    <div class="chart-grid">
      <div class="panel">
        <div class="section-title">跨网方向分布</div>
        <div ref="directionRef" class="chart"></div>
      </div>
      <div class="panel">
        <div class="section-title">文件类型 Top 8（按数据量）</div>
        <div ref="typeRef" class="chart"></div>
      </div>
    </div>

    <div class="chart-grid">
      <div class="panel">
        <div class="section-title">活跃发送人 Top 5</div>
        <el-table :data="data?.topSenders || []" size="small">
          <el-table-column prop="name" label="用户" />
          <el-table-column prop="count" label="任务数" width="90" />
          <el-table-column label="数据量" width="110">
            <template #default="{ row }">{{ formatBytes(row.bytes) }}</template>
          </el-table-column>
        </el-table>
      </div>
      <div class="panel">
        <div class="section-title">活跃接收人 Top 5</div>
        <el-table :data="data?.topReceivers || []" size="small">
          <el-table-column prop="name" label="用户" />
          <el-table-column prop="count" label="任务数" width="90" />
          <el-table-column label="数据量" width="110">
            <template #default="{ row }">{{ formatBytes(row.bytes) }}</template>
          </el-table-column>
        </el-table>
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

.chart {
  width: 100%;
  height: 300px;
}

@media (max-width: 1100px) {
  .chart-grid {
    grid-template-columns: 1fr;
  }
}
</style>