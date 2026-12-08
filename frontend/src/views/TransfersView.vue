<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { channelApi, flowApi, taskApi, userApi } from '../api'
import { formatBytes, formatTime } from '../utils/format'
import { computeFileSha256 } from '../utils/uploader'
import { useWideScreen } from '../composables/useWideScreen'
import { useZones } from '../composables/useZones'
import { useSecurityLevels } from '../composables/useSecurityLevels'
import TaskStatusTag from '../components/TaskStatusTag.vue'
import TaskDetailDrawer from '../components/TaskDetailDrawer.vue'
import UploadDialog from '../components/UploadDialog.vue'

const route = useRoute()
const isWide = useWideScreen()
const { label: zoneLabel, load: loadZones } = useZones()
const {
  levels: securityLevels,
  load: loadSecurityLevels,
  label: levelLabel,
  optionLabel: levelOptionLabel,
  defaultCode: defaultLevelCode
} = useSecurityLevels()

const loading = ref(false)
const rows = ref([])
const total = ref(0)
const page = ref(1)
const size = 10
const keyword = ref('')

const receivers = ref([])
const flowOptions = ref([])
const channels = ref([])
const currentZones = ref([])
const channelsLoading = ref(false)
const createVisible = ref(false)
const createFormRef = ref(null)
const createForm = reactive({ title: '', channelKey: '', receiverId: null, flowCode: '', securityLevelCode: '', remark: '', expireDays: 7, maxDownloads: 0 })
const pickedFile = ref(null)
const fileInput = ref(null)
const autoTitle = ref('')
const hashing = ref(false)
const hashPercent = ref(0)
const creating = ref(false)

const uploadVisible = ref(false)
const uploadTask = ref(null)
const uploadFile = ref(null)

const detailVisible = ref(false)
const detailTaskId = ref(null)

