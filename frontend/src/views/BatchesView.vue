<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { batchApi, channelApi, userApi } from '../api'
import { downloadBatchZip } from '../api/http'
import { computeFileSha256, ChunkUploader } from '../utils/uploader'
import { formatBytes, formatTime, UPLOAD_META } from '../utils/format'
import { useWideScreen } from '../composables/useWideScreen'
import { useZones } from '../composables/useZones'
import { useSecurityLevels } from '../composables/useSecurityLevels'
import TaskStatusTag from '../components/TaskStatusTag.vue'
import TaskDetailDrawer from '../components/TaskDetailDrawer.vue'
import DownloadDialog from '../components/DownloadDialog.vue'

const isWide = useWideScreen()
const { label: zoneLabel, load: loadZones } = useZones()
const {
  levels: securityLevels,
  load: loadSecurityLevels,
  label: levelLabel,
  optionLabel: levelOptionLabel,
  defaultCode: defaultLevelCode
} = useSecurityLevels()

const MAX_FILES = 50
const loading = ref(false)
const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = 10
const keyword = ref('')
const scope = ref('mine')

const channels = ref([])
const currentZones = ref([])
const channelsLoading = ref(false)
const receivers = ref([])
const createVisible = ref(false)
const createFormRef = ref(null)
const createForm = reactive({
  title: '',
  channelKey: '',
  receiverId: null,
  securityLevelCode: '',
  remark: '',
  expireDays: 7,
  maxDownloads: 0
})
const pickedFiles = ref([])
const fileInput = ref(null)
const folderInput = ref(null)
const autoTitle = ref('')
const hashing = ref(false)
const hashPercent = ref(0)
const creating = ref(false)

const uploadVisible = ref(false)
const uploadBatchId = ref(null)
const uploadItems = ref([])
const uploadRunning = ref(false)
const uploadCancelled = ref(false)
let currentUploader = null

const detailVisible = ref(false)
const detail = ref(null)
const detailLoading = ref(false)
const childDetailVisible = ref(false)
const childDetailTaskId = ref(null)
const downloadVisible = ref(false)
const downloadTask = ref(null)

const rules = {
  title: [{ required: true, message: '请输入批量标题', trigger: 'blur' }],
  channelKey: [{ required: true, message: '请选择传输通道', trigger: 'change' }],
  receiverId: [{ required: true, message: '请选择接收人', trigger: 'change' }]
}

const channelOptions = computed(() =>
  channels.value.map((c) => ({ value: `${c.srcCode}->${c.dstCode}`, label: `${c.srcName} → ${c.dstName}` }))
)
const selectedChannel = computed(() =>
  channels.value.find((c) => `${c.srcCode}->${c.dstCode}` === createForm.channelKey) || null
)
const currentZoneLabel = computed(() =>
  currentZones.value.map((z) => z.name).join('、') || '未识别（当前 IP 不在任何区域）'
)
const noChannel = computed(() => !channelsLoading.value && channels.value.length === 0)
const pickedTotalSize = computed(() => pickedFiles.value.reduce((sum, file) => sum + file.size, 0))

const uploadPercent = computed(() => {
  if (!uploadItems.value.length) return 0
  return Math.floor(uploadItems.value.reduce((sum, item) => sum + item.percent, 0) / uploadItems.value.length)
})
const uploadAllDone = computed(() =>
  uploadItems.value.length > 0 && uploadItems.value.every((item) => item.status === 'done')
)

function receiverLabel(option) {
  return `${option.displayName} · ${option.zoneName || zoneLabel(option.zoneCode ?? option.zone)}`
}

async function loadChannels() {
  channelsLoading.value = true
  try {
    const data = await channelApi.list()
    currentZones.value = Array.isArray(data?.zones) ? data.zones : []
    channels.value = Array.isArray(data?.channels) ? data.channels : []
  } catch {
    currentZones.value = []
    channels.value = []
  } finally {
    channelsLoading.value = false
  }
}

async function loadReceivers(zoneCode) {
  receivers.value = zoneCode ? await userApi.options(zoneCode) : []
}

