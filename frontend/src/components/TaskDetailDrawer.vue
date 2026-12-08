<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { DocumentCopy, UploadFilled } from '@element-plus/icons-vue'
import { taskApi, userApi, previewApi } from '../api'
import {
  eventMeta,
  formatBytes,
  formatTime,
  isApprovalOverdue,
  isDownloadExhausted,
  isExpired
} from '../utils/format'
import { useZones } from '../composables/useZones'
import TaskStatusTag from './TaskStatusTag.vue'
import DownloadDialog from './DownloadDialog.vue'
import PreviewDialog from './PreviewDialog.vue'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  taskId: { type: Number, default: null }
})

const emit = defineEmits(['update:modelValue', 'refresh', 'upload'])

const { label: zoneLabel, load: loadZones } = useZones()

const detail = ref(null)
const loading = ref(false)
const delegateVisible = ref(false)
const delegateApprovers = ref([])
const delegateForm = reactive({ approverId: null, comment: '' })
const delegating = ref(false)
const downloadVisible = ref(false)
const previewVisible = ref(false)
const previewSupported = ref(false)

const task = computed(() => detail.value?.task || null)
const permissions = computed(() => detail.value?.permissions || {})

const VIRUS_META = {
  CLEAN: { label: '未发现病毒', type: 'success' },
  INFECTED: { label: '发现病毒', type: 'danger' },
  ERROR: { label: '扫描失败（未阻断）', type: 'warning' },
  SKIPPED: { label: '未启用 / 已跳过', type: 'info' }
}
const DLP_META = {
  CLEAN: { label: '未命中敏感规则', type: 'success' },
  HIT: { label: '命中敏感规则', type: 'danger' },
  ERROR: { label: '检测失败（未阻断）', type: 'warning' },
  SKIPPED: { label: '未启用 / 已跳过', type: 'info' }
}

function virusMeta(status) {
  return VIRUS_META[status] || { label: '未扫描', type: 'info' }
}

function dlpMeta(status) {
  return DLP_META[status] || { label: '未检测', type: 'info' }
}
const direction = computed(() => {
  if (!task.value) return '-'
  const from = task.value.senderZoneName || zoneLabel(task.value.senderZone)
  const to = task.value.receiverZoneName || zoneLabel(task.value.receiverZone)
  return `${from} → ${to}`
})

const timeline = computed(() => {
  if (!detail.value) return []
  if (detail.value.events?.length) {
    return detail.value.events.map((event) => ({
      time: event.createdAt,
      title: eventMeta(event.eventType).label,
      desc: [event.actorName, event.detail].filter(Boolean).join('：'),
      type: eventMeta(event.eventType).type
    }))
  }
  const t = detail.value.task
  const nodes = [{
    time: t.createdAt,
    title: '创建传输任务',
    desc: `${t.senderName}（${t.senderZoneName || zoneLabel(t.senderZone)}）→ ${t.receiverName}（${t.receiverZoneName || zoneLabel(t.receiverZone)}）`,
    type: 'info'
  }]
  if (t.submittedAt) {
    nodes.push({ time: t.submittedAt, title: '提交审批', desc: '等待审批人员处理', type: 'warning' })
  }
  for (const item of detail.value.approvals) {
    const meta = item.action === 'DELEGATE'
      ? { title: '转审', type: 'warning' }
      : item.action === 'APPROVE'
        ? { title: '审批通过', type: 'success' }
        : { title: '审批驳回', type: 'danger' }
    nodes.push({
      time: item.createdAt,
      title: meta.title,
      desc: `${item.approverName}：${item.comment || '无审批意见'}`,
      type: meta.type
    })
  }
  if (t.transferredAt) {
    nodes.push({ time: t.transferredAt, title: '完成摆渡', desc: '文件已通过审核并摆渡至接收侧', type: 'primary' })
  }
  if (t.receivedAt) {
    nodes.push({ time: t.receivedAt, title: '接收确认', desc: `${t.receiverName} 已确认接收`, type: 'success' })
  }
  return nodes
})

