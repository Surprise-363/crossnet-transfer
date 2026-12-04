<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Document } from '@element-plus/icons-vue'
import { ChunkUploader } from '../utils/uploader'
import { taskApi } from '../api'
import { formatBytes } from '../utils/format'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  task: { type: Object, default: null },
  initialFile: { type: Object, default: null }
})

const emit = defineEmits(['update:modelValue', 'finished', 'submitted'])

const fileInput = ref(null)
const state = ref('idle')
const errorMsg = ref('')
const submitting = ref(false)
const file = ref(null)
const progress = reactive({
  percent: 0,
  uploadedChunks: 0,
  totalChunks: 0,
  uploadedBytes: 0,
  speed: 0
})
let uploader = null
let startedForTask = null

const completed = computed(() => state.value === 'completed' || props.task?.uploadStatus === 'COMPLETED')
const hasBreakpoint = computed(() => !completed.value && (props.task?.uploadedChunks || 0) > 0)
const canSubmitNow = computed(() => completed.value
  && props.task
  && ['DRAFT', 'REJECTED'].includes(props.task.status))

const stateLabel = computed(() => {
  if (completed.value) return '上传完成'
  const map = {
    idle: '等待上传',
    preparing: '检查断点',
    uploading: '上传中',
    merging: '合并校验中',
    paused: '已暂停',
    error: '上传失败'
  }
  return map[state.value] || state.value
})

const stateTagType = computed(() => {
  if (completed.value) return 'success'
  if (state.value === 'error') return 'danger'
  if (state.value === 'uploading' || state.value === 'merging') return 'warning'
  return 'info'
})

const progressStatus = computed(() => {
  if (completed.value) return 'success'
  if (state.value === 'error') return 'exception'
  return ''
})

watch(() => props.modelValue, (open) => {
  if (!open) return
  resetForTask()
  if (props.initialFile) {
    const pending = props.initialFile
    setTimeout(() => startWithFile(pending), 50)
  }
})

watch(() => props.task?.id, () => {
  if (props.modelValue) resetForTask()
})

function resetForTask() {
  if (uploader) {
    uploader.cancel()
    uploader = null
  }
  file.value = null
  startedForTask = null
  errorMsg.value = ''
  submitting.value = false
  const task = props.task
  const done = task?.uploadStatus === 'COMPLETED'
  state.value = done ? 'completed' : 'idle'
  progress.percent = done ? 100 : 0
  progress.uploadedChunks = done ? (task?.totalChunks || 0) : (task?.uploadedChunks || 0)
  progress.totalChunks = task?.totalChunks || 0
  progress.uploadedBytes = done ? (task?.fileSize || 0) : 0
  progress.speed = 0
}

function pickFile() {
  fileInput.value?.click()
}

function onFileChange(event) {
  const selected = event.target.files?.[0]
  event.target.value = ''
  if (!selected || !props.task) return
  if (selected.size !== props.task.fileSize) {
    ElMessage.error(`所选文件大小与任务不一致：任务要求 ${formatBytes(props.task.fileSize)}`)
    return
  }
  startWithFile(selected)
}

async function startWithFile(selected) {
  if (!props.task || state.value === 'uploading' || state.value === 'preparing' || state.value === 'merging') {
    return
  }
  if (startedForTask === props.task.id && file.value === selected && state.value !== 'error') {
    return
  }
  startedForTask = props.task.id
  file.value = selected
  errorMsg.value = ''
  state.value = 'preparing'
  progress.uploadedChunks = 0
  progress.uploadedBytes = 0
  progress.percent = 0
  uploader = new ChunkUploader({
    taskId: props.task.id,
    file: selected,
    concurrency: 3,
    onProgress: (p) => {
      Object.assign(progress, p)
    },
    onState: (s, err) => {
      state.value = s
      if (s === 'error') {
        errorMsg.value = err?.message || '上传失败'
      }
      if (s === 'completed') {
        ElMessage.success('文件上传完成并通过 SHA-256 校验')
        emit('finished')
      }
    }
  })
  try {
    await uploader.start()
  } catch {
    // 状态已由 onState 更新
  }
}

