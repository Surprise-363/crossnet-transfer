<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { ResumableDownloader, saveBlob } from '../utils/downloader'
import { formatBytes } from '../utils/format'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  task: { type: Object, default: null }
})

const emit = defineEmits(['update:modelValue', 'finished'])

const STATE_TEXT = {
  starting: '正在获取下载令牌',
  downloading: '下载中',
  resuming: '断点续传中',
  verifying: '正在校验 SHA-256',
  completed: '下载完成',
  paused: '已暂停',
  'hash-mismatch': '完整性校验失败',
  error: '下载失败'
}

const state = ref('starting')
const progress = ref({ percent: 0, receivedBytes: 0, totalBytes: 0, speed: 0 })
const errorMessage = ref('')
const running = ref(false)
let downloader = null
let downloaderTaskId = null

const stateText = computed(() => STATE_TEXT[state.value] || state.value)
const stateTagType = computed(() => {
  if (state.value === 'completed') return 'success'
  if (state.value === 'error' || state.value === 'hash-mismatch') return 'danger'
  if (state.value === 'paused') return 'warning'
  return 'primary'
})

watch(
  () => [props.modelValue, props.task?.id],
  ([visible, taskId], old) => {
    if (visible && taskId) {
      const changed = !old || old[1] !== taskId
      if (changed) {
        start()
      }
    }
  }
)

onBeforeUnmount(() => stop(true))

function stop(discard = false) {
  if (downloader) {
    downloader.cancel()
    if (discard) {
      downloader = null
      downloaderTaskId = null
    }
  }
  running.value = false
}

async function start() {
  if (!props.task?.id) return
  // 同一任务重试/续传复用下载器实例：沿用令牌与已下载分块，不重复计数
  if (!downloader || downloaderTaskId !== props.task.id) {
    stop(true)
    downloaderTaskId = props.task.id
    downloader = new ResumableDownloader({
      taskId: props.task.id,
      onProgress: (item) => {
        progress.value = item
      },
      onState: (next) => {
        state.value = next
      }
    })
  }
  state.value = downloader.received > 0 ? 'resuming' : 'starting'
  errorMessage.value = ''
  progress.value = {
    percent: downloader.totalBytes ? Math.floor((downloader.received / downloader.totalBytes) * 100) : 0,
    receivedBytes: downloader.received,
    totalBytes: downloader.totalBytes,
    speed: 0
  }
  running.value = true
  try {
    const result = await downloader.start()
    if (!result) {
      // 用户暂停
      return
    }
    saveBlob(result.blob, result.fileName)
    ElMessage.success(`下载完成：${result.fileName}（SHA-256 校验通过）`)
    emit('finished')
  } catch (error) {
    errorMessage.value = error?.message || '下载失败'
    ElMessage.error(errorMessage.value)
  } finally {
    running.value = false
  }
}

function close() {
  stop(true)
  emit('update:modelValue', false)
}

function cancel() {
  // 暂停：保留分块与令牌，稍后可继续
  downloader?.cancel()
  running.value = false
  state.value = 'paused'
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="下载文件"
    width="520px"
    :close-on-click-modal="false"
    @update:model-value="(v) => (v ? emit('update:modelValue', true) : close())"
    @close="close"
  >
    <div>
      <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px">
        <div style="font-weight: 600">{{ task?.fileName || '文件下载' }}</div>
        <el-tag :type="stateTagType" size="small" effect="light">{{ stateText }}</el-tag>
      </div>
      <el-progress :percentage="Math.floor(progress.percent)" :stroke-width="12" />
      <div class="muted" style="margin-top: 8px; font-size: 12px">
        {{ formatBytes(progress.receivedBytes) }} / {{ formatBytes(progress.totalBytes) }}
        <span v-if="running && progress.speed">· {{ formatBytes(progress.speed) }}/s</span>
        <span v-if="state === 'resuming'">· 已保留已下载分块，从中断处继续</span>
      </div>
      <el-alert
        v-if="errorMessage"
        :title="errorMessage"
        type="error"
        :closable="false"
        show-icon
        style="margin-top: 10px"
      />
      <div class="muted" style="margin-top: 10px; font-size: 12px">
        分块 Range 下载，完成后自动校验 SHA-256；刷新页面后需重新下载（浏览器内存不持久化分块）。
      </div>
    </div>
    <template #footer>
      <el-button v-if="running" @click="cancel">暂停</el-button>
      <el-button v-if="!running && state !== 'completed'" type="primary" @click="start">重试</el-button>
      <el-button @click="close">{{ state === 'completed' ? '关闭' : '取消' }}</el-button>
    </template>
  </el-dialog>
</template>