watch(
  () => [props.modelValue, props.taskId],
  () => {
    if (props.modelValue && props.taskId) {
      load()
    }
  }
)

async function load() {
  loading.value = true
  loadZones().catch(() => {})
  previewSupported.value = false
  try {
    detail.value = await taskApi.detail(props.taskId)
    await loadPreviewSupport()
  } catch {
    close()
  } finally {
    loading.value = false
  }
}

/** 预览按钮显隐以 preview/meta 为准（MIME/大小/文件存在），已清理任务直接隐藏。 */
async function loadPreviewSupport() {
  const current = task.value
  if (!current?.id || current.purgedAt || !current.detectedMimeType) {
    previewSupported.value = false
    return
  }
  try {
    const meta = await previewApi.meta(current.id)
    previewSupported.value = Boolean(meta?.supported)
  } catch {
    previewSupported.value = false
  }
}

function close() {
  emit('update:modelValue', false)
}

async function copySha() {
  try {
    await navigator.clipboard.writeText(task.value.fileSha256)
    ElMessage.success('SHA-256 已复制')
  } catch {
    ElMessage.warning('复制失败，请手动选择复制')
  }
}

async function doSubmit() {
  try {
    await ElMessageBox.confirm('提交后将进入审批流程，审批通过前文件保存在隔离区。确定提交吗？', '提交审批', {
      type: 'warning', confirmButtonText: '提交', cancelButtonText: '取消'
    })
  } catch {
    return
  }
  await taskApi.submit(props.taskId)
  ElMessage.success('已提交审批')
  await afterAction()
}

async function doCancel() {
  try {
    await ElMessageBox.confirm('确定取消该传输任务吗？未完成的传输与已上传分片将被清理。', '取消传输', {
      type: 'warning', confirmButtonText: '确定取消', cancelButtonText: '返回'
    })
  } catch {
    return
  }
  await taskApi.cancel(props.taskId)
  ElMessage.success('任务已取消')
  await afterAction()
}

async function doApprove() {
  let value
  try {
    const result = await ElMessageBox.prompt('审批意见（可选）', '审批通过', {
      inputType: 'textarea',
      inputPlaceholder: '同意本次跨网传输',
      confirmButtonText: '确认通过',
      cancelButtonText: '取消'
    })
    value = result.value
  } catch {
    return
  }
  await taskApi.approve(props.taskId, value?.trim() || null)
  ElMessage.success('审批通过，文件已完成摆渡')
  await afterAction()
}

async function doReject() {
  let value
  try {
    const result = await ElMessageBox.prompt('请填写驳回原因', '驳回申请', {
      inputType: 'textarea',
      inputPlaceholder: '请说明驳回原因，便于申请人修改后重新提交',
      inputValidator: (v) => (v && v.trim() ? true : '驳回原因不能为空'),
      confirmButtonText: '确认驳回',
      cancelButtonText: '取消'
    })
    value = result.value
  } catch {
    return
  }
  await taskApi.reject(props.taskId, value.trim())
  ElMessage.success('已驳回该传输申请')
  await afterAction()
}

async function doReceive() {
  try {
    await ElMessageBox.confirm('确认已接收该文件吗？', '接收确认', {
      type: 'info', confirmButtonText: '确认接收', cancelButtonText: '取消'
    })
  } catch {
    return
  }
  await taskApi.receive(props.taskId)
  ElMessage.success('已确认接收')
  await afterAction()
}

function doDownload() {
  downloadVisible.value = true
}

function doPreview() {
  previewVisible.value = true
}

async function afterAction() {
  emit('refresh')
  if (props.modelValue) {
    await load()
  }
}

function openUpload() {
  if (task.value) {
    emit('upload', task.value)
  }
}

async function openDelegate() {
  try {
    delegateApprovers.value = await userApi.approvers()
    delegateForm.approverId = null
    delegateForm.comment = ''
    delegateVisible.value = true
  } catch {
    // 错误已提示
  }
}