const rules = {
  title: [{ required: true, message: '请输入传输标题', trigger: 'blur' }],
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

function receiverLabel(option) {
  return `${option.displayName} · ${option.zoneName || zoneLabel(option.zoneCode ?? option.zone)}`
}

async function loadReceivers(zoneCode) {
  receivers.value = zoneCode ? await userApi.options(zoneCode) : []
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

// 选定通道后按目标区域加载接收人，并清空旧选择
watch(() => createForm.channelKey, (key) => {
  createForm.receiverId = null
  receivers.value = []
  const channel = channels.value.find((c) => `${c.srcCode}->${c.dstCode}` === key)
  if (channel) {
    loadReceivers(channel.dstCode).catch(() => {})
  }
})

async function load() {
  loading.value = true
  try {
    const data = await taskApi.list({
      scope: 'mine',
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
  createForm.flowCode = ''
  createForm.securityLevelCode = ''
  createForm.remark = ''
  createForm.expireDays = 7
  createForm.maxDownloads = 0
  pickedFile.value = null
  autoTitle.value = ''
  hashing.value = false
  hashPercent.value = 0
  receivers.value = []
  createVisible.value = true
  await loadChannels()
  // 仅一条通道时自动选中；IP 落在重叠区域产生多条通道时需用户选择
  if (channels.value.length === 1) {
    createForm.channelKey = `${channels.value[0].srcCode}->${channels.value[0].dstCode}`
  }
  // 密级下拉：默认 B（内部），加载失败时留空由后端使用系统默认密级
  createForm.securityLevelCode = defaultLevelCode() || ''
  loadSecurityLevels()
    .then(() => { createForm.securityLevelCode = defaultLevelCode() || '' })
    .catch(() => {})
  if (!flowOptions.value.length) {
    flowApi.options()
      .then((data) => { flowOptions.value = Array.isArray(data) ? data : [] })
      .catch(() => {})
  }
}

function pickFile() {
  fileInput.value?.click()
}

function onFileChange(event) {
  const file = event.target.files?.[0]
  event.target.value = ''
  if (!file) return
  if (!file.size) {
    ElMessage.error('不能传输空文件')
    return
  }
  pickedFile.value = file
  if (!createForm.title || createForm.title === autoTitle.value) {
    const base = file.name.replace(/\.[^.]+$/, '')
    createForm.title = base || file.name
    autoTitle.value = createForm.title
  }
}

async function createTask() {
  const valid = await createFormRef.value.validate().catch(() => false)
  if (!valid) return
  const channel = selectedChannel.value
  if (!channel) {
    ElMessage.error('请选择传输通道')
    return
  }
  if (!pickedFile.value) {
    ElMessage.error('请选择要传输的文件')
    return
  }
  if (hashing.value || creating.value) return
  hashing.value = true
  hashPercent.value = 0
  try {
    const sha256 = await computeFileSha256(pickedFile.value, (p) => {
      hashPercent.value = Math.round(p * 100)
    })
    creating.value = true
    const created = await taskApi.create({
      title: createForm.title.trim(),
      receiverId: createForm.receiverId,
      srcZoneCode: channel.srcCode,
      dstZoneCode: channel.dstCode,
      remark: createForm.remark?.trim() || null,
      fileName: pickedFile.value.name,
      fileSize: pickedFile.value.size,
      fileSha256: sha256,
      chunkSize: 5 * 1024 * 1024,
      expireDays: createForm.expireDays,
      maxDownloads: createForm.maxDownloads,
      // 密级为空时不传，由后端使用系统默认密级（默认 B）
      ...(createForm.securityLevelCode ? { securityLevelCode: createForm.securityLevelCode } : {}),
      // 留空不传 flowCode，由后端使用默认审批流程
      ...(createForm.flowCode ? { flowCode: createForm.flowCode } : {})
    })
    ElMessage.success('传输任务已创建，开始上传文件')
    createVisible.value = false
    await load()
    uploadTask.value = created
    uploadFile.value = pickedFile.value
    uploadVisible.value = true
  } catch {
    // 错误提示已处理
  } finally {
    hashing.value = false
    creating.value = false
  }
}

function openUpload(row) {
  uploadTask.value = row
  uploadFile.value = null
  uploadVisible.value = true
}

function openDetail(row) {
  detailTaskId.value = row.id
  detailVisible.value = true
}

async function submitTask(row) {
  try {
    await ElMessageBox.confirm(`确定提交「${row.title}」进入审批流程吗？`, '提交审批', {
      type: 'warning', confirmButtonText: '提交', cancelButtonText: '取消'
    })
  } catch {
    return
  }
  await taskApi.submit(row.id)
  ElMessage.success('已提交审批')
  load()
}

async function cancelTask(row) {
  try {
    await ElMessageBox.confirm('确定取消该传输任务吗？已上传的分片将被清理。', '取消传输', {
      type: 'warning', confirmButtonText: '确定取消', cancelButtonText: '返回'
    })
  } catch {
    return
  }
  await taskApi.cancel(row.id)
  ElMessage.success('任务已取消')
  load()
}

function canUpload(row) {
  return ['DRAFT', 'REJECTED'].includes(row.status) && row.uploadStatus !== 'COMPLETED'
}

function canSubmit(row) {
  return ['DRAFT', 'REJECTED'].includes(row.status) && row.uploadStatus === 'COMPLETED'
}

function canCancelRow(row) {
  return ['DRAFT', 'PENDING_APPROVAL', 'REJECTED'].includes(row.status)
}

function uploadPercent(row) {
  if (!row.totalChunks) return 0
  return Math.floor((row.uploadedChunks / row.totalChunks) * 100)
}

function onDrawerUpload(task) {
  uploadTask.value = task
  uploadFile.value = null
  uploadVisible.value = true
}

watch(
  () => route.query.create,
  (value) => {
    if (value === '1') {
      openCreate()
    }
  }
)

onMounted(async () => {
  loadZones().catch(() => {})
  await load()
  if (route.query.create === '1') {
    openCreate()
  }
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
      <el-button type="primary" @click="openCreate">
        <el-icon style="margin-right: 4px"><Plus /></el-icon> 新建传输
      </el-button>
    </div>

    <el-table v-loading="loading" :data="rows">
      <el-table-column prop="taskNo" label="任务编号" width="172">
        <template #default="{ row }"><span class="mono" style="font-size: 12px">{{ row.taskNo }}</span></template>
      </el-table-column>
      <el-table-column label="标题" min-width="150" show-overflow-tooltip>
        <template #default="{ row }">
          <div>{{ row.title }}</div>
          <div v-if="row.virusScanStatus === 'INFECTED' || row.dlpStatus === 'HIT'" style="margin-top: 2px">
            <el-tag v-if="row.virusScanStatus === 'INFECTED'" type="danger" size="small" effect="dark">病毒命中</el-tag>
            <el-tag v-if="row.dlpStatus === 'HIT'" type="danger" size="small" effect="plain" style="margin-left: 4px">
              DLP 命中
            </el-tag>
          </div>
          <div v-if="row.remark" class="muted" style="font-size: 12px">{{ row.remark }}</div>
        </template>
      </el-table-column>
      <el-table-column label="接收人" width="150">
        <template #default="{ row }">
          <div>{{ row.receiverName }}</div>
          <div class="muted" style="font-size: 12px">
            {{ row.senderZoneName || zoneLabel(row.senderZone) }} → {{ row.receiverZoneName || zoneLabel(row.receiverZone) }}
          </div>
        </template>
      </el-table-column>
      <el-table-column label="文件" min-width="160">
        <template #default="{ row }">
          <div style="font-size: 13px">{{ row.fileName }}</div>
          <div class="muted" style="font-size: 12px">{{ formatBytes(row.fileSize) }}</div>
        </template>
      </el-table-column>
      <el-table-column label="任务状态" width="96">
        <template #default="{ row }"><TaskStatusTag :status="row.status" /></template>
      </el-table-column>
      <el-table-column label="密级" width="110">
        <template #default="{ row }">
          <el-tag size="small" effect="plain">
            {{ row.securityLevelCode || '默认' }} · {{ row.securityLevelName || levelLabel(row.securityLevelCode) }}
          </el-tag>
          <el-tag v-if="row.purgedAt" type="danger" size="small" effect="plain" style="margin-left: 4px">已清理</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="上传进度" width="150">
        <template #default="{ row }">
          <el-tag v-if="row.uploadStatus === 'COMPLETED'" type="success" size="small" effect="light">已上传校验</el-tag>
          <div v-else-if="row.uploadedChunks > 0 || row.uploadStatus === 'UPLOADING'">
            <el-progress :percentage="uploadPercent(row)" :stroke-width="8" />
            <div class="muted" style="font-size: 11px">{{ row.uploadedChunks }}/{{ row.totalChunks }} 片</div>
          </div>
          <el-tag v-else type="info" size="small" effect="plain">未上传</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="创建时间" width="158">
        <template #default="{ row }"><span class="muted" style="font-size: 12px">{{ formatTime(row.createdAt) }}</span></template>
      </el-table-column>
      <el-table-column label="操作" width="230" :fixed="isWide ? 'right' : false">
        <template #default="{ row }">
          <el-button link type="primary" @click="openDetail(row)">详情</el-button>
          <el-button v-if="canUpload(row)" link type="primary" @click="openUpload(row)">继续上传</el-button>
          <el-button v-if="canSubmit(row)" link type="success" @click="submitTask(row)">提交审批</el-button>
          <el-button v-if="canCancelRow(row)" link type="danger" @click="cancelTask(row)">取消</el-button>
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

    <el-dialog v-model="createVisible" title="新建跨网传输" width="620px" :close-on-click-modal="false">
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
          <div v-if="!pickedFile" class="upload-box" style="width: 100%" @click="pickFile">
            <el-icon style="font-size: 32px; color: #1f6feb"><UploadFilled /></el-icon>
            <div style="margin-top: 8px; font-weight: 600">点击选择文件</div>
            <div class="muted" style="margin-top: 4px">大文件自动分片上传，支持断点续传与 SHA-256 校验</div>
          </div>
          <div v-else class="upload-file" style="width: 100%">
            <div class="file-chip">
              <el-icon><Document /></el-icon>
              <span>{{ pickedFile.name }}</span>
              <span class="muted">{{ formatBytes(pickedFile.size) }}</span>
            </div>
            <el-button link type="primary" @click="pickFile">更换文件</el-button>
          </div>
        </el-form-item>
        <el-form-item label="传输标题" prop="title">
          <el-input v-model="createForm.title" maxlength="120" show-word-limit placeholder="例如：2026 年度报表（加密）" />
        </el-form-item>
        <el-form-item label="接收人" prop="receiverId">
          <el-select v-model="createForm.receiverId" filterable :disabled="!selectedChannel" placeholder="请选择接收人" style="width: 100%">
            <el-option
              v-for="item in receivers"
              :key="item.id"
              :label="receiverLabel(item)"
              :value="item.id"
            />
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
          <div class="muted" style="font-size: 12px; width: 100%">
            密级决定默认有效期（留存天数）与默认审批流；留空使用系统默认密级
          </div>
        </el-form-item>
        <el-form-item label="审批流">
          <el-select v-model="createForm.flowCode" clearable placeholder="按密级/系统默认流程" style="width: 100%">
            <el-option v-for="item in flowOptions" :key="item.code" :label="item.name" :value="item.code" />
          </el-select>
          <div class="muted" style="font-size: 12px; width: 100%">留空时优先使用密级默认流程，否则使用系统默认审批流程</div>
        </el-form-item>
        <el-form-item label="传输说明">
          <el-input
            v-model="createForm.remark"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            placeholder="填写用途、密级或其他审批需要的信息"
          />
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
              {{ creating ? '正在创建传输任务...' : `正在计算文件 SHA-256（${hashPercent}%）` }}
            </div>
          </div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="hashing || creating" @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="hashing || creating" :disabled="noChannel" @click="createTask">
          创建并上传
        </el-button>
      </template>
      <input ref="fileInput" type="file" style="display: none" @change="onFileChange" />
    </el-dialog>

    <UploadDialog
      v-model="uploadVisible"
      :task="uploadTask"
      :initial-file="uploadFile"
      @finished="load"
      @submitted="load"
    />

    <TaskDetailDrawer
      v-model="detailVisible"
      :task-id="detailTaskId"
      @refresh="load"
      @upload="onDrawerUpload"
    />
  </div>
</template>