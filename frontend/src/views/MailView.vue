<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { mailApi } from '../api'
import { formatTime } from '../utils/format'

const activeTab = ref('templates')
const templates = ref([])
const records = ref([])
const total = ref(0)
const page = ref(1)
const size = 20
const status = ref('')
const keyword = ref('')
const loading = ref(false)
const dialogVisible = ref(false)
const saving = ref(false)
const editing = ref(null)
const form = reactive({ subject: '', content: '', enabled: true })

async function loadTemplates() {
  templates.value = await mailApi.templates()
}

async function loadRecords() {
  loading.value = true
  try {
    const data = await mailApi.records({
      status: status.value,
      keyword: keyword.value.trim(),
      page: page.value,
      size
    })
    records.value = data.items
    total.value = data.total
  } finally {
    loading.value = false
  }
}

function searchRecords() {
  page.value = 1
  loadRecords()
}

function openEdit(template) {
  editing.value = template
  form.subject = template.subject
  form.content = template.content
  form.enabled = template.enabled
  dialogVisible.value = true
}

async function saveTemplate() {
  if (!form.subject.trim() || !form.content.trim()) {
    ElMessage.warning('邮件主题和内容不能为空')
    return
  }
  saving.value = true
  try {
    await mailApi.updateTemplate(editing.value.id, {
      subject: form.subject.trim(),
      content: form.content,
      enabled: form.enabled
    })
    ElMessage.success('模板已保存')
    dialogVisible.value = false
    await loadTemplates()
  } finally {
    saving.value = false
  }
}

async function retry(record) {
  try {
    await ElMessageBox.confirm(`确认重发「${record.subject}」吗？`, '重发邮件', {
      type: 'warning', confirmButtonText: '重发', cancelButtonText: '取消'
    })
  } catch {
    return
  }
  await mailApi.retry(record.id)
  ElMessage.success('已重新发送')
  loadRecords()
}

function statusType(value) {
  if (value === 'SENT') return 'success'
  if (value === 'FAILED') return 'danger'
  return 'info'
}

function statusLabel(value) {
  if (value === 'SENT') return '已发送'
  if (value === 'FAILED') return '失败'
  if (value === 'SKIPPED') return '已跳过'
  return value
}

onMounted(() => {
  loadTemplates()
  loadRecords()
})
</script>

<template>
  <div class="panel">
    <div class="toolbar">
      <div class="section-title" style="margin-bottom: 0">邮件模板与发送记录</div>
      <span class="muted">通知总开关由 MAIL_ENABLED 控制，关闭时不产生发送记录</span>
    </div>

    <el-tabs v-model="activeTab">
      <el-tab-pane label="邮件模板" name="templates">
        <el-table :data="templates" size="default">
          <el-table-column prop="code" label="编码" width="130">
            <template #default="{ row }"><span class="mono" style="font-size: 12px">{{ row.code }}</span></template>
          </el-table-column>
          <el-table-column prop="name" label="名称" width="160" />
          <el-table-column prop="subject" label="主题" min-width="220" show-overflow-tooltip />
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag :type="row.enabled ? 'success' : 'info'" size="small" effect="light">
                {{ row.enabled ? '启用' : '停用' }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column label="更新时间" width="160">
            <template #default="{ row }"><span class="muted" style="font-size: 12px">{{ formatTime(row.updatedAt) }}</span></template>
          </el-table-column>
          <el-table-column label="操作" width="90" fixed="right">
            <template #default="{ row }">
              <el-button link type="primary" @click="openEdit(row)">编辑</el-button>
            </template>
          </el-table-column>
        </el-table>
        <div class="muted" style="margin-top: 12px; font-size: 12px">
          可用变量：${taskNo} ${title} ${senderName} ${receiverName} ${comment} ${fromName} ${approverName} ${deadline}
        </div>
      </el-tab-pane>

      <el-tab-pane label="发送记录" name="records">
        <div class="toolbar" style="margin-bottom: 12px">
          <div class="toolbar-left">
            <el-input
              v-model="keyword"
              placeholder="搜索收件人、主题或模板编码"
              clearable
              style="width: 280px"
              @keyup.enter="searchRecords"
              @clear="searchRecords"
            >
              <template #prefix><el-icon><Search /></el-icon></template>
            </el-input>
            <el-select v-model="status" placeholder="全部状态" clearable style="width: 140px" @change="searchRecords">
              <el-option label="已发送" value="SENT" />
              <el-option label="失败" value="FAILED" />
              <el-option label="已跳过" value="SKIPPED" />
            </el-select>
            <el-button @click="searchRecords">查询</el-button>
          </div>
          <el-tag effect="plain">共 {{ total }} 条</el-tag>
        </div>

        <el-table v-loading="loading" :data="records">
          <el-table-column label="时间" width="160">
            <template #default="{ row }"><span class="muted" style="font-size: 12px">{{ formatTime(row.createdAt) }}</span></template>
          </el-table-column>
          <el-table-column prop="templateCode" label="模板" width="110" />
          <el-table-column prop="recipients" label="收件人" min-width="180" show-overflow-tooltip />
          <el-table-column prop="subject" label="主题" min-width="200" show-overflow-tooltip />
          <el-table-column label="状态" width="90">
            <template #default="{ row }">
              <el-tag :type="statusType(row.status)" size="small" effect="light">{{ statusLabel(row.status) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="重试次数" width="90">
            <template #default="{ row }">{{ row.retryCount ?? 0 }}</template>
          </el-table-column>
          <el-table-column prop="error" label="失败原因" width="180" show-overflow-tooltip />
          <el-table-column label="操作" width="90" fixed="right">
            <template #default="{ row }">
              <el-button v-if="row.status === 'FAILED'" link type="primary" @click="retry(row)">重发</el-button>
              <span v-else class="muted" style="font-size: 12px">-</span>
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
            @current-change="loadRecords"
          />
        </div>
      </el-tab-pane>
    </el-tabs>

    <el-dialog v-model="dialogVisible" title="编辑邮件模板" width="640px" :close-on-click-modal="false">
      <el-form label-width="80px">
        <el-form-item label="编码">
          <el-input :model-value="editing?.code" disabled />
        </el-form-item>
        <el-form-item label="主题">
          <el-input v-model="form.subject" maxlength="300" show-word-limit />
        </el-form-item>
        <el-form-item label="内容">
          <el-input v-model="form.content" type="textarea" :rows="10" maxlength="4000" show-word-limit />
        </el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="form.enabled" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" @click="saveTemplate">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>