watch(() => createForm.channelKey, (key) => {
  createForm.receiverId = null
  receivers.value = []
  const channel = channels.value.find((c) => `${c.srcCode}->${c.dstCode}` === key)
  if (channel) {
    loadReceivers(channel.dstCode).catch(() => {})
  }
})

watch(scope, () => {
  page.value = 1
  load()
})

async function load() {
  loading.value = true
  try {
    const data = await batchApi.list({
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

function search() {
  page.value = 1
  load()
}

async function openCreate() {
  createForm.title = ''
  createForm.channelKey = ''
  createForm.receiverId = null
  createForm.securityLevelCode = ''
  createForm.remark = ''
  createForm.expireDays = 7
  createForm.maxDownloads = 0
  pickedFiles.value = []
  autoTitle.value = ''
  hashing.value = false
  hashPercent.value = 0
  receivers.value = []
  createVisible.value = true
  await loadChannels()
  if (channels.value.length === 1) {
    createForm.channelKey = `${channels.value[0].srcCode}->${channels.value[0].dstCode}`
  }
  createForm.securityLevelCode = defaultLevelCode() || ''
  loadSecurityLevels()
    .then(() => { createForm.securityLevelCode = defaultLevelCode() || '' })
    .catch(() => {})
}

function pickFiles() {
  fileInput.value?.click()
}

function pickFolder() {
  folderInput.value?.click()
}

function mergeFiles(fileList) {
  const existing = new Set(pickedFiles.value.map((file) => `${file.name}:${file.size}:${file.lastModified}`))
  let skipped = 0
  for (const file of fileList) {
    if (!file.size) {
      skipped++
      continue
    }
    const key = `${file.name}:${file.size}:${file.lastModified}`
    if (existing.has(key)) continue
    if (pickedFiles.value.length >= MAX_FILES) {
      ElMessage.warning(`单批次最多 ${MAX_FILES} 个文件`)
      break
    }
    existing.add(key)
    pickedFiles.value.push(file)
  }
  if (skipped) {
    ElMessage.warning(`已忽略 ${skipped} 个空文件`)
  }
  if (!createForm.title || createForm.title === autoTitle.value) {
    const first = pickedFiles.value[0]
    if (first) {
      const base = pickedFiles.value.length > 1
        ? `${first.name.replace(/\.[^.]+$/, '')} 等 ${pickedFiles.value.length} 个文件`
        : first.name
      createForm.title = base.slice(0, 120)
      autoTitle.value = createForm.title
    }
  }
}

function onFileChange(event) {
  mergeFiles(Array.from(event.target.files || []))
  event.target.value = ''
}

function removeFile(index) {
  pickedFiles.value.splice(index, 1)
}

async function createBatch() {
  const valid = await createFormRef.value.validate().catch(() => false)
  if (!valid) return
  const channel = selectedChannel.value
  if (!channel) {
    ElMessage.error('请选择传输通道')
    return
  }
  if (!pickedFiles.value.length) {
    ElMessage.error('请选择要传输的文件或文件夹')
    return
  }
  if (hashing.value || creating.value) return
  hashing.value = true
  hashPercent.value = 0
  try {
    const files = []
    for (let i = 0; i < pickedFiles.value.length; i++) {
      const file = pickedFiles.value[i]
      const sha256 = await computeFileSha256(file, (p) => {
        hashPercent.value = Math.round(((i + p) / pickedFiles.value.length) * 100)
      })
      files.push({
        fileName: file.name,
        fileSize: file.size,
        fileSha256: sha256,
        chunkSize: 5 * 1024 * 1024
      })
    }
    creating.value = true
    const created = await batchApi.create({
      title: createForm.title.trim(),
      receiverId: createForm.receiverId,
      srcZoneCode: channel.srcCode,
      dstZoneCode: channel.dstCode,
      remark: createForm.remark?.trim() || null,
      expireDays: createForm.expireDays,
      maxDownloads: createForm.maxDownloads,
      // 密级在批次级指定，子任务继承
      ...(createForm.securityLevelCode ? { securityLevelCode: createForm.securityLevelCode } : {}),
      files
    })
    ElMessage.success(`批量任务已创建（${created.totalFiles} 个文件），开始上传`)
    createVisible.value = false
    await load()
    startUpload(created, pickedFiles.value.slice())
  } catch {
    // 错误提示已由拦截器/调用处处理
  } finally {
    hashing.value = false
    creating.value = false
  }
}

async function startUpload(batch, files) {
  uploadBatchId.value = batch.id
  uploadItems.value = batch.children.map((child, index) => ({
    taskId: child.id,
    fileName: child.fileName,
    file: files[index],
    percent: child.uploadStatus === 'COMPLETED' ? 100 : 0,
    status: child.uploadStatus === 'COMPLETED' ? 'done' : 'pending',
    dedup: Boolean(child.dedup),
    message: child.dedup ? '同安全域秒传，跳过上传' : ''
  }))
  uploadRunning.value = true
  uploadCancelled.value = false
  uploadVisible.value = true
  try {
    for (const item of uploadItems.value) {
      if (uploadCancelled.value) break
      if (item.status === 'done') continue
      if (!item.file) {
        item.status = 'error'
        item.message = '本地文件缺失，请在列表中选择“继续上传”'
        continue
      }
      item.status = 'uploading'
      const uploader = new ChunkUploader({
        taskId: item.taskId,
        file: item.file,
        concurrency: 2,
        onProgress: (progress) => {
          item.percent = Math.floor(progress.percent || 0)
        },
        onState: (state, error) => {
          if (state === 'completed') {
            item.percent = 100
            item.status = 'done'
          } else if (state === 'error') {
            item.status = 'error'
            item.message = error?.message || '上传失败'
          } else if (state === 'paused') {
            item.status = 'paused'
          }
        }
      })
      currentUploader = uploader
      try {
        await uploader.start()
      } catch {
        item.status = 'error'
      } finally {
        currentUploader = null
      }
    }
  } finally {
    uploadRunning.value = false
    await load()
  }
  if (uploadAllDone.value) {
    ElMessage.success('全部文件上传完成，可提交审批')
  }
}

function cancelUpload() {
  uploadCancelled.value = true
  currentUploader?.cancel()
}

function closeUpload() {
  cancelUpload()
  uploadVisible.value = false
  load()
}

async function submitUploadBatch() {
  if (!uploadBatchId.value) return
  await submitBatch({ id: uploadBatchId.value, title: '当前批次' }, true)
  uploadVisible.value = false
}

async function openDetail(row) {
  detailVisible.value = true
  detailLoading.value = true
  try {
    detail.value = await batchApi.detail(row.id)
  } catch {
    detailVisible.value = false
  } finally {
    detailLoading.value = false
  }
}

async function submitBatch(row, silent = false) {
  if (!silent) {
    try {
      await ElMessageBox.confirm(`确定提交「${row.title}」全部文件进入审批流程吗？`, '提交批量审批', {
        type: 'warning', confirmButtonText: '提交', cancelButtonText: '取消'
      })
    } catch {
      return
    }
  }
  try {
    await batchApi.submit(row.id)
    ElMessage.success('已提交审批')
    await afterAction()
  } catch {
    // 错误已提示
  }
}

async function cancelBatch(row) {
  try {
    await ElMessageBox.confirm('确定取消该批次中可取消的子任务吗？已上传分片将被清理。', '取消批量传输', {
      type: 'warning', confirmButtonText: '确定取消', cancelButtonText: '返回'
    })
  } catch {
    return
  }
  await batchApi.cancel(row.id)
  ElMessage.success('批次已取消')
  await afterAction()
}

async function approveBatch(row) {
  let value
  try {
    const result = await ElMessageBox.prompt('审批意见（可选），将逐个子任务推进审批节点', '批量审批通过', {
      inputType: 'textarea',
      inputPlaceholder: '同意本次跨网传输',
      confirmButtonText: '确认通过',
      cancelButtonText: '取消'
    })
    value = result.value
  } catch {
    return
  }
  await batchApi.approve(row.id, value?.trim() || null)
  ElMessage.success('已批量审批')
  await afterAction()
}

async function receiveBatch(row) {
  try {
    await ElMessageBox.confirm('确认接收该批次全部已摆渡文件吗？', '批量接收确认', {
      type: 'info', confirmButtonText: '确认接收', cancelButtonText: '取消'
    })
  } catch {
    return
  }
  await batchApi.receive(row.id)
  ElMessage.success('已批量接收')
  await afterAction()
}

async function downloadZip(row) {
  try {
    await downloadBatchZip(row.id, `${row.batchNo}.zip`)
    ElMessage.success('已开始下载 ZIP，下载次数已计入各子任务')
    afterAction()
  } catch {
    // 错误已提示
  }
}

function openChildDetail(child) {
  childDetailTaskId.value = child.id
  childDetailVisible.value = true
}

function openChildDownload(child) {
  downloadTask.value = child
  downloadVisible.value = true
}

async function afterAction() {
  await load()
  if (detailVisible.value && detail.value) {
    detail.value = await batchApi.detail(detail.value.id).catch(() => detail.value)
  }
}

function uploadMeta(status) {
  return UPLOAD_META[status] || { label: status, type: 'info' }
}

function statusOfUploadItem(item) {
  if (item.status === 'done') return '已完成'
  if (item.status === 'error') return '失败'
  if (item.status === 'paused') return '已暂停'
  if (item.status === 'uploading') return '上传中'
  return '待上传'
}

onMounted(() => {
  loadZones().catch(() => {})
  loadSecurityLevels().catch(() => {})
  load()
})
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <div class="toolbar-left">
        <el-radio-group v-model="scope" size="default">
          <el-radio-button value="mine">我发起的</el-radio-button>
          <el-radio-button value="inbox">发给我的</el-radio-button>
        </el-radio-group>
        <el-input
          v-model="keyword"
          placeholder="搜索标题或批次编号"
          clearable
          style="width: 240px"
          @keyup.enter="search"
          @clear="search"
        >
          <template #prefix><el-icon><Search /></el-icon></template>
        </el-input>
        <el-button @click="search">查询</el-button>
      </div>
      <el-button type="primary" @click="openCreate">
        <el-icon style="margin-right: 4px"><Plus /></el-icon> 新建批量传输
      </el-button>
    </div>

    <el-table v-loading="loading" :data="rows">
      <el-table-column prop="batchNo" label="批次编号" width="172">
        <template #default="{ row }"><span class="mono" style="font-size: 12px">{{ row.batchNo }}</span></template>
      </el-table-column>
      <el-table-column label="标题" min-width="150" show-overflow-tooltip>
        <template #default="{ row }">
          <div>{{ row.title }}</div>
          <div v-if="row.virusAlert || row.dlpAlert" style="margin-top: 2px">
            <el-tag v-if="row.virusAlert" type="danger" size="small" effect="dark">含病毒命中</el-tag>
            <el-tag v-if="row.dlpAlert" type="danger" size="small" effect="plain" style="margin-left: 4px">
              含 DLP 命中
            </el-tag>
          </div>
          <div v-if="row.remark" class="muted" style="font-size: 12px">{{ row.remark }}</div>
        </template>
      </el-table-column>
      <el-table-column label="发送 / 接收" width="170">
        <template #default="{ row }">
          <div>{{ row.senderName }} → {{ row.receiverName }}</div>
          <div class="muted" style="font-size: 12px">
            {{ row.senderZoneName || zoneLabel(row.senderZone) }} → {{ row.receiverZoneName || zoneLabel(row.receiverZone) }}
          </div>
        </template>
      </el-table-column>
      <el-table-column label="文件" width="150">
        <template #default="{ row }">
          <div style="font-size: 13px">{{ row.totalFiles }} 个文件</div>
          <div class="muted" style="font-size: 12px">{{ formatBytes(row.totalSize) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="上传进度" width="130">
        <template #default="{ row }">
          <el-tag v-if="row.completedUploads === row.totalFiles" type="success" size="small" effect="light">
            全部已上传
          </el-tag>
          <span v-else class="muted" style="font-size: 12px">{{ row.completedUploads }}/{{ row.totalFiles }} 已上传</span>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="100">
        <template #default="{ row }"><TaskStatusTag :status="row.status" /></template>
      </el-table-column>
      <el-table-column label="密级" width="110">
        <template #default="{ row }">
          <el-tag size="small" effect="plain">
            {{ row.securityLevelCode || '默认' }} · {{ row.securityLevelName || levelLabel(row.securityLevelCode) }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="创建时间" width="158">
        <template #default="{ row }"><span class="muted" style="font-size: 12px">{{ formatTime(row.createdAt) }}</span></template>
      </el-table-column>
      <el-table-column label="操作" width="300" :fixed="isWide ? 'right' : false">
        <template #default="{ row }">
          <el-button link type="primary" @click="openDetail(row)">详情</el-button>
          <el-button v-if="row.permissions?.canSubmit" link type="success" @click="submitBatch(row)">提交审批</el-button>
          <el-button v-if="row.permissions?.canApprove" link type="primary" @click="approveBatch(row)">审批通过</el-button>
          <el-button v-if="row.permissions?.canReceive" link type="success" @click="receiveBatch(row)">批量接收</el-button>
          <el-button
            v-if="row.permissions?.canDownload"
            link
            type="primary"
            @click="downloadZip(row)"
          >
            下载 ZIP
          </el-button>
          <el-button v-if="row.permissions?.canCancel" link type="danger" @click="cancelBatch(row)">取消</el-button>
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

    <!-- 新建批量 -->
    <el-dialog v-model="createVisible" title="新建批量传输" width="680px" :close-on-click-modal="false">
      <el-form ref="createFormRef" :model="createForm" :rules="rules" label-width="90px">
        <el-form-item label="当前区域">
          <el-tag type="info" effect="plain">{{ currentZoneLabel }}</el-tag>
          <span class="muted" style="margin-left: 8px; font-size: 12px">按登录 IP 解析，决定可发起的通道</span>
        </el-form-item>
        <el-form-item label="传输通道" prop="channelKey">
          <el-select
            v-model="createForm.channelKey"
            :loading="channelsLoading"
            :disabled="noChannel"
            placeholder="请选择传输通道（源 → 目标）"
            style="width: 100%"
          >
            <el-option v-for="item in channelOptions" :key="item.value" :label="item.label" :value="item.value" />
          </el-select>
          <el-alert
            v-if="noChannel"
            type="warning"
            :closable="false"
            show-icon
            title="当前 IP 不在任何配置区域，无法发起传输"
            style="margin-top: 8px"
          />
        </el-form-item>
        <el-form-item label="传输文件" required>
          <div style="width: 100%">
            <div class="upload-box" @click="pickFiles">
              <el-icon style="font-size: 30px; color: #1f6feb"><UploadFilled /></el-icon>
              <div style="margin-top: 6px; font-weight: 600">点击选择多个文件</div>
              <div class="muted" style="margin-top: 4px; font-size: 12px">大文件自动分片，支持断点续传与 SHA-256 校验</div>
            </div>
            <div style="margin-top: 8px; display: flex; align-items: center; gap: 10px; flex-wrap: wrap">
              <el-button link type="primary" @click="pickFolder">
                <el-icon style="margin-right: 4px"><FolderOpened /></el-icon> 选择文件夹
              </el-button>
              <span class="muted" style="font-size: 12px">
                已选 {{ pickedFiles.length }} 个文件，共 {{ formatBytes(pickedTotalSize) }}（单批最多 {{ MAX_FILES }} 个）
              </span>
            </div>
            <div v-if="pickedFiles.length" style="max-height: 180px; overflow: auto; margin-top: 8px">
              <div
                v-for="(file, index) in pickedFiles"
                :key="`${file.name}-${index}`"
                style="display: flex; align-items: center; justify-content: space-between; padding: 4px 0; font-size: 13px"
              >
                <span style="overflow: hidden; text-overflow: ellipsis; white-space: nowrap">{{ file.webkitRelativePath || file.name }}</span>
                <span style="display: flex; align-items: center; gap: 8px; flex-shrink: 0">
                  <span class="muted" style="font-size: 12px">{{ formatBytes(file.size) }}</span>
                  <el-button link type="danger" @click="removeFile(index)">移除</el-button>
                </span>
              </div>
            </div>
          </div>
        </el-form-item>
        <el-form-item label="批量标题" prop="title">
          <el-input v-model="createForm.title" maxlength="120" show-word-limit placeholder="例如：2026 年度资料归档" />
        </el-form-item>
        <el-form-item label="接收人" prop="receiverId">
          <el-select v-model="createForm.receiverId" filterable :disabled="!selectedChannel" placeholder="请选择接收人" style="width: 100%">
            <el-option v-for="item in receivers" :key="item.id" :label="receiverLabel(item)" :value="item.id" />
          </el-select>
          <div class="muted" style="font-size: 12px; width: 100%">仅显示目标区域的用户</div>
        </el-form-item>
        <el-form-item label="数据密级">
          <el-select v-model="createForm.securityLevelCode" clearable placeholder="默认密级（B 内部）" style="width: 100%">
            <el-option
              v-for="item in securityLevels"
              :key="item.code"
              :label="`${item.code} · ${levelOptionLabel(item)}`"
              :value="item.code"
            />
          </el-select>
          <div class="muted" style="font-size: 12px; width: 100%">子任务继承批次密级与留存天数；留空使用系统默认密级</div>
        </el-form-item>
        <el-form-item label="传输说明">
          <el-input v-model="createForm.remark" type="textarea" :rows="2" maxlength="500" show-word-limit />
        </el-form-item>
        <el-form-item label="有效期">
          <el-input-number v-model="createForm.expireDays" :min="0" :max="3650" :step="1" />
          <span class="muted" style="margin-left: 10px">天，0 表示长期有效</span>
        </el-form-item>
        <el-form-item label="下载次数">
          <el-input-number v-model="createForm.maxDownloads" :min="0" :max="999999" :step="1" />
          <span class="muted" style="margin-left: 10px">0 表示不限次数</span>
        </el-form-item>
        <el-form-item v-if="hashing || creating" label="处理中">
          <div style="width: 100%">
            <el-progress :percentage="hashPercent" />
            <div class="muted" style="font-size: 12px; margin-top: 4px">
              {{ creating ? '正在创建批量任务...' : `正在计算文件 SHA-256（${hashPercent}%）` }}
            </div>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="hashing || creating" @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="hashing || creating" :disabled="noChannel" @click="createBatch">
          创建并上传
        </el-button>
      </template>
      <input ref="fileInput" type="file" multiple style="display: none" @change="onFileChange" />
      <input ref="folderInput" type="file" webkitdirectory multiple style="display: none" @change="onFileChange" />
    </el-dialog>

    <!-- 上传进度 -->
    <el-dialog v-model="uploadVisible" title="批量上传" width="640px" :close-on-click-modal="false" @close="closeUpload">
      <div style="margin-bottom: 12px">
        <el-progress :percentage="uploadPercent" :status="uploadAllDone ? 'success' : undefined" />
        <div class="muted" style="font-size: 12px; margin-top: 6px">
          顺序上传 {{ uploadItems.length }} 个子任务，可中断后从列表“继续上传”。
        </div>
      </div>
      <el-table :data="uploadItems" size="small" max-height="320">
        <el-table-column label="文件" min-width="200" show-overflow-tooltip>
          <template #default="{ row }">{{ row.fileName }}</template>
        </el-table-column>
        <el-table-column label="状态" width="120">
          <template #default="{ row }">
            <el-tag v-if="row.dedup && row.status === 'done'" type="success" size="small" effect="light">秒传</el-tag>
            <el-tag
              v-else
              :type="row.status === 'done' ? 'success' : row.status === 'error' ? 'danger' : row.status === 'uploading' ? 'warning' : 'info'"
              size="small"
              effect="plain"
            >
              {{ statusOfUploadItem(row) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="进度" width="160">
          <template #default="{ row }">
            <el-progress :percentage="row.percent" :stroke-width="6" :status="row.status === 'error' ? 'exception' : undefined" />
            <div v-if="row.message" class="muted" style="font-size: 11px">{{ row.message }}</div>
          </template>
        </el-table-column>
      </el-table>
      <template #footer>
        <el-button v-if="uploadRunning" @click="cancelUpload">暂停</el-button>
        <el-button v-if="!uploadRunning && !uploadAllDone" type="primary" @click="load">刷新状态</el-button>
        <el-button v-if="uploadAllDone" type="success" @click="submitUploadBatch">提交审批</el-button>
        <el-button @click="closeUpload">关闭</el-button>
      </template>
    </el-dialog>

    <!-- 批次详情 -->
    <el-drawer v-model="detailVisible" title="批次详情" size="720px">
      <div v-loading="detailLoading" style="min-height: 200px">
        <template v-if="detail">
          <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 12px">
            <div>
              <div class="mono" style="font-size: 12px; color: #6b7a90">{{ detail.batchNo }}</div>
              <div style="font-size: 18px; font-weight: 600">{{ detail.title }}</div>
              <div class="muted" style="font-size: 12px; margin-top: 4px">
                {{ detail.senderName }} → {{ detail.receiverName }} · {{ detail.totalFiles }} 个文件 ·
                {{ formatBytes(detail.totalSize) }}
              </div>
              <div style="margin-top: 6px">
                <el-tag size="small" effect="plain">
                  密级 {{ detail.securityLevelCode || '默认' }} · {{ detail.securityLevelName || levelLabel(detail.securityLevelCode) }}
                </el-tag>
              </div>
            </div>
            <TaskStatusTag :status="detail.status" />
          </div>
          <div style="display: flex; gap: 8px; flex-wrap: wrap; margin-bottom: 12px">
            <el-button v-if="detail.permissions?.canSubmit" type="success" size="small" @click="submitBatch(detail, true)">提交审批</el-button>
            <el-button v-if="detail.permissions?.canApprove" type="primary" size="small" @click="approveBatch(detail)">审批通过</el-button>
            <el-button v-if="detail.permissions?.canReceive" type="success" size="small" @click="receiveBatch(detail)">批量接收</el-button>
            <el-button v-if="detail.permissions?.canDownload" size="small" @click="downloadZip(detail)">批量下载 ZIP</el-button>
            <el-button v-if="detail.permissions?.canCancel" type="danger" plain size="small" @click="cancelBatch(detail)">取消</el-button>
          </div>
          <el-table :data="detail.children" size="small">
            <el-table-column label="文件" min-width="180" show-overflow-tooltip>
              <template #default="{ row }">
                <span>{{ row.fileName }}</span>
                <el-tag v-if="row.dedup" type="success" size="small" effect="plain" style="margin-left: 6px">秒传</el-tag>
                <el-tag v-if="row.virusScanStatus === 'INFECTED'" type="danger" size="small" effect="dark" style="margin-left: 6px">
                  病毒
                </el-tag>
                <el-tag v-if="row.dlpStatus === 'HIT'" type="danger" size="small" effect="plain" style="margin-left: 6px">
                  DLP
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="大小" width="90">
              <template #default="{ row }">{{ formatBytes(row.fileSize) }}</template>
            </el-table-column>
            <el-table-column label="上传" width="100">
              <template #default="{ row }">
                <el-tag :type="uploadMeta(row.uploadStatus).type" size="small" effect="plain">
                  {{ uploadMeta(row.uploadStatus).label }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="100">
              <template #default="{ row }"><TaskStatusTag :status="row.status" /></template>
            </el-table-column>
            <el-table-column label="密级" width="100">
              <template #default="{ row }">
                <el-tag size="small" effect="plain">{{ row.securityLevelCode || '默认' }}</el-tag>
                <el-tag v-if="row.purgedAt" type="danger" size="small" effect="plain" style="margin-left: 4px">已清理</el-tag>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="130">
              <template #default="{ row }">
                <el-button link type="primary" @click="openChildDetail(row)">详情</el-button>
                <el-button
                  v-if="row.status === 'TRANSFERRED' || row.status === 'RECEIVED'"
                  link
                  type="primary"
                  @click="openChildDownload(row)"
                >
                  下载
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </template>
        <el-empty v-else-if="!detailLoading" description="暂无批次数据" />
      </div>
    </el-drawer>

    <TaskDetailDrawer v-model="childDetailVisible" :task-id="childDetailTaskId" @refresh="afterAction" />
    <DownloadDialog v-model="downloadVisible" :task="downloadTask" @finished="afterAction" />
  </div>
</template>