async function submit() {
  if (!props.task) return
  submitting.value = true
  try {
    await taskApi.submit(props.task.id)
    ElMessage.success('已提交审批')
    emit('submitted')
    emit('finished')
    emit('update:modelValue', false)
  } finally {
    submitting.value = false
  }
}

function handleBeforeClose(done) {
  if (['preparing', 'uploading', 'merging'].includes(state.value)) {
    ElMessageBox.confirm('上传尚未完成，已上传的分片会保留，稍后可重新选择同一文件继续。确定关闭吗？',
      '提示', { type: 'warning', confirmButtonText: '关闭', cancelButtonText: '继续上传' })
      .then(() => {
        uploader?.cancel()
        done()
      })
      .catch(() => {})
    return
  }
  uploader?.cancel()
  done()
}

function close() {
  handleBeforeClose(() => emit('update:modelValue', false))
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="文件上传（分片断点续传）"
    width="580px"
    :close-on-click-modal="false"
    :before-close="handleBeforeClose"
    @update:model-value="(v) => emit('update:modelValue', v)"
  >
    <div v-if="task">
      <div class="upload-file">
        <div class="file-chip">
          <el-icon><Document /></el-icon>
          <span>{{ task.fileName }}</span>
          <span class="muted">{{ formatBytes(task.fileSize) }}</span>
        </div>
        <el-tag :type="stateTagType" size="small" effect="light">{{ stateLabel }}</el-tag>
      </div>

      <div class="muted" style="margin-top: 10px">
        分片大小 {{ formatBytes(task.chunkSize) }} · 共 {{ task.totalChunks }} 个分片 · SHA-256 完整性校验
      </div>

      <div class="upload-progress">
        <el-progress :percentage="Math.floor(progress.percent)" :status="progressStatus" :stroke-width="14" />
        <div class="upload-meta">
          <span>已上传 {{ progress.uploadedChunks }}/{{ progress.totalChunks || task.totalChunks }} 片</span>
          <span>{{ formatBytes(progress.uploadedBytes) }} / {{ formatBytes(task.fileSize) }}</span>
          <span v-if="progress.speed > 0">≈ {{ formatBytes(progress.speed) }}/s</span>
        </div>
      </div>

      <el-alert
        v-if="state === 'error'"
        :title="errorMsg || '上传失败，请重试'"
        type="error"
        show-icon
        :closable="false"
        style="margin-top: 14px"
      />
      <el-alert
        v-if="hasBreakpoint && state === 'idle'"
        title="检测到未完成的上传，重新选择同一文件即可从断点继续，无需从头上传。"
        type="info"
        show-icon
        :closable="false"
        style="margin-top: 14px"
      />
      <el-alert
        v-if="completed && task.status === 'PENDING_APPROVAL'"
        title="文件已提交审批，等待审批人员处理。"
        type="success"
        show-icon
        :closable="false"
        style="margin-top: 14px"
      />

      <div style="margin-top: 20px; display: flex; gap: 10px; justify-content: flex-end">
        <template v-if="!completed">
          <el-button
            type="primary"
            :loading="state === 'preparing' || state === 'merging'"
            @click="pickFile"
          >
            {{ state === 'error' ? '重新选择文件重试' : hasBreakpoint ? '选择同一文件继续上传' : '选择文件并上传' }}
          </el-button>
        </template>
        <template v-else>
          <el-button v-if="canSubmitNow" type="primary" :loading="submitting" @click="submit">
            提交审批
          </el-button>
          <el-button @click="close">关闭</el-button>
        </template>
      </div>

      <input ref="fileInput" type="file" style="display: none" @change="onFileChange" />
    </div>
  </el-dialog>
</template>