async function submitDelegate() {
  if (!delegateForm.approverId) {
    ElMessage.warning('请选择转审对象')
    return
  }
  delegating.value = true
  try {
    await taskApi.delegate(props.taskId, delegateForm.approverId, delegateForm.comment?.trim() || null)
    ElMessage.success('已转交审批')
    delegateVisible.value = false
    await afterAction()
  } finally {
    delegating.value = false
  }
}
</script>

<template>
  <el-drawer
    :model-value="modelValue"
    title="传输任务详情"
    size="640px"
    :destroy-on-close="false"
    @update:model-value="(v) => emit('update:modelValue', v)"
  >
    <div v-loading="loading" style="min-height: 200px">
      <template v-if="task">
        <div style="display: flex; align-items: center; justify-content: space-between; margin-bottom: 16px">
          <div>
            <div class="mono" style="font-size: 13px; color: #6b7a90">{{ task.taskNo }}</div>
            <div style="font-size: 18px; font-weight: 600; margin-top: 4px">{{ task.title }}</div>
          </div>
          <TaskStatusTag :status="task.status" />
        </div>

        <div class="panel" style="padding: 16px">
          <div class="section-title"><el-icon><UploadFilled /></el-icon> 文件信息</div>
          <div class="upload-file" style="margin-top: 0">
            <div class="file-chip">
              <span>{{ task.fileName }}</span>
              <span class="muted">{{ formatBytes(task.fileSize) }}</span>
            </div>
            <el-tag size="small" effect="plain">{{ direction }}</el-tag>
          </div>
          <div class="detail-grid" style="margin-top: 14px">
            <div class="detail-item">
              <span class="label">分片信息</span>
              <span class="value">{{ formatBytes(task.chunkSize) }} × {{ task.totalChunks }} 片</span>
            </div>
            <div class="detail-item">
              <span class="label">上传状态</span>
              <span class="value">
                <el-tag size="small" :type="task.uploadStatus === 'COMPLETED' ? 'success' : task.uploadStatus === 'UPLOADING' ? 'warning' : 'info'">
                  {{ task.uploadStatus === 'COMPLETED' ? '已完成并校验' : task.uploadStatus === 'UPLOADING' ? `上传中 ${task.uploadedChunks}/${task.totalChunks}` : '未上传' }}
                </el-tag>
              </span>
            </div>
            <div class="detail-item">
              <span class="label">真实类型</span>
              <span class="value">{{ task.detectedMimeType || '检测中 / 未检测' }}</span>
            </div>
            <div class="detail-item">
              <span class="label">有效期至</span>
              <span class="value">
                {{ task.expireAt ? formatTime(task.expireAt) : '长期有效' }}
                <el-tag v-if="isExpired(task)" type="danger" size="small" effect="plain">已过期</el-tag>
              </span>
            </div>
            <div class="detail-item">
              <span class="label">下载次数</span>
              <span class="value">
                {{ task.maxDownloads > 0 ? `${task.downloadCount} / ${task.maxDownloads}` : `${task.downloadCount}（不限）` }}
                <el-tag v-if="isDownloadExhausted(task)" type="warning" size="small" effect="plain">次数用尽</el-tag>
              </span>
            </div>
            <div class="detail-item" style="grid-column: 1 / -1">
              <span class="label">SHA-256</span>
              <span class="value mono" style="font-size: 12px">
                {{ task.fileSha256 }}
                <el-button link type="primary" style="margin-left: 6px" @click="copySha">
                  <el-icon><DocumentCopy /></el-icon>
                </el-button>
              </span>
            </div>
          </div>
        </div>

        <div class="panel" style="padding: 16px">
          <div class="section-title">传输信息</div>
          <div class="detail-grid">
            <div class="detail-item">
              <span class="label">发送方</span>
              <span class="value">{{ task.senderName }}（{{ task.senderZoneName || zoneLabel(task.senderZone) }}）</span>
            </div>
            <div class="detail-item">
              <span class="label">接收方</span>
              <span class="value">{{ task.receiverName }}（{{ task.receiverZoneName || zoneLabel(task.receiverZone) }}）</span>
            </div>
            <div class="detail-item">
              <span class="label">数据密级</span>
              <span class="value">
                {{ task.securityLevelCode || '默认' }} · {{ task.securityLevelName || '-' }}
                <el-tag v-if="task.purgedAt" type="danger" size="small" effect="plain">已按留存策略清理</el-tag>
              </span>
            </div>
            <div class="detail-item">
              <span class="label">创建时间</span>
              <span class="value">{{ formatTime(task.createdAt) }}</span>
            </div>
            <div class="detail-item">
              <span class="label">提交时间</span>
              <span class="value">{{ formatTime(task.submittedAt) }}</span>
            </div>
            <div class="detail-item">
              <span class="label">当前审批人</span>
              <span class="value">
                {{ task.assignedApproverName || (task.status === 'PENDING_APPROVAL' ? '待认领' : '-') }}
              </span>
            </div>
            <div class="detail-item">
              <span class="label">审批截止</span>
              <span class="value">
                {{ task.approvalDueAt ? formatTime(task.approvalDueAt) : '-' }}
                <el-tag v-if="isApprovalOverdue(task)" type="danger" size="small" effect="plain">已超时</el-tag>
              </span>
            </div>
            <div class="detail-item">
              <span class="label">最终审批人</span>
              <span class="value">{{ task.reviewerName || '-' }}</span>
            </div>
            <div class="detail-item">
              <span class="label">审批时间</span>
              <span class="value">{{ formatTime(task.reviewedAt) }}</span>
            </div>
            <div class="detail-item">
              <span class="label">摆渡时间</span>
              <span class="value">{{ formatTime(task.transferredAt) }}</span>
            </div>
            <div class="detail-item">
              <span class="label">接收时间</span>
              <span class="value">{{ formatTime(task.receivedAt) }}</span>
            </div>
            <div v-if="task.flowName" class="detail-item" style="grid-column: 1 / -1">
              <span class="label">审批流</span>
              <span class="value">
                {{ task.flowName }}
                <span v-if="task.totalNodes" class="muted" style="margin-left: 6px">
                  当前节点：{{ task.currentNodeName || '-' }}（{{ task.currentNodeOrder ?? '-' }}/{{ task.totalNodes }}）
                </span>
              </span>
            </div>
            <div class="detail-item" style="grid-column: 1 / -1">
              <span class="label">传输说明</span>
              <span class="value">{{ task.remark || '-' }}</span>
            </div>
            <div v-if="task.reviewComment" class="detail-item" style="grid-column: 1 / -1">
              <span class="label">审批意见</span>
              <span class="value">{{ task.reviewComment }}</span>
            </div>
          </div>
        </div>

        <div class="panel" style="padding: 16px">
          <div class="section-title">安全证据</div>
          <div class="detail-grid">
            <div class="detail-item">
              <span class="label">类型检测</span>
              <span class="value">
                {{ task.detectedMimeType || '未检测' }}
                <el-tag v-if="task.uploadStatus === 'COMPLETED'" type="success" size="small" effect="plain">未命中高危类型</el-tag>
              </span>
            </div>
            <div class="detail-item">
              <span class="label">完整性</span>
              <span class="value">
                <el-tag :type="task.uploadStatus === 'COMPLETED' ? 'success' : 'info'" size="small" effect="plain">
                  {{ task.uploadStatus === 'COMPLETED' ? 'SHA-256 校验通过' : '待校验' }}
                </el-tag>
              </span>
            </div>
            <div class="detail-item">
              <span class="label">静态加密</span>
              <span class="value">
                <el-tag v-if="task.encrypted" type="success" size="small" effect="plain">
                  AES-256-GCM（密钥已托管）
                </el-tag>
                <el-tag v-else type="info" size="small" effect="plain">历史明文文件</el-tag>
              </span>
            </div>
            <div class="detail-item">
              <span class="label">病毒扫描</span>
              <span class="value">
                <el-tag
                  :type="virusMeta(task.virusScanStatus).type"
                  size="small"
                  :effect="task.virusScanStatus === 'INFECTED' ? 'dark' : 'plain'"
                >
                  {{ virusMeta(task.virusScanStatus).label }}
                </el-tag>
                <span v-if="task.virusScanDetail" class="muted" style="font-size: 12px; margin-left: 6px">
                  {{ task.virusScanDetail }}
                </span>
              </span>
            </div>
            <div class="detail-item">
              <span class="label">DLP 检测</span>
              <span class="value">
                <el-tag
                  :type="dlpMeta(task.dlpStatus).type"
                  size="small"
                  :effect="task.dlpStatus === 'HIT' ? 'dark' : 'plain'"
                >
                  {{ dlpMeta(task.dlpStatus).label }}
                </el-tag>
                <span v-if="task.dlpDetail" class="muted" style="font-size: 12px; margin-left: 6px">
                  {{ task.dlpDetail }}
                </span>
              </span>
            </div>
            <div class="detail-item">
              <span class="label">下载策略</span>
              <span class="value">
                {{ task.expireAt ? `有效期至 ${formatTime(task.expireAt)}` : '长期有效' }} ·
                {{ task.maxDownloads > 0 ? `限 ${task.maxDownloads} 次` : '不限次数' }}
              </span>
            </div>
          </div>
        </div>

        <div class="panel" style="padding: 16px">
          <div class="section-title">流转记录</div>
          <el-timeline style="padding-left: 4px">
            <el-timeline-item
              v-for="(node, index) in timeline"
              :key="index"
              :timestamp="formatTime(node.time)"
              :type="node.type"
              placement="top"
            >
              <div style="font-weight: 600; font-size: 14px">{{ node.title }}</div>
              <div class="muted" style="margin-top: 2px">{{ node.desc }}</div>
            </el-timeline-item>
          </el-timeline>
        </div>

        <div style="display: flex; justify-content: flex-end; gap: 10px; flex-wrap: wrap; padding: 4px 0 12px">
          <el-button v-if="permissions.canUpload" @click="openUpload">继续上传</el-button>
          <el-button v-if="permissions.canSubmit" type="primary" @click="doSubmit">提交审批</el-button>
          <el-button v-if="permissions.canCancel" type="warning" plain @click="doCancel">取消任务</el-button>
          <el-button v-if="permissions.canApprove" @click="openDelegate">转审</el-button>
          <el-button v-if="permissions.canReject" type="danger" plain @click="doReject">驳回</el-button>
          <el-button v-if="permissions.canApprove" type="primary" @click="doApprove">审批通过</el-button>
          <el-button v-if="permissions.canReceive" type="success" @click="doReceive">确认接收</el-button>
          <el-button v-if="previewSupported" @click="doPreview">预览</el-button>
          <el-button v-if="permissions.canDownload" @click="doDownload">下载文件</el-button>
        </div>
      </template>
      <el-empty v-else-if="!loading" description="暂无任务数据" />
    </div>
  </el-drawer>

  <DownloadDialog v-model="downloadVisible" :task="task" @finished="afterAction" />
  <PreviewDialog v-model="previewVisible" :task="task" />

  <el-dialog v-model="delegateVisible" title="转交审批" width="460px" :close-on-click-modal="false">
    <el-form label-width="90px">
      <el-form-item label="转审对象">
        <el-select v-model="delegateForm.approverId" filterable placeholder="请选择审批员或管理员" style="width: 100%">
          <el-option
            v-for="item in delegateApprovers"
            :key="item.id"
            :label="`${item.displayName} · ${item.zoneName || zoneLabel(item.zoneCode ?? item.zone)}`"
            :value="item.id"
          />
        </el-select>
      </el-form-item>
      <el-form-item label="转审说明">
        <el-input v-model="delegateForm.comment" type="textarea" :rows="3" maxlength="500" show-word-limit />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button @click="delegateVisible = false">取消</el-button>
      <el-button type="primary" :loading="delegating" @click="submitDelegate">确认转审</el-button>
    </template>
  </el-dialog>
</template>