<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { previewApi } from '../api'
import { useAuthStore } from '../store/auth'
import { formatBytes, formatTime } from '../utils/format'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  task: { type: Object, default: null }
})

const emit = defineEmits(['update:modelValue'])

const auth = useAuthStore()

// idle / loading / image / pdf / text / error
const state = ref('idle')
const errorMessage = ref('')
const objectUrl = ref('')
const textContent = ref('')
const meta = ref(null)
const previewedAt = ref('')

// 动态水印文案：当前用户显示名 + 预览时间 + 禁止外传（客户端叠加，不写回文件）
const watermarkText = computed(() => {
  const name = auth.user?.displayName || auth.user?.username || '当前用户'
  return `${name} · ${previewedAt.value || formatTime(new Date())} · 禁止外传`
})
const watermarkItems = computed(() => Array.from({ length: 60 }, (_, index) => index))

const stateHint = computed(() => {
  if (state.value === 'pdf') return 'PDF 由浏览器内置查看器渲染，内容不会下载到本地'
  if (state.value === 'image') return '图片预览，水印为客户端叠加'
  if (state.value === 'text') return '文本以纯文本渲染，最多显示前 200KB'
  return ''
})

watch(
  () => [props.modelValue, props.task?.id],
  ([visible, taskId], old) => {
    if (visible && taskId) {
      if (!old || old[1] !== taskId || !old[0]) {
        load()
      }
    } else if (!visible) {
      cleanup()
    }
  },
  { immediate: true }
)

onBeforeUnmount(cleanup)

function cleanup() {
  if (objectUrl.value) {
    URL.revokeObjectURL(objectUrl.value)
    objectUrl.value = ''
  }
  textContent.value = ''
  errorMessage.value = ''
  meta.value = null
  if (state.value !== 'loading') {
    state.value = 'idle'
  }
}

async function load() {
  if (!props.task?.id) return
  cleanup()
  state.value = 'loading'
  previewedAt.value = formatTime(new Date())
  try {
    const info = await previewApi.meta(props.task.id)
    meta.value = info
    if (!info?.supported) {
      throw new Error('暂不支持在线预览，请下载后查看')
    }
    const response = await previewApi.preview(props.task.id)
    const blob = response.data
    const contentType = String(response.headers?.['content-type'] || '').split(';')[0].trim().toLowerCase()
    if (contentType.startsWith('image/')) {
      objectUrl.value = URL.createObjectURL(blob)
      state.value = 'image'
    } else if (contentType === 'application/pdf') {
      objectUrl.value = URL.createObjectURL(blob)
      state.value = 'pdf'
    } else {
      // 后端将所有文本统一按 text/plain;charset=UTF-8 返回；<pre> 渲染时由 Vue 转义
      textContent.value = await blob.text()
      state.value = 'text'
    }
  } catch (error) {
    state.value = 'error'
    errorMessage.value = await resolveErrorMessage(error)
  }
}

async function resolveErrorMessage(error) {
  const data = error?.response?.data
  if (data instanceof Blob) {
    try {
      const parsed = JSON.parse(await data.text())
      if (parsed?.message) return parsed.message
    } catch {
      // 非 JSON 错误体，退回通用提示
    }
  }
  if (data && typeof data === 'object' && data.message) {
    return data.message
  }
  return error?.message || '预览失败，请稍后重试'
}

function close() {
  emit('update:modelValue', false)
}

function onModelValue(value) {
  if (!value) {
    close()
  }
}

function retry() {
  load()
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="在线预览"
    width="1080px"
    top="5vh"
    :close-on-click-modal="false"
    @update:model-value="onModelValue"
    @closed="cleanup"
  >
    <div>
      <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 8px; gap: 12px">
        <div style="min-width: 0">
          <div style="font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap">
            {{ task?.fileName || '文件预览' }}
          </div>
          <div class="muted" style="font-size: 12px">
            {{ meta?.mime || task?.detectedMimeType || '-' }}
            <span v-if="task?.fileSize"> · {{ formatBytes(task.fileSize) }}</span>
            <span v-if="stateHint"> · {{ stateHint }}</span>
          </div>
        </div>
        <el-tag v-if="state !== 'idle'" size="small" effect="plain">
          {{ state === 'loading' ? '加载中' : state === 'error' ? '预览失败' : '只读预览' }}
        </el-tag>
      </div>

      <div v-loading="state === 'loading'" class="preview-stage">
        <div v-if="state === 'error'" class="preview-error">
          <el-alert :title="errorMessage" type="error" :closable="false" show-icon />
          <div class="muted" style="margin-top: 10px; font-size: 12px">
            文件过大、类型不支持或权限不足时请关闭预览后使用「下载文件」；Office 文档需下载后查看。
          </div>
        </div>

        <template v-else-if="state !== 'loading'">
          <img v-if="state === 'image'" :src="objectUrl" class="preview-image" :alt="task?.fileName || '图片预览'" />
          <iframe v-else-if="state === 'pdf'" :src="objectUrl" class="preview-pdf" title="PDF 预览" />
          <pre v-else-if="state === 'text'" class="preview-text">{{ textContent }}</pre>
        </template>

        <div v-if="state === 'image' || state === 'pdf' || state === 'text'" class="preview-watermark" aria-hidden="true">
          <span v-for="item in watermarkItems" :key="item">{{ watermarkText }}</span>
        </div>
      </div>

      <div class="muted" style="margin-top: 8px; font-size: 12px">
        水印由客户端叠加（显示名 + 预览时间 + 禁止外传），仅用于追溯提醒，不写入文件，也可被开发者工具移除。
      </div>
    </div>

    <template #footer>
      <el-button v-if="state === 'error'" type="primary" @click="retry">重试</el-button>
      <el-button @click="close">关闭</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.preview-stage {
  position: relative;
  min-height: 320px;
  max-height: 68vh;
  overflow: auto;
  background: #0f172a0a;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  padding: 8px;
}

.preview-image {
  display: block;
  max-width: 100%;
  max-height: 64vh;
  margin: 0 auto;
}

.preview-pdf {
  width: 100%;
  height: 64vh;
  border: 0;
  background: #fff;
}

.preview-text {
  margin: 0;
  padding: 12px;
  max-height: 64vh;
  overflow: auto;
  white-space: pre-wrap;
  word-break: break-word;
  font-family: Consolas, 'Courier New', monospace;
  font-size: 13px;
  line-height: 1.6;
  color: #1f2d3d;
  background: #fff;
}

.preview-error {
  padding: 18px 6px;
}

.preview-watermark {
  position: absolute;
  top: -30%;
  left: -30%;
  width: 160%;
  height: 160%;
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  align-content: space-around;
  justify-items: center;
  gap: 44px 0;
  transform: rotate(-25deg);
  transform-origin: center;
  opacity: 0.12;
  pointer-events: none;
  user-select: none;
  overflow: hidden;
}

.preview-watermark span {
  font-size: 14px;
  font-weight: 600;
  color: #1f2d3d;
  white-space: nowrap;
}